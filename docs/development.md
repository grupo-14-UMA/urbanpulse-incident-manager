# Guía de desarrollo

Cómo preparar el entorno, ejecutar el proyecto y probarlo en local. El flujo de trabajo con Git y los roles están en [CONTRIBUTING.md](../CONTRIBUTING.md). Cómo tratan los errores los clientes y la API está en [error-handling.md](error-handling.md).

## Requisitos

- Git
- Docker y Docker Compose
- Java 21 (solo para ejecutar el backend fuera de Docker; el proyecto incluye Maven Wrapper)
- Node.js 20.19+, 22.12+ o 24 LTS, y npm
- La aplicación Expo Go en un móvil
- Para las skills de agente de `.claude/skills/`: GitHub CLI (`gh`) 2.94+ y `jq`; `find-gaps` necesita además Python 3 con PyYAML (`pip install pyyaml` o el paquete `python3-yaml`)

No hace falta instalar PostgreSQL: se ejecuta con Docker Compose.

## Preparar el entorno

```bash
git clone https://github.com/grupo-14-UMA/urbanpulse-incident-manager.git
cd urbanpulse-incident-manager
cp .env.example .env
```

Variables de `.env`:

| Variable | Descripción | Valor por defecto |
| --- | --- | --- |
| `DB_HOST` | Host de la base de datos para el backend | `localhost` |
| `DB_PORT` | Puerto local (`127.0.0.1`) de la base de datos para el backend | `5432` |
| `POSTGRES_DB` | Nombre de la base de datos (compartida con la imagen de Postgres) | `urbanpulse` |
| `POSTGRES_USER` | Usuario de la base de datos (compartido con la imagen de Postgres) | `urbanpulse` |
| `POSTGRES_PASSWORD` | Contraseña de la base de datos (compartida con la imagen de Postgres) | `urbanpulse` |
| `POSTGRES_MONITOR_USER` | Usuario de solo lectura para el exporter de PostgreSQL, miembro de `pg_monitor` | `urbanpulse_monitor` |
| `POSTGRES_MONITOR_PASSWORD` | Contraseña del exporter de PostgreSQL | `urbanpulse_monitor` |
| `AUDIT_POSTGRES_DB` | Base de datos propia de auditoría | `urbanaudit` |
| `AUDIT_MIGRATION_USER` / `AUDIT_MIGRATION_PASSWORD` | Cuenta de Flyway y dueña de la función limitada de particiones | `audit_migrator` / `audit_migrator_dev` |
| `AUDIT_DB_USER` / `AUDIT_DB_PASSWORD` | Cuenta de ejecución de auditoría; solo puede leer e insertar entradas | `audit_service` / `audit_service_dev` |
| `AUDIT_DB_PORT_HOST` | Puerto de la base de auditoría, publicado solo en `127.0.0.1` | `5433` |
| `RABBITMQ_HOST` | Host del broker de eventos para el backend y los servicios de contexto y auditoría ejecutados fuera de Compose | `localhost` |
| `RABBITMQ_USER` | Usuario local del broker de eventos | `urbanpulse` |
| `RABBITMQ_PASSWORD` | Contraseña local del broker de eventos | `urbanpulse` |
| `RABBITMQ_PORT` | Puerto AMQP publicado en `127.0.0.1`, que también usan el backend y el servicio de contexto ejecutados fuera de Compose | `5672` |
| `RABBITMQ_MANAGEMENT_PORT` | Puerto de la interfaz web de RabbitMQ en `127.0.0.1` | `15672` |
| `REDIS_HOST` | Host de la caché para el backend y el servicio de contexto ejecutados fuera de Compose | `localhost` |
| `REDIS_PASSWORD` | Contraseña local de la caché | `urbanpulse` |
| `REDIS_PORT` | Puerto Redis publicado en `127.0.0.1`, que también usan el backend y el servicio de contexto ejecutados fuera de Compose | `6379` |
| `SERVER_PORT` | Puerto HTTP del backend en `127.0.0.1`, solo para desarrollo local | `8080` |
| `MANAGEMENT_SERVER_PORT` | Puerto interno del backend para health, info y métricas; no se publica al host | `8081` |
| `LOG_LEVEL` | Nivel de log del código propio del backend (`TRACE`, `DEBUG`, `INFO`, `WARN`, `ERROR`); ver [logs del backend](observability.md#logs) | `INFO` |
| `CLOUDINARY_URL` | Cuenta de Cloudinary que guarda las fotografías: `cloudinary://<api_key>:<api_secret>@<cloud_name>`. Es un secreto. Sin ella el backend arranca con un aviso, y subir o ver una fotografía responde 503 | Vacío |
| `PHOTO_STORAGE` | `cloudinary`, o `local` para dejar las fotografías en disco sin poder verlas (tests y pruebas de carga) | `cloudinary` |
| `PHOTOS_DIR` | Carpeta de las fotografías con `PHOTO_STORAGE=local` | `./data/photos` |
| `MANAGEMENT_PANEL_ORIGIN` | Origen permitido por CORS; en Compose sigue el puerto del panel, y para Vite se establece a `http://localhost:5173` | Derivado de `MANAGEMENT_PANEL_PORT` |
| `MANAGEMENT_PANEL_PORT` | Puerto publicado a la red para el panel y la API en Docker Compose | `8081` |
| `PROMETHEUS_PORT` | Puerto local (`127.0.0.1`) de Prometheus con el perfil `observability` | `9090` |
| `GRAFANA_PORT` | Puerto local (`127.0.0.1`) de Grafana con el perfil `observability` | `3000` |
| `GRAFANA_ADMIN_USER` | Usuario administrador local de Grafana | `admin` |
| `GRAFANA_ADMIN_PASSWORD` | Contraseña administrador local de Grafana; valor predeterminado solo para desarrollo | `urbanpulse` |
| `JWT_SECRET` | Secreto que firma los tokens de acceso, de al menos 32 bytes. Obligatorio | Valor solo para desarrollo en `.env.example` y Docker Compose |
| `CONTEXT_DB_HOST`, `CONTEXT_DB_PORT` | Host y puerto de la base de datos del servicio de contexto ejecutado fuera de Compose; Compose la publica en ese puerto de `127.0.0.1` | `localhost`, `5434` |
| `CONTEXT_DB_NAME`, `CONTEXT_DB_USER`, `CONTEXT_DB_PASSWORD` | Nombre, usuario y contraseña de esa base de datos | `urbanpulse_context` |
| `CONTEXT_RADIUS_METERS` | Radio en metros en el que un elemento urbano está cerca de una incidencia | `500` |
| `CONTEXT_RETRY_DELAY` | Espera de un evento que falla antes de volver a intentarse. Si la cambias, borra la cola `context.reports.retry` | `30s` |
| `OPENWEATHERMAP_API_KEY` | Clave de la API de OpenWeatherMap, solo para el servicio de contexto. Es un secreto. Sin ella el servicio arranca con un aviso y los contextos no tienen tiempo | Vacío |
| `OPENWEATHERMAP_URL` | URL del proveedor del tiempo. Cámbiala para usar uno simulado o provocar un fallo. El servicio no arranca si no es una URL `http` o `https` válida | `https://api.openweathermap.org` |

El fichero `.env` no se versiona. `./mvnw spring-boot:run` no lo lee: fuera de Docker, el backend usa estos valores por defecto o las variables de entorno de la shell. `JWT_SECRET` no tiene valor por defecto en la aplicación: sin él no arrancan ni el backend ni los servicios de contexto y auditoría. Un despliegue real usa un secreto propio y aleatorio, por ejemplo el resultado de `openssl rand -base64 48`.

## Base de datos y backend

```bash
docker compose up -d --build --wait --wait-timeout 300 # arranca los servicios y espera a que estén listos
docker compose ps         # estado de los servicios
docker compose logs -f    # logs
docker compose down       # detener (los datos se conservan en el volumen)
```

Compose inicia RabbitMQ y Redis junto con las tres bases de datos: la del backend, la del servicio de contexto y la del servicio de auditoría. Sus healthchecks comprueban RabbitMQ y la autenticación de Redis; RabbitMQ conserva los datos en `rabbitmq_data`, y Redis no persiste datos y expulsa claves con `allkeys-lru` al alcanzar 128 MB. Compose espera a que cada base de datos acepte conexiones antes de iniciar su servicio; no espera a RabbitMQ, porque los tres funcionan sin él, ni a Redis, que usan el backend y el servicio de contexto y tampoco es imprescindible. Nginx inicia independientemente del estado del backend y de los servicios opcionales; así el panel carga aunque una API no esté disponible.

El panel queda disponible en `http://localhost:8081` (o en el puerto indicado por `MANAGEMENT_PANEL_PORT`). Nginx sirve la aplicación y enruta las peticiones `/api/` al backend, al servicio de contexto o al de auditoría dentro de Compose. Las rutas de servicios que aún no estén desplegados responden 503 sin impedir que Nginx arranque. Los logs de acceso, en JSON, se consultan con `docker compose logs -f panel`.

Para iniciar Prometheus, Grafana, Loki, Alloy, el exporter de PostgreSQL y cAdvisor, ejecuta `docker compose --profile observability up -d --build --wait`. En ese perfil Prometheus también scrapea las métricas internas de RabbitMQ en el puerto 15692. Prometheus queda en `http://localhost:9090` y Grafana en `http://localhost:3000` (puertos configurables con `PROMETHEUS_PORT` y `GRAFANA_PORT`). Inicia sesión en Grafana con `GRAFANA_ADMIN_USER` y `GRAFANA_ADMIN_PASSWORD` (por defecto `admin` / `urbanpulse`, solo para desarrollo). Grafana carga los datasources Prometheus y Loki y los dashboards versionados de API, saturación, PostgreSQL, k6 y logs. Loki no publica ningún puerto: los logs se miran en el dashboard [UrbanPulse Logs](observability.md#dashboard-de-logs). El backend expone health, info y métricas en su puerto interno 8081 (configurable con `MANAGEMENT_SERVER_PORT`); Compose no publica ese puerto. En el primer inicio de la base, Compose crea el rol de monitorización (miembro de `pg_monitor`) y Flyway crea la extensión `pg_stat_statements` con la migración V9. Si la extensión no está disponible o no hay permiso, la migración continúa y las métricas de consultas no se publican. En Windows, cAdvisor requiere Docker Desktop con WSL2 y puede exponer métricas distintas a Linux. Consulta [observabilidad](observability.md) para las métricas, consultas, dashboards y pruebas de carga reproducibles.

Para ejecutar el backend fuera de Docker con la base de datos en Docker:

```bash
docker compose up -d db
cd src/backend
export JWT_SECRET=dev-only-jwt-secret-change-me-in-any-deployment
export SPRING_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/dev-seed   # cuentas de desarrollo
./mvnw spring-boot:run
```

- Swagger UI del backend ejecutado fuera de Compose: `http://localhost:8080/swagger-ui.html`
- Documento OpenAPI del backend ejecutado fuera de Compose: `http://localhost:8080/v3/api-docs`

Flyway aplica al arrancar el backend las migraciones de `src/backend/src/main/resources/db/migration/`. La migración inicial activa PostGIS, crea las tablas `Incident` y `Category` y carga estas categorías: alumbrado, limpieza, mobiliario urbano, tráfico y semáforos, arbolado y otros. Las siguientes crean `User` y `Role`, cargan los roles `CITIZEN`, `OPERATOR` y `TECHNICIAN` y añaden a `Incident` el ciudadano que la registró; pasan las fechas a `timestamptz`; crean `Attachment` para los metadatos de las fotografías; y crean la tabla `Status` con los seis estados del ciclo de vida y la tabla `StatusChange` con el historial (con su entrada inicial para las incidencias que ya existían), además de añadir a `Incident` la prioridad, su justificación, el técnico asignado y `version` para el bloqueo optimista; `status_id` referencia `Status`. Las migraciones posteriores añaden los índices que respaldan las consultas por fecha, estado, categoría, assignee y prioridad, y el índice GiST parcial `idx_incident_location_open_gist`, que cubre la ubicación de las incidencias abiertas para el mapa. `priority_rank` y `priority_rank_desc` son columnas generadas y almacenadas para ordenar prioridades con y sin prioridad asignada, y mantener las no asignadas al final en ambos sentidos. La migración que añade estas columnas reescribe `Incident` y está separada de la creación de índices; consulta la ventana de mantenimiento en [deployment.md](deployment.md). La siguiente cambia a UUID los identificadores de `User`, `Incident`, `Attachment` y `StatusChange` y vacía esas tablas ([ADR-0024](adr/0024-uuidv7-como-identificador-de-entidades.md)). La V12 crea `UnconfirmedPhoto`, con las fotografías enviadas a Cloudinary que aún no tienen registro ([ADR-0026](adr/0026-fotos-en-cloudinary-con-urls-firmadas.md)). La V13 crea `Report`, pasa a él el autor de cada incidencia y añade `report_count` a `Incident` y `report_id` a `Attachment` ([ADR-0025](adr/0025-reporte-e-incidencia-normalizada.md)); vacía las incidencias, su historial y sus fotografías, que se borran de Cloudinary, y conserva los usuarios. La V14 añade los roles `ADMINISTRATOR` y `AUDITOR`. La V15 crea `OutboxEvent`, con los eventos que se publican en RabbitMQ. La V16 añade a `Incident` la fecha de resolución (`resolved_at`), que toma de `StatusChange` para las ya resueltas, y los índices de los indicadores del dashboard. La ubicación se almacena como `geometry(Point, 4326)`. Las fechas `created_at` y `updated_at` son `timestamptz` con valor por defecto `now()`, así que también las filas insertadas directamente en la base de datos quedan en un instante inequívoco. Las fotografías subidas se guardan en Cloudinary detrás de la interfaz `PhotoStorage`, mientras la tabla `Attachment` conserva sus metadatos y referencias.

La API REST permite registrarse e iniciar sesión, enviar reportes que crean una incidencia o se suman a una cercana (`POST /api/reports`, `GET /api/incidents/nearby`), consultar reportes e incidencias, listar los trabajos abiertos asignados al técnico autenticado, validarlas, rechazarlas, asignarlas, priorizarlas, empezarlas y resolverlas, leer su historial de estados, adjuntar fotografías a un reporte (`POST /api/reports/{id}/photos`) o, el técnico, a una incidencia (`POST /api/incidents/{id}/photos`) y descargarlas (`GET /api/incidents/{id}/photos/{photoId}`), consultar el mapa del área visible (`GET /api/incidents/map`) y los indicadores del dashboard (`GET /api/dashboard/indicators`), listar categorías y listar técnicos. Las rutas, quién puede usar cada una y el formato de la respuesta de autenticación están en la [arquitectura](architecture.md#api). `GET /api/incidents` devuelve páginas de hasta 100 incidencias (20 por defecto), filtradas y ordenadas en el servidor, con `hasMore` y `nextCursor` para continuar mediante comparaciones por tuplas, sin `OFFSET`. Admite filtros de estado, categoría (también `uncategorized=true`), prioridad y rango de fechas, y orden por fecha o prioridad; las incidencias sin prioridad aparecen al final en ambos sentidos. Las fechas son instantes ISO-8601; `createdAfter` incluye el límite y `createdBefore` lo excluye. Los parámetros `west`, `south`, `east` y `north` solo son válidos en `/api/incidents/map`; enviados a la lista producen HTTP 400. El mapa requiere los cuatro límites WGS 84; devuelve como máximo 500 incidencias abiertas (`REPORTED`, `VALIDATED`, `ASSIGNED` o `IN_PROGRESS`) y marca `truncated: true` cuando hay más. Ambos endpoints limitan los resultados por rol: operadores ven todas las incidencias, los ciudadanos solo aquellas en las que tienen un reporte (incluidas las rechazadas en el listado) y los técnicos solo las asignadas. El endpoint de mapa conserva `ST_Intersects` y el índice GiST. Cada reporte admite hasta 3 fotografías, y cada incidencia otras 3 de su técnico, en formato JPEG, PNG o WebP de hasta 5 MB cada una. Los datos inválidos producen HTTP 400 con un mensaje en español; una incidencia inexistente produce HTTP 404; una acción de otro rol o sobre una incidencia ajena, HTTP 403; una acción que el estado no admite o un cambio simultáneo, HTTP 409; subir una fotografía cuando Cloudinary no está disponible, HTTP 503. Lo que el backend escribe en el log, y cómo leerlo, está en los [logs del backend](observability.md#logs). Cada respuesta lleva la cabecera `X-Request-Id`, que identifica la petición en el log. Las operaciones se documentan en Swagger UI.

`GET /api/reports/mine` lista los reportes del ciudadano autenticado y `GET /api/incidents/mine`, sus incidencias, en todos los estados, con 20 resultados por defecto y un máximo de 50 por página. `GET /api/incidents/{id}/history` devuelve los cambios de estado completos en orden cronológico a los usuarios con acceso a ese historial.

### Eventos y RabbitMQ

Un servicio registra un evento con `Outbox.recordEvent(tipo, incidencia, actor, payload)` dentro de la transacción del cambio; fuera de una transacción falla. El backend lo publica en `urbanpulse.events` en el segundo siguiente. Los tipos y sus campos están en [DD-001](design-docs/DD-001-segunda-fase.md#72-interfaces-y-contratos). Nunca llevan nombres, emails ni el texto de un reporte.

RabbitMQ descarta los eventos que no recibe ninguna cola, y el backend lo avisa con `Events without a queue`. El servicio de auditoría recibe todos los tipos y el de contexto, solo `ReportSubmitted` y `ReportSplit`. Para ver los mensajes tal como se publican, abre `http://localhost:15672`, crea una cola y enlázala a `urbanpulse.events` con la clave `#`. El exchange aparece cuando se conecta uno de los dos servicios o, sin ellos, cuando el backend publica el primer evento.

Un evento se puede reenviar mientras se conserva su fila, 7 días desde que se publicó. Los consumidores descartan los repetidos por su `eventId`, así que basta con elegir el periodo:

```bash
docker compose exec db psql -U urbanpulse -d urbanpulse -c \
  "UPDATE \"OutboxEvent\" SET \"published_at\" = NULL WHERE \"published_at\" >= '2027-01-02T10:00:00Z'"
```

### Reprocesar los eventos fallidos de auditoría

Un evento que falla cinco veces pasa a `audit.events.dlq` y deja un log `Event dead-lettered`. Ocurre con un evento defectuoso y también con cualquiera si `db-audit` pasa varios minutos caída. Cuando la causa esté resuelta, devuelve los mensajes a la cola con un *shovel*, que termina al mover los que había:

```bash
docker compose exec rabbitmq rabbitmqctl list_queues name messages   # cuántos hay en audit.events.dlq
docker compose exec rabbitmq rabbitmq-plugins enable rabbitmq_shovel
docker compose exec rabbitmq rabbitmqctl set_parameter shovel audit-dlq \
  '{"src-protocol":"amqp091","src-uri":"amqp://","src-queue":"audit.events.dlq","src-delete-after":"queue-length","dest-protocol":"amqp091","dest-uri":"amqp://","dest-queue":"audit.events"}'
```

Repetirlo es seguro: un evento ya guardado no crea otra entrada, y cada entrada conserva el instante original del evento. Los que sigan siendo defectuosos vuelven a `audit.events.dlq` tras otros cinco intentos.

### Cargar incidencias sintéticas

Para explorar las consultas del backend y el panel con muchos datos, asegúrate de que Docker Desktop o Docker Engine esté en ejecución. Arranca todo el entorno y espera a que el healthcheck de Actuator (`/actuator/health` en el puerto de gestión) indique que el backend está listo; solo alcanza ese estado después de aplicar las migraciones y las cuentas locales de desarrollo:

```bash
docker compose up -d --build --wait --wait-timeout 300
node scripts/generate-synthetic-incidents.mjs 1000000
```

El primer comando arranca también el panel y espera a que PostgreSQL acepte conexiones TCP, a que el backend esté saludable y a que el panel arranque. La comprobación HTTP del backend solo responde después de que Spring Boot termine de aplicar las migraciones; si Compose agota el tiempo o informa de un servicio no saludable, revisa `docker compose ps` y `docker compose logs db backend` y no ejecutes la carga todavía.

El número se puede cambiar entre 1 y 5.000.000 por ejecución. Las fechas son relativas al momento de la carga; un segundo argumento opcional fija otro instante de referencia (por ejemplo `2027-01-01T00:00:00Z`), y con el mismo número, el mismo instante y las mismas cuentas de partida se obtienen los mismos datos. El comando informa el tiempo total de la carga en segundos. Inserta incidencias en barrios de Málaga, categorías opcionales, fechas, prioridades, cuentas ciudadanas sintéticas, un reporte por incidencia y entre uno y cuatro más, de otros vecinos, en una de cada once, el instante de resolución de las resueltas, técnicos asignados y el historial coherente de transiciones. Los títulos se eligen según la categoría; las incidencias sin categoría usan un título genérico. Los lotes de cada ciudadano recorren los distintos estados del ciclo de vida, así que la cuenta recomendada sirve para comprobar incidencias más allá de `REPORTED`. No genera fotografías. Puedes iniciar sesión como el primer ciudadano sintético con `ciudadano.sintetico.000001@urbanpulse.test` y la contraseña `urbanpulse-dev` para consultar sus incidencias desde la aplicación móvil. Las cuentas sintéticas usan el mismo hash de contraseña que las cuentas locales de desarrollo.

Para comprobar los clientes con el conjunto cargado, abre el panel en `http://localhost:8081`, inicia sesión como `operador@urbanpulse.test` / `urbanpulse-dev` y revisa el mapa y la lista de incidencias, incluida la navegación a la página siguiente. En la aplicación móvil, inicia sesión con el ciudadano sintético indicado arriba y comprueba el mapa, una incidencia propia y su detalle. La carga es acumulativa; ambos clientes consultan las mismas incidencias mediante los endpoints acotados de mapa y listado.

La operación es explícita y acumulativa: no se ejecuta al arrancar la aplicación ni borra datos existentes; repetirla añade otro lote. La generación corre en PostgreSQL con SQL por lotes para evitar crear entidades JPA una por una ([ADR-0021](adr/0021-carga-sintetica-por-lotes-con-postgresql.md)). La [línea base de un millón de filas](benchmarks/synthetic-incident-load.md) registra una medición reproducible del tiempo de carga y el entorno utilizado.

### Autenticación y cuentas de desarrollo

Todas las rutas de `/api/**` salvo el registro y el inicio de sesión necesitan el token en la cabecera `Authorization: Bearer <token>`. Sin token válido responden 401; si el rol no tiene permiso, 403. Un ciudadano crea su cuenta con `POST /api/auth/register`. En Swagger UI, inicia sesión con `POST /api/auth/login`, copia `token` y pégalo en «Authorize».

Docker Compose y las pruebas activan además la ubicación de Flyway `db/dev-seed`, que crea estas cuentas de personal. Todas tienen la contraseña `urbanpulse-dev`:

| Email | Nombre | Rol |
| --- | --- | --- |
| `operador@urbanpulse.test` | Olga Operadora | Operador |
| `tecnico1@urbanpulse.test` | Lucía Martín | Técnico |
| `tecnico2@urbanpulse.test` | Javier Ruiz | Técnico |
| `administrador@urbanpulse.test` | Adela Administradora | Administrador |
| `auditor@urbanpulse.test` | Aurora Auditora | Auditor |

Un despliegue real no activa `db/dev-seed`, así que estas cuentas no existen en él; allí las cuentas de personal se crean a mano.

```bash
curl -s -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"operador@urbanpulse.test","password":"urbanpulse-dev"}'
```

## Servicio de contexto

Docker Compose lo arranca con el resto. No publica su puerto: se usa a través de Nginx, con Swagger UI en `http://localhost:8081/swagger/context/`, que acepta el token de un operador obtenido del backend. Al arrancar descarga los conjuntos del portal de datos abiertos; sin conexión queda `healthy`, pero sin datos hasta la recarga de la noche o el siguiente reinicio.

Para probarlo, registra una incidencia como ciudadano. El comando crea una cuenta, envía un reporte en el centro de Málaga y muestra el `incidentId`:

```bash
TOKEN=$(curl -s http://localhost:8081/api/auth/register -H 'Content-Type: application/json' \
  -d "{\"name\":\"Prueba\",\"email\":\"prueba-$(date +%s)@urbanpulse.test\",\"password\":\"urbanpulse-dev\"}" | jq -r .token)
curl -s http://localhost:8081/api/reports -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"title":"Farola fundida","description":"No se enciende.","latitude":36.7213,"longitude":-4.4214}' | jq -r .incidentId
```

En un par de segundos, el resultado se consulta en `GET /api/context/incidents/{incidentId}` con el token de un operador.

Para que los contextos tengan el tiempo, crea una cuenta gratuita en [OpenWeather](https://openweathermap.org/), copia su clave en `OPENWEATHERMAP_API_KEY` del fichero `.env` y ejecuta `docker compose up -d context`. Una clave nueva puede tardar un par de horas en activarse; hasta entonces los logs muestran `Weather request failed` con `http_401`. El plan gratuito permite 60 llamadas por minuto. La caché agrupa los reportes de una misma celda, pero un pico repartido por muchas celdas puede agotar ese cupo: los reintentos duran unos 30 s y los contextos que no consiguen el tiempo quedan `PARTIAL` definitivamente.

Para ejecutarlo fuera de Docker con su base de datos, RabbitMQ y Redis en Docker:

```bash
docker compose stop context   # si no, los dos se reparten los eventos de la cola
docker compose up -d --wait db-context rabbitmq redis
cd src/context-service
export JWT_SECRET=dev-only-jwt-secret-change-me-in-any-deployment
SERVER_PORT=8090 MANAGEMENT_SERVER_PORT=8091 ./mvnw spring-boot:run
```

Los puertos 8090 y 8091 evitan el choque con el backend y el panel. Swagger UI queda en `http://localhost:8090/swagger-ui.html`. Sin RabbitMQ funciona todo menos el cálculo de contextos nuevos.

Usa un JDK 21 de Eclipse Temurin, como el de la imagen de Docker. El certificado del portal lo firma la FNMT, y algunos JDK, como el de Oracle, no incluyen esa autoridad: la recarga falla entonces con `SSLHandshakeException`.

## Servicio de auditoría

Docker Compose lo arranca con el resto. No publica su puerto: se usa a través de Nginx, con Swagger UI en `http://localhost:8081/swagger/audit/`, que acepta el token de un auditor o un administrador obtenido del backend. Las rutas están en la [arquitectura](architecture.md).

Para ejecutarlo fuera de Docker con su base de datos y RabbitMQ en Docker:

```bash
docker compose stop audit   # si no, los dos se reparten los eventos de la cola
docker compose up -d --wait db-audit rabbitmq
cd src/audit-service
export JWT_SECRET=dev-only-jwt-secret-change-me-in-any-deployment
./mvnw spring-boot:run -Dspring-boot.run.arguments="--server.port=8092 --management.server.port=8093"
```

Flyway aplica las migraciones con `AUDIT_MIGRATION_USER`; la aplicación se conecta con `AUDIT_DB_USER`, que puede leer e insertar entradas, pero no cambiarlas, borrarlas ni crear tablas. Las particiones las crea una función de la base de datos que pertenece al usuario de las migraciones. Si un mes falla, queda un log `ERROR` con ese mes y los demás se crean igualmente.

## Aplicación móvil

La app es un proyecto Expo (JavaScript, expo-router) en `src/frontend`. Se abre en el móvil con Expo Go, sin compilar código nativo.

```bash
cd src/frontend
npm install
cp .env.example .env    # y edita la IP, ver más abajo
npx expo start
```

Escanea el código QR con Expo Go (en iPhone, con la cámara). El móvil y el portátil deben estar en la misma red. Tras iniciar sesión, la app abre un mapa de OpenStreetMap (teselas de `tile.openstreetmap.de`) centrado en Málaga y solicita solo tus incidencias del área visible. Al terminar un movimiento o cambio de zoom, espera brevemente y consulta el nuevo rectángulo; si hay más de 500 resultados, indica que acerques el mapa. Al tocar un marcador aparece un resumen y al tocarlo se abre el detalle, que descarga cada fotografía con la sesión autenticada, la guarda temporalmente en la caché del teléfono y la muestra con el componente `Image` nativo de React Native; si falla la descarga o la visualización, ofrece reintentar y elimina el archivo temporal al cerrar el detalle. Desde el detalle también puedes añadir fotos a una incidencia existente. El botón «Nueva incidencia» abre el formulario para registrar una con ubicación y hasta 3 fotografías desde la cámara o la galería. La app pide los permisos necesarios, muestra una vista previa, reduce las fotos a menos de 5 MB y permite quitarlas antes de enviar; también se puede registrar sin fotos.

Desde el mapa, «Mis incidencias» abre los reportes del ciudadano, incluidas las incidencias rechazadas y resueltas. La pantalla pide páginas de 20 con «Cargar más incidencias» y actualiza la primera página al volver del detalle. Si falla una actualización o la carga de otra página, conserva las tarjetas y permite reintentar los fallos temporales. El detalle muestra el historial cronológico con el motivo de rechazo o la nota de resolución cuando corresponde.

La app consume el backend para cargar las incidencias propias y categorías, consultar detalles y registrar incidencias. Arranca Docker Compose antes de iniciar Expo y configura `EXPO_PUBLIC_API_URL` en `src/frontend/.env` con una dirección alcanzable desde el móvil. Las lecturas pasan por `src/frontend/src/api.js`, que clasifica los errores, registra solo información técnica en consola y reintenta los fallos transitorios según `docs/error-handling.md`. La app reduce y convierte las fotos con `expo-image-manipulator`, comprueba que no superen 5 MB y las envía como archivos multipart con `File` de Expo FileSystem y `fetch` de `expo/fetch`; el cliente descarga las fotografías guardadas con la sesión autenticada, las copia temporalmente a la caché del teléfono y el componente `Image` nativo de React Native las muestra desde ese archivo local. Si una subida falla, conserva la selección para reintentar. La pantalla del mapa consulta solo el área visible, conserva los marcadores durante una recarga fallida y ofrece «Reintentar»; el detalle y las categorías del formulario comparten el mismo comportamiento. El formulario avisa si no puede obtener la localización y permite marcarla en el mapa.

Al abrirla, la aplicación muestra el inicio de sesión. Desde «Crear cuenta» se registra un ciudadano y se entra directamente al mapa. También se pueden usar las cuentas de desarrollo indicadas arriba: el técnico ve primero «Mis trabajos», con trabajos abiertos asignados o un mensaje si no tiene ninguno; debajo están «Mi resumen» y «Cerrar sesión». Desde el detalle puede empezar un trabajo o resolverlo con una nota y fotografías opcionales; un operador recibe el aviso de que debe usar el panel de gestión desde un ordenador. «Cerrar sesión» borra la sesión del teléfono.

En «Mi resumen», las incidencias asignadas, en curso, resueltas este mes y el tiempo medio de resolución se consultan en la API con la identidad del técnico autenticado. El filtro de estado afecta solo a los marcadores del mapa; el de prioridad filtra el mapa y las cifras. Si no tiene trabajos, los recuentos muestran cero, la media de resolución muestra «—» y el mapa queda vacío. Si hay más trabajos de los que devuelve la API para el área visible, la pantalla pide acercar el mapa. Si falla una recarga, se conservan las cifras y los marcadores anteriores del mismo filtro y, si el error se puede reintentar, aparece «Reintentar». Para probar la pantalla, registra una incidencia y asígnala a `tecnico1@urbanpulse.test`.

El token y los datos básicos del usuario se guardan con el almacenamiento seguro del dispositivo. Cada reapertura intenta renovarlo con `POST /api/auth/refresh`; si ya no es válido, se borra y se muestra «Tu sesión ha caducado. Vuelve a iniciar sesión.». La aplicación nunca escribe tokens, contraseñas ni datos personales en la consola. Para ciudadanos, el backend limita el mapa, el detalle y la descarga de fotos a las incidencias que hayan registrado. El mapa del técnico muestra únicamente las incidencias abiertas que tiene asignadas; el detalle y la descarga de fotos se limitan a las que tiene asignadas, también una vez resueltas.

En redes que aíslan a los dispositivos entre sí, como eduroam, el móvil no llega al portátil y Expo Go muestra «Something went wrong». En ese caso arranca con túnel (la primera vez pide instalar `@expo/ngrok`) o conecta el portátil al punto de acceso del móvil:

```bash
npx expo start --tunnel
```

### URL del backend

La app lee la URL base del backend de la variable `EXPO_PUBLIC_API_URL`, definida en `src/frontend/.env`. Expo CLI solo carga los `.env` de la carpeta del proyecto Expo, así que este fichero es distinto del `.env` de la raíz (que usa Docker Compose). `src/frontend/.env` no se versiona; `src/frontend/.env.example` muestra el formato:

```bash
EXPO_PUBLIC_API_URL=http://192.168.1.20:8081
```

La URL apunta al Nginx del panel, que es el punto de entrada para la app y el panel. El móvil no puede acceder al `localhost` del portátil, así que usa la IP del portátil y el puerto `MANAGEMENT_PANEL_PORT` (8081 por defecto). El backend y PostgreSQL solo publican sus puertos en `127.0.0.1`. Si falta la variable, la app muestra un aviso en la consola de `npx expo start`. Tras cambiar `.env`, reinicia `npx expo start`.

Para obtener la IP local del portátil (suele empezar por `192.168.` o `10.`):

- **Linux**: `hostname -I` (la primera dirección) o `ip -4 addr show`.
- **macOS**: `ipconfig getifaddr en0` (Wi-Fi; prueba `en1` si no devuelve nada).
- **Windows**: `ipconfig` y busca «Dirección IPv4» (o «IPv4 Address») del adaptador Wi-Fi o Ethernet.

## Panel de gestión web

Para usar el panel ya compilado en Docker, arranca el entorno con `docker compose up -d --build` y abre `http://localhost:8081`. En este modo el navegador llama a `/api` en el mismo origen; Nginx reenvía las solicitudes al servicio correspondiente. La app móvil también usa ese Nginx, desde la IP del portátil en la red local.

Para desarrollar el panel con Vite, ejecuta:

```bash
cd src/management-panel
npm ci
cp .env.example .env
npm run dev
```

En Windows PowerShell, usa `Copy-Item .env.example .env` en lugar de `cp`. Vite muestra la dirección local al arrancar (por defecto `http://localhost:5173`). El panel pide iniciar sesión antes de mostrar sus pantallas. Usa la cuenta de Operador de desarrollo de la tabla anterior (`operador@urbanpulse.test` / `urbanpulse-dev`). La página inicial muestra el mapa de OpenStreetMap centrado en Málaga, con marcadores agrupados y datos cargados desde la API para el área visible. La consulta se repite al terminar un movimiento o cambio de zoom; si la API limita la respuesta a 500, el mapa indica que se acerque.

La ruta «Incidencias» consulta el listado del backend y solicita seis filas por cursor. Los filtros de estado, categoría (incluidas las incidencias sin categoría), prioridad y fechas y la ordenación por fecha o prioridad se calculan en el servidor; el panel muestra si hay una página siguiente sin solicitar el recuento completo de la tabla. También aparecen incidencias rechazadas y resueltas. El mapa permite filtrar por categoría y conserva la consulta acotada al área visible. El detalle muestra los datos del backend, la ubicación, hasta tres fotos adjuntas y los cinco cambios de estado más recientes. Según el estado, el operador puede validar o rechazar incidencias registradas, asignar incidencias validadas a un técnico y cambiar la prioridad de incidencias en gestión. El motivo del rechazo es obligatorio; ante un HTTP 409, el panel muestra el mensaje de la API cuando está disponible y recomienda recargar la incidencia.

En Docker Compose, el navegador llama a `/api` en el mismo origen y Nginx enruta esas solicitudes al servicio correspondiente. Con Vite, `VITE_API_URL` en `src/management-panel/.env` apunta por defecto a `http://localhost:8081`, el Nginx del Compose; así ambos clientes usan el mismo punto de entrada. El backend permite peticiones del origen indicado por `MANAGEMENT_PANEL_ORIGIN` solo en `/api/**`: para Vite, establece `MANAGEMENT_PANEL_ORIGIN=http://localhost:5173` en el `.env` de la raíz y recrea el backend con `docker compose up -d --force-recreate backend`; para Docker Compose, el origen predeterminado es `http://localhost:8081`.

### Lint

```bash
cd src/frontend
npm run lint
```

### Pruebas de la aplicación móvil

El cliente móvil usa Jest con `jest-expo`. Las pruebas del cliente HTTP y del flujo de selección/subida de fotos están en `src/frontend/src/api.test.js` y `src/frontend/src/incidentPhotos.test.js`; simulan `fetch` y el selector de imágenes, por lo que no necesitan el backend ni un dispositivo.

```bash
cd src/frontend
npm test
```

Para ejecutar Jest continuamente mientras se editan las pruebas:

```bash
npm test -- --watch
```

La versión web de la aplicación móvil Expo no funciona porque `react-native-maps` no la soporta; el panel web es un proyecto Vite independiente.

## Pruebas

```bash
cd src/backend
./mvnw test      # pruebas
./mvnw verify    # compilación, pruebas y comprobaciones configuradas
```

Las pruebas arrancan la aplicación contra un contenedor `postgis/postgis` con Testcontainers, las del outbox además contra uno de RabbitMQ y las de los indicadores contra uno de Redis, así que solo necesitan Docker en marcha, no servicios locales. En las pruebas el publicador de eventos no se ejecuta solo: así no envían eventos al RabbitMQ de un Compose local. `src/backend/src/test/resources/config/application.yaml` les da su propio `JWT_SECRET` y activa las cuentas de desarrollo.

Las pruebas del servicio de contexto se ejecutan igual desde `src/context-service`. Usan un PostGIS, un RabbitMQ y un Redis de Testcontainers, y un portal y un OpenWeatherMap simulados, así que no necesitan red.

Las del servicio de auditoría, desde `src/audit-service`, usan un PostgreSQL y un RabbitMQ de Testcontainers.

La comprobación de planes del listado es optativa porque inserta un millón de incidencias sintéticas y crea índices; `./mvnw verify` la omite por defecto. Desde `src/backend`, ejecútala con:

```bash
./mvnw -Durbanpulse.performance-tests=true -Dtest=IncidentListQueryPlanTests test
```

La prueba informa de los tiempos del SELECT del endpoint con índices ausentes y presentes, valida el plan en lugar de depender de una comparación de relojes y ejecuta `EXPLAIN (ANALYZE, BUFFERS)` sobre cursores por fecha y prioridad y filtros por estado, categoría y técnico. La prueba normal del backend cubre permisos por rol, filtros, cursores, orden y filtros del endpoint de mapa, y comprueba con el SQL real y un plan genérico que el mapa de cada rol usa su índice parcial. La decisión está documentada en el [ADR-0020](adr/0020-paginacion-filtros-e-indices-de-incidencias.md).

`ReportQueryPlanTests` comprueba en cada `verify`, sobre 20 000 incidencias sintéticas y una con 2 000 reportes, que el SQL real de los reportes de un ciudadano, los de una incidencia, las incidencias cercanas, el listado de un ciudadano con un solo reporte y las fotografías que ve un ciudadano usa su índice. `DashboardQueryPlanTests` comprueba lo mismo de los indicadores del operador y del técnico, con el contador de usos de cada índice. `IndicatorsCacheTests` mide la espera con un Redis que acepta conexiones y no responde.

### Prueba de resiliencia

```bash
node scripts/resilience.mjs                 # todos los casos
node scripts/resilience.mjs audit rabbitmq  # solo algunos
```

Para cada dependencia, una a una y con carga, comprueba que el sistema se degrada como está diseñado y se recupera sin perder nada. Necesita Node.js 22 y Docker, y no se ejecuta en CI. Usa su propio proyecto de Compose (`urbanpulse-resilience`), sus puertos y los valores de `.env.example`, y simula OpenWeatherMap y Cloudinary, así que no toca los datos ni las cuentas del entorno de desarrollo. Los casos, las opciones y los resultados están en [el informe](benchmarks/resilience.md).
