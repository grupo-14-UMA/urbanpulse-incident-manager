## Interpretación de estos resultados

### Entorno medido

- Equipo: Intel Core i5-1155G7, 4 núcleos / 8 procesadores lógicos, 16 GB de RAM; Windows 10 Pro, build 26300.
- Docker Engine 28.4.0; k6 1.4.0 (`grafana/k6:1.4.0`); PostgreSQL 17 / PostGIS 3.5 (`postgis/postgis:17-3.5`).
- Límites de Docker: backend 2 CPU / 2 GB y PostgreSQL 2 CPU / 2 GB. Commit medido: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Dataset sintético de 1.000.000 incidencias.
- k6, Prometheus, backend y PostgreSQL se ejecutaron en el mismo portátil de 4 núcleos. El generador comparte CPU con el sistema bajo prueba, lo que puede influir en los `dropped_iterations` bajos y añade variabilidad.
- Los runs históricos de esta tabla se midieron sin `ANALYZE` tras restaurar el dump. Los nuevos runs 2b a 100 iteraciones/s (run-4 a run-6) sí se midieron después de `ANALYZE`, que `run.sh` ejecuta ahora en cada restauración. Por ese cambio de preparación, sus resultados no son directamente comparables con los runs anteriores.

### Degradación y capacidad

- En 2a, `/map` sube de p95 483 ms con 10 VUs a 2.249 ms con 100 VUs; no aparecen errores ni iteraciones descartadas. El incremento se acelera entre 25 y 50 VUs.
- En los runs históricos de 2b, el p95 de `/map` aumenta de 181 ms a 25 iteraciones/s a 2.304 ms a 50 iteraciones/s; a 100 y 200 se situó alrededor de 5,7 s. La repetición de 100 iteraciones/s con `ANALYZE` obtuvo 2.764 ms de media, pero sigue incumpliendo el criterio de cero iteraciones descartadas. Los datos no son comparables directamente por la diferencia en la preparación de la base.
- **20 iteraciones/s (20 peticiones/s) es la mayor tasa probada que cumple estrictamente los tres criterios en las tres repeticiones**: `/map` p95 media 150 ms (93–257), errores 0 % y `dropped_iterations` 0, 0, 0. A 23, 24 y 25 hubo solo 1–8 iteraciones descartadas de unas 3.000; el p95 de `/map` en esas ejecuciones abarcó 81–512 ms. Son fallos del criterio estricto, pero no evidencia por sí solos de saturación; podrían deberse a jitter del generador, aunque esta causa no se ha aislado. Las tasas 21 y 22 no se probaron. En 2a, el modelo de VUs cerrados llegó a unos 87 req/s a 100 VUs sin errores ni descartes, por lo que 20 req/s no debe presentarse como la capacidad general del servicio ni como su máximo.
- La degradación más clara de los runs históricos de 2b aparece a 50 iteraciones/s: `/map` p95 ronda 2,3 s y hay 115–139 iteraciones descartadas; a 100 y 200 iteraciones/s el p95 supera 5 s. La repetición de 100 iteraciones/s con `ANALYZE` reduce ese p95 a 2,76 s de media, aunque quedan 390–488 iteraciones descartadas. En 2c el throughput crece poco de la segunda a la tercera etapa. Esto es evidencia de degradación bajo esas cargas, distinta del pequeño número de descartes en 23–25.
- En 2c, el throughput total medio crece de 30 peticiones/s en la primera etapa a 76 y 82 en las siguientes, mientras el p95 de `/map` llega a 4.385 ms y 4.726 ms. Esto sitúa la rodilla entre las etapas de 30 y 100 iteraciones/s; el tercer tramo no aumenta el throughput en proporción a la carga.

### Iteraciones descartadas

En los ejecutores `constant-arrival-rate` y `ramping-arrival-rate`, `dropped_iterations` cuenta inicios programados que k6 no pudo lanzar a tiempo por falta de VUs disponibles. No equivale simplemente a las iteraciones que faltan al restar el total completado del objetivo. Para 2c, el contador es el total de la ejecución de tres etapas, no un contador por etapa. Un valor distinto de cero incumple el criterio estricto de capacidad aunque los errores HTTP sean cero y el p95 de `/map` siga bajo 5 s.

### Recurso que primero muestra saturación

Para completar la evidencia de 2b a 100 iteraciones/s se repitieron tres ejecuciones, `run-4` a `run-6`, con Prometheus, Grafana y los exporters del compose de benchmark activos. La base se restauró desde el dump de 1M y se ejecutó `ANALYZE` antes de medir. Prometheus consulta cada 15 segundos; por ello, el orden observado tiene esa resolución temporal.

