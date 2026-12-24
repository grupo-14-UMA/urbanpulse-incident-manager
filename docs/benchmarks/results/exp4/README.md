# Experimento 4: influencia del volumen de datos

Las mismas consultas sobre 1k, 10k, 100k y 1M incidencias, con 10 VUs, 2 minutos por operación y una pausa de 1 s por iteración, como en el experimento 1. Tres repeticiones por tamaño y variante con `scripts/bench/run.sh exp4`. Commit: `a2183f9fe1a098474c15f2feaa6520bc36961f4f`. Límites por contenedor: backend 2 CPU y 2g; db 2 CPU y 2g. Cada celda muestra la media y el intervalo mínimo–máximo de las tres repeticiones. Latencias en ms; peticiones/s divide las peticiones medidas por la duración del escenario y excluye setup.

- `map`: centros sintéticos aleatorios con tres niveles de zoom (medio lado de 0,003, 0,008 y 0,015 grados).
- `list`: `status=VALIDATED`, una **Categoría**, creada entre hace 180 y 7 días, ordenada por fecha, primera página de 20.
- `cursor`: `status=VALIDATED` ordenada por fecha siguiendo `nextCursor` durante 25 páginas de 20 y vuelta a empezar.

![p50 frente al tamaño](p50-vs-size.svg)

![p95 frente al tamaño](p95-vs-size.svg)

![p99 frente al tamaño](p99-vs-size.svg)

![peticiones/s frente al tamaño](throughput-vs-size.svg)

## Resultados por tamaño

### GET /api/incidents/map

| Tamaño | p50 | p95 | p99 | peticiones/s | errores |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1k | 6.29 (6.07–6.72) | 14.90 (14.48–15.41) | 164.60 (102.62–197.36) | 9.92 (9.92–9.92) | 0.00% (0.00–0.00%) |
| 10k | 13.15 (11.71–14.81) | 25.73 (22.26–28.22) | 440.83 (400.22–474.30) | 9.79 (9.76–9.84) | 0.00% (0.00–0.00%) |
| 100k | 18.48 (16.63–21.12) | 36.35 (33.74–37.97) | 321.65 (194.03–575.66) | 9.66 (9.62–9.71) | 0.00% (0.00–0.00%) |
| 1m | 26.89 (26.44–27.78) | 52.38 (46.70–61.51) | 395.73 (301.17–498.76) | 9.59 (9.57–9.62) | 0.00% (0.00–0.00%) |

### GET /api/incidents (filtrada, primera página)

| Tamaño | p50 | p95 | p99 | peticiones/s | errores |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1k | 9.52 (8.63–10.52) | 22.47 (18.96–25.01) | 65.29 (38.01–91.03) | 9.81 (9.75–9.83) | 0.00% (0.00–0.00%) |
| 10k | 8.99 (7.71–10.61) | 27.76 (20.65–41.24) | 133.24 (89.86–211.05) | 9.80 (9.74–9.83) | 0.00% (0.00–0.00%) |
| 100k | 8.71 (7.96–9.51) | 20.12 (19.23–20.92) | 87.71 (52.09–107.94) | 9.81 (9.75–9.83) | 0.00% (0.00–0.00%) |
| 1m | 9.21 (8.14–10.25) | 22.72 (18.98–26.38) | 104.44 (101.01–106.82) | 9.81 (9.75–9.83) | 0.00% (0.00–0.00%) |

### GET /api/incidents (siguiendo nextCursor)

| Tamaño | p50 | p95 | p99 | peticiones/s | errores |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1k | 7.66 (6.07–8.91) | 23.15 (18.69–29.63) | 118.92 (91.31–169.29) | 9.81 (9.75–9.83) | 0.00% (0.00–0.00%) |
| 10k | 13.88 (8.10–22.56) | 46.06 (20.54–95.63) | 124.12 (73.58–194.29) | 9.64 (9.33–9.83) | 0.00% (0.00–0.00%) |
| 100k | 8.65 (8.24–9.42) | 20.44 (19.07–22.44) | 99.22 (90.72–105.10) | 9.81 (9.75–9.83) | 0.00% (0.00–0.00%) |
| 1m | 8.57 (7.56–9.23) | 21.65 (18.83–26.42) | 122.78 (96.78–174.10) | 9.83 (9.83–9.83) | 0.00% (0.00–0.00%) |

