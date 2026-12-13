# ADR 005: Las reglas de cada usuario viven en este servicio

**Estado:** aceptada. Issues #5 y #11.

## Contexto

Cada usuario configura sus reglas de lint y de formato (US 11 y 14). Hay que decidir qué servicio
las guarda: snippets, permissions o el servicio de cada lenguaje.

## Decisión

Las reglas viven en printscript-service, en `core/rules/`, con su tabla `user_rule` y los
endpoints `GET/PUT /rules/lint` y `GET/PUT /rules/format`.

- **Dependen del catálogo del lenguaje.** Qué reglas existen, qué tipo tiene cada valor y cuáles
  son los defaults salen del engine (`LanguageEngine.lintRuleSpecs()`, `defaultLintRules()`, ver
  [001](001-printscript-detras-de-un-puerto.md)). Validar un `PUT` requiere ese catálogo.
- **Las usa quien lintea y formatea.** `RulesService.lintConfig(userId)` y `formatConfig(userId)`
  devuelven el mapa que recibe el engine, sin una llamada de red por evento.
- **Cada lenguaje trae sus propias reglas.** Otro lenguaje tendría su servicio, con su catálogo y
  sus reglas.
- Solo se guarda lo que el usuario cambió. Un usuario sin filas recibe los defaults del engine.
- Cuando el `PUT` cambia la config efectiva, se publica `lint-rules-changed` o
  `format-rules-changed` por el outbox, en la misma transacción. snippets responde con un
  `snippet-needs-*` por cada snippet del usuario.

## Consecuencias

- Validar y aplicar reglas no cruza servicios: el catálogo y los valores están en el mismo lugar.
- Un cambio de default en PrintScript les llega a todos los que no tocaron esa regla.
- Si un valor guardado deja de tener el tipo de la regla (cambió PrintScript), se usa el default en
  vez de fallar.
- La UI habla con printscript para las reglas y con snippets para lo demás. nginx enruta
  `/api/rules/**` a este servicio.
- printscript no sabe qué snippets tiene cada usuario. Por eso solo avisa `{ownerId, language}`, y
  el reproceso lo pide snippets.

## Alternativas descartadas

- **En permissions.** permissions decide quién puede ver o editar un snippet. Las reglas de lint no
  son permisos, y permissions tendría que conocer el catálogo de cada lenguaje.
- **En snippets.** snippets no conoce el catálogo: tendría que pedírselo al servicio de lenguaje
  para validar cada `PUT`, y mandar las reglas en cada evento.
- **Guardar todas las reglas de cada usuario, con sus defaults.** Un cambio de default en el engine
  no les llegaría.
