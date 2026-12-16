## Interpretación de estos resultados

### Entorno medido

- Equipo: Intel Core i5-1155G7, 4 núcleos / 8 procesadores lógicos, 16 GB de RAM; Windows 10 Pro, build 26300.
- Docker Engine 28.4.0; k6 1.4.0 (`grafana/k6:1.4.0`); PostgreSQL 17 / PostGIS 3.5 (`postgis/postgis:17-3.5`).
- Límites de Docker: backend 2 CPU / 2 GB y PostgreSQL 2 CPU / 2 GB. Commit medido: `d42e8f3561e952c11b2969616542ee961dcd0b63`. Dataset sintético de 1.000.000 incidencias.

### Degradación y capacidad

- En 2a, `/map` sube de p95 483 ms con 10 VUs a 2.249 ms con 100 VUs; no aparecen errores ni iteraciones descartadas. El incremento se acelera entre 25 y 50 VUs.
- En 2b, el p95 de `/map` aumenta de 181 ms a 25 iteraciones/s a 2.304 ms a 50 iteraciones/s. A 100 iteraciones/s supera 5 s (media 5.710 ms) y a 200 se mantiene alrededor de 5.700 ms; ambas tasas incumplen p95 y descartan miles de iteraciones.
- **La mayor tasa probada que cumple los tres criterios en las tres repeticiones es 20 iteraciones/s, equivalentes a 20 peticiones/s** (una petición por iteración): `/map` p95 media 150 ms (93–257), errores 0 % y `dropped_iterations` 0, 0, 0. Las tasas 23 y 24 tuvieron descartes en al menos una repetición. Es la mayor tasa probada que pasa; no demuestra que 20 sea el máximo matemático posible.
- En 2c, el throughput total medio crece de 30 peticiones/s en la primera etapa a 76 y 82 en las siguientes, mientras el p95 de `/map` llega a 4.385 ms y 4.726 ms. Esto sitúa la rodilla entre las etapas de 30 y 100 iteraciones/s; el tercer tramo no aumenta el throughput en proporción a la carga.

### Iteraciones descartadas

En los ejecutores `constant-arrival-rate` y `ramping-arrival-rate`, `dropped_iterations` cuenta inicios programados que k6 no pudo lanzar a tiempo por falta de VUs disponibles. No equivale simplemente a las iteraciones que faltan al restar el total completado del objetivo. Para 2c, el contador es el total de la ejecución de tres etapas, no un contador por etapa. Un valor distinto de cero incumple el criterio estricto de capacidad aunque los errores HTTP sean cero y el p95 de `/map` siga bajo 5 s.

### Recurso que primero muestra saturación

Las series de Micrometer de los runs 2b a 100 y 200 iteraciones/s muestran Hikari con las 10 conexiones activas y hasta 183–191 conexiones pendientes a 100/s, y 154–190 pendientes a 200/s. El `process_cpu_usage` del backend llega aproximadamente a 0,99–1,00 (un núcleo), por debajo del límite del contenedor de 2 CPU. La primera cola observada es, por tanto, el pool Hikari; estos datos no prueban si la causa de que las conexiones permanezcan ocupadas está en PostgreSQL, en una consulta concreta o en el backend.

Los runs iniciales no arrancaron los exporters de #145: en esos intervalos faltan métricas históricas de CPU por contenedor y de consultas PostgreSQL. En los runs adicionales a 20, 23 y 24 iteraciones/s los targets de cAdvisor y PostgreSQL estuvieron disponibles, pero el Prometheus de esta máquina solo expone la serie cAdvisor para `id="/"` y PostgreSQL `pg_up`; no hay series por contenedor ni `pg_stat_*`. Por eso no se atribuye la cola Hikari a CPU o consultas de base de datos.

La captura del dashboard de saturación queda pendiente: #144 sigue abierta y este checkout no incluye el servicio Grafana ni su dashboard. En el tercer run de 2a k6 avisó de timeout al enviar algunas muestras a Prometheus; los artefactos locales JSON y HTML sí se guardaron.

### Propuesta para el roadmap y el diseño 3.0

**Propuesta para revisión del equipo, no decisión arquitectónica:** conservar la dirección actual del roadmap por ahora. Este resultado fija un umbral medido para el monolito con un millón de incidencias y límites concretos; la cola Hikari justifica investigar el uso de conexiones y las consultas antes de elegir una separación de servicios. Revaluar el diseño de 3.0 con la línea base de #149 y los experimentos #174 y #175. No hay un documento de diseño 3.0 en `docs/design-docs/` en esta rama para actualizar.

Para #174, la mezcla propuesta a 20 peticiones/s corresponde aproximadamente a 12 peticiones/s de mapa y 1 de creación; las tasas objetivo derivadas serían 10 peticiones/s de lectores y 2 peticiones/s de creación, sujetas a la definición final del equipo.

### Seguimiento propuesto (no creado)

**Título:** `perf: diagnose Hikari pool saturation under mixed load`

**Cuerpo propuesto:**

> En el experimento 2 con 1M de incidencias y límites de 2 CPU / 2 GB, Hikari llega a 10/10 conexiones activas y hasta 183–191 pendientes a 100 iteraciones/s. `/map` supera p95 5 s a esa tasa y el throughput total se aplana alrededor de 72–83 peticiones/s en los tramos de carga alta. Identificar con métricas por contenedor y `pg_stat_statements` qué mantiene ocupadas las conexiones; optimizar consultas o su ciclo de uso según la evidencia, y repetir el experimento para demostrar menos espera y mayor capacidad sin incumplir p95 < 5 s, errores < 1 % y cero iteraciones descartadas.

Este informe incluye los resultados y el diagnóstico disponible; las capturas Grafana y el detalle de CPU/consultas de PostgreSQL quedan pendientes de #144 y de métricas exportadas por contenedor.