# Observabilidad

Cómo se observa el comportamiento del backend de UrbanPulse. Los logs trazan eventos y las métricas miden tiempos y volúmenes. El backend expone métricas Micrometer en formato Prometheus por un puerto de gestión separado. El perfil `observability` de Compose ejecuta localmente Prometheus para las métricas, Loki y Alloy para los logs, y Grafana para consultar ambos. Prometheus también scrapea las métricas internas de RabbitMQ en `rabbitmq:15692`; este puerto no se publica al host.

## Métricas

En el backend, Actuator sirve `health`, `info` y `prometheus` en el puerto de gestión 8081 por defecto (`MANAGEMENT_SERVER_PORT`). La aplicación sirve la API en 8080 y no publica allí los endpoints de Actuator; Compose tampoco publica el puerto de gestión. Al iniciar, Prometheus genera su configuración con el valor de `MANAGEMENT_SERVER_PORT` y consulta `backend:<puerto>/actuator/prometheus` cada 15 segundos. Si cambias el puerto en `.env`, recrea backend y Prometheus para que ambos usen el mismo valor.

Arranca el entorno de observabilidad:

```bash
docker compose --profile observability up -d --build --wait
```

Prometheus está en `http://localhost:9090` y los objetivos de scrape en `/targets`. Grafana está en `http://localhost:3000` (configurable con `GRAFANA_PORT`). Inicia sesión con `GRAFANA_ADMIN_USER` y `GRAFANA_ADMIN_PASSWORD`; los valores de desarrollo de `.env.example` son `admin` y `urbanpulse`. El acceso anónimo y el registro de cuentas están desactivados. La serie `http_server_requests_seconds_bucket` mide latencia HTTP y usa las etiquetas de baja cardinalidad `uri` (ruta de plantilla), `method` y `status`; permite calcular p50/p95/p99 con `histogram_quantile`. Los histogramas Spring Data (`spring_data_repository_invocations_seconds_bucket`, etiquetas `repository`, `method` y `state`) separan el tiempo dentro del repositorio del tiempo total de la petición. Se publican:

- JVM: memoria usada, comprometida y máxima; pausas y actividad de GC; número y estado de hilos. Responde si la latencia o los fallos coinciden con presión de memoria, pausas de recolección o saturación de hilos.
- Proceso y sistema: uso de CPU (`process_cpu_usage`, `system_cpu_usage`), tiempo de CPU del proceso y cantidad de procesadores. Permite distinguir saturación de cómputo en la aplicación de presión de CPU en el equipo.
- HikariCP: conexiones activas, libres, pendientes, máximas y esperas agotadas (`hikaricp_connections_timeout_total`), además de tiempos de adquisición, creación y uso. Ayuda a detectar contención en el pool y a separarla de consultas lentas en la base de datos.
- Negocio: reportes enviados, incidencias creadas por categoría, cambios de estado, fotos subidas e intentos de login fallidos. Muestra el ritmo de actividad funcional y permite detectar picos de fallos de autenticación.
- Eventos: pendientes de publicar, publicados, intentos fallidos y eventos que no recibió ninguna cola. Responde si RabbitMQ está caído, cuánto se ha acumulado y si se pierde algún evento.
- PostgreSQL (`pg_stat_database`): conexiones por estado, commits, rollbacks, aciertos y lecturas de bloques, deadlocks y tamaño de `urbanpulse`. La razón `blks_hit / (blks_hit + blks_read)` estima el cache hit ratio; ayuda a distinguir carga transaccional, bloqueos y presión de lectura.
- Tablas (`pg_stat_user_tables`): `seq_scan`, `idx_scan`, tuplas vivas y muertas y tamaño total de `Incident`, `StatusChange`, `Report`, `Attachment`, `User` y `OutboxEvent`. Responde si hay escaneos secuenciales, cuánto churn acumula cada tabla y cuánto espacio ocupa.
- Índices (`pg_stat_user_indexes`): `idx_scan` y tamaño por índice y tabla, útil para confirmar el uso de índices parciales, detectar índices que no participan en consultas y entender su coste de almacenamiento.
- Consultas (`pg_stat_statements`): `calls`, tiempo total y medio y filas por consulta normalizada (etiquetas `query_id` y `query`), para las 50 consultas con mayor tiempo total. Un segundo exporter (`postgres-exporter-statements`) las publica y Prometheus las consulta una vez por hora (`job="postgres-statements"`), mientras que el resto de métricas de PostgreSQL se consultan cada 15 segundos. El top cambia con el tiempo, así que las consultas que entran y salen crean series nuevas durante los 15 días de retención: como máximo 50 por hora, 18.050 identidades distintas (361 horas × 50) y unas 72.200 series con las cuatro métricas. Con un intervalo de una hora, una consulta instantánea suele devolver vacío (los datos caducan a los 5 minutos); usa `last_over_time(urbanpulse_stat_statements_total_time_ms[1h])` o un rango. El primer scrape tras arrancar Prometheus puede tardar hasta una hora.
- Contenedores (cAdvisor): `container_cpu_usage_seconds_total`, `container_cpu_cfs_throttled_seconds_total` y memoria (`container_memory_working_set_bytes`) con `container_label_com_docker_compose_project` y `compose_service`; permite distinguir proyectos Compose simultáneos, comparar la CPU asignada y usada por `backend` y `db`, detectar throttling y observar presión de memoria. Publica también las métricas de red y disco del contenedor.

Todas las métricas del backend incluyen `application="urbanpulse-backend"`. Las series de las métricas HTTP y de repositorios crecen con rutas, métodos y estados observados, pero no con IDs, emails ni texto libre.

