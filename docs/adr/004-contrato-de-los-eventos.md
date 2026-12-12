# ADR 004: Contrato de los eventos

**Estado:** aceptada. Issues #9, #10, #11, #12, #27 y #32.

## Contexto

Con coreografía (ver [003](003-coreografia-sin-mediador.md)) no hay nadie en el medio que traduzca:
cada consumidor lee el payload tal como lo escribió el productor. El contrato tiene que dejar claro
qué viaja, cómo se descarta un resultado viejo y cómo se cambia un payload sin romper al otro.

Al principio `snippet-saved` traía el código entero en `content`. Un snippet grande pasaba entero
por Redis y por la memoria de cada consumidor, y snippets tenía que bajar cada blob para reemitir
un `snippet-needs-*` cuando cambiaban las reglas.

## Decisión

**Cada entrada** tiene `id`, `type`, `correlationId`, `payload` (JSON) y, opcional, `traceHeaders`.

**El código va por referencia (claim check, eventos *key-based*).** `snippet-saved` y
`snippet-needs-*` traen `contentKey: {container, key}`, la clave del blob en el asset-service de la
cátedra. printscript lo lee con `GET /v1/asset/{container}/{key}` como stream, y el `Reader` llega
directo al lexer (`SourceStore.open` → `LanguageEngine.lint(Reader, ...)`). snippets es dueño del
bucket y de las claves: printscript no arma ninguna.

**El original se lee sin versión; el formateado se escribe con versión.**

- El original no necesita versión. Si un evento viejo lee el código nuevo, el resultado sale con la
  `revision` vieja y snippets lo descarta.
- El formateado se escribe en el `formattedKey` que manda snippets, que lleva la revisión adentro.
  Así un formateo viejo que llega tarde no pisa uno nuevo. `format-finished` devuelve exactamente
  ese `formattedKey`.

**Cada resultado lleva su `revision`.** `lint-finished`, `format-finished` y `tests-finished` devuelven la revisión
que recibieron. snippets acepta solo la del último pedido.

**Nombres en pasado** para los hechos: `snippet-saved`, `lint-finished`, `format-finished`, `tests-finished`,
`lint-rules-changed`, `format-rules-changed`, `parser-released`.

**`snippet-needs-lint`, `snippet-needs-format` y `snippet-needs-tests` son *messages*, no *events*.** Son órdenes punto a
punto: snippets le pide a un servicio de lenguaje que haga algo con un snippet. Se aceptan así
porque:

- snippets es el único que sabe qué snippets hay que reprocesar, y el reproceso es la respuesta a
  un hecho de printscript (`*-rules-changed`, `parser-released`).
- Viajan por `snippets.out`, como el resto. Un stream de entrada por consumidor (`printscript.in`)
  traería de vuelta las rutas que se sacaron con el mediador.
- Cada lenguaje los filtra por `payload.language`, igual que a los eventos.

El nombre deja claro que piden algo, y no hacen falta más órdenes que estas dos.

**Reglas para cambiar un payload:**

- Agregar un campo opcional: sí. Los consumidores ignoran los campos que no conocen.
- Sacar o renombrar un campo, o hacer obligatorio uno opcional: no, sin avisar. Se hace en dos
  pasos: el campo nuevo convive con el viejo hasta que todos los consumidores lo usan, y después se
  saca el viejo.
- Un payload que no pasa la validación va a `printscript.dead`, sin reintentos.

**Transición (#27, cerrada en #32).** `content` convivió con `contentKey` hasta que snippets mandó
siempre las claves. Desde el #32, `contentKey` es obligatorio en `snippet-saved` y
`snippet-needs-*`, y `formattedKey` en lo que se formatea: sin ellos, el payload es inválido. Un
`content` que todavía llegue se ignora, como cualquier campo desconocido. `format-finished` sale
siempre con `formattedKey`, nunca con el código.

## Consecuencias

- Los eventos son chicos. El código no pasa entero por Redis ni está entero en memoria: se lee en
  streaming y el formateado se escribe a un archivo temporal que se sube al terminar.
- Se depende del asset-service. Si no responde (red, timeout o 5xx), el handler falla, el mensaje
  se reintenta y, después de `EVENTS_MAX_DELIVERIES`, va al dead letter. El lint y el formateo
  esperan. Es aceptable: el asset-service lo da la cátedra y snippets ya depende de él.
- Un 404 del original significa que el snippet se borró después del evento: se loguea, se confirma
  y se saltea.
- Resultados repetidos o desordenados no rompen nada, gracias a la `revision`.
- Gracias a la transición, printscript se pudo mergear antes que snippets.

## Alternativas descartadas

- **Eventos *data-based* con `content`.** Era lo que había primero. Eventos grandes, el código
  copiado en cada stream y en memoria, y snippets bajando blobs para reemitir.
- **Escribir el formateado en la misma clave del original.** Pisaría el código del usuario.
- **Escribir el formateado en una clave fija por snippet, sin revisión.** Un resultado viejo que
  llega tarde pisaría uno nuevo.
- **Que printscript arme las claves.** Habría dos lugares que conocen la convención del bucket.
- **Bajar el blob a `String` o `byte[]`.** Simple, pero carga el snippet entero en memoria.
- **Un único `rules-changed` con un campo `kind`.** El ADR-001 de infra fija dos tipos, uno por
  clase de regla, y cada consumidor se suscribe al que le importa.
