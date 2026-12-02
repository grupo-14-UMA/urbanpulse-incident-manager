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

- Un **Reporte** guarda autor, texto, localización, categoría propuesta, fotos y fecha, y pertenece a una sola incidencia. La incidencia toma el título, la localización y la categoría de su primer reporte y lleva `report_count`.
- **Sumarse:** antes de enviar, la app muestra hasta 10 incidencias abiertas a menos de 100 m (radio provisional) con datos mínimos. Si el ciudadano elige una, su reporte se enlaza a ella; si deja de estar abierta mientras tanto, 409.
- **Fusionar:** el operador fusiona una incidencia abierta en otra. En una transacción se bloquean las dos en orden de identificador, se mueven reportes y fotos al destino y el origen pasa al estado final **`MERGED`** con `merged_into_id`.
- **Separar:** el operador saca un reporte de su incidencia y crea con él una incidencia nueva en `REPORTED`. No se puede separar el único reporte.
- Un ciudadano sigue sus reportes y ve el estado de su incidencia, pero nunca el texto ni las fotos de otros ciudadanos. Listados, mapa e indicadores excluyen las incidencias `MERGED`.

## Consecuencias

- \+ El operador gestiona problemas y los indicadores los cuentan, no avisos.
- \+ Cada aviso sigue siendo trazable hasta su incidencia, también después de fusionar o separar.
- \+ Ningún falso positivo automático esconde un problema real.
- − Tabla nueva y un flujo de registro distinto en la app móvil y en el panel.
- − El ciudadano puede sumarse a la incidencia equivocada; se corrige separando.
