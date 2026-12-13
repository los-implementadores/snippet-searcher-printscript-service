# Decisiones de arquitectura

Lo arquitectónico es lo que es caro de revertir. Acá queda escrito por qué se decidió cada cosa,
para no volver a discutirla y para poder cambiarla sabiendo qué se paga.

Cada ADR sigue el formato de Michael Nygard: **contexto**, **decisión**, **consecuencias** y
**alternativas descartadas**. Un ADR aceptado no se edita: si la decisión cambia, se escribe uno
nuevo que lo reemplaza y se marca el viejo como reemplazado.

| ADR | Decisión | Estado |
|---|---|---|
| [001](001-printscript-detras-de-un-puerto.md) | PrintScript detrás del puerto `LanguageEngine` | Aceptada |
| [002](002-sincrono-y-asincrono.md) | Síncrono lo que el usuario espera, asíncrono lo demás | Aceptada |
| [003](003-coreografia-sin-mediador.md) | Coreografía por Redis Streams, sin mediador y sin la librería de la cátedra | Aceptada |
| [004](004-contrato-de-los-eventos.md) | Contrato de los eventos: claim check, revisiones y cómo cambiar un payload | Aceptada |
| [005](005-reglas-en-este-servicio.md) | Las reglas de cada usuario viven en este servicio | Aceptada |

Además:

- [C4](c4.md): contexto, contenedores y componentes del servicio.
- [Caso de uso: lint asincrónico](caso-de-uso-lint.md): del `snippet-saved` al `lint-finished`, con
  links al código.

Las decisiones que abarcan a toda la plataforma están en
[snippet-searcher-infra](https://github.com/los-implementadores/snippet-searcher-infra). La de
eventos es el ADR-001 de ese repo (ver [003](003-coreografia-sin-mediador.md)).