Los contadores de negocio son `reports_submitted_total` (etiqueta `newIncident`: `true` si el reporte creó su incidencia y `false` si se sumó a otra), `incidents_created_events_total` (`category`), `incidents_status_changes_total` (`from`, `to`), `incidents_merged_total`, `reports_split_total`, `incidents_photos_uploaded_total` y `auth_login_failures_total`. `photos_upload_total` cuenta cada foto enviada al almacenamiento por resultado (`result`: `stored`, `timeout`, `connection`, `http_<estado>`, `circuit_open`, `time_limit`, `interrupted`, `not_configured` o `error`) y `photos_upload_duration_seconds` mide cuánto tarda, reintentos incluidos. `photos_cleanup_total` cuenta los borrados de fotografías sin registro (`result`: `deleted` o `failed`). Resilience4j publica los reintentos (`resilience4j_retry_calls_total`) y el estado del *circuit breaker* (`resilience4j_circuitbreaker_state`) con `name="photoStorage"`, y el de la caché del dashboard con `name="dashboardCache"`. `dashboard_indicators_duration_seconds` mide cuánto tarda calcular los indicadores, sin contar los que salen de la caché. `dashboard_indicators_cache_total` cuenta las búsquedas por resultado (`result`: `hit`, `miss` o `error`): las peticiones simultáneas iguales suman una, y `error` incluye las que no se envían a Redis mientras el circuito está abierto y las escrituras fallidas. `outbox_pending` es el número de eventos que el broker no ha confirmado, contado cada 15 segundos aparte del scrape para que este responda aunque la base de datos no lo haga. `outbox_published_total` cuenta los confirmados; `outbox_publish_failures_total`, los intentos fallidos, así que un evento que falla dos veces suma dos; y `outbox_unroutable_total`, los confirmados que no recibió ninguna cola. Se usa `incidents_created_events_total` porque la versión actual del registro Prometheus de Micrometer reserva el sufijo `created` para su marca temporal de creación. Los de reportes, incidencias y fotografías guardadas avanzan después de confirmar la transacción; los fallos de login no llevan etiquetas de usuario. Ninguna métrica HTTP usa IDs de incidencias como URI. La retención local de Prometheus es de 15 días y el receptor remote-write está habilitado para los generadores de carga.

El exporter se conecta como `urbanpulse_monitor`, miembro de `pg_monitor`, con credenciales configurables en `.env`; nunca usa el usuario de la aplicación. PostgreSQL precarga `pg_stat_statements`, limita su catálogo a 5000 entradas y registra consultas de nivel superior. La migración V9 crea la extensión de forma idempotente y tolera que no esté disponible. La inicialización de rol por `docker-entrypoint-initdb.d` solo se ejecuta en un volumen nuevo; si se cambia la contraseña del rol con un volumen existente, actualízala también dentro de PostgreSQL. cAdvisor usa mounts de solo lectura y guarda las etiquetas de Compose para seleccionar servicios. En Docker Desktop para Windows la disponibilidad de contadores depende del backend WSL2; validar `/targets` y las series `compose_service` en esa plataforma.

## Dashboards de Grafana

Grafana carga los JSON versionados en `observability/grafana/dashboards/` mediante el provider de archivos de `observability/grafana/provisioning/dashboards/`. Las fuentes Prometheus y Loki se provisionan desde `observability/grafana/provisioning/datasources/`. Los dashboards son originales del proyecto y no copian dashboards de terceros. Los cambios en un JSON se recargan por el provider; reiniciar Grafana también fuerza su lectura. Los paneles usan el rango temporal del dashboard, PromQL con `$__rate_interval` y series agregadas por etiquetas de baja cardinalidad. Un sistema vacío muestra `No data` hasta que existan muestras.

### API

El dashboard **UrbanPulse API** usa el método RED para responder qué endpoints concentran latencia, tráfico y errores. Agrupa las series por método HTTP y ruta de plantilla para separar, por ejemplo, `GET` y `POST /api/incidents`. La variable `uri` selecciona rutas de plantilla, nunca identificadores de incidencias. Muestra p50, p95 y p99 de `http_server_requests_seconds_bucket`, peticiones por segundo, porcentajes 4xx y 5xx, y disponibilidad del target Actuator con `up{job="urbanpulse-backend"}`. Ese estado verifica que Prometheus pueda consultar el endpoint de métricas. Blackbox Exporter consulta `/actuator/health` y publica `probe_success` (1 para HTTP 200, 0 para fallo) y `probe_http_status_code`, con una serie por servicio (`instance`); así el panel mide directamente el estado del health endpoint, aunque las peticiones del puerto de gestión no aparezcan en las métricas HTTP del backend. También grafica las tasas y los totales acumulados de incidencias creadas por categoría, cambios de estado, fotos subidas e inicios de sesión fallidos. El total conserva el primer evento de cada serie, que aún no produce una tasa calculable. La fila **Outbox** muestra los eventos pendientes, los publicados y los intentos fallidos por segundo, y el total de eventos sin cola: durante una caída de RabbitMQ suben los pendientes y los fallos, y al recuperarse los pendientes vuelven a cero.

### Saturación

El dashboard **UrbanPulse Saturation** responde qué recurso limita el backend mientras corre una carga. Convierte `process_cpu_usage` de fracción de CPU visible a cores multiplicando por `system_cpu_count`, y lo compara con los cores usados por los contenedores `backend` y `db`. Filtra cAdvisor por proyecto Compose y muestra el proyecto junto al servicio para no sumar ni duplicar contenedores de `urbanpulse` y `urbanpulse-bench`. También muestra memoria de esos contenedores, heap usado y máximo, tiempo de pausa de GC, hilos vivos y conexiones Hikari activas, libres, pendientes y máximas. La última serie muestra la tasa de timeouts de Hikari. Se puede correlacionar el primer aumento de latencia con CPU, memoria, GC o espera por conexiones.

### PostgreSQL

El dashboard **UrbanPulse PostgreSQL** responde si la base de datos está limitada por transacciones, lecturas, consultas o índices. Muestra conexiones por estado, commits y rollbacks por segundo, cache hit ratio, deadlocks, top 50 consultas por tiempo total y medio, scans secuenciales e index scans por tabla, scans por índice, tamaños de tablas y tamaños de índices. Las estadísticas de `pg_stat_statements` se exportan una vez por hora: para ver su última muestra, selecciona un rango de al menos una hora; el dashboard abre por defecto las últimas seis horas.

### k6

El dashboard **UrbanPulse k6 Run** responde cuánta carga genera el experimento y qué latencia observa el cliente frente al backend. Muestra VUs, iteraciones por segundo, peticiones por segundo, tasa acumulada de peticiones fallidas por endpoint y `dropped_iterations` acumuladas por experimento, tamaño, repetición y operación. Los percentiles p95 y p99 de k6 y la tasa fallida de k6 son acumulados desde el inicio de cada ejecución; el rango temporal del dashboard no los convierte en medidas de ventana. Un panel superpone `k6_http_req_duration_p95` acumulado y el p95 de servidor calculado con el histograma HTTP de Micrometer en la ventana reciente. Ambos filtran por ruta de plantilla, pero durante una rampa pueden diferir porque son estadísticas distintas. El p99 también es acumulado por ejecución. El remote write de k6 usa el prefijo `k6_`; las series de latencia llevan el sufijo del cuantil y sus valores están en segundos, según `K6_PROMETHEUS_RW_TREND_STATS`. Las métricas de tendencia que k6 publica para p95, p99 y tasa de fallos describen la ejecución acumulada desde su inicio.

