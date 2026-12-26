---
status: accepted
---

# ADR-0028: Métricas del backend con Micrometer y Prometheus

## Contexto

La siguiente fase necesita una línea base medible antes de cambiar consultas, índices o arquitectura. Los logs actuales describen eventos, pero no permiten cuantificar de forma agregable la latencia HTTP, el trabajo de repositorio, el uso de recursos ni los contadores de negocio. La instrumentación debe ser accesible al scrape sin publicar endpoints de gestión junto a la API.

## Opciones consideradas

1. Instrumentar con Actuator/Micrometer, almacenar con Prometheus, visualizar con Grafana y recopilar logs con Loki/Alloy; k6 envía las métricas de carga mediante Prometheus remote write.
2. Añadir un OpenTelemetry Collector como capa de recepción y traducción. Se descarta porque para esta práctica añade otro servicio sin una fuente de telemetría que lo necesite y duplica la recepción que ya cubre Prometheus.
3. Usar InfluxDB para las métricas k6. Se descarta porque obligaría a mantener un segundo almacén y un segundo lenguaje de consulta junto al Prometheus que ya recoge las métricas del backend.
4. Usar ELK para centralizar los logs. Se descarta porque los logs ya son JSON y Loki con Alloy cubre su recogida y consulta con menos infraestructura para el entorno local.

## Decisión

El perfil Compose `observability` ejecuta Prometheus, Loki, Alloy y Grafana junto al backend instrumentado con Actuator/Micrometer. Grafana carga dashboards versionados desde archivos y tiene Prometheus y Loki como datasources. El archivo `docker-compose.benchmark.yml` limita backend y base de datos, y ejecuta k6 en un contenedor aparte; k6 envía sus métricas a Prometheus mediante remote write. Alloy lee los logs de los contenedores por el socket de Docker y los envía a Loki, que los conserva 7 días y se consulta desde Grafana.

La API y Actuator escuchan en puertos separados; Actuator expone únicamente `health`, `info` y `prometheus`. Docker Compose no publica el puerto de gestión. Prometheus scrapea cada 15 segundos, conserva 15 días en un volumen nombrado y arranca con `--web.enable-remote-write-receiver`.

Se habilitan histogramas de latencia HTTP y de repositorios Spring Data, con etiquetas de rutas de plantilla y nombres de métodos. Los contadores de negocio usan categorías y estados, nunca identificadores de entidades. Las métricas de creación, cambio de estado y subida de fotos avanzan después del commit.

## Consecuencias

- Las latencias y recursos pueden consultarse y compararse con PromQL y alimentar el baseline y los experimentos k6.
- Los histogramas generan varias series por combinación de etiquetas; se mantiene acotada la cardinalidad y se mide antes de interpretar el coste.
- Prometheus local conserva datos durante 15 días en un volumen nombrado; no sustituye el almacenamiento de métricas de producción.
- Grafana forma parte de la pila local y se habilita junto a Prometheus, Loki y Alloy con el perfil `observability`.
