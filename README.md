# Snippet Searcher — PrintScript service

Servicio de lenguaje de PrintScript para Snippet Searcher. Valida, lintea, formatea y corre los tests
de los snippets escritos en PrintScript, y guarda las reglas de lint y de formato de cada usuario.
Usa [PrintScript](https://github.com/los-implementadores/PrintScript) como librería.

La arquitectura y cómo se comunica con los otros servicios están en
[snippet-searcher-infra](https://github.com/los-implementadores/snippet-searcher-infra).

Stack: Java 21, Spring Boot 4.1, Gradle (Kotlin DSL), Postgres + Flyway, JUnit 5. Mismas quality
gates que PrintScript y el snippets service: Spotless (google-java-format), Checkstyle y PMD,
más un mínimo de cobertura con JaCoCo (ver [Cobertura](#cobertura)).

Creado desde [snippet-searcher-service-template](https://github.com/los-implementadores/snippet-searcher-service-template).

## Qué trae

| Pieza | Dónde | Qué hace |
|---|---|---|
| Resource server de Auth0 | `infrastructure/auth/SecurityConfig` | Todo pide `Authorization: Bearer <jwt>` salvo `/actuator/health`. Valida firma, `iss`, `aud` y `exp`. Stateless, sin CSRF |
| CORS | `infrastructure/auth/CorsProperties` | Orígenes permitidos por `CORS_ALLOWED_ORIGINS` (el dev server de Vite). Detrás del proxy no hace falta |
| Correlation id | `infrastructure/observability/CorrelationIdFilter` | Lee o genera `X-Correlation-Id`, lo devuelve en la respuesta y lo pone en el MDC. Es el mismo header que usa el asset service de la cátedra |
| Usuario en los logs | `infrastructure/observability/UserMdcFilter` | Pone el `sub` del token en el MDC (`userId`) |
| Log por request | `infrastructure/observability/RequestLogFilter` | `GET /snippets -> 200 (12 ms)`: 5xx como error y 4xx como warning. Sin query string y sin health checks |
| Llamadas a otros servicios | `infrastructure/http/ServiceClientFactory` | `RestClient` que reenvía el JWT del usuario y el correlation id. Timeouts: 2 s para conectar y 10 s de lectura |
| Errores RFC 7807 | `core/shared/ApiExceptionHandler` | Las excepciones de `core/shared/` salen como `application/problem+json` (404, 403, 400, 502), igual que los errores de Spring |
| Logs en JSON | `application-production.yml` | En la imagen de Docker cada línea es un JSON (ECS) con el MDC adentro. Localmente, texto con `[correlationId,userId]` |
| New Relic | `newrelic/`, `Dockerfile` | El agente viene en la imagen, apagado hasta que el ambiente le pase `NEW_RELIC_AGENT_ENABLED=true` y la license key |
| Eventos | `messaging/` | Lee `snippets.out` y publica en `printscript.out` por Redis Streams. Ver [Eventos](#eventos) |
| Health | Actuator | `/actuator/health`, `/actuator/health/liveness` y `/actuator/health/readiness` (para el healthcheck de Swarm) |
| CI/CD | `.github/workflows/ci-cd.yml` | Ver [Ramas e imágenes](#ramas-e-imágenes) |
| Git hooks | `hooks/` | El primer build configura `core.hooksPath`. pre-commit: formato, Checkstyle y PMD; pre-push: tests y mínimo de cobertura |

## Arquitectura

Las decisiones de arquitectura, con su porqué y lo que se descartó, están en
[`docs/adr/`](docs/adr/README.md):

- [ADR 001](docs/adr/001-printscript-detras-de-un-puerto.md): PrintScript detrás de un puerto.
- [ADR 002](docs/adr/002-sincrono-y-asincrono.md): qué es síncrono y qué es asíncrono.
- [ADR 003](docs/adr/003-coreografia-sin-mediador.md): coreografía por Redis Streams, sin mediador
  y sin la librería de la cátedra.
- [ADR 004](docs/adr/004-contrato-de-los-eventos.md): contrato de los eventos.
- [ADR 005](docs/adr/005-reglas-en-este-servicio.md): las reglas de cada usuario viven acá.
- [C4](docs/adr/c4.md): contexto, contenedores y componentes.
- [Caso de uso: lint asincrónico](docs/adr/caso-de-uso-lint.md), de punta a punta, con links al
  código.

El servicio es un monolito modular partido por dominio. Los módulos bajo
`org.snippetsearcher.printscript` están agrupados, así el árbol muestra a qué grupo pertenece cada
uno:

```
org.snippetsearcher.printscript
├── Application
├── feature/                 features independientes entre sí
│   ├── language/
│   │   └── api/             LanguageController y response: el lenguaje, sus versiones y su extensión
│   ├── validation/
│   │   └── api/             ValidationController, request y response
│   ├── formatting/          SnippetFormatter
│   │   ├── api/             FormatController, request, response y FormatErrorResponse
│   │   └── messaging/       SnippetSaved, SnippetNeedsFormat, sus handlers y FormatFinished
│   ├── linting/             SnippetLinter
│   │   └── messaging/       SnippetSaved, SnippetNeedsLint, sus handlers y LintFinished
│   ├── testing/             TestRunner y SnippetTests
│   │   ├── api/             TestRunController, TestRunStream, request y response
│   │   └── messaging/       SnippetNeedsTests, su handler y TestsFinished
│   ├── execution/           ejecución interactiva (US 10)
│   │   └── api/             WebSocket /run: ExecutionSocketHandler y sus mensajes
│   └── parserrelease/       al arrancar, publica parser-released si cambió la versión de PrintScript
├── core/                    lo que usan las features
│   ├── language/            el puerto LanguageEngine y su adapter de PrintScript
│   ├── rules/               las reglas de cada usuario (RulesService, persistencia, RulesChanged)
│   │   └── api/             RulesController
│   ├── storage/             el puerto SourceStore: lee el código de un snippet por su clave
│   └── shared/              errores y ApiExceptionHandler
├── messaging/               Redis Streams: consumer, dispatcher, MessageHandler y outbox
└── infrastructure/          enganchada por configuración
    ├── auth/                resource server y CORS
    ├── observability/       correlation id, usuario en el MDC, log por request y trace de New Relic por los streams
    ├── http/                RestClient hacia otros servicios
    └── assets/              adapter de SourceStore al asset service de la cátedra
```

- Features (`feature/`): `language`, `validation`, `formatting` y `testing`, cada una con su
  endpoint (y formatting y testing también por eventos, ver
  [Tests automáticos](#tests-automáticos)),
  `linting`, que lintea por eventos (ver [Lint asincrónico](#lint-asincrónico)), y `parserrelease`,
  que corre al arrancar (ver [Parser nuevo](#parser-nuevo)). Dentro de cada
  feature, `api/` es lo que entra por HTTP (controllers, requests, responses), `messaging/` lo que
  entra por eventos (mensajes, handlers, `*Finished`), y la lógica queda en la raíz de la feature.
- Núcleo (`core/`): `language`, `rules`, `storage` y `shared`.
- Infraestructura (`infrastructure/`): la del template, `auth`, `observability` y `http`, y
  `assets`, el adapter de `SourceStore` al asset service de la cátedra.
- Eventos (`messaging/`): Redis Streams, ver [Eventos](#eventos). Los handlers de cada feature lo usan.

Los tests replican la misma estructura. `FakeAssetService` y `TestEndpoints` quedan en la raíz.

Las reglas que mantienen esa forma son tests de ArchUnit en
[`ArchitectureTest`](src/test/java/org/snippetsearcher/printscript/ArchitectureTest.java). Si alguien
rompe una, el build falla con el nombre de la regla, el porqué y la línea que la viola.

| Regla | Por qué |
|---|---|
| Solo `core/language` depende de `org.printscript..` | PrintScript queda detrás del puerto `LanguageEngine`: cambiar o actualizar el lenguaje toca solo `core/language/` |
| Las features de `feature/` no dependen entre sí | Son features independientes: una se puede cambiar o sacar sin tocar las otras. Lo que comparten va a `core/language/` o a `core/rules/` |
| Solo `core/rules` usa `UserRuleRepository` y `UserRule` | `core/rules/` es dueño de cómo se guardan las reglas. Los demás usan `RulesService`, así la tabla puede cambiar sin romperlos |
| Los controllers (`*Controller`) no dependen de repositorios | Un controller solo traduce HTTP. La persistencia pasa por un servicio, que es donde viven las reglas de negocio y las transacciones |
| `feature/` y `core/` no dependen de `infrastructure/` (`auth`, `observability`, `http` ni `assets`) | La infraestructura se engancha por configuración (filtros, interceptores). El dominio recibe el usuario y el correlation id de Spring, no de esos paquetes |
| `messaging` no depende de ningún otro módulo | Es plomería genérica (streams, reintentos, outbox). Los handlers de cada módulo dependen de `messaging`, nunca al revés |
| Los `MessageHandler` no usan repositorios de otros módulos | Un handler es un punto de entrada, como un controller: usa los servicios de dominio de los otros módulos, que son dueños de sus tablas y sus transacciones |
| Toda clase está en el paquete raíz o en un módulo conocido | Un paquete nuevo obliga a decidir dónde va: se suma a una de las listas de `ArchitectureTest` y se le escriben sus reglas |

## API

Todos los endpoints piden `Authorization: Bearer <jwt>`. El snippets service reenvía el token del
usuario. Los errores salen en RFC 7807 (`application/problem+json`).

### `GET /language`

Los metadatos del lenguaje (#48): qué lenguaje atiende el servicio, qué versiones acepta y qué
extensión usan sus archivos. El snippets service lo usa para armar `GET /languages`, y la UI para
saber qué versiones ofrecer.

```http
GET /language

200 OK
{"language": "printscript", "versions": ["1.0", "1.1"], "extension": "ps", "defaultVersion": "1.1"}
```

- `versions` sale del engine (`LanguageEngine.language()`, un `LanguageInfo`), no de la config:
  una versión nueva de PrintScript que sume `1.2` aparece sola. Van de la más vieja a la más nueva.
- `defaultVersion` es la más nueva, la que la UI propone al crear un snippet.
- Es la misma lista que da el 400 de una versión desconocida: `Unknown PrintScript version: 9.9.
  Supported: 1.0, 1.1`.
- No confundir con `engineVersion()` (`2.0.0`), la versión de la librería, que usa
  [Parser nuevo](#parser-nuevo).
- **401** sin token.

### `POST /validate`

El snippets service valida cada snippet antes de guardarlo (`HttpLanguageClient`). Revisa la sintaxis
y la semántica sin correr el snippet.

```http
POST /validate
{"content": "let x: number = \"hola\";", "version": "1.0"}

200 OK
{"violations": [{"rule": "semantic-error", "message": "...", "line": 1, "column": 17}]}
```

- **Un snippet inválido responde 200** con las violaciones. La lista vacía significa que es válido.
  PrintScript se frena en el primer error, así que hay como mucho una violación.
- **400** si el request está mal armado: falta `content` o `version`, o la versión no existe
  (las que hay las lista [`GET /language`](#get-language)).
- **401** sin token.
- `line` y `column` empiezan en 1. Son 0 cuando PrintScript no dice dónde está el error.

### `POST /tests/run`

Corre un test case de un snippet (US 8): los `inputs` se consumen en orden con `readInput` y lo que
imprime el snippet se compara, línea por línea y en orden, con `expectedOutputs`. No guarda nada: los
tests son del snippets service, y la UI no llama a este endpoint directo sino a través de él (que
reenvía el token del usuario).

```http
POST /tests/run
{"content": "const n: number = readInput(\"N?\");\nprintln(n + 1);",
 "version": "1.1", "inputs": ["4"], "expectedOutputs": ["N?", "5"]}

200 OK
{"result": "success", "outputs": ["N?", "5"]}
```

```http
200 OK
{"result": "fail", "outputs": ["N?", "6"], "error": "Output 2: expected \"5\" but got \"6\""}
```

- **Un test que falla responde 200** con `"result": "fail"`, lo que imprimió el snippet hasta ese
  momento y el detalle en `error`. Falla si los outputs no coinciden (en valor o en cantidad), si
  faltan inputs, si hay un error de sintaxis, semántico o de ejecución, o si el snippet pasa un
  límite. Para los errores, `error` empieza con la clave de la regla (`runtime-error: ...`).
- **El prompt de `readInput` es parte del output**: PrintScript lo imprime antes de esperar el input
  (`ReadInputFunction`), igual que en el TCK. `readInput("N?")` imprime `N?`.
- `inputs`, `expectedOutputs` y `env` son opcionales (vacíos si no vienen).
- **`readEnv` solo ve el `env` del request.** Nunca el ambiente del servicio: un snippet no puede
  leer `DB_PASSWORD`, `PATH` ni ninguna otra variable del proceso. Una variable que no está en `env`
  es un error de ejecución.
- **Límites:** cada corrida tiene como mucho `EXECUTION_TIMEOUT` (5 s) y `EXECUTION_MAX_OUTPUTS`
  líneas impresas (1000). Al pasarlos se frena y el test falla con `timeout` u `output-limit`.
- **400** si el request está mal armado: falta `content` o `version`, la versión no existe, o una
  lista tiene un `null` o no es una lista.
- **401** sin token.

### `POST /tests/run/stream`

Lo mismo que `/tests/run`, pero el output llega a medida que el snippet lo imprime (US 9), como
[Server-Sent Events](https://html.spec.whatwg.org/multipage/server-sent-events.html). Mismo body. La
UI no lo llama directo: snippets chequea el acceso, arma el request con el código y el test y le
reenvía los eventos.

```http
POST /tests/run/stream
Accept: text/event-stream
{"content": "const n: number = readInput(\"N?\");\nprintln(n + 1);",
 "version": "1.1", "inputs": ["4"], "expectedOutputs": ["N?", "5"]}

200 OK
Content-Type: text/event-stream

event:output
data:{"line":"N?"}

event:output
data:{"line":"5"}

event:finished
data:{"result":"success","outputs":["N?","5"]}
```

- Un `output` por cada línea que imprime, prompts de `readInput` incluidos, y un último `finished`
  con el mismo body que respondería `/tests/run`. Después se cierra.
- Un request mal armado o una versión que no existe responde **400** antes de abrir el stream.
- **`finished` es el último evento.** Si el timeout vence mientras la corrida imprime, esa línea se
  descarta: nunca llega un `output` después del `finished`.
- **El `finished` de este stream no es el de `WS /run`.** Acá es el body de `/tests/run`:
  `{result: "success" | "fail", outputs, error: "texto"}`. En `WS /run` es
  `{type: "finished", result: "success" | "error", error: {rule, message, line, column}}`. Son dos
  contratos distintos a propósito: los tests comparan outputs, la corrida interactiva informa la
  violación.
- Mismos límites que `/tests/run`. Si el cliente se va, la corrida se frena en el próximo
  `println` (con la regla `cancelled`, que no llega a nadie: el cliente ya no está).
- **Una corrida por vez la controla snippets.** Este servicio no limita cuántos streams hay abiertos
  a la vez ni por usuario: cada uno corre en su propio hilo, con los límites de arriba.

### `WS /run`: ejecución interactiva

Corre un snippet mientras su usuario escribe los inputs a medida que los pide (US 10). Es un
WebSocket: el handshake es un `GET` con `Authorization: Bearer <jwt>` como cualquier otro request.
Solo lo usa el snippets service, que chequea que el usuario pueda leer el snippet, le manda el código
y reenvía los mensajes al navegador (`WS /snippets/{id}/run` en snippets).

Mensajes en JSON, con `type`:

```
cliente -> {"type": "start", "content": "const n: number = readInput(\"N?\");\nprintln(n * 2);", "version": "1.1", "env": {}}
servidor -> {"type": "output", "line": "N?"}
servidor -> {"type": "input-requested", "prompt": "N?"}
cliente -> {"type": "input", "value": "4"}
servidor -> {"type": "output", "line": "8"}
servidor -> {"type": "finished", "result": "success"}
```

- **`start` va primero y una sola vez.** `env` es opcional. Una conexión es una corrida.
- **El prompt de `readInput` llega como `output`** (igual que en `/tests/run`) y también en
  `input-requested`, para mostrarlo al lado del input.
- **`finished`** cierra la corrida: `result` es `success` o `error`, y con `error` viene la violación
  (`{rule, message, line, column}`, con las [reglas](#reglas)). Después el servidor cierra el socket
  (1000).
- **Un input mandado antes de que lo pida** espera al próximo `readInput`.
- **Límites:** los de `/tests/run`, salvo que `EXECUTION_TIMEOUT` no cuenta el tiempo esperando al
  usuario, que tiene `EXECUTION_INPUT_TIMEOUT` (2 min) para cada input. Al pasarlo termina con
  `input-timeout`.
- **Si el cliente cierra el socket, la corrida se corta**: el snippet no queda esperando un input.
- **Logs:** las líneas de la corrida llevan el correlation id y el usuario del handshake
  (`X-Correlation-Id` si viene, como en cualquier request), aunque corran en otros hilos.
- **Un mensaje fuera de protocolo** (JSON roto, `input` antes de `start`, un segundo `start`, una
  versión que no existe, `start` sin `content` o `version`) cierra el socket con 1007 y el motivo.
- **401** en el handshake sin token.

### Reglas

El campo `rule` de una violación es una de estas claves. Son estables: los clientes pueden
compararlas.

| Regla | Cuándo |
|---|---|
| `syntax-error` | Error léxico o de sintaxis: un token que no existe, una sentencia mal cerrada, una construcción de 1.1 en 1.0 |
| `semantic-error` | El snippet parsea pero no tiene sentido: tipos que no coinciden, variables sin declarar o redeclaradas, asignar a una `const` |
| `runtime-error` | Error al ejecutar el snippet. No sale de `/validate`, que no lo corre |
| `timeout` | La corrida tardó más que `EXECUTION_TIMEOUT` (`/tests/run`, `/run`) |
| `output-limit` | La corrida imprimió más de `EXECUTION_MAX_OUTPUTS` líneas (`/tests/run`, `/run`) |
| `input-timeout` | El usuario no mandó un input en `EXECUTION_INPUT_TIMEOUT` (`/run`) |
| `cancelled` | La corrida se cortó porque el cliente cerró el socket (`/run`; no le llega a nadie) |

Las violaciones del linter usan la clave de la regla de lint que se rompe (las de PrintScript).

### `GET/PUT /rules/lint` y `GET/PUT /rules/format`

Las reglas de lint y de formato de cada usuario (el `sub` del token): cada uno ve y edita solo las
suyas. La UI las usa con el formato `Rule = {id, name, isActive, value?}`.

```http
GET /rules/format

200 OK
[{"id": "indentSize", "name": "indentSize", "isActive": true, "value": 4},
 {"id": "spaceBeforeColon", "name": "spaceBeforeColon", "isActive": true, "value": false},
 {"id": "if-brace-same-line", "name": "if-brace-same-line", "isActive": false}, ...]

PUT /rules/format
[{"id": "indentSize", "isActive": true, "value": 2}]

200 OK
[...todas las reglas de formato, como en el GET...]
```

- **Siempre vienen todas las reglas de PrintScript**, en el orden en que las aplica. Las que el
  usuario nunca guardó tienen el valor por defecto de PrintScript: un usuario nuevo recibe los defaults.
- `id` es la clave de la regla en PrintScript. `value` viene solo en las reglas que tienen valor:
  un número (`indentSize`), un booleano (`spaceBeforeColon`) o un texto (el formato de
  `activeNamingConvention`). Las que solo se prenden o se apagan no lo traen. Una regla con valor
  que PrintScript no trae en sus defaults (`line-breaks-after-println`) viene con el cero de su
  tipo (`0` o `false`), así la UI le muestra el campo y lo manda al prenderla.
- **El `PUT` reemplaza lo que el usuario guardó** para ese tipo de reglas. Las que no vienen en el
  body vuelven a su default. `name` se ignora, y `value` también en las reglas que no tienen valor.
  Si una regla con valor no lo trae, se guarda su default.
- **400** si una regla no existe, está repetida, le falta `id` o `isActive`, o su valor no tiene el
  tipo correcto (los números son enteros no negativos). También si PrintScript no acepta el valor
  de una regla prendida, como una convención de nombres que no es `camelCase` ni `snake_case`: se
  le pregunta al engine antes de guardar, porque guardado haría fallar cada lint o formateo que
  viniera después. Si hay un error no se guarda nada.
- **401** sin token.

**Avisa que cambiaron.** Si el `PUT` cambia lo que recibe el engine (`lintConfig`/`formatConfig`),
publica por el outbox, en la misma transacción que guarda las reglas, `lint-rules-changed` o
`format-rules-changed` (ver [Reglas cambiadas](#reglas-cambiadas)). Guardar lo mismo que ya había,
guardar los defaults explícitamente o cambiar el valor de una regla inactiva no publica nada. Si el
guardado falla, no queda ni la regla ni el evento.

Para lintear o formatear con las reglas de un usuario, `RulesService.lintConfig(userId)` y
`formatConfig(userId)` devuelven el mapa que reciben `LanguageEngine.lint` y `format`: solo las
reglas activas, cada una con su valor.

### `POST /format`

Formatea un snippet con las reglas de formato del usuario del token (las de `/rules/format`). La UI
lo llama desde el botón de formatear (`formatSnippet(content)`) y espera la respuesta. En el
ejemplo, el usuario guardó `indentSize: 2`:

```http
POST /format
{"content": "if (true) {\nprintln(1);\n}", "version": "1.1"}

200 OK
{"content": "if (true) {\n  println(1);\n}\n"}
```

- Si el usuario no guardó reglas, se formatea con los defaults de PrintScript.
- **422** si el snippet no compila: no se puede formatear. El body tiene la misma forma que
  `/validate`, con el error que lo frena: `{"violations": [{"rule": "syntax-error", "message": "...",
  "line": 2, "column": 17}]}`.
- **400** si el request está mal armado (falta `content` o `version`, o el body no es JSON) o la
  versión no existe. También si las reglas guardadas tienen un valor que PrintScript no acepta.
- **401** sin token.

## Eventos

Lo asincrónico (lintear y formatear cuando se guarda un snippet, avisar que cambiaron las reglas)
va por Redis Streams, **sin mediator**: cada servicio publica en su `<servicio>.out` y lee los
`.out` que le interesan con su propio consumer group. El diseño completo, con la tabla de eventos y
sus payloads, está en el
[ADR-001 de snippet-searcher-infra](https://github.com/los-implementadores/snippet-searcher-infra/blob/main/docs/adr/001-eventos-sin-mediator.md).

| Stream | Rol | Qué trae |
|---|---|---|
| `snippets.out` | Lo lee, con el consumer group `printscript` | `snippet-saved`, `snippet-needs-lint`, `snippet-needs-format`, `snippet-needs-tests` (y otros que se ignoran) |
| `printscript.out` | Lo publica | `lint-finished`, `format-finished`, `tests-finished`, `lint-rules-changed`, `format-rules-changed`, `parser-released` |
| `printscript.dead` | Lo publica | Los mensajes de `snippets.out` que no se pudieron procesar |

Cada entrada tiene los campos `id`, `type`, `correlationId` y `payload` (JSON), y uno opcional,
`traceHeaders`: los headers de distributed tracing de quien la publicó, como un objeto JSON (ver
[Trace distribuido](#trace-distribuido)).

**Al leer** (`InboundStreamConsumer` → `MessageDispatcher` → los `MessageHandler` del tipo):

- **Se ignoran** (ack y se saltean, sin dead letter) los tipos sin handler y los eventos cuyo
  `payload.language` no es `printscript`: el stream es de snippets y trae todos los lenguajes.
- **Una sola vez por `id`.** El `id` se guarda en `processed_message` en la misma transacción que lo
  que hacen los handlers, así que una entrega repetida se saltea.
- **Varios handlers por tipo.** `snippet-saved` lo atienden lint y format, cada uno en su módulo.
  Corren todos en la misma transacción, con un solo registro en `processed_message`. Si uno falla,
  se deshace todo y se reintenta el mensaje entero: los resultados llevan su revision, así que
  repetir uno no rompe nada.
- **Ack manual** después de procesar. Si el handler falla, el mensaje queda pendiente y se reintenta
  (`XCLAIM`) cuando pasó `EVENTS_RETRY_AFTER`. Después de `EVENTS_MAX_DELIVERIES` intentos va a
  `printscript.dead` con el `error`, el `sourceStream` y el `sourceEntryId`.
- Un payload que no es JSON o que no pasa la validación (Bean Validation sobre el record de
  cualquiera de sus handlers) va directo a `printscript.dead`, sin reintentos. Se validan todos antes
  de correr ninguno.

**Al publicar** (`EventPublisher`): el evento se guarda en `outbox_message` en la misma transacción
que el cambio que lo causó, y `OutboxRelay` lo copia a `printscript.out`. Se publica al menos una
vez: los consumidores deduplican por `id`.

**Trazabilidad.** El consumer pone el `correlationId` del evento en el MDC antes de procesarlo, y
los eventos que se publican mientras tanto lo copian. Así, buscando `correlationId = X` en New Relic
aparecen el request HTTP que originó el evento en snippets, el handler que lo procesó acá (con sus
reintentos o el dead letter) y lo que snippets hizo con el resultado. Un evento que llega sin
`correlationId` usa su `id`.

### Trace distribuido

El `correlationId` une los logs, pero New Relic necesita otra cosa para unir las transacciones: los
headers de distributed tracing (`traceparent`, `tracestate` y `newrelic`). Por HTTP el agente los
pone y los lee solo. Por Redis no, así que viajan en el campo `traceHeaders` de cada entrada
(issue #29). Con eso, guardar un snippet aparece como **un solo trace**: el request en snippets, el
lint en printscript y el `lint-finished` que consume snippets.

- **Al publicar** (`OutboxEventPublisher`): los headers se toman con
  `insertDistributedTraceHeaders` en el momento de guardar el evento en el outbox, dentro de la
  transacción que lo causa (el handler o el request HTTP), y quedan en
  `outbox_message.trace_headers`. No se toman en el relay: corre después, en otro hilo, fuera de
  esa transacción. `OutboxRelay` los escribe como `traceHeaders`.
- **Al leer** (`InboundStreamConsumer`): cada mensaje es una transacción propia de New Relic
  (`@Trace(dispatcher = true)`), llamada `Message/<type>`, que acepta los headers con
  `acceptDistributedTraceHeaders(TransportType.Other, ...)` antes de despachar.
- **Opcional.** Una entrada sin `traceHeaders` (un productor sin agente o anterior a esto), o con un
  valor que no es un objeto JSON, se procesa igual que antes y arranca un trace nuevo. Sin agente
  (tests, local) la API de New Relic no hace nada y el campo no se escribe.
- **Dónde está.** `messaging/` solo conoce el puerto `TracePropagation`. La implementación con la
  API del agente (`com.newrelic.agent.java:newrelic-api`, misma versión que el agente) es
  `infrastructure/observability/NewRelicTracePropagation`.
- **Hace falta del otro lado.** El trace queda completo solo si snippets hace lo mismo: escribir
  `traceHeaders` al publicar en `snippets.out` y aceptarlos al consumir `printscript.out`. Si no, se
  corta en ese salto (cada lado sigue viéndose, separado).

### El código va por referencia (claim check)

`snippet-saved` y `snippet-needs-*` no traen el código: traen `contentKey: {container, key}`, la
clave del blob en el [asset service](https://github.com/austral-ingsis/snippet-asset-service) de la
cátedra, y printscript lo lee de `GET /v1/asset/{container}/{key}` (ADR-001 de infra, "Contrato: el
código va por referencia"). El formateado tampoco vuelve en el evento: se escribe con `PUT` en el
`formattedKey` que manda snippets (ver [Format asincrónico](#format-asincrónico)). snippets es dueño
del bucket y de las claves: acá se usan las que llegan y no se arma ninguna. El HTTP (`/validate`, `/format`, `/tests/run`) sigue recibiendo el código.

- **Streaming.** El body se lee como `InputStream` y llega como `Reader` al lexer
  (`core.storage.SourceStore` → `LanguageEngine.lint(Reader, ...)`): el código nunca está entero en
  memoria.
- **Siempre por clave.** `contentKey` es obligatorio. Un evento sin `contentKey` es un payload
  inválido y va directo a `printscript.dead`, traiga o no `content`. Si todavía llega un campo
  `content`, se ignora (como cualquier campo desconocido) y el código se lee igual del asset service.
- **404** (el snippet se borró después del evento): se loguea, se confirma y se saltea, sin dead
  letter ni reintentos. No hay nada que lintear ni a quién avisar.
- **Error de red, timeout o 5xx** (leyendo o escribiendo): el handler falla y el mensaje se reintenta; después de
  `EVENTS_MAX_DELIVERIES` va a `printscript.dead`. Lo mismo si la conexión se corta a mitad del body:
  no se publica como error de sintaxis del snippet.
- La llamada lleva el `X-Correlation-Id` del evento y tiene timeouts propios
  (`ASSET_SERVICE_CONNECT_TIMEOUT`, `ASSET_SERVICE_READ_TIMEOUT`).

### Lint asincrónico

`feature/linting/` responde `snippet-saved` y `snippet-needs-lint` con un `lint-finished`. Lintea con las
reglas de lint del `ownerId` (`RulesService.lintConfig`) y devuelve el revision que recibió:

| Recibe | Revision que devuelve | Publica |
|---|---|---|
| `snippet-saved {snippetId, ownerId, language, version, contentKey, formattedKey, lintRevision, formatRevision}` | `lintRevision` | `lint-finished {snippetId, revision, violations: [{rule, message, line, column}]}` |
| `snippet-needs-lint {snippetId, ownerId, language, version, contentKey, revision}` | `revision` | ídem |

`contentKey` es `{container, key}` y es obligatorio (ver arriba). Por ejemplo:

```json
{
  "snippetId": "4f2a…",
  "ownerId": "auth0|…",
  "language": "printscript",
  "version": "1.1",
  "contentKey": { "container": "snippets", "key": "4f2a…" },
  "revision": 12
}
```

- `violations` vacío: el snippet cumple las reglas.
- Un snippet que no compila también es un resultado: el `lint-finished` trae el error como única
  violación (`syntax-error` o `semantic-error`) y no se reintenta.
- Una versión desconocida o reglas que el engine rechaza no se arreglan reintentando: el mensaje va
  directo a `printscript.dead`.

### Format asincrónico

`feature/formatting/` responde `snippet-saved` y `snippet-needs-format` con un `format-finished`. Formatea
con las reglas de formato del `ownerId` (`RulesService.formatConfig`), escribe el resultado en el
asset service en `formattedKey` y devuelve el revision que recibió:

| Recibe | Revision que devuelve | Publica |
|---|---|---|
| `snippet-saved {snippetId, ownerId, language, version, contentKey, formattedKey, lintRevision, formatRevision}` | `formatRevision` | `format-finished {snippetId, revision, formattedKey}` |
| `snippet-needs-format {snippetId, ownerId, language, version, contentKey, formattedKey, revision}` | `revision` | ídem |

```json
{ "snippetId": "4f2a…", "revision": 3, "formattedKey": { "container": "snippets", "key": "4f2a….formatted.3" } }
```

- **`formattedKey` exacto.** El `format-finished` trae exactamente el `formattedKey` que llegó.
  snippets lo compara con la clave que dio para esa revisión (la clave lleva la revisión adentro,
  así un resultado viejo que llega tarde no pisa uno nuevo) y, si no coincide, lo manda a su dead
  letter.
- **Escritura.** `PUT /v1/asset/{container}/{key}` (`SourceStore.write`), `application/octet-stream`;
  el asset service contesta 201. El formateado va primero a un archivo temporal y se sube cuando el
  snippet está entero formateado: un snippet que no parsea a la mitad no deja medio archivo en el
  bucket, y el código nunca está entero en memoria.
- **Un snippet que no parsea** no se puede formatear: no se publica nada, se loguea y no se
  reintenta (el mensaje se confirma).
- **Si falla la escritura** (red, timeout, 5xx): reintento y, después de `EVENTS_MAX_DELIVERIES`,
  `printscript.dead`. Como lint y format comparten la transacción, se reintentan los dos.
- **404 del original**, versión desconocida o reglas inválidas: igual que en lint.
- **Claves obligatorias.** Sin `contentKey` o sin `formattedKey`, el payload es inválido y va directo
  a `printscript.dead`. Como lint y format leen el mismo `snippet-saved`, un `snippet-saved` sin
  `formattedKey` tampoco se lintea. El formateado nunca viaja en el evento.

### Tests automáticos

`feature/testing/` responde `snippet-needs-tests` con un `tests-finished` (US 16, issue #13). snippets
lo pide cada vez que cambia el contenido, el lenguaje o la versión de un snippet, o se agrega, cambia
o borra uno de sus tests. Corre todos los tests con el mismo `TestRunner` y los mismos límites
(`EXECUTION_*`) que `POST /tests/run`:

| Recibe | Publica |
|---|---|
| `snippet-needs-tests {snippetId, ownerId, language, version, contentKey, revision, tests: [{testId, inputs, expectedOutputs}]}` | `tests-finished {snippetId, revision, results: [{testId, result, outputs, error}]}` |

```json
{ "snippetId": "4f2a…", "revision": 4, "results": [
  { "testId": "9c1e…", "result": "success", "outputs": ["name", "Ana"] },
  { "testId": "77b0…", "result": "fail", "outputs": ["name"], "error": "runtime-error: No more inputs" } ] }
```

- `result` es `"success"` o `"fail"` y `error` falta si pasó, igual que en `POST /tests/run`. Los
  resultados van en el orden de `tests`.
- **El código se baja entero antes de correr nada**, una sola vez para todos los tests: así un asset
  service lento no se confunde con un snippet que tarda más que el timeout. Más de 1.000.000 de
  caracteres no se corre y va a `printscript.dead`.
- **Tope de tiempo por snippet.** Los tests corren uno tras otro en el hilo del consumer y del
  relay del outbox, así que un snippet con muchos tests lentos frenaría todo lo demás. Todos juntos
  tienen `EXECUTION_TESTS_BUDGET` (30 s): el test que no llegó a empezar cuando se acaba sale como
  `fail` con `timeout: the tests of the snippet went past … ms`, sin correrse. Un snippet tarda a
  lo sumo el tope más el `EXECUTION_TIMEOUT` del test que estaba corriendo.
- **`tests: []`** no publica nada: el mensaje se confirma y listo.
- **Abierto:** la descarga y las corridas pasan dentro de la transacción del dispatcher
  (`messaging/`), igual que lint y format. Sacarlas de ahí obliga a cambiar el dispatcher, así que
  queda como mejora aparte; el tope de arriba acota cuánto puede durar.
- Solo `contentKey`: es un evento nuevo, no hay transición con `content`.
- Un test que falla (por output distinto, error de ejecución, timeout o límite de outputs) es un
  resultado, no se reintenta.
- **404 del `contentKey`**, error de red o del asset service (también a mitad del body) y versión
  desconocida: igual que en lint.

### Reglas cambiadas

Cuando un usuario cambia sus reglas (US 12 y 15), hay que re-lintear o re-formatear todos sus
snippets. snippets sabe cuáles son, así que acá solo se avisa qué cambió:

| Cuándo | Publica en `printscript.out` |
|---|---|
| `PUT /rules/lint` cambia la config de lint efectiva | `lint-rules-changed {ownerId, language: "printscript"}` |
| `PUT /rules/format` cambia la config de formato efectiva | `format-rules-changed {ownerId, language: "printscript"}` |

- `ownerId` es el `sub` del usuario. snippets responde con un `snippet-needs-lint` o
  `snippet-needs-format` por cada snippet de ese dueño en ese lenguaje, que atienden
  [Lint asincrónico](#lint-asincrónico) y [Format asincrónico](#format-asincrónico).
- Se compara el mapa que recibe el engine antes y después de guardar, así que un `PUT` sin cambios
  reales no dispara el reproceso de todos los snippets.
- Lo publica `core.rules.RulesService.replace` con `messaging.EventPublisher` (núcleo →
  `messaging`, que ArchUnit ya permite: `messaging` no es infraestructura y no depende de ningún
  módulo).

### Parser nuevo

Con cada versión nueva de PrintScript hay que volver a validar todos los snippets: el mismo código
puede dar otro resultado. snippets sabe cuáles son, así que acá solo se avisa:

| Cuándo | Publica en `printscript.out` |
|---|---|
| El primer arranque con una versión de PrintScript que no se había anunciado | `parser-released {language: "printscript", version: "2.0.0"}` |

- `version` es la de la librería (`org.printscript:runner`), no la del lenguaje del snippet (`1.0`,
  `1.1`). snippets responde con un `snippet-needs-lint` por cada snippet de PrintScript, que atiende
  [Lint asincrónico](#lint-asincrónico).
- **De dónde sale la versión.** Los jars de PrintScript no tienen `Implementation-Version` ni una
  constante. `processResources` completa `core/language/printscript-version.properties` con
  `printScriptVersion` de `build.gradle.kts`, y `PrintScriptEngine.engineVersion()` lo lee. El build
  falla si es un SNAPSHOT.
- **Una sola vez, aunque arranquen varias réplicas.** `feature.parserrelease.ParserReleases`, en una
  transacción, hace `INSERT ... ON CONFLICT DO NOTHING` en `parser_release` (primary key `(language,
  version)`) y publica por el outbox solo si insertó la fila. Si falla la publicación, no queda la
  fila y el próximo arranque lo vuelve a intentar.
- Si falla (la base está caída), el servicio no arranca: el contenedor se reinicia y lo intenta de
  nuevo, así una versión nunca queda sin anunciar.
- **Volver a una versión anterior no se anuncia**, porque su fila ya existe. Si hiciera falta, se
  borra la fila de esa versión y se reinicia.
- En los tests está apagado (`parser-release.enabled=false`), porque muchos usan un `LanguageEngine`
  de mentira. `feature/parserrelease/ParserReleaseTest` lo prende.

### Sumar un handler

Un bean `MessageHandler<T>` por tipo de evento y módulo. Puede haber varios para el mismo tipo (lint
y format atienden `snippet-saved`): el dispatcher los encuentra solos y los corre a todos:

```java
@Component
class SnippetSavedHandler implements MessageHandler<SnippetSaved> {

  private final EventPublisher events;

  @Override public String type() { return "snippet-saved"; }
  @Override public Class<SnippetSaved> payloadType() { return SnippetSaved.class; }

  @Override
  public void handle(SnippetSaved payload) {
    // ... lintear ...
    events.publish("lint-finished", new LintFinished(payload.snippetId(), payload.lintRevision(), violations));
  }
}

record SnippetSaved(@NotNull UUID snippetId, @NotBlank String language, @Valid @NotNull ContentKey contentKey, ...) {}
```

- El payload es un record con anotaciones de Bean Validation: lo que no cumple va al dead letter.
- `handle` corre dentro de la transacción del dispatcher, con el `correlationId` en el MDC. Lo que
  publique con `EventPublisher` sale solo si la transacción hace commit.
- Para reintentar, que tire una excepción. Si hay varios handlers para el tipo, se reintenta el
  mensaje entero, así que cada uno tiene que poder repetirse sin romper nada.
- Cada módulo tiene su propio record del payload (`feature.linting.messaging.SnippetSaved` y
  `feature.formatting.messaging.SnippetSaved`): los features no dependen entre sí. Los beans de handlers con el mismo
  nombre de clase en dos paquetes chocan, así que cada uno tiene un nombre propio
  (`SnippetSavedHandler`, `SnippetSavedFormatHandler`).
- En los tests, `events.enabled` está apagado: se llama al `MessageDispatcher` con un
  `EventMessage` y se lee `outbox_message`. `messaging/RedisStreamsTest` prueba la infraestructura con
  un Redis real (Testcontainers).

## Correr local

```bash
cp .env.example .env    # completar AUTH_ISSUER_URI y AUTH_AUDIENCE
```

[PrintScript](https://github.com/los-implementadores/PrintScript) se baja de GitHub Packages, que
pide credenciales aunque el paquete sea público. Hace falta un token **classic** con
`read:packages` (los fine-grained no sirven para Packages), en `~/.gradle/gradle.properties`:

```properties
gpr.user=tu-usuario-de-github
gpr.key=ghp_...
```

Con el GitHub CLI se puede usar su token en lugar de crear otro: `gh auth refresh -s read:packages`
una vez, y después `GITHUB_ACTOR=tu-usuario GITHUB_TOKEN=$(gh auth token) ./gradlew build`.

Con la app en la IDE o con Gradle, y la base y Redis en Docker:

```bash
docker compose up -d db redis asset-service
./gradlew bootRun
```

O todo en Docker, igual que en los ambientes. La imagen recibe las credenciales como build secrets
(`GPR_USER` y `GPR_KEY`), que no quedan en ninguna capa:

```bash
GPR_USER=tu-usuario GPR_KEY=ghp_... docker compose up --build
```

Para conseguir un token y probar con `curl`, seguí el README de
[auth0-integration](https://github.com/austral-ingsis/auth0-integration#how-to-use) (Auth0 CLI:
`auth0 test token`).

### Cobertura

`./gradlew build` (y `check`) corre `jacocoTestCoverageVerification`. Si la cobertura baja del
mínimo, el build falla y dice cuánto dio y cuánto se pedía. El hook de pre-push y el CI corren lo
mismo.

| Métrica | Mínimo | En `dev` al fijarlo |
|---|---|---|
| Líneas | 85% | 91.9% |
| Ramas | 75% | 81.0% |

El mínimo se sube, nunca se baja. No se miden las clases sin lógica propia: `Application`, los
records de `@ConfigurationProperties` (`*Properties`) y `SchedulingConfig`. Los records con lógica,
como `ExecutionLimits`, sí se miden.

El reporte queda en `build/reports/jacoco/test/html/index.html` después de `./gradlew test`. En el
CI se sube como el artifact `coverage-report`.

## Variables de entorno

| Variable | Default | Para qué |
|---|---|---|
| `AUTH_ISSUER_URI` | obligatoria | Tenant de Auth0, con `https://` y `/` final |
| `AUTH_AUDIENCE` | obligatoria | Identifier de la API en Auth0 |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | Postgres en `localhost:${DB_PORT}` | Base del servicio |
| `PORT` / `DB_PORT` | `8080` / `5432` | Puertos en tu máquina, para levantar varios servicios a la vez |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` | Separados por coma. Vacío: ningún origen externo |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis de los streams |
| `ASSET_SERVICE_URL` | `http://localhost:${ASSET_SERVICE_PORT}` | Asset service de la cátedra, de donde se lee el código de los eventos |
| `ASSET_SERVICE_PORT` | `8081` | Puerto del asset service del `docker-compose.yml` en tu máquina |
| `ASSET_SERVICE_CONNECT_TIMEOUT` / `ASSET_SERVICE_READ_TIMEOUT` | `2s` / `10s` | Timeouts de la llamada al asset service. El de lectura vale para cada lectura del body, no para la descarga entera |
| `EVENTS_ENABLED` | `true` | Prende el consumer de `snippets.out` y el relay del outbox |
| `EVENTS_INBOUND_STREAM` | `snippets.out` | Stream que lee |
| `EVENTS_OUTBOUND_STREAM` | `printscript.out` | Stream donde publica |
| `EVENTS_DEAD_LETTER_STREAM` | `printscript.dead` | Dead letter de lo que no se pudo procesar |
| `EVENTS_CONSUMER_GROUP` | `printscript` | Consumer group, compartido por todas las réplicas |
| `HOSTNAME` | `printscript` | Nombre de la réplica dentro del grupo (en Swarm, el del contenedor) |
| `EVENTS_RETRY_AFTER` | `30s` | Cuánto espera un mensaje que falló antes de reintentarse |
| `EVENTS_MAX_DELIVERIES` | `5` | Intentos antes de mandarlo al dead letter |
| `EVENTS_POLL_INTERVAL_MS` | `500` | Cada cuánto lee el stream y vacía el outbox |
| `EXECUTION_TIMEOUT` / `EXECUTION_MAX_OUTPUTS` | `5s` / `1000` | Límites de cada corrida de un snippet |
| `EXECUTION_TESTS_BUDGET` | `30s` | En `snippet-needs-tests`, el tiempo de todos los tests de un snippet juntos |
| `EXECUTION_INPUT_TIMEOUT` | `2m` | En `/run`, cuánto espera el snippet cada input del usuario |
| `NEW_RELIC_AGENT_ENABLED` / `NEW_RELIC_LICENSE_KEY` | `false` / vacía | Solo en la imagen de Docker |
| `GPR_USER` / `GPR_KEY` | obligatorias para `docker compose build` | Credenciales de GitHub Packages para bajar PrintScript. Build secrets: no llegan a la imagen |

## Convenciones

- **El usuario es el `sub` del token.** Se lee con `@AuthenticationPrincipal Jwt jwt` y `jwt.getSubject()`.
  Es el mismo id en todos los servicios.
- **Scopes vs. permisos de dominio.** El scope (`read:snippets`) se chequea en `SecurityConfig` con
  `hasAuthority("SCOPE_read:snippets")`. Quién puede hacer qué con cada recurso (dueño, compartido)
  se decide en el código del servicio.
- **404 vs. 403.** Si el usuario no puede ver un recurso, la respuesta es 404, para no revelar que existe
  (`ResourceNotFoundException`). Si lo ve pero no lo puede modificar, 403 (`ForbiddenOperationException`).
- **Llamadas a otros servicios** con `ServiceClientFactory.create(url)`. Para APIs de terceros (como la
  Management API de Auth0), un `RestClient.Builder` común: el token del usuario no sale de la plataforma.
  Si un servicio falla, se envuelve en `DownstreamServiceException` (502).
- **El schema es de Flyway.** Los cambios van en `src/main/resources/db/migration` y Hibernate solo
  valida (`ddl-auto: validate`).
- **Nunca loguear tokens, contraseñas ni secretos.** El correlation id y el usuario ya están en cada línea:
  el mensaje cuenta solo qué pasó (`"snippets listed, count=0"`).

## Ramas e imágenes

| Rama | Ambiente | Imagen |
|---|---|---|
| `feature/*` | — | PR a `dev`: solo build y tests |
| `dev` | dev | `ghcr.io/los-implementadores/<repo>:dev` y `:dev-<sha>` |
| `main` | prod | `ghcr.io/los-implementadores/<repo>:prod` y `:prod-<sha>`: la imagen de dev, sin recompilar |

Los tags con sha no cambian: sirven para volver a una versión anterior. El repo del template no publica
imágenes.

**Build once, deploy many.** Solo `dev` compila. Un push a `main` no arma nada: busca el commit de
dev con exactamente el mismo código y le pone `:prod` a esa imagen, con el mismo digest. Así prod
corre la imagen que ya pasó los tests y corrió en dev, y a `main` solo llega código que pasó por
`dev`: un fix pusheado directo a `main` hace fallar la promoción.

El workflow (`.github/workflows/ci-cd.yml`) tiene tres jobs:

- **Build & Test** corre `./gradlew build copyNewRelic`: compila, chequea formato, Checkstyle, PMD
  y ArchUnit, corre los tests y aplica el mínimo de cobertura. En un push a `dev` además
  sube como artifact (`app`) el jar (`build/libs/app.jar`) y el agente de New Relic
  (`build/newrelic`).
- **Publish image** (solo en push a `dev`) baja ese artifact y arma la imagen con él, sin correr Gradle. El
  Dockerfile compila en el stage `app`. El CI lo reemplaza con un build context del mismo nombre
  (`build-contexts: app=app-build`), así que la imagen lleva el jar del mismo commit y del mismo run
  que pasó los tests. Este job no recibe las credenciales de GitHub Packages: si por error intentara
  compilar, fallaría en vez de bajar todo de nuevo.
- **Promote to prod** (solo en push a `main`) busca el commit de dev con el mismo árbol, espera su
  `:dev-<sha>` si ese run todavía está publicando y lo copia como `:prod` y `:prod-<sha>` con
  `docker buildx imagetools create`. Verifica que los dos tags tengan el manifest de origen.

Localmente, `docker compose up --build` sigue compilando desde el código. Para armar la imagen con un
jar que ya compilaste, como hace el CI:

```bash
./gradlew bootJar copyNewRelic && docker build --build-context app=build -t printscript .
```

**Cache de Gradle.** `setup-gradle` guarda el Gradle User Home en el cache de GitHub Actions. Por
defecto solo lo escribe la rama default (`main`). Acá también lo escribe `dev`
(`cache-read-only` es falso en `main` y `dev`). Las PR lo leen de su rama base y no lo escriben. Así
casi no se baja nada de Maven Central, que limita los requests por IP y ya devolvió 429 en los runners
compartidos de GitHub. En el log del paso *Setup Gradle* se ve "Restored Gradle User Home from cache".

Las imágenes de un repo privado son privadas. Para que las VMs las bajen, en cada VM:
`docker login ghcr.io` con un token personal con scope `read:packages`.

## Lo que no trae, a propósito

- **Llamadas sin usuario.** Un consumer de Redis o un job no tienen el token de nadie, así que
  `ServiceClientFactory` no manda `Authorization`. Si tiene que llamar a otro servicio protegido,
  necesita un token propio de Auth0 (Client Credentials).