### Dashboard de logs

El dashboard **UrbanPulse Logs** responde qué está fallando y qué líneas dejó una petición, sin escribir LogQL. Se filtra por servicio, nivel (solo lo tienen las líneas del backend y de los servicios de contexto y auditoría), `requestId` y texto libre, que se busca en la línea completa sin distinguir mayúsculas. Muestra los avisos y errores del backend y el volumen de líneas por servicio a lo largo del tiempo, y debajo las líneas, resumidas para leerlas de un vistazo y limitadas a las 500 más recientes. Al abrir una línea aparecen todos sus campos; si tiene `requestId`, **View request** abre el mismo dashboard con todas las líneas de esa petición y el mismo intervalo. El enlace también aparece en Explore: se define como *derived field* en `observability/grafana/provisioning/datasources/loki.yml`.

### Servicio de contexto

Expone Actuator igual que el backend, siempre en el puerto 8081 en Compose y con la etiqueta `application="urbanpulse-context"`. Prometheus lo consulta cada 15 segundos en `context:8081` (`job="urbanpulse-context"`), y Blackbox Exporter, su health endpoint. Además de las métricas HTTP, de JVM y del pool, publica:

| Métrica | Etiquetas | Qué mide |
| --- | --- | --- |
| `context.dataset.age.seconds` | `dataset` | Segundos desde la última recarga correcta; `NaN` si nunca se ha cargado |
| `context.dataset.features` | `dataset` | Elementos cargados |
| `context.dataset.refresh` | `dataset`, `result` (`success`, `failure`) | Recargas |
| `context.weather.calls` | `result` (`success`, `timeout`, `connection`, `invalid_response`, `invalid_url`, `http_<estado>`) | Llamadas a OpenWeatherMap, una por intento. No cuenta las que impide el *circuit breaker* |
| `context.weather.cache` | `result` (`hit`, `miss`, `error`) | Búsquedas en la caché del tiempo. Las simultáneas de una celda suman una; `error` incluye las escrituras fallidas y lo que no se envía a Redis con el circuito abierto |
| `events.consumed` | `type`, `service` | Eventos procesados |
| `events.duplicates` | `service` | Eventos repetidos que se ignoran |
| `events.failed` | `service`, `result` (`retried`, `dead_lettered`) | Intentos fallidos y eventos que pasan a la cola de fallidos |
| `events.lag` | `service` | Tiempo desde que ocurre el evento hasta que el contexto termina, con el tiempo o sin él |

Resilience4j publica los reintentos y el estado de los *circuit breaker* con las mismas métricas que en el backend, con `name="weather"` para OpenWeatherMap y `name="weatherCache"` para Redis.

### Servicio de auditoría

Expone Actuator en el puerto 8081 con la etiqueta `application="urbanpulse-audit"`. Prometheus lo consulta cada 15 segundos en `audit:8081` (`job="urbanpulse-audit"`), y Blackbox Exporter, su health endpoint, que no depende de RabbitMQ: sin el broker la API sigue respondiendo. Además de las métricas HTTP, de JVM y del pool, publica:

| Métrica | Etiquetas | Qué mide |
| --- | --- | --- |
| `audit.entries.recorded` | `type` | Entradas guardadas |
| `audit.partitions.created` | — | Particiones mensuales creadas |
| `audit.partitions.failed` | — | Particiones que no se pudieron crear |
| `events.consumed` | `type`, `service` | Eventos procesados |
| `events.duplicates` | `service` | Eventos repetidos que se ignoran |
| `events.failed` | `service`, `result` (`retried`, `dead_lettered`) | Intentos fallidos y eventos que pasan a la cola de fallidos |
| `events.lag.seconds` | `service` | Tiempo desde que ocurre el evento hasta que se guarda su entrada, con histograma de hasta 10 minutos para calcular el p95 |

