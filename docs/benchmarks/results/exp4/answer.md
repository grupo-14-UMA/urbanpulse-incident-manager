**Sí en las consultas cuyo índice cubre el filtro y el orden; el índice parcial de #132, aplicado sin cambiar la consulta, no.** Este experimento compara latencia y coste por petición, no la capacidad máxima: con 10 VUs y una pausa de 1 s el techo son unas 10 peticiones/s, y todos los tamaños se quedan cerca de él. La capacidad se mide en el experimento 2 (#173).

### Qué ocurre al crecer los datos

- **Lista filtrada y cursor: planos.** Con mil veces más incidencias, el p50 sigue entre 7 y 14 ms en todos los tamaños. Con 1M, PostgreSQL resuelve la página 21 leyendo solo 21 filas de `idx_incident_status_created_at_id` (0,10 ms en el plan guardado). No se ha medido el esquema sin esos índices, así que la ventaja se apoya en los planes y en que la latencia no crece, no en un antes y después.
- **Mapa: crece, pero mucho menos que los datos.** El p50 pasa de 6,3 a 26,9 ms y el p95 de 14,9 a 52,4 ms, muy por debajo del umbral de 5 s de EC01. Hasta 100k parte del aumento se debe a que la respuesta es mayor; desde ahí siempre se leen 501 filas y lo que crece es la búsqueda:

| Tamaño | filas por petición | entradas del índice leídas por búsqueda | tiempo medio en PostgreSQL |
| --- | ---: | ---: | ---: |
| 1k | 45 | 91 | 0,30 ms |
| 10k | 303 | 632 | 1,85 ms |
| 100k | 501 | 1.681 | 4,94 ms |
| 1M | 501 | 90.226 | 14,70 ms |

Con 1M, cada búsqueda lee de media unas 90.000 entradas del índice GiST para devolver 501 filas: el plan genérico (`1m/explain/map-generic-plan.txt`) construye un bitmap con toda el área visible antes de aplicar el límite.

### Antes y después del índice parcial

| Con 1M | esquema actual | con índice parcial |
| --- | ---: | ---: |
| p50 de `/map` | 26,89 ms | 26,88 ms |
| p95 de `/map` (mínimo–máximo) | 52,38 ms (46,70–61,51) | 49,01 ms (44,65–51,41) |
| tiempo medio en PostgreSQL | 14,70 ms | 15,93 ms |
| búsquedas que usan el índice parcial | – | 90 de 1.143 por repetición |
| tamaño del índice | – | 20 MB |

- No hay mejora medible: el p50 es igual, los intervalos del p95 se solapan y el tiempo en PostgreSQL es algo mayor.
- La aplicación casi no usa el índice. Los estados llegan como parámetros y un plan genérico no puede demostrar que cumplen el predicado `status_id IN (1, 2, 4, 5)`, como anticipa #132.
- Con los estados escritos como literales, el planificador sí lo usa en los nueve visores de `1m-index/explain/`, pero en ocho de ellos la ejecución guardada tarda más que con el esquema actual. En el plan genérico con literales, la consulta baja de 17,9 a 3,8 ms y de 805 a 400 bloques. Son ejecuciones únicas, sensibles a la caché: indican que merece la pena medir la consulta modificada, no que vaya a mejorar.

Para #132, estos datos no justifican añadir el índice por sí solo. Para decidir si compensa junto con el cambio de la consulta, hay que repetir `run.sh exp4 1m` con ese cambio aplicado.

### Cómo leer los resultados

- El equipo es un portátil con un Intel Core i7-1165G7 (4 núcleos, 8 hilos), 16 GB de RAM, Windows 11 y Docker Desktop, que ejecuta también k6. Los contenedores del entorno habitual estaban arrancados y sin uso.
- La primera página del cursor tiene un p95 muy superior a su p50. Cada ejecución solo tiene unas 50 muestras de esa página y 10 son las primeras peticiones simultáneas de los 10 VUs tras reiniciar el backend, lo que es coherente con un arranque en frío. Las páginas siguientes no empeoran con la profundidad.
- La segunda repetición de `cursor` con 10k es atípica (p50 de 22,6 ms frente a 8,1 y 11,0). No se ha identificado la causa y se mantiene en la media.
- Con 1k solo hay unas cinco páginas de incidencias validadas, así que no se puede recorrer la cadena de más de 20; su plan `cursor-page-21.txt` corresponde a la última página.
- La latencia por profundidad está en `cursor-depth.json`, leída del Prometheus que recibió las métricas de las mismas ejecuciones.
