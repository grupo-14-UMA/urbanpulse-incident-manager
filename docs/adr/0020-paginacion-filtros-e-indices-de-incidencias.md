---
status: accepted
---

# ADR-0020: Paginar y filtrar las incidencias en el servidor

## Contexto

El panel necesita buscar incidencias por estado, categoría, prioridad y fecha, ordenarlas y recorrer el resultado. Filtrar en el navegador requería descargar hasta 500 incidencias abiertas del mapa, omitía las rechazadas y resueltas, y no podía ofrecer resultados correctos ni acotados cuando el conjunto crece. La lista y el mapa también deben respetar el alcance de datos de cada rol.

## Opciones consideradas

1. Mantener la carga espacial del mapa y filtrar y paginar en el navegador.
2. Usar una ruta para el listado paginado y otra para la consulta espacial del mapa.
3. Reutilizar una sola ruta y seleccionar el modo según se proporcionen los cuatro límites del mapa.

## Decisión

Se elige la opción 2 para mantener un contrato estable por ruta: `GET /api/incidents` devuelve el listado filtrado y `GET /api/incidents/map` consulta el área visible. El listado devuelve hasta 100 resultados (20 por defecto), ordena por fecha o prioridad y avanza mediante un cursor de clave, sin `OFFSET` ni recuento total. El cursor incluye las claves de orden y está ligado al campo y dirección de ordenación. Ambos endpoints aplican el ámbito del usuario antes de los filtros: operadores ven todas las incidencias, ciudadanos las propias y técnicos las asignadas. Ninguno devuelve las fusionadas, cuyos reportes están en otra incidencia ([ADR-0025](0025-reporte-e-incidencia-normalizada.md)).

Se usan índices compuestos que comienzan por los campos de filtro o alcance y continúan con fecha e identificador para ordenar resultados estables. Los cursores usan comparaciones nativas de filas sobre las mismas columnas del índice. `priority_rank` y `priority_rank_desc` son columnas generadas y almacenadas que dejan al final las incidencias sin prioridad en ambos sentidos. Las migraciones separan la reescritura de la tabla de la creación de índices; el despliegue requiere una ventana de mantenimiento mientras se aplican ambas. La comprobación de rendimiento es optativa: inserta un millón de filas, captura el SQL del endpoint y compara los planes antes y después de crear los índices; también verifica con `EXPLAIN (ANALYZE, BUFFERS)` los filtros y cursores. Informa los tiempos como referencia, pero no hace depender la verificación normal de una comparación de relojes.

El mapa solo muestra incidencias abiertas, así que su único índice espacial es parcial: `idx_incident_location_open_gist`, un GiST sobre `location` limitado a los estados abiertos (`status_id IN (1, 2, 4, 5)`). Las incidencias cerradas, que no dejan de crecer, no ocupan sitio en él ni se leen antes de llegar al límite de 500. Las consultas del mapa escriben esos estados como literales (`IncidentStatus.ACTIVE_IDS_SQL`): con parámetros, un plan genérico de PostgreSQL no puede demostrar que cumplen el predicado y no usa el índice. La comparación con un índice sobre todas las incidencias está en el [experimento 4](../benchmarks/results/exp4/README.md).

El listado móvil del ciudadano usa `GET /api/incidents/mine`, con páginas numeradas de hasta 50 resultados por autor, ordenadas por fecha e identificador descendentes. El índice `(reporter_id, created_at DESC, id DESC)` de `Report`, que guarda el autor ([ADR-0025](0025-reporte-e-incidencia-normalizada.md)), respalda ese orden. Para indicar si queda otra página, la consulta lee una fila adicional sin hacer un recuento total.

## Consecuencias

- \+ La API devuelve solo una página y el listado puede buscar en todos los estados, salvo `MERGED`, sin depender del área del mapa.
- \+ Los límites espaciales y la consulta de lista conservan respuestas acotadas; la autorización por rol se aplica en el servidor.
- \+ Los índices respaldan el orden y los filtros comunes y se pueden comprobar sobre un conjunto sintético de un millón de incidencias.
- − Una consulta espacial que incluya incidencias cerradas no tiene índice que la respalde; si se necesita, habrá que añadirlo.
- − Los estados abiertos se repiten en el código y en el predicado del índice: si cambian, hace falta una migración. Una prueba falla si dejan de coincidir.
- − Los índices ocupan espacio y añaden coste a las escrituras; deben revisarse si los patrones de consulta cambian.
- − La navegación por cursor solo permite avanzar y volver por cursores que conserve el cliente; no ofrece salto directo a una página arbitraria ni un recuento total.
- − La comprobación de rendimiento optativa tarda más que las pruebas funcionales porque crea un millón de filas.
