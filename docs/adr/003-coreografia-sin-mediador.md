# ADR 003: Coreografía por Redis Streams, sin mediador

**Estado:** aceptada. Issues #8, #9, #10 y #29.

La decisión de plataforma está en el
[ADR-001 de snippet-searcher-infra](https://github.com/los-implementadores/snippet-searcher-infra/blob/main/docs/adr/001-eventos-sin-mediator.md),
discutido en
[snippet-searcher-infra#1](https://github.com/los-implementadores/snippet-searcher-infra/issues/1).
Este ADR no la repite: resume qué significa para este servicio y por qué no se usó la librería de
la cátedra.

## Contexto

La primera versión de la arquitectura tenía un **event mediator**: un servicio que leía todos los
`<servicio>.out`, decidía las rutas y escribía en los `<servicio>.in`. Era un cuarto servicio que la
consigna no pide, un punto único de falla y un salto más por evento.

Redis Streams ya resuelve el reparto con **consumer groups**: cada grupo recibe todos los mensajes
del stream, y dentro del grupo cada mensaje va a una sola réplica, con su lista de pendientes.

La cátedra da una librería,
[`austral-ingsis/class-redis-streams`](https://github.com/austral-ingsis/class-redis-streams), con
el patrón publisher/consumer. No era obligatoria.

## Decisión

**Coreografía, sin mediador.** printscript lee `snippets.out` con su propio consumer group
(`printscript`) y publica en `printscript.out`. Lo que no puede procesar va a `printscript.dead`.
Los tipos que no maneja y los eventos de otros lenguajes se confirman y se saltean.

**Mensajería propia, en `messaging/`**, con estas garantías:

- **Outbox transaccional.** El evento se guarda en `outbox_message` en la misma transacción que el
  cambio que lo causa (`OutboxEventPublisher`). `OutboxRelay` lo copia al stream. Al menos una vez.
- **Ack manual**, después de procesar (`InboundStreamConsumer`). Lo que falla queda pendiente.
- **Reintentos** con `XPENDING` y `XCLAIM` después de `EVENTS_RETRY_AFTER`. También rescatan los
  mensajes de una réplica que se cayó.
- **Dead letter** después de `EVENTS_MAX_DELIVERIES`, o enseguida si el payload es inválido
  (`UnprocessableMessageException`).
- **Idempotencia.** El `id` del mensaje se guarda en `processed_message` en la misma transacción
  que los handlers (`MessageDispatcher`). Una entrega repetida se saltea.
- **Trazabilidad.** El `correlationId` va en el MDC y pasa a los eventos que salen. Los headers de
  New Relic viajan en `traceHeaders` (#29).

### Por qué no la librería de la cátedra

| | `class-redis-streams` | `messaging/` |
|---|---|---|
| Ack | `receiveAutoAck`: se confirma al leer. Si el handler falla o la réplica se cae, el mensaje se pierde | Manual, después de procesar |
| Reintentos | No hay | `XPENDING` + `XCLAIM` |
| Dead letter | No hay | `printscript.dead` |
| Publicar | `XADD` directo: si Redis falla después del commit, el evento no sale; si la transacción falla después del `XADD`, sale igual | Outbox + relay |
| Duplicados | No los detecta | `processed_message` |
| Logs | `println` | SLF4J con `correlationId` en el MDC y trace de New Relic |
| Dependencias | Versiones con `:+`, sin fijar | Fijadas por Spring Boot |

Se tomó su patrón (un stream por productor, un consumer group por consumidor) y se le sumó lo que
falta para tolerar fallas.

## Consecuencias

- No hay un cuarto servicio ni un punto único de falla. Cada evento se escribe una sola vez en
  Redis.
- No hay una tabla central de rutas. La tabla del ADR-001 de infra es la única vista de quién
  reacciona a qué, y hay que mantenerla al día.
- Cada consumidor conoce el schema del productor (ver [004](004-contrato-de-los-eventos.md)).
- printscript lee todo `snippets.out` y descarta lo que no es suyo. Con uno o dos lenguajes no pesa.
- Escala sumando réplicas al mismo grupo, cada una con su `HOSTNAME` como nombre de consumer.
- `messaging/` son unas 900 líneas propias, con comentarios, y su test contra un Redis real
  (`RedisStreamsTest`). Es el precio de la tolerancia a fallas.
- "Exactamente una vez" no existe entre dos sistemas. Se logra el mismo efecto con al menos una vez
  más idempotencia: los consumidores deduplican por `id` y los resultados llevan su `revision`.

## Alternativas descartadas

- **Event mediator** (`.out` → mediator → `.in`). Ver el ADR-001 de infra. Se volvería a él si las
  rutas se vuelven muchas o hay que traducir mensajes entre versiones.
- **Redis Pub/Sub.** No guarda nada: si el servicio está caído, el mensaje se pierde.
- **La librería de la cátedra.** El consumer quedaría en unas 20 líneas, pero se pierde la
  tolerancia a fallas.
- **Publicar con `XADD` desde el handler.** Ver la tabla: se puede perder un evento o publicar uno
  que no pasó.
- **Un listener bloqueante en vez de polling con `@Scheduled`.** El polling es simple, y el mismo
  esquema sirve para el consumer y el relay.
