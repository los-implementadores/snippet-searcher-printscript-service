# ADR 001: PrintScript detrás de un puerto

**Estado:** aceptada. Issues #3 y #22.

## Contexto

El servicio valida, lintea, formatea y corre snippets con la librería
[PrintScript](https://github.com/los-implementadores/PrintScript) (`org.printscript:runner` y
`org.printscript:source`). La librería cambia de versión, y cada versión puede cambiar sus clases,
sus reglas o sus resultados. La plataforma además prevé otros lenguajes, cada uno con su servicio.

Si cada controller y cada handler usara las clases de PrintScript, actualizar la librería tocaría
todo el servicio, y los tests necesitarían el parser real.

## Decisión

PrintScript se usa solo detrás del puerto
[`LanguageEngine`](../../src/main/java/org/snippetsearcher/printscript/core/language/LanguageEngine.java),
en `core/language/`. El adapter
[`PrintScriptEngine`](../../src/main/java/org/snippetsearcher/printscript/core/language/PrintScriptEngine.java)
es el único que conoce la librería, junto con `PrintScriptViolations`, que traduce sus errores.

- El puerto habla en tipos del servicio: `Violation`, `ExecutionResult`, `RuleSpec` y reglas como
  `Map<String, Object>`.
- Los errores del lenguaje salen como excepciones del puerto (`UnsupportedVersionException`,
  `InvalidRulesException`, `InvalidSnippetException`).
- El catálogo de reglas y sus defaults salen del engine (`lintRuleSpecs()`, `defaultLintRules()`),
  no de una lista escrita en el servicio.
- La regla `ONLY_LANGUAGE_DEPENDS_ON_PRINTSCRIPT` de
  [`ArchitectureTest`](../../src/test/java/org/snippetsearcher/printscript/ArchitectureTest.java#L71)
  hace fallar el build si otra clase importa `org.printscript`.

## Consecuencias

- Cambiar de versión de PrintScript toca solo `core/language/`. El resto compila igual.
- Los tests de features y handlers usan un doble de `LanguageEngine`. Solo los tests del adapter y
  los de punta a punta usan el parser real.
- Sumar otro lenguaje es otro adapter del mismo puerto. En la plataforma, la decisión fue un
  servicio por lenguaje, así que el puerto sirve sobre todo para lo primero.
- Se paga una capa de traducción: los tipos de PrintScript se copian a los del puerto.
- El puerto refleja cómo es PrintScript: se frena en el primer error, así que las listas de
  errores tienen como mucho un elemento.

## Alternativas descartadas

- **Usar la librería directo desde cada feature.** Más corto, pero acopla todo el servicio a una
  versión y obliga a usar el parser real en todos los tests.
- **Un test que busca el texto `org.printscript.` en los archivos.** Era lo que había antes del #22.
  No ve reflexión ni dependencias entre módulos. ArchUnit mira el bytecode.
- **Escribir el catálogo de reglas en el servicio.** Duplicaría PrintScript y quedaría
  desactualizado sin aviso al cambiar de versión.
