# Caso de uso: lint asincrónico

Un usuario guarda un snippet. snippets publica `snippet-saved` con la clave del código, printscript
lo lintea con las reglas del dueño y responde `lint-finished`. Issues #9 (lint) y #27 (claim check).

Decisiones que se ven en el recorrido: [ADR 002](002-sincrono-y-asincrono.md) (por qué es
asíncrono), [ADR 003](003-coreografia-sin-mediador.md) (cómo viaja) y
[ADR 004](004-contrato-de-los-eventos.md) (qué viaja).

```mermaid
sequenceDiagram
  autonumber
  participant S as snippets-service
  participant R as Redis
  participant C as InboundStreamConsumer
  participant D as MessageDispatcher
  participant L as SnippetLinter
  participant A as asset-service
  participant E as PrintScriptEngine
  participant DB as Postgres
  participant O as OutboxRelay

  S->>R: XADD snippets.out snippet-saved {contentKey, lintRevision}
  C->>R: XREADGROUP (grupo printscript)
  R-->>C: entrada
  C->>D: dispatch, con correlationId y trace
  activate D
  Note over D,DB: una transacción
  D->>DB: ¿id en processed_message?
  D->>L: SnippetSavedHandler.handle
  L->>DB: RulesService.lintConfig(ownerId)
  L->>A: GET /v1/asset/{container}/{key}
  A-->>L: body como stream
  L->>E: lint(Reader, version, reglas)
  E-->>L: violaciones
  L->>DB: INSERT outbox_message lint-finished
  D->>DB: INSERT processed_message
  deactivate D
  C->>R: XACK
  O->>DB: SELECT outbox_message
  O->>R: XADD printscript.out lint-finished
  O->>DB: DELETE outbox_message
  R-->>S: lint-finished {snippetId, revision, violations}
```

## Paso a paso

1. **snippets publica** `snippet-saved` en `snippets.out`, con `contentKey: {container, key}` y
   `lintRevision`. El código no viaja en el evento.

   ```json
   {"snippetId": "4f2a…", "ownerId": "auth0|…", "language": "printscript", "version": "1.1",
    "contentKey": {"container": "snippets", "key": "4f2a…"}, "lintRevision": 12, "formatRevision": 7}
   ```

2. **El consumer lo lee** con el grupo `printscript`
   ([`InboundStreamConsumer.readNew`](../../src/main/java/org/snippetsearcher/printscript/messaging/InboundStreamConsumer.java#L101)).
   Pone el `correlationId` en el MDC y acepta los headers de New Relic, así es el mismo trace que el
   request en snippets
   ([`process`](../../src/main/java/org/snippetsearcher/printscript/messaging/InboundStreamConsumer.java#L141)).

3. **El dispatcher abre la transacción**
   ([`MessageDispatcher.dispatch`](../../src/main/java/org/snippetsearcher/printscript/messaging/MessageDispatcher.java#L74)).
   Ignora el tipo si no tiene handler o el lenguaje si no es `printscript`. Saltea el `id` si ya
   está en `processed_message`. Valida el payload de cada handler antes de correr ninguno: lint y
   format atienden `snippet-saved`.

4. **El handler de lint** traduce el payload
   ([`SnippetSavedHandler.handle`](../../src/main/java/org/snippetsearcher/printscript/feature/linting/messaging/SnippetSavedHandler.java#L30))
   y llama a
   [`SnippetLinter.lint`](../../src/main/java/org/snippetsearcher/printscript/feature/linting/SnippetLinter.java#L57).

5. **Lee el código en streaming** del asset-service
   ([`AssetServiceSourceStore.open`](../../src/main/java/org/snippetsearcher/printscript/infrastructure/assets/AssetServiceSourceStore.java#L50)),
   detrás del puerto `SourceStore`. El body llega como `Reader` y nunca está entero en memoria.

6. **Lintea** con las reglas del dueño (`RulesService.lintConfig`) a través del puerto
   ([`LanguageEngine.lint(Reader, ...)`](../../src/main/java/org/snippetsearcher/printscript/core/language/LanguageEngine.java#L65),
   implementado por
   [`PrintScriptEngine`](../../src/main/java/org/snippetsearcher/printscript/core/language/PrintScriptEngine.java#L81)).

7. **Publica por el outbox**
   ([`SnippetLinter`, línea 83](../../src/main/java/org/snippetsearcher/printscript/feature/linting/SnippetLinter.java#L83)
   →
   [`OutboxEventPublisher.publish`](../../src/main/java/org/snippetsearcher/printscript/messaging/OutboxEventPublisher.java#L39)):
   `lint-finished` queda en `outbox_message`, en la misma transacción que `processed_message`.

8. **Commit y ack.** El consumer confirma con `XACK` recién después del commit.

9. **El relay publica**
   ([`OutboxRelay.relay`](../../src/main/java/org/snippetsearcher/printscript/messaging/OutboxRelay.java#L48)):
   copia el evento a `printscript.out` y borra la fila.

   ```json
   {"snippetId": "4f2a…", "revision": 12,
    "violations": [{"rule": "…", "message": "…", "line": 1, "column": 5}]}
   ```

10. **snippets lo consume** con su grupo y actualiza el estado de lint si `revision` es la última.

## Qué pasa si algo falla

| Falla | Qué pasa |
|---|---|
| El snippet no compila | Es un resultado: `lint-finished` con el error como única violación |
| El blob no existe (404) | Se borró después del evento: log, ack y se saltea |
| asset-service caído, timeout o 5xx | Rollback. El mensaje queda pendiente y se reintenta con `XCLAIM` ([`retryPending`](../../src/main/java/org/snippetsearcher/printscript/messaging/InboundStreamConsumer.java#L115)) |
| Falla 5 veces | Va a `printscript.dead` con el motivo ([`deadLetter`](../../src/main/java/org/snippetsearcher/printscript/messaging/InboundStreamConsumer.java#L202)) |
| Versión desconocida o reglas inválidas | `UnprocessableMessageException`: directo a `printscript.dead` |
| La réplica se cae antes del commit | No hubo ack: otra réplica lo reclama |
| La réplica se cae entre el commit y el ack | Se entrega de nuevo, pero el `id` ya está en `processed_message`: se saltea |
| Redis caído al publicar | El evento espera en `outbox_message` hasta el próximo poll |

## Cómo verlo

- [`LintStreamsTest`](../../src/test/java/org/snippetsearcher/printscript/feature/linting/messaging/LintStreamsTest.java):
  este recorrido de punta a punta, con Redis (Testcontainers), PrintScript real y un asset-service
  falso.
- En New Relic, buscando por `correlationId` o abriendo el trace del request de snippets.