## Paginación por cursor según la profundidad

Latencia (ms) de cada página de la cadena de `nextCursor`, para comprobar que se mantiene plana. Cada celda es p50 / p95, media de las tres repeticiones; `n/d` indica que ese tamaño no tiene tantas páginas.

| Tamaño | página 01 | página 02-05 | página 06-10 | página 11-20 | página 21+ |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1k | 7.23 / 21.79 | 7.76 / 22.90 | n/d | n/d | n/d |
| 10k | 14.31 / 2668.96 | 14.60 / 76.26 | 13.01 / 61.20 | 14.29 / 32.63 | 13.80 / 23.56 |
| 100k | 9.46 / 1543.78 | 9.06 / 49.45 | 8.60 / 20.41 | 8.31 / 15.64 | 8.66 / 13.74 |
| 1m | 9.63 / 1430.83 | 8.75 / 88.69 | 8.67 / 21.19 | 8.35 / 15.03 | 8.39 / 14.34 |

## Índice parcial de #132 con 1M

Mismo dump de 1M, esquema actual frente a `CREATE INDEX … USING gist (location) WHERE status_id IN (1, 2, 4, 5)` (`scripts/bench/exp4-partial-index.sql`).

### GET /api/incidents/map

| Variante | p50 | p95 | p99 | peticiones/s | errores |
| --- | ---: | ---: | ---: | ---: | ---: |
| esquema actual | 26.89 (26.44–27.78) | 52.38 (46.70–61.51) | 395.73 (301.17–498.76) | 9.59 (9.57–9.62) | 0.00% (0.00–0.00%) |
| con índice parcial | 26.88 (26.31–27.52) | 49.01 (44.65–51.41) | 257.77 (142.61–417.07) | 9.59 (9.58–9.59) | 0.00% (0.00–0.00%) |

### GET /api/incidents (filtrada, primera página)

| Variante | p50 | p95 | p99 | peticiones/s | errores |
| --- | ---: | ---: | ---: | ---: | ---: |
| esquema actual | 9.21 (8.14–10.25) | 22.72 (18.98–26.38) | 104.44 (101.01–106.82) | 9.81 (9.75–9.83) | 0.00% (0.00–0.00%) |
| con índice parcial | 8.83 (7.06–10.52) | 20.02 (18.09–22.20) | 105.23 (95.97–111.65) | 9.81 (9.75–9.83) | 0.00% (0.00–0.00%) |

### GET /api/incidents (siguiendo nextCursor)

| Variante | p50 | p95 | p99 | peticiones/s | errores |
| --- | ---: | ---: | ---: | ---: | ---: |
| esquema actual | 8.57 (7.56–9.23) | 21.65 (18.83–26.42) | 122.78 (96.78–174.10) | 9.83 (9.83–9.83) | 0.00% (0.00–0.00%) |
| con índice parcial | 9.28 (7.67–10.27) | 20.98 (19.72–21.78) | 98.16 (81.59–109.51) | 9.81 (9.75–9.83) | 0.00% (0.00–0.00%) |

Planes (`EXPLAIN (ANALYZE, BUFFERS)`) y uso de índices:

- Esquema actual: [`1m/explain/`](1m/explain/) y `1m/<repetición>/<operación>.index-usage.txt`
- Con índice parcial: [`1m-index/explain/`](1m-index/explain/) y `1m-index/<repetición>/<operación>.index-usage.txt`

## Estadísticas e índices de cada ejecución

Cada ejecución guarda junto a su JSON `<operación>.index-usage.txt` (`pg_stat_user_indexes` de `Incident`) y `<operación>.pg-stat-statements.txt` (`pg_stat_statements`, cuando la extensión de #145 está instalada). Los planes de cada tamaño y variante están en `<tamaño>/explain/`.

## Respuesta a la pregunta de la práctica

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

## Estadísticas agregadas

No se miden estadísticas agregadas porque el endpoint todavía no existe. Se medirán con el dashboard de indicadores de DD-001 (RQ02) en la Entrega 4.
