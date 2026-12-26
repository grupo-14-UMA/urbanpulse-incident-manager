**Sí en las consultas cuyo índice cubre el filtro y el orden; en el mapa, el índice parcial de #132 solo mejora si además la consulta escribe los estados como literales.** Este experimento compara latencia y coste por petición, no la capacidad máxima: con 10 VUs y una pausa de 1 s el techo son unas 10 peticiones/s, y todos los tamaños se quedan cerca de él. La capacidad se mide en el experimento 2 (#173).

### Qué ocurre al crecer los datos

- **Lista filtrada y cursor: planos.** Con mil veces más incidencias, el p50 sigue entre 7 y 14 ms en todos los tamaños. Con 1M, PostgreSQL resuelve la página 21 leyendo solo 21 filas de `idx_incident_status_created_at_id` (0,10 ms en el plan guardado). No se ha medido el esquema sin esos índices, así que la ventaja se apoya en los planes y en que la latencia no crece, no en un antes y después.
- **Mapa (con el índice completo, antes de #132): crece, pero mucho menos que los datos.** El p50 pasa de 6,3 a 26,9 ms y el p95 de 14,9 a 52,4 ms, muy por debajo del umbral de 5 s de EC01. Hasta 100k parte del aumento se debe a que la respuesta es mayor; desde ahí siempre se leen 501 filas y lo que crece es la búsqueda:

| Tamaño | filas por petición | entradas del índice leídas por búsqueda | tiempo medio en PostgreSQL |
| --- | ---: | ---: | ---: |
| 1k | 45 | 91 | 0,30 ms |
| 10k | 303 | 632 | 1,85 ms |
| 100k | 501 | 1.681 | 4,94 ms |
| 1M | 501 | 90.226 | 14,70 ms |

Con 1M, cada búsqueda lee de media unas 90.000 entradas del índice GiST para devolver 501 filas: el plan genérico (`1m/explain/map-generic-plan.txt`) construye un bitmap con toda el área visible antes de aplicar el límite.

### El índice parcial sin cambiar la consulta no mejora

| Con 1M | índice completo | con ambos índices |
| --- | ---: | ---: |
| p50 de `/map` | 26,89 ms | 26,88 ms |
| p95 de `/map` (mínimo–máximo) | 52,38 ms (46,70–61,51) | 49,01 ms (44,65–51,41) |
| tiempo medio en PostgreSQL | 14,70 ms | 15,93 ms |
| búsquedas que usan el índice parcial | – | 90 de 1.143 por repetición |

La aplicación casi no usaba el índice: los estados llegaban como parámetros y un plan genérico no puede demostrar que cumplen el predicado `status_id IN (1, 2, 4, 5)`.

### El índice parcial con los estados como literales sí mejora

| Con 1M, media (mínimo–máximo) | antes | después |
| --- | ---: | ---: |
| p50 de `/map` | 28,41 ms (24,35–30,83) | 17,89 ms (17,17–18,32) |
| p95 de `/map` | 57,10 ms (47,58–68,77) | 37,88 ms (36,81–38,50) |
| tiempo medio en PostgreSQL | 15,83 ms (13,32–17,62) | 4,68 ms (4,33–5,09) |
| entradas del índice leídas por búsqueda | 89.800 | 2.800 |
| tamaño del índice espacial | 39 MB | 20 MB |

- Se cumple el criterio fijado antes de medir: los intervalos del p50 y del p95 no se solapan. El p99 sí se solapa, así que no se puede afirmar que mejore. Todas las búsquedas usan el índice parcial, que sustituye al completo.
- **Escrituras:** no se aprecia que `POST /api/incidents` empeore, pero el p95 es demasiado variable para afinar más. Queda entre 24 y 39 ms después y entre 26 y 31 ms antes, sin contar una repetición anómala de 460 ms. El `INSERT` tarda de media menos de 1 ms después del cambio, y entre 0,7 y 3,1 ms antes.
- Los nueve planes de `explain/` con coordenadas concretas son ejecuciones únicas y casi todas tardan más con el índice parcial, porque el planificador elige un bitmap paralelo. La aplicación usa planes a medida solo en las primeras ejecuciones de cada conexión; la media en PostgreSQL de la tabla ya las incluye.

### Cómo leer los resultados

- El equipo es un portátil con un Intel Core i7-1165G7 (4 núcleos, 8 hilos), 16 GB de RAM, Windows 11 y Docker Desktop, que ejecuta también k6. Los contenedores del entorno habitual estaban arrancados y sin uso.
- En la comparación de #132 el portátil no estuvo siempre en el mismo estado de energía: parte de las repeticiones se midió con la pantalla apagada y hubo una suspensión entre dos medidas, que no interrumpió ninguna. La diferencia en el mapa se mantiene entre las repeticiones consecutivas 2 y 3 de antes y 3 de después, medidas tras reanudar.
- La primera página del cursor tiene un p95 muy superior a su p50. Cada ejecución solo tiene unas 50 muestras de esa página y 10 son las primeras peticiones simultáneas de los 10 VUs tras reiniciar el backend, lo que es coherente con un arranque en frío. Las páginas siguientes no empeoran con la profundidad.
- La segunda repetición de `cursor` con 10k es atípica (p50 de 22,6 ms frente a 8,1 y 11,0). No se ha identificado la causa y se mantiene en la media.
- Con 1k solo hay unas cinco páginas de incidencias validadas, así que no se puede recorrer la cadena de más de 20; su plan `cursor-page-21.txt` corresponde a la última página.
- La latencia por profundidad está en `cursor-depth.json`, leída del Prometheus que recibió las métricas de las mismas ejecuciones.