Un evento en `audit.events.dlq` no está en el registro hasta que se [devuelve a la cola](development.md#reprocesar-los-eventos-fallidos-de-auditoría).

## Logs

El log del backend es el log técnico de la aplicación: lo escribe Spring Boot por la salida estándar. No es el **Historial de estados** de una incidencia, que se guarda auditado en la base de datos (`StatusChange`), ni el registro del servicio de auditoría.

### Formato

Cada línea es un objeto JSON en formato [ECS](https://www.elastic.co/guide/en/ecs/current/index.html) (*Elastic Common Schema*), generado por el *structured logging* de Spring Boot (`logging.structured.format.console: ecs`). La salida es JSON en todos los entornos, también en local.

```json
{"@timestamp":"2026-12-03T14:10:00.097Z","log":{"level":"INFO","logger":"es.uma.urbanpulse.report.ReportService"},"process":{"pid":1,"thread":{"name":"http-nio-8080-exec-2"}},"service":{"name":"urbanpulse-backend"},"message":"Report submitted","reportId":"019b5c3e-7a12-7d05-9b3c-2f7a1c6e8d40","incidentId":"019b5c3e-7a10-7c42-8f1b-6d2e9f3a21bc","newIncident":true,"categoryId":3,"userId":"019b5c3a-02f4-7b19-a6d3-0c5e8f7a1b24","requestId":"5f0c…","ecs":{"version":"8.11"}}
```

- `@timestamp`, `log.level`, `log.logger`, `process` y `service` los pone Spring Boot.
- `message` es una frase corta en inglés y en pasado que nombra el evento, sin datos.
- Cada dato del evento es un campo propio (`incidentId`, `status`…).
- `requestId` identifica la petición (ver [Request id](#request-id)).
- Una línea `ERROR` incluye la excepción en `error.type`, `error.message` y `error.stack_trace`.

### Reglas

1. Solo se registra con SLF4J. Nunca `System.out`, `System.err` ni `printStackTrace()`.
2. Cada clase declara `private static final Logger log = LoggerFactory.getLogger(<Clase>.class);`.
3. Mensajes y claves en inglés; las claves en camelCase.
4. Toda llamada usa la API fluida de SLF4J: `log.atInfo().setMessage("Report submitted").addKeyValue("reportId", id).log();`. Nunca marcadores `{}`, concatenación ni `String.format`. La excepción, cuando se registra, va en `setCause(...)`.
5. Niveles:
   - `ERROR`: un fallo inesperado que el sistema no sabe tratar, siempre con la excepción. También un evento que pasa a la cola de fallidos.
   - `WARN`: una petición rechazada con un 4xx, salvo los 401 por token ausente o inválido, o con un 503 porque no está disponible un servicio externo. También un fallo que el sistema sabe tratar y que no cambia la respuesta de ninguna petición, como arrancar sin credenciales, un borrado que se repetirá o un evento que se reintentará.
   - `INFO`: un evento de negocio que cambia el estado.
   - `DEBUG`: el rastro de cada petición y el detalle de diagnóstico.
   - `TRACE` no se usa.
6. Un evento, una línea. Los servicios registran los éxitos. Los rechazos y fallos de una petición los registran solo `ApiExceptionHandler` y `SecurityErrorHandlers`, a través de `RequestLog`. Los demás los registra quien los captura sin relanzarlos. Un servicio que lanza una excepción no la registra, y un `catch` o registra o relanza, nunca las dos cosas.
7. Los logs no miden: ninguna línea lleva duraciones.

### Qué nunca se registra

- El texto libre que escriben los usuarios: título, descripción, notas, justificación de la prioridad, motivo del rechazo y nombre.
- Las coordenadas de una incidencia y los límites del mapa.
- Emails completos: solo enmascarados (`a***@mail.com`).
- Contraseñas, hashes, tokens ni la cabecera `Authorization`.
- Cuerpos de petición o respuesta, *query strings* ni el contenido de las fotos.
- Las URLs firmadas de las fotos ni `CLOUDINARY_URL`.
- `exception.getMessage()` en líneas `WARN`.

Claves permitidas: `incidentId`, `sourceIncidentId`, `targetIncidentId`, `fromIncidentId`, `newIncidentId`, `reportId`, `newIncident`, `photoId`, `categoryId`, `userId`, `role`, `from`, `to`, `currentStatus`, `contentType`, `sizeBytes`, `count`, `method`, `path` (sin *query string*), `status`, `errorType` (nombre simple de la clase de la excepción), `fields` (los nombres de los campos inválidos, nunca sus valores), `email` (enmascarado), `storageKey` (la clave de una foto, nunca su URL) y `reason`. El servicio de contexto añade `eventId`, `attempt`, `dataset` y `features`. Las que puede añadir un rechazo como contexto están cerradas en `RequestLog.ContextKey`.

La traza de una línea `ERROR` puede contener datos que venían en el mensaje de la excepción; por ejemplo, una violación de restricción de PostgreSQL incluye el valor en conflicto. Por eso el log del backend se trata como información sensible: no se comparte ni se pega en issues, PR o chats sin revisarlo antes.

### Catálogo

Estas son todas las líneas que escribe el backend.

| Nivel | Dónde | `message` | Campos |
| --- | --- | --- | --- |
| INFO | `ReportService.submit`, al guardar un reporte nuevo; un reintento no escribe nada | `Report submitted` | `reportId`, `incidentId`, `newIncident`, `categoryId` (puede ser `null`), `userId` |
| INFO | `ReportGroupingService.merge`; el origen escribe además su `Incident status changed` | `Incidents merged` | `sourceIncidentId`, `targetIncidentId`, `count` (reportes movidos), `userId` |
| INFO | `ReportGroupingService.split` | `Report split` | `reportId`, `fromIncidentId`, `newIncidentId`, `userId` |
| INFO | `IncidentService`, cambio de estado | `Incident status changed` | `incidentId`, `from`, `to`, `role`, `userId` |
| INFO | `IncidentService.changePriority`, si cambia la prioridad o su justificación | `Incident priority changed` | `incidentId`, `from`, `to`, `role`, `userId` |
| INFO | `IncidentPhotoService`, al guardar cada fotografía | `Incident photo stored` | `incidentId`, `photoId`, `contentType`, `sizeBytes` |
| INFO | `AuthService.register` | `Citizen registered` | `userId`, `email` |
| WARN | `CloudinaryPhotoStorage`, al arrancar | `Photo storage not configured` | `reason` (falta `CLOUDINARY_URL` o no es válida) |
| INFO | `UnconfirmedPhotoCleaner`, cada 30 s si borra alguna | `Unconfirmed photos deleted` | `count` |
| WARN | `UnconfirmedPhotoCleaner`, si falla un borrado, que se repetirá | `Unconfirmed photo not deleted` | `storageKey`, `errorType` |
| WARN | `IncidentPhotoService`, si no puede quitar la anotación de una fotografía que no llegó a subirse | `Unconfirmed photos not forgotten` | `errorType` |
| WARN | `OutboxPublisher`, al empezar a fallar la publicación de eventos; no se repite mientras dura la caída | `Event publishing failed` | `count` (eventos del lote sin confirmar), `reason` (clase de la excepción o `not confirmed`) |
| INFO | `OutboxPublisher`, cuando completa un ciclo sin fallos después de fallar | `Event publishing recovered` | — |
| WARN | `OutboxPublisher`, si RabbitMQ descarta eventos porque ninguna cola los recibe | `Events without a queue` | `count` |
| INFO | `OutboxPurge`, cada hora si borra alguno | `Published events purged` | `count` |
| WARN | `IndicatorsCache`, si falla Redis; los indicadores se calculan igualmente. No se repite mientras el circuito está abierto | `Dashboard cache failed` | `reason` (`connection failed`, al arrancar, `read failed` o `write failed`), `errorType` |
| WARN | `RequestLog.rejected` | `Request rejected` | `method`, `path`, `status`, `errorType`, `userId` y `role` si hay usuario autenticado, y el contexto del error (`fields`, `incidentId`, `currentStatus`, `email`, `reason`) |
| ERROR | `RequestLog.failed` | `Request failed` | `method`, `path`, `status` (500), `errorType` y la excepción |
| DEBUG | `RequestLog.unauthenticated` | `Request unauthenticated` | `method`, `path` |
| DEBUG | `RequestLog.aborted` | `Request aborted` | `method`, `path` |
| DEBUG | `RequestIdFilter` | `Request completed` | `method`, `path`, `status` |

Una subida que falla por Cloudinary produce un `Request rejected` con estado 503 y el motivo en `reason`, con los mismos valores que `result` en `photos_upload_total`.

El servicio de contexto escribe las mismas líneas de `RequestLog` y `RequestIdFilter`, y estas. Las de eventos llevan el `requestId` de la petición que originó el evento, el `eventId` y el `incidentId`:

| Nivel | Dónde | `message` | Campos |
| --- | --- | --- | --- |
| INFO | `DatasetService` | `Dataset refreshed` | `dataset`, `features` |
| WARN | `DatasetService` | `Dataset refresh failed` | `dataset`, `reason`, `errorType` |
| WARN | `StartupAndNightlyJobs` | `Initial dataset load failed` | `errorType` |
| INFO | `StartupAndNightlyJobs` | `Processed events purged` | `count` |
| WARN | `OpenWeatherMap`, al arrancar | `Weather provider not configured` | `reason` (falta `OPENWEATHERMAP_API_KEY`) |
| WARN | `OpenWeatherMap`, por cada llamada que falla; nunca incluye la URL, que lleva la clave | `Weather request failed` | `reason` (los valores de `result` en `context.weather.calls`) |
| WARN | `WeatherCache`, si falla Redis; el tiempo se pide igualmente. No se repite mientras el circuito está abierto | `Weather cache failed` | `reason` (`connection failed`, al arrancar, `read failed` o `write failed`), `errorType` |
| WARN | `ReportEventListener`, si el evento tiene más de 1 hora; el contexto queda sin el tiempo | `Weather not requested` | `reason` (`late event`), `delaySeconds` |
| INFO | `ReportEventListener`, cuando el contexto termina | `Incident context stored` | `hasWeather` |
| DEBUG | `ReportEventListener` | `Duplicate event ignored` | — |
| WARN | `ReportEventListener` | `Event processing failed` | `attempt`, `errorType` |
| WARN | `ReportEventListener` | `Event could not be dead-lettered` | `attempt`, `errorType` |
| WARN | `ReportEventListener`, si se pierde la conexión antes de confirmar; el broker entrega el evento otra vez | `Event not acknowledged` | `errorType` |
| ERROR | `ReportEventListener` | `Event dead-lettered` | `attempt`, `errorType` y la excepción |

El servicio de auditoría escribe las mismas líneas de `RequestLog` y `RequestIdFilter` y añade estas; las de eventos llevan `requestId`, `eventId` e `incidentId` si el evento los trae:

| Nivel | Dónde | `message` | Campos |
| --- | --- | --- | --- |
| WARN | `AuditEventConsumer`, en los intentos 1 a 4 | `Event processing failed` | `attempt`, `errorType` |
| ERROR | `AuditEventConsumer`, tras el quinto intento | `Event dead-lettered` | `attempt`, `errorType` y la excepción |
| ERROR | `StartupAndDailyJobs`, por cada mes que falla; los demás se crean igualmente | `Could not create audit partition` | `month` y la excepción |

Un inicio de sesión fallido produce un `Request rejected` con estado 401, el email enmascarado y el motivo (`unknown email`, `wrong password` o `password too long`); la respuesta no dice cuál. Un cliente que se desconecta antes de recibir la respuesta no es un error: deja solo un `Request aborted` en `DEBUG`.

Con el nivel por defecto (`INFO`), las lecturas que salen bien no dejan línea. Con `DEBUG`, cada petición deja su `Request completed`, así que ningún endpoint queda sin rastro durante el desarrollo. El volumen y duración de las lecturas se observan con las métricas descritas arriba.

### Request id

Cada petición recibe un identificador:

- Si llega la cabecera `X-Request-Id` y cumple `^[A-Za-z0-9._-]{1,64}$`, se usa ese valor; si no, se genera un UUID.
- Todas las líneas de esa petición lo llevan en el campo `requestId`.
- La respuesta lo devuelve en la cabecera `X-Request-Id`, también en los errores y en los 401 y 403 de Spring Security. CORS la expone al panel de gestión.

Lo asigna `RequestIdFilter`, que se ejecuta antes que Spring Security.

### Nivel de log

`application.yaml` fija `root` en `INFO` y el nivel del código propio (`es.uma.urbanpulse`) con la variable `LOG_LEVEL` (por defecto `INFO`). Para ver el rastro de cada petición:

```bash
LOG_LEVEL=DEBUG docker compose up -d backend
```

Cualquier otro logger se ajusta con `logging.level.<paquete>` en `application.yaml` o con su variable de entorno equivalente (`LOGGING_LEVEL_<PAQUETE>`).

### Log de acceso de Nginx

El Nginx del contenedor `panel` escribe un objeto JSON por petición, tanto de los ficheros del panel como de las llamadas que reenvía a `/api/` y a las rutas de Swagger:

```json
{"@timestamp":"2026-12-26T18:08:06+00:00","method":"GET","path":"/api/incidents/019b5c3e-7a10-7c42-8f1b-6d2e9f3a21bc","status":200,"requestId":"5f0c…"}
```

`requestId` es el que devuelve el servicio upstream en `X-Request-Id`; queda vacío si la petición no llega al servicio o este no responde. No se registran la IP del cliente ni la *query string*, que en el mapa contiene coordenadas. El formato está en `src/management-panel/templates/default.conf.template`.

### Recogida centralizada

Con el perfil `observability`, Alloy lee por el socket de Docker la salida de los contenedores y la envía a Loki, que Grafana tiene como fuente de datos. El backend no sabe que existen: solo escribe por la salida estándar.

- **Qué se recoge**: todos los servicios del proyecto de Compose (`backend`, `context`, `audit`, `db`, `db-context`, `db-audit`, `panel`, `rabbitmq`, `redis`) salvo los del propio stack de observabilidad y k6, excluidos por nombre en `observability/alloy/config.alloy`. Un servicio nuevo se recoge sin cambiar nada; uno nuevo de observabilidad hay que añadirlo a esa exclusión. No se recogen los contenedores de otros proyectos de Compose del mismo equipo.
- **Etiquetas**: `service` (nombre del servicio en Compose) y `level` (solo en las líneas del backend y de los servicios de contexto y auditoría, las únicas con `log.level`). El `requestId` no es una etiqueta porque sus valores no están acotados y cada uno crearía un *stream* nuevo; se filtra con `| json`.
- **Retención**: 7 días (`retention_period: 168h`, que aplica el compactor) en el volumen `loki_data`. La configuración está en `observability/loki/loki.yml`.
- **Acceso**: Loki no tiene autenticación, así que no publica ningún puerto; se consulta desde Grafana, que exige iniciar sesión. Alloy monta el socket de Docker, que da control sobre Docker aunque el montaje sea de solo lectura: este perfil es para el entorno local.
- **Datos sensibles**: los logs de `db` y el log de errores de Nginx son texto plano con formato propio. Pueden incluir valores de una sentencia SQL fallida, IPs o *query strings*, y se tratan con el mismo cuidado que las trazas `ERROR` del backend.

Los comandos del benchmark arrancan solo los servicios que nombran y no incluyen Loki ni Alloy, para no alterar las mediciones; en ese proyecto, la fuente Loki de Grafana no responde.

### Buscar logs en Grafana

Para el uso habitual está el dashboard [UrbanPulse Logs](#dashboard-de-logs). Para consultas que sus filtros no cubren, en `http://localhost:3000` abre **Explore**, elige la fuente **Loki** y escribe la consulta en modo *Code*. El periodo se elige en el selector de tiempo. `| json` convierte cada campo en una etiqueta filtrable y une los anidados con `_` (`log.logger` pasa a ser `log_logger`).

```logql
# Errores del backend (con el selector de tiempo en la última hora)
{service="backend", level="ERROR"}

# Una petición, con el id que devolvió X-Request-Id
{service=~"backend|panel"} |= "5f0c…" | json | requestId="5f0c…"

# 5xx de un endpoint; path lleva los identificadores reales, no la ruta de plantilla
{service="backend"} | json | status>=500 | method="GET" | path=~"/api/incidents/[0-9]+"

# 503 que responde Nginx porque un servicio está caído o no contesta (sin requestId: los del backend, como el de las fotografías, lo llevan)
{service="panel"} | json | status="503" | requestId=""

# Logs de PostgreSQL con errores
{service="db"} |= "ERROR"
```

La búsqueda por id muestra las líneas que se escribieron para esa petición, no una traza con la duración de cada paso. Con el nivel `INFO`, el backend no escribe ninguna para una lectura que sale bien: solo aparece la de Nginx, ya que el panel y la app móvil pasan por el mismo punto de entrada. Las lecturas correctas del backend aparecen con `LOG_LEVEL=DEBUG`.

Las métricas no llevan el `requestId`. Para ir de un pico de 5xx en un dashboard a su causa, abre **UrbanPulse Logs** en ese mismo intervalo, filtra por nivel `ERROR` y pulsa **View request** en la línea.

### Leer los logs en la terminal

Los logs también se leen, sin necesidad del perfil `observability`, en la salida del contenedor del backend. `jq` convierte el JSON en algo legible. `--no-log-prefix` quita el prefijo que Compose añade a cada línea, y `-R 'fromjson?'` salta las que no son JSON, como el banner de arranque:

```bash
# Seguir los logs: hora, nivel y mensaje
docker compose logs -f --no-log-prefix backend | jq -rR 'fromjson? | "\(.["@timestamp"]) \(.log.level) \(.message)"'

# Todas las líneas de una petición, con el id que devolvió X-Request-Id
docker compose logs --no-log-prefix backend | jq -R 'fromjson? | select(.requestId == "5f0c…")'

# Solo los errores
docker compose logs --no-log-prefix backend | jq -R 'fromjson? | select(.log.level == "ERROR")'
```

## Pruebas de carga

El benchmark se ejecuta en una única máquina con Docker Compose y un proyecto aislado (`urbanpulse-bench`). `scripts/bench/common.sh` asigna Grafana al puerto de host `13000` para evitar la colisión con el entorno local habitual (`3000`). En ese proyecto, `backend` y `db` tienen **2 CPU y 2 GB de memoria cada uno** (`cpus: 2`, `mem_limit: 2g` en `docker-compose.benchmark.yml`). k6 corre en su propio contenedor, sin esos límites. Los resultados incluyen los límites, el commit, la operación, el tamaño de datos y la repetición. Hace falta Docker con Compose, Node.js para el generador y espacio libre para los dumps; no hace falta instalar k6.

`backend` y `db` arrancan junto a RabbitMQ y Redis si la versión medida los tiene: sin el broker los eventos se acumularían en el outbox y la medición no incluiría el coste de publicarlos, y sin la caché los indicadores se calcularían en cada petición. Los servicios de contexto y auditoría no se arrancan. Como son los servicios consumidores los que crean las colas, RabbitMQ confirma los eventos y los descarta: se mide el coste de publicarlos, no el de consumirlos. Las pruebas no llaman a servicios externos: las fotografías se guardan en el contenedor del backend (`PHOTO_STORAGE: local`) y `CLOUDINARY_URL` queda vacía aunque `.env` la defina.

Desde la raíz del repositorio, prepara primero los dumps:

```bash
scripts/bench/prepare.sh
```

`prepare.sh` crea una base vacía para cada tamaño (1k, 10k, 100k y 1M incidencias), aplica las migraciones, añade usuarios de benchmark, ejecuta el generador sintético y guarda un `pg_dump -Fc` en `data/bench/<tamaño>-v<migración>.dump`. Se pueden pasar tamaños concretos, por ejemplo `scripts/bench/prepare.sh 1m`. Un dump solo sirve para el esquema con el que se creó, y por eso su nombre y el de la plantilla que los scripts guardan a partir de él llevan el número de la última migración: tras añadir una hay que volver a ejecutar `prepare.sh`. También hay que hacerlo si cambia el generador. Esa carpeta está ignorada por Git. Los scripts usan los puertos 15432, 18080, 18081, 19090 y 13000, además de RabbitMQ AMQP `25672`, RabbitMQ Management `25673` y Redis `26379`, para no interferir con el entorno habitual. Solo se debe ejecutar sobre el proyecto Docker aislado `urbanpulse-bench`. Al terminar, detén y elimina sus contenedores con `docker compose -f docker-compose.yml -f docker-compose.benchmark.yml -p urbanpulse-bench down`.

Después de preparar los dumps, levanta la observabilidad dentro del mismo proyecto Compose del benchmark. Así Grafana consulta el Prometheus que recibe el remote write de k6 y cAdvisor observa los contenedores de ese mismo proyecto:

```bash
source scripts/bench/common.sh
"${COMPOSE[@]}" --profile observability up -d --build --wait grafana postgres-exporter postgres-exporter-statements cadvisor
```

### Sesión completa

`scripts/bench/session.sh` mide v0.3.0 (la línea base) y la copia actual (la versión final) con un solo comando: el experimento 1, el 2 con las tasas 20, 50 y 100, y el 3 con dos parejas de tasas, con tres repeticiones de cada uno. En cada repetición mide primero una versión y luego la otra, para que un cambio en el equipo afecte a las dos.

```bash
scripts/bench/session.sh --short   # comprueba el arnés: unos 11 minutos por versión
scripts/bench/session.sh           # la medición completa
```

- **Versiones**: con `baseline` o `final` como argumento mide solo una. La línea base es un *worktree* de la etiqueta `v0.3.0` en `data/bench/v0.3.0`, que se crea si no existe; `BENCH_BASELINE_DIR` indica otro. De cada versión se usan el backend, el `docker-compose.yml` y el generador de datos; los scripts, las pruebas de k6 y los límites son siempre los de la copia actual.
- **Dumps**: prepara los que falten.
- **Resultados**: quedan en `docs/benchmarks/results/baseline/` y `docs/benchmarks/results/final/`, con la misma estructura que los de `run.sh`. `session.txt` anota el commit y la configuración, y la sesión no continúa sobre resultados de otros distintos.
- **Reanudar**: si se detiene, el mismo comando sigue por la primera medición sin terminar. k6 escribe `<operación>.json.partial`, y solo una medición terminada pierde ese sufijo. Una en la que falló más del 1 % de las peticiones queda como `.json.failed`: la sesión continúa, la lista al final, termina con el código 1 y la repite con el mismo comando.
- **Modo corto** (`--short`): 10k incidencias, una repetición, mediciones de 10 s, el experimento 3 comprimido en 80 s, calentamientos de 5 s y con una sola restauración por ejecución. Sus resultados van a `data/bench/short/`, fuera de Git, y no sirven para publicar.
- **Variables**: `BENCH_RATES` (tasas del experimento 2), `BENCH_SPIKE_RATES` (parejas `lecturas:registros` del experimento 3) y `BENCH_REPETITIONS`.

Los umbrales de latencia incumplidos son un resultado válido: no detienen la sesión y se listan al final a partir de los JSON guardados, también los de antes de reanudarla. El equipo no debe suspenderse mientras mide. `node scripts/bench/report.mjs <carpeta>` y `node scripts/bench/report-exp2.mjs <carpeta>` generan las tablas de una versión, por ejemplo con `docs/benchmarks/results/final`.

### Experimento 1: caracterización

`run.sh` ejecuta un solo experimento sobre la copia actual; `BENCH_APP_DIR` y `BENCH_RESULTS` eligen otra versión y otra carpeta de resultados, y `scripts/bench/run.sh` sin argumentos lista todas las variables. Para las tres repeticiones y el informe:

```bash
scripts/bench/run.sh exp1 1m
scripts/bench/run.sh exp1 1m
scripts/bench/run.sh exp1 1m
node scripts/bench/report.mjs
```

Abre Grafana en `http://localhost:13000` y selecciona el experimento en **UrbanPulse k6 Run**. El datasource apunta al Prometheus de `urbanpulse-bench`; la instancia de Grafana del entorno habitual usa otro proyecto y no ve esas series. `run.sh` elige automáticamente la siguiente repetición y construye las imágenes actuales. Cada operación se mide sola: restaura el dump, espera a `/actuator/health`, calienta durante 30 s con la misma operación y, sin reiniciar el backend, mide con 10 VUs durante 2 min, con una pausa de 1 s por iteración. La primera restauración de un dump migra una base vacía, carga en ella solo los datos de aplicación, conservando el historial Flyway recién creado, y guarda el resultado como plantilla; las siguientes copian la plantilla. También detiene los exporters de PostgreSQL mientras recrea la base y los vuelve a arrancar al terminar, ejecuta `VACUUM ANALYZE` porque `pg_restore` no recupera las estadísticas del planificador, elimina las fotos del contenedor del backend y vacía la caché de indicadores, que también se vacía después del calentamiento. Lo que escribe el calentamiento (registros, validaciones y fotografías) se queda en la base y es la misma carga en todas las versiones. Las operaciones de exp1 se ejecutan secuencialmente: mapa, lista, trabajos asignados, reportes propios, detalle, registro, validación, fotografías, inicio de sesión e indicadores. Los indicadores se piden sin filtros, como al abrir el dashboard: casi todas las respuestas salen de la caché y el máximo refleja el cálculo.

La API de la versión medida se detecta por sus migraciones y se puede forzar con `BENCH_API`. Con `reports` se registra con `POST /api/reports`, se consulta `GET /api/reports/mine` y las fotografías van a `POST /api/reports/{id}/photos`; con `incidents` (v0.3.0) se usan `POST /api/incidents`, `GET /api/incidents/mine` y `POST /api/incidents/{id}/photos`, y no hay indicadores.

Los JSON y los informes HTML se generan en `docs/benchmarks/results/exp1/<tamaño>/<repetición>/`; solo se versionan los JSON. El JSON contiene métricas de la operación medida (`bench_duration`, `bench_requests`, `bench_errors`). La latencia es solo la de las respuestas esperadas y los errores se cuentan aparte; la autenticación y las consultas de preparación se etiquetan como `stage=setup` y no se usan en la tabla. El script `report.mjs` calcula la media y el intervalo mínimo–máximo de las tres repeticiones de 1M. `run.sh` termina con el código 99 si guardó los resultados pero se incumple algún umbral de k6; con el 98 si en alguna operación falló más del 1 % de las peticiones, por ejemplo porque se cayó el backend: su resultado queda en `<operación>.json.failed` y la operación se repite al volver a ejecutar la misma repetición (`BENCH_REPETITION`). Cualquier otro código distinto de 0 es un fallo, también el del calentamiento.

### Experimento 2: saturación

El experimento 2 usa el dump de 1M, sin pausa entre iteraciones y con esta mezcla propuesta por el equipo (no es tráfico observado): mapa 60 %, lista filtrada 15 %, detalle 10 %, reportes propios 5 %, trabajos asignados 5 % y creación 5 %. Cada configuración restaura la base una vez, antes del calentamiento. La repetición se incrementa automáticamente por configuración; ejecuta cada comando tres veces:

```bash
BENCH_VARIANT=2a scripts/bench/run.sh exp2 1m
BENCH_VARIANT=2b BENCH_RATE=20 scripts/bench/run.sh exp2 1m
BENCH_VARIANT=2b BENCH_RATE=23 scripts/bench/run.sh exp2 1m
BENCH_VARIANT=2b BENCH_RATE=24 scripts/bench/run.sh exp2 1m
BENCH_VARIANT=2b BENCH_RATE=25 scripts/bench/run.sh exp2 1m
BENCH_VARIANT=2b BENCH_RATE=50 scripts/bench/run.sh exp2 1m
BENCH_VARIANT=2b BENCH_RATE=100 scripts/bench/run.sh exp2 1m
BENCH_VARIANT=2b BENCH_RATE=200 scripts/bench/run.sh exp2 1m
BENCH_VARIANT=2c scripts/bench/run.sh exp2 1m
node scripts/bench/report-exp2.mjs
```

En PowerShell, establece las variables de entorno antes de cada ejecución, por ejemplo `$env:BENCH_VARIANT='2b'; $env:BENCH_RATE='25'; bash scripts/bench/run.sh exp2 1m`. La variante 2a mantiene 10, 25, 50 y 100 VUs durante 2 minutos cada una y tarda 30 s en cambiar entre niveles; no introduce `sleep`. La 2b acepta tasas enteras de 10 a 200 iteraciones/s durante 2 minutos, con `preAllocatedVUs` igual a la tasa (mínimo 10) y `maxVUs` hasta el doble, limitado a 200 actores sembrados. Se empezó con 25, 50, 100 y 200; para afinar el umbral también se probaron 20, 23 y 24. La 2c explora 10→50→150→300 iteraciones/s, durante un minuto por tramo, con 100 VUs preasignados y un máximo de 200. Cada iteración emite exactamente una petición, por lo que las iteraciones/s son también la tasa ofrecida de peticiones/s. Los resultados incluyen p50/p95/p99, peticiones/s, errores y `dropped_iterations`, y se guardan en `docs/benchmarks/results/exp2/1m/<configuración>/run-<n>/`. El código 99 es normal al buscar la saturación y no descarta la ejecución.

El script genera el informe HTML local y envía métricas a Prometheus. La correlación visual de saturación con PostgreSQL y el contenedor db debe completarse con los dashboards **UrbanPulse Saturation** y **UrbanPulse PostgreSQL**; no atribuyas el cuello de botella a una capa usando solo k6. `report-exp2.mjs` requiere tres repeticiones completas por configuración, selecciona las tres más recientes y regenera el README tabular desde los JSON y `docs/benchmarks/results/exp2/analysis.md`; añade las capturas de Grafana y el diagnóstico en `analysis.md`, no en el README generado.

k6 envía las métricas de la medición al receptor Prometheus remote write del perfil `observability`, con p50, p95 y p99. El receptor de Prometheus está habilitado por Compose. Prometheus conserva esas series junto a las métricas del backend; el dashboard de Grafana **UrbanPulse k6 Run** permite seguir cada ejecución en ese mismo proyecto. Los informes HTML se generan para inspección local, pero Git los ignora; solo se versionan los resúmenes JSON. Los dumps y los datos de fotos tampoco se versionan.

### Experimento 3: pico de incidencias urbanas

`scripts/bench/run.sh exp3 1m` simula con `load-tests/exp3-spike.js` unas lluvias intensas: muchos ciudadanos registran incidencias mientras los operadores consultan el mapa. Son dos escenarios simultáneos durante 8 minutos:

- **Lectores** (`readers`): tasa constante de `GET /api/incidents/map` durante los 8 minutos.
- **Lluvia** (`rain`): registros que empiezan tras 1 minuto, suben en 30 s, se mantienen 2 minutos y bajan en 30 s, concentrados en Campanillas, Churriana y El Palo. Los lectores siguen 4 minutos más, para ver si el servicio se recupera.

Las tasas son `BENCH_READ_RATE` (10 lecturas/s) y `BENCH_REGISTER_RATE` (2 registros/s). Salen del experimento 2: de las 20 peticiones/s que sostuvo sin descartar iteraciones, 12 eran del mapa y 1 de registro. La sesión completa mide además un pico de 40 lecturas/s y 8 registros/s: mantiene la proporción y suma 48 peticiones/s, algo más de la mitad de las 87 que el experimento 2 alcanzó en saturación. El resultado, `exp3/<tamaño>/rate-<lecturas>-<registros>/<repetición>/spike.json`, separa latencia, peticiones y errores por fase (`exp3_<fase>_<operación>_*`, con las fases `before`, `rain_up`, `rain_hold`, `rain_down` y `after`) y `dropped_iterations` por escenario. Al terminar, k6 imprime esa tabla. Los umbrales son los del [DD-001](design-docs/DD-001-segunda-fase.md): p95 de 1 s en el mapa (RQ03) y de 500 ms en el registro (RQ01).

### Experimento 4: volumen de datos

`scripts/bench/run.sh exp4 <1k|10k|100k|1m> [etiqueta]` mide con `load-tests/exp4-data-volume.js` tres operaciones sobre el mismo dump: el mapa con visores aleatorios en tres niveles de zoom (`map`), la lista filtrada por estado, **Categoría** y rango de fechas, primera página (`list`), y la lista recorrida siguiendo `nextCursor` durante 25 páginas (`cursor`). También puede medir la creación de incidencias (`create`), para conocer el coste de un índice en las escrituras; `BENCH_OPERATIONS="map create"` elige las operaciones. Para comparar dos versiones del código, ejecuta cada una desde su propia copia del repositorio, alternándolas, con una etiqueta distinta. Se hacen tres repeticiones por tamaño y etiqueta, y los resultados se guardan en `docs/benchmarks/results/exp4/<tamaño>[-etiqueta]/<repetición>/`. Tras restaurar el dump se ejecuta `VACUUM ANALYZE`: `pg_restore` no recupera las estadísticas del planificador y, sin ellas, los planes no son comparables. El equipo no debe suspenderse durante la medición; el informe rechaza las repeticiones que duran mucho más de lo configurado, y hay que borrarlas y repetirlas.

Junto a cada JSON se guarda `<operación>.index-usage.txt` (`pg_stat_user_indexes` de `Incident`) y `<operación>.pg-stat-statements.txt` (solo con la extensión `pg_stat_statements` instalada). `scripts/bench/explain.sh <tamaño> [etiqueta]` guarda en `<tamaño>[-etiqueta]/explain/` el `EXPLAIN (ANALYZE, BUFFERS)` de cada consulta con los parámetros del script de k6, y `run.sh` lo ejecuta una vez por tamaño y etiqueta. El plan del cursor corresponde a la página 21, o a la última si el tamaño tiene menos. `node scripts/bench/report-exp4.mjs` genera el `README.md` y las gráficas del experimento a partir de los JSON; la respuesta a la pregunta de la práctica se escribe en `answer.md` de esa carpeta. Las estadísticas agregadas no se miden en este experimento.
