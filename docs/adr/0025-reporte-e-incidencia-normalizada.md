---
status: accepted
---

# ADR-0025: Reporte e incidencia normalizada

Modifica el [ADR-0019](0019-ciclo-de-vida-de-la-incidencia.md) con el estado final `MERGED`. Sale del [DD-001](../design-docs/DD-001-segunda-fase.md) (secciones 6.6, 7.2 y 7.4).

## Contexto

RF29 pide unificar en una incidencia normalizada los avisos de varios ciudadanos sobre el mismo problema, manteniendo la trazabilidad de cada aviso. Hoy cada aviso es una incidencia independiente y el operador gestiona los duplicados por separado.

## Opciones consideradas

Modelo:

1. Dos entidades: el **Reporte** (aportación de un ciudadano) y la **Incidencia** (el problema), que agrupa reportes.
2. Todo son incidencias; los duplicados quedan `MERGED` y apuntan a la principal.

Quién decide que dos avisos son el mismo problema:

1. Fusión automática por distancia y tiempo.
2. Solo el operador fusiona.
3. El ciudadano se suma a una incidencia y, además, el operador fusiona y separa.

## Decisión

Se eligen dos entidades y que decida siempre una persona:

- Un **Reporte** guarda autor, texto, localización, categoría propuesta, fotos y fecha, y pertenece a una sola incidencia. La incidencia toma el título, la descripción, la localización y la categoría del reporte con el que se crea, los conserva aunque se fusione o ese reporte se separe, y lleva `report_count`. La descripción de la incidencia solo la ve el personal. El autor está solo en el reporte: un ciudadano accede a una incidencia porque tiene un reporte en ella.
- **Sumarse:** antes de enviar, la app muestra hasta 10 incidencias abiertas a 200 m como máximo del punto marcado en el mapa, con datos mínimos, y señala aquellas en las que ya tiene un reporte. Si el ciudadano elige una, su reporte se enlaza a ella; si deja de estar abierta mientras tanto o ya tiene un reporte en ella, 409; si está a más de 200 m, 400.
- **Fusionar:** el operador fusiona una incidencia en otra, a cualquier distancia. El destino puede estar en cualquier estado abierto y el origen no puede tener técnico (`REPORTED` o `VALIDATED`): como no hay reasignación ([ADR-0019](0019-ciclo-de-vida-de-la-incidencia.md)), la que tiene trabajo en marcha es la que se conserva, y dos con técnico se cierran por separado. En una transacción se bloquean las dos en orden de identificador, se mueven reportes y fotos al destino y el origen pasa al estado final **`MERGED`** con `merged_into_id`, que apunta al destino directo aunque este se fusione después en otro.
- **Separar:** el operador saca un reporte de su incidencia y crea con él una incidencia nueva en `REPORTED`, registrada en el momento de separarlo; el reporte conserva su fecha. No se puede separar el único reporte.
- Un ciudadano sigue sus reportes y ve el estado de su incidencia, pero nunca el texto ni las fotos de otros ciudadanos. Listados, mapa e indicadores excluyen las incidencias `MERGED`.

## Consecuencias

- \+ El operador gestiona problemas y los indicadores los cuentan, no avisos.
- \+ Cada aviso sigue siendo trazable hasta su incidencia, también después de fusionar o separar.
- \+ Ningún falso positivo automático esconde un problema real.
- − Tabla nueva y un flujo de registro distinto en la app móvil y en el panel.
- − El ciudadano puede sumarse a la incidencia equivocada; se corrige separando.
