# ADR 002: Qué es síncrono y qué es asíncrono

**Estado:** aceptada. Issues #4, #6, #7, #9, #10, #11 y #12.

## Contexto

El servicio recibe trabajo de dos formas: requests HTTP y eventos de Redis Streams. La clase de
microservicios propone **síncrono por defecto, asíncrono cuando hace falta**: lo asíncrono desacopla
y tolera fallas, pero suma infraestructura, reintentos y consistencia eventual.

Hay que decidir, para cada operación, si alguien espera la respuesta.

## Decisión

**Síncrono, por HTTP**, lo que el usuario espera en el mismo request:

| Endpoint | Quién lo llama | Por qué espera |
|---|---|---|
| `POST /validate` | snippets, antes de guardar | Un snippet inválido no se guarda: hace falta el resultado para responder |
| `POST /format` | la UI, botón de formatear | El usuario ve el código formateado en el editor |
| `POST /tests/run` | snippets, cuando el usuario corre un test | El usuario ve si pasó |
| `GET/PUT /rules/*` | la UI | El usuario edita sus reglas |

**Asíncrono, por eventos**, lo que no hace falta esperar y tiene que tolerar fallas:

| Evento que llega | Qué hace | Evento que sale |
|---|---|---|
| `snippet-saved` | lintea y formatea al guardar | `lint-finished`, `format-finished` |
| `snippet-needs-lint` / `snippet-needs-format` | relintea o reformatea uno | ídem |
| `snippet-needs-tests` | corre todos los tests de uno (US 16) | `tests-finished` |
| (`PUT /rules/*` que cambia la config) | avisa que cambiaron las reglas | `lint-rules-changed`, `format-rules-changed` |
| (arranque con PrintScript nuevo) | avisa que hay que revalidar | `parser-released` |

El reproceso de todos los snippets de un usuario, cuando cambian sus reglas, es asíncrono y
de a un mensaje por snippet: snippets responde a `*-rules-changed` con un `snippet-needs-*` por cada
uno.

## Consecuencias

- Guardar un snippet no espera al lint ni al formateo. El estado de lint queda pendiente hasta que
  llega el `lint-finished`: consistencia eventual, que snippets muestra en la UI.
- Si printscript está caído, guardar sigue funcionando salvo la validación. Los eventos esperan en
  el stream y se procesan al volver.
- Cambiar las reglas no bloquea el `PUT`, aunque el usuario tenga muchos snippets.
- Los resultados llegan desordenados o repetidos: por eso llevan su `revision` (ver
  [004](004-contrato-de-los-eventos.md)).
- Lo síncrono tiene timeouts y límites de ejecución (`EXECUTION_TIMEOUT`, `EXECUTION_MAX_OUTPUTS`):
  un snippet no puede colgar un request.

## Alternativas descartadas

- **Validar por evento.** El snippet se guardaría sin saber si es válido, y habría que deshacerlo
  después. La validación decide si se guarda.
- **Lintear y formatear por HTTP al guardar.** El guardado tardaría lo que tarde el lint, y fallaría
  si printscript está caído. Era lo que había antes de los streams.
- **Reprocesar los snippets dentro del `PUT /rules`.** printscript no sabe qué snippets tiene cada
  usuario, y un loop largo en un request se corta por timeout. Así se reusan los handlers, con sus
  revisiones, reintentos y dead letter.
- **Formatear por evento lo que pide la UI.** El usuario espera el resultado en el editor.