En las tres repeticiones Hikari alcanzó el máximo de 10 conexiones activas y acumuló entre 175 y 185 solicitudes pendientes. En dos, esa fue la primera señal observada, un scrape antes de que `process_cpu_usage` del backend llegara a 0,95; en la tercera ambas señales aparecieron en el mismo scrape. Después, CPU del proceso llegó a 0,99–1,00. Esto señala espera del pool como primer indicador observable en dos ejecuciones, pero no prueba que la base de datos sea su causa. Con 100 iteraciones/s se completaron 96,31 peticiones/s de media (95,93–96,75), hubo 442,33 iteraciones descartadas de media (rango 390–488), p95 medio de `/map` de 2.764 ms y 0 % de errores HTTP. La tasa incumple el criterio estricto de cero descartes.

![CPU del proceso backend durante la carga](grafana/urbanpulse-saturation-cpu.jpg)

![Conexiones activas, máximas y pendientes de Hikari](grafana/urbanpulse-saturation-hikari.jpg)

El exporter de PostgreSQL ya está operativo (`pg_up=1`) y muestra estados de conexiones, transacciones, tamaño y métricas de caché. La captura incluye conexiones y transacciones durante las ejecuciones. Aun así, no aparecieron series de `pg_stat_statements`, aunque la extensión está instalada; no hay evidencia suficiente para identificar consultas responsables. cAdvisor solo expone la serie del contenedor raíz (`id="/"`), sin etiquetas por servicio, de modo que CPU y memoria del backend y PostgreSQL no se pueden separar en el dashboard. La gráfica de CPU del proceso Java sí está disponible.

![Conexiones y transacciones de PostgreSQL](grafana/urbanpulse-postgresql.jpg)

Los dashboards locales están disponibles en `http://localhost:13000`: **UrbanPulse Saturation** y **UrbanPulse PostgreSQL**. Con esta evidencia se puede decir que Hikari es la primera señal de saturación en dos de tres repeticiones y simultánea con CPU en la restante; no se puede atribuir causalidad a PostgreSQL o al CPU del backend sin métricas por contenedor y estadísticas por consulta. El tercer run de 2a avisó de timeout al enviar algunas muestras a Prometheus; sus artefactos JSON y HTML sí se guardaron.

El p99 de `create` en 2a a 10 VUs es muy variable: media de 3.643 ms y rango de 152–10.601 ms, frente a p95 medio de 185 ms. No hubo errores HTTP. Los resúmenes no incluyen trazas que permitan atribuir estos valores de cola a una causa específica; se reportan como outliers de latencia, no como una tendencia estable.

Los JSON registran `d42e8f3` como `commit`, que era `HEAD` al ejecutar. En las tasas adicionales 20, 23 y 24, el árbol de trabajo también incluía los cambios locales que ampliaban la validación de tasas de `run.sh` y `exp2-saturation.js` a 10–200; esos cambios no alteraban el executor ni la carga por iteración y quedaron versionados después en `a13a52f`. Por tanto, el campo `commit` por sí solo no identifica todo el estado del código usado en esas ejecuciones.

### Propuesta para el roadmap y el diseño 3.0

**Propuesta para revisión del equipo, no decisión arquitectónica:** conservar la dirección actual del roadmap por ahora. Este resultado fija un umbral medido para el monolito con un millón de incidencias y límites concretos; la cola Hikari justifica investigar el uso de conexiones y las consultas antes de elegir una separación de servicios. Revaluar el diseño de 3.0 con la línea base de #149 y los experimentos #174 y #175. No hay un documento de diseño 3.0 en `docs/design-docs/` en esta rama para actualizar.

Para #174, la mezcla propuesta a 20 peticiones/s corresponde aproximadamente a 12 peticiones/s de mapa y 1 de creación; las tasas objetivo derivadas serían 10 peticiones/s de lectores y 2 peticiones/s de creación, sujetas a la definición final del equipo.

### Seguimiento propuesto (no creado)

**Título:** `perf: diagnose Hikari pool saturation under mixed load`

**Cuerpo propuesto:**

> En el experimento 2 con 1M de incidencias y límites de 2 CPU / 2 GB, las tres nuevas repeticiones a 100 iteraciones/s mostraron Hikari en 10/10 conexiones activas y 175–185 solicitudes pendientes. El throughput medio fue 96,31 peticiones/s, p95 de `/map` 2.764 ms, 0 % errores y 390–488 iteraciones descartadas. Dos ejecuciones mostraron primero la espera en Hikari; en la tercera fue simultánea con CPU del proceso Java cercana al máximo. Para atribuir causa hacen falta métricas CPU por contenedor y estadísticas de consultas, que no estuvieron disponibles en esta medición.

Este informe incorpora los resultados medidos y las capturas de Grafana. El detalle de CPU por contenedor y de consultas PostgreSQL sigue limitado por las métricas que exponen los exporters actuales.
