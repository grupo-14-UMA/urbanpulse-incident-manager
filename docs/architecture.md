# Arquitectura

Este documento describe la arquitectura de UrbanPulse siguiendo el modelo C4. Distingue los componentes implementados de los previstos según los requisitos y las decisiones de arquitectura registradas en [docs/adr/](adr/).

## Visión general

UrbanPulse es una plataforma para registrar, gestionar y analizar incidencias urbanas en Málaga. Tiene dos clientes: una aplicación móvil React Native con Expo para el ciudadano y el técnico, y un panel de gestión web con React para el operador, el administrador, el auditor y el analista. Ambos usan un backend monolítico modular con Java 21 y Spring Boot 4, y PostgreSQL con PostGIS. Otros dos servicios tienen su propia base de datos: el de contexto guarda los elementos urbanos cercanos a cada incidencia y el tiempo que hacía, y el de auditoría, un registro inmutable de todos los eventos. Docker Compose proporciona el entorno local con las bases de datos, RabbitMQ y Redis, además del backend, los servicios de contexto y auditoría y el panel web. El backend registra un evento por cada cambio de una incidencia o un reporte y lo publica en RabbitMQ a través de un *outbox* transaccional; el servicio de contexto consume los de reportes y el de auditoría, todos. Redis es la caché de los indicadores del dashboard y del tiempo. La aplicación móvil consume la API para mostrar, consultar y registrar incidencias. El panel ofrece un mapa y una lista de incidencias conectados con la API.

## Nivel 1: Contexto del sistema

El sistema conecta a la ciudadanía y, en fases posteriores, al personal municipal con una plataforma central. El ciudadano y el técnico trabajan en la calle con la aplicación móvil; el operador, el administrador, el auditor y el analista trabajan desde el panel de gestión web ([ADR-0014](adr/0014-aplicacion-movil-y-panel-de-gestion-web.md)). Los dos clientes muestran cartografía de OpenStreetMap. Las fuentes externas de contexto enriquecen las incidencias después de registrarlas, así que no impiden el registro si no están disponibles.

```mermaid
flowchart LR
    citizen[Ciudadano]
    technician[Técnico]
    staff[Personal de gestión<br/>Operador · Administrador · Auditor · Analista]
    urbanpulse[UrbanPulse<br/>Registro y gestión de incidencias]

    osm[OpenStreetMap<br/>Teselas cartográficas]
    openData[Datos abiertos del Ayuntamiento<br/>Contexto urbano]
    weather[OpenWeatherMap<br/>Meteorología]
    ai[Gemini / ChatGPT<br/>Asistencia inteligente]

    citizen -->|Registra y consulta incidencias<br/>aplicación móvil| urbanpulse
    technician -->|Resuelve trabajos asignados<br/>aplicación móvil · prevista| urbanpulse
    staff -->|Panel web con mapa por área visible<br/>gestión funcional prevista| urbanpulse
    urbanpulse -->|Solicita teselas| osm
    urbanpulse -->|Recarga conjuntos de datos| openData
    urbanpulse -->|Pide el tiempo actual| weather
    urbanpulse -.->|Asistencia futura| ai
```

### Actores

| Actor | Responsabilidades | Cliente |
| --- | --- | --- |
| Ciudadano | Registra incidencias, proporciona su ubicación y consulta su estado. | Aplicación móvil |
| Técnico | Actualiza el progreso y documenta la resolución de los trabajos asignados. | Aplicación móvil |
| Operador municipal | Valida, rechaza, prioriza y asigna incidencias. | Panel de gestión |
| Administrador | Gestiona usuarios, permisos, categorías, departamentos y fuentes externas, y consulta el registro de auditoría. | Panel de gestión |
| Auditor | Consulta y analiza el registro de auditoría. | Panel de gestión |
| Analista | Consulta indicadores, patrones territoriales y resultados de análisis. | Panel de gestión |

La aplicación móvil implementada autentica al usuario, renueva su sesión al abrirse y guarda el token con el almacenamiento seguro del dispositivo. Un ciudadano autenticado puede ver en el mapa solo las incidencias que ha registrado dentro del área visible, consultar su detalle, añadir fotografías, registrar nuevas y seguir en «Mis incidencias» todas las que ha registrado, incluidas las rechazadas y resueltas, avanzando por páginas acotadas; el detalle muestra el historial completo de cambios de estado, con el motivo del rechazo y la nota de resolución. El técnico abre «Mis trabajos», donde ve la lista paginada de sus trabajos abiertos asignados o un mensaje si no tiene ninguno, y desde el botón «Mi resumen» abre sus indicadores y el mapa acotado de trabajos. El filtro de prioridad afecta al mapa y a las cifras; el filtro de estado afecta solo al mapa. Los indicadores combinan una consulta sin fechas para los estados asignados y en curso con otra del mes actual para las resueltas y su tiempo medio. Desde la lista o el mapa abre el detalle, empieza el trabajo, lo resuelve con una nota y añade fotografías opcionales. Un operador recibe la indicación de usar el panel de gestión desde un ordenador. El panel web permite iniciar sesión a operadores, conserva y renueva la sesión, y elimina el token al cerrar sesión. Su mapa carga y filtra por categoría las incidencias del área visible; el listado consulta el backend con filtros por estado, categoría (incluidas las incidencias sin categoría), prioridad y fecha, permite ordenar por fecha o prioridad y avanzar mediante cursores. El detalle muestra datos reales, fotografías e historial y permite las acciones de gestión correspondientes al estado.

### Sistemas externos

| Sistema | Uso | Estado |
| --- | --- | --- |
| OpenStreetMap, mediante teselas de `tile.openstreetmap.de` en móvil y el servicio estándar de teselas en web | Cartografía de la aplicación móvil y del panel de gestión, con atribución a OpenStreetMap | Usado por la aplicación móvil y el panel web |
| Datos abiertos del Ayuntamiento de Málaga | Contenedores de ropa y de aceite usados y cortes de tráfico, con licencia CC BY-SA 4.0 | Usado por el servicio de contexto ([ADR-0008](adr/0008-datos-abiertos-del-ayuntamiento-de-malaga.md), [ADR-0027](adr/0027-contexto-como-instantanea-por-incidencia.md)) |
| OpenWeatherMap | Tiempo en la zona de una incidencia cuando se registró, con atribución a OpenWeather (licencia ODbL) | Usado por el servicio de contexto ([ADR-0009](adr/0009-openweathermap-para-meteorologia.md), [ADR-0027](adr/0027-contexto-como-instantanea-por-incidencia.md)) |
| Gemini / ChatGPT | Asistencia inteligente y análisis | Aceptado ([ADR-0010](adr/0010-gemini-y-chatgpt-como-ia-principal.md)) |

Los dos clientes deben mostrar la atribución cartográfica correspondiente. Las coordenadas de una incidencia deberán poder obtenerse del GPS o de la selección en el mapa sin depender de que el proveedor de teselas esté disponible ([ADR-0004](adr/0004-openstreetmap-como-fuente-de-mapas.md)).

## Nivel 2: Contenedores

```mermaid
flowchart LR
    citizen[Ciudadano]
    technician[Técnico]
    staff[Operador · Administrador · Auditor · Analista]

    subgraph system[UrbanPulse]
        mobile[Aplicación móvil<br/>React Native · Expo]
        web[Panel de gestión<br/>React · Vite · Leaflet]
        gateway[Gateway y panel<br/>Nginx]
        api[Backend API<br/>Java 21 · Spring Boot 4]
        db[(Base de datos<br/>PostgreSQL · PostGIS)]
        audit[Servicio de auditoría<br/>Java 21 · Spring Boot 4]
        auditdb[(Base de datos de auditoría<br/>PostgreSQL)]
        ctx[Servicio de contexto<br/>Java 21 · Spring Boot 4]
        dbctx[(Base de datos de contexto<br/>PostgreSQL · PostGIS)]
        broker[(Broker de eventos<br/>RabbitMQ)]
        cache[(Caché<br/>Redis)]
    end

    photos[(Fotografías<br/>Cloudinary)]
    osm[Teselas OpenStreetMap]
    openData[Datos abiertos<br/>Ayuntamiento de Málaga]
    weather[OpenWeatherMap<br/>Meteorología]
    data[Fuentes previstas<br/>IA]

    citizen --> mobile
    technician -.-> mobile
    staff --> web
    mobile -->|HTTP / JSON / Multipart<br/>EXPO_PUBLIC_API_URL| gateway
    web -->|HTTP / JSON · mismo origen| gateway
    gateway -->|/api/ · /swagger/incidents/| api
    api -->|JDBC| db
    api -->|Eventos · AMQP| broker
    broker -->|Todos los eventos · AMQP| audit
    audit -->|JDBC| auditdb
    api -->|Indicadores · 60 s| cache
    api -->|Subida · PhotoStorage| photos
    mobile -->|Descarga · URL firmada| photos
    web -->|Descarga · URL firmada| photos
    mobile -->|Teselas raster| osm
    web -->|Teselas raster| osm
    gateway -->|/api/context/ · /swagger/context/| ctx
    broker -.->|ReportSubmitted · ReportSplit| ctx
    ctx -->|JDBC| dbctx
    ctx -->|Recarga periódica| openData
    ctx -->|Tiempo · 30 min| cache
    ctx -->|Tiempo actual| weather
    api -.->|Integraciones futuras| data
```

| Contenedor | Tecnología | Responsabilidad y estado |
| --- | --- | --- |
| Aplicación móvil | React Native, Expo, `expo-router`, `react-native-maps`, `expo-location`, `expo-image-picker`, `expo-image`, `expo-image-manipulator` | Implementa el registro de ciudadanos y el inicio de sesión con cualquier cuenta. El ciudadano consulta el mapa dentro del área visible, registra incidencias, adjunta fotografías y sigue sus incidencias. El técnico consulta «Mis trabajos», la lista paginada de sus trabajos abiertos asignados, y «Mi resumen», que muestra sus indicadores y un mapa acotado de trabajos abiertos con filtros de estado y prioridad. El detalle y el formulario permiten adjuntar hasta tres fotos de cámara o galería; la app las convierte a JPEG, reduce su resolución y verifica el límite del servidor. El detalle pide cada foto con la sesión autenticada y sigue la redirección a Cloudinary sin enviarle el token; guarda las fotos temporalmente en la caché y las muestra con el componente nativo `Image`, con opción de reintentar si falla la descarga. Las llamadas REST se centralizan en `src/api.js`, y `EXPO_PUBLIC_API_URL` configura la URL de Nginx. |
| Panel de gestión y gateway | React, Vite, React Router, `react-leaflet`, Nginx | Cliente web del operador ([ADR-0015](adr/0015-react-vite-y-leaflet-para-panel-de-gestion.md)) y punto de entrada de la app móvil y del panel ([ADR-0022](adr/0022-servicios-de-incidencias-contexto-y-auditoria.md)). Sirve el panel y enruta `/api/context/` al servicio de contexto, `/api/audit/` al de auditoría y el resto de `/api/` al backend. Las URLs se configuran con `BACKEND_URL`, `CONTEXT_URL` y `AUDIT_URL`; Nginx vuelve a resolver las direcciones DNS de Compose para seguir recreaciones de contenedor. Los servicios no disponibles devuelven HTTP 503 con `ApiErrorResponse`. Las Swagger UI se publican bajo `/swagger/incidents/`, `/swagger/context/` y `/swagger/audit/`. El panel ofrece inicio de sesión con `POST /api/auth/login`, protege sus rutas y permite el acceso a cuentas con rol `OPERATOR`. Conserva el token en el almacenamiento local del navegador, lo renueva al abrir el panel y lo elimina al cerrar sesión. El mapa consulta por área visible, filtra por categoría, agrupa los marcadores y avisa si la API limita los resultados a 500. El listado pide páginas por cursor al backend y aplica filtros y ordenación en servidor. El listado identifica cada incidencia con los últimos 8 caracteres de su UUID y el detalle lo muestra entero. El detalle muestra datos reales, fotos e historial y permite validar, rechazar, priorizar y asignar técnicos según el estado; la lista de asignación está limitada a 200 técnicos. `VITE_API_URL` queda vacío para usar el mismo origen. |
| Backend | Java 21, Spring Boot 4, Spring Security, Maven | Monolito modular. Expone registro e inicio de sesión, usuarios y técnicos, categorías, envío y consulta de reportes, búsqueda de incidencias cercanas para sumarse a una ([ADR-0025](adr/0025-reporte-e-incidencia-normalizada.md)), listado de incidencias filtrado con cursores, el listado paginado «Mis incidencias» del ciudadano, gestión del ciclo de vida, subida y descarga de fotografías e indicadores del dashboard. El endpoint de mapa usa `ST_Intersects` y el índice GiST de `Incident.location`; requiere límites del área visible y devuelve hasta 500 incidencias abiertas, con `truncated` para indicar si hay más. El listado devuelve hasta 100 resultados y filtra por estado, categoría, prioridad y fecha. Operadores ven todas; ciudadanos, aquellas en las que tienen un reporte; técnicos, las asignadas, tanto en la lista como en el mapa. Índices de fecha, estado, categoría, assignee y prioridad respaldan accesos y ordenaciones; los cursores comparan tuplas alineadas con estos índices. Las columnas generadas almacenadas mantienen al final las incidencias sin prioridad en ambos sentidos de ordenación. Las fotografías se gestionan mediante `PhotoStorage` ([ADR-0026](adr/0026-fotos-en-cloudinary-con-urls-firmadas.md)); el ciclo de vida está en el [ADR-0019](adr/0019-ciclo-de-vida-de-la-incidencia.md). |
| Servicio de auditoría | Java 21, Spring Boot 4, Spring Security, JDBC, Flyway | Consume todos los eventos de `urbanpulse.events` por la cola `audit.events` y guarda una entrada inmutable por evento, también de los tipos que no conoce ([ADR-0022](adr/0022-servicios-de-incidencias-contexto-y-auditoria.md)). Un evento repetido no crea otra entrada, y uno que falla cinco veces pasa a `audit.events.dlq`. Ofrece el registro filtrable y la cronología de una incidencia. Su base de datos particiona `audit_entry` por mes: el servicio crea la partición del mes y las de los tres siguientes al arrancar, antes de empezar a consumir, y cada día. Índices por incidencia, actor, rol y tipo respaldan los filtros. La cuenta con la que se ejecuta solo puede leer e insertar. |
| Base de datos de auditoría | PostgreSQL | Guarda las entradas de auditoría, particionadas por mes. |
| Base de datos | PostgreSQL con PostGIS | Docker Compose utiliza `postgis/postgis`. Flyway crea `Incident`, `Report`, `Attachment`, `UnconfirmedPhoto`, `OutboxEvent`, `Category`, `User`, `Role`, `Status` y `StatusChange`, incluida la ubicación espacial, los roles, los estados y la relación de cada reporte con su incidencia y con el ciudadano que lo envió. |
| Broker de eventos | RabbitMQ | Docker Compose conserva sus datos en el volumen `rabbitmq_data` y habilita la interfaz de gestión y el endpoint de métricas Prometheus. El backend publica los eventos en el *topic exchange* `urbanpulse.events`, con el tipo como clave de enrutado; cada consumidor declara su cola ([ADR-0023](adr/0023-eventos-con-rabbitmq-y-outbox-transaccional.md)). Si está caído, el backend sigue `healthy` y los eventos esperan en la base de datos. |
| Caché | Redis | Docker Compose limita su memoria y desactiva RDB y AOF porque solo guarda datos que se pueden volver a calcular. No tiene volumen. El backend guarda en él los indicadores del dashboard durante 60 segundos; si Redis falla, los calcula. El servicio de contexto guarda el tiempo de cada celda durante 30 minutos; si Redis falla, lo pide a OpenWeatherMap. |
| Fotografías | Cloudinary (servicio externo) | Guarda los binarios de las fotografías con entrega autenticada: su URL sin firma no las muestra. El backend las sube, y los clientes las descargan directamente con una URL firmada que caduca a los 5 minutos ([ADR-0026](adr/0026-fotos-en-cloudinary-con-urls-firmadas.md)). |

Para desarrollo, `scripts/generate-synthetic-incidents.mjs` carga explícitamente incidencias sintéticas en PostgreSQL por lotes, con ubicaciones de Málaga y transiciones válidas en `StatusChange`. No forma parte del arranque de la aplicación ni se ejecuta en despliegues ([ADR-0021](adr/0021-carga-sintetica-por-lotes-con-postgresql.md)); el comando y el acceso al conjunto están en la [guía de desarrollo](development.md#cargar-incidencias-sintéticas).

En el entorno local, Nginx publica el panel y la API en el puerto `8081` por defecto. Backend, PostgreSQL y las bases de datos de contexto y auditoría publican sus puertos solo en `127.0.0.1` (`8080`, `5432`, `5434` y `5433`); los servicios de contexto y auditoría no publican ninguno; Prometheus y Grafana también quedan en loopback cuando se activa observability. RabbitMQ y Redis también publican sus puertos solo en `127.0.0.1`, configurables con `RABBITMQ_PORT`, `RABBITMQ_MANAGEMENT_PORT` y `REDIS_PORT`. Nginx usa `BACKEND_URL`, `CONTEXT_URL` y `AUDIT_URL`, con los nombres de Compose por defecto, y reconsulta el DNS interno para tolerar cambios de IP. Si un servicio no existe o no responde, sus rutas devuelven 503 con el formato común `ApiErrorResponse`; el panel y las demás rutas siguen disponibles. La app móvil se inicia aparte con Expo y `EXPO_PUBLIC_API_URL` debe apuntar al puerto de Nginx en la IP de red del equipo, no a `localhost` ni directamente al backend.

Para la demostración en AWS, `deploy/aws/compose.aws.yaml` reutiliza las imágenes cargadas en EC2, elimina las publicaciones host de las bases de datos y el backend y publica solo Nginx en los puertos 80/443. El Nginx de AWS redirige HTTP a HTTPS con el certificado de Certbot del host; el procedimiento, la renovación y la limpieza están en la [guía de despliegue](deployment.md#demostración-en-aws-con-ec2).

Los dos clientes consumen la misma API REST mediante HTTP con JSON; la app móvil también envía fotografías con `multipart/form-data`. Los permisos dependen del rol, no de endpoints distintos por cliente ([ADR-0014](adr/0014-aplicacion-movil-y-panel-de-gestion-web.md)). La aplicación móvil configura la URL con `EXPO_PUBLIC_API_URL` ([ADR-0003](adr/0003-react-native-con-expo-para-frontend.md)) y añade el token a las llamadas autenticadas. El token y los datos básicos de usuario se guardan en el almacenamiento seguro del dispositivo y se renuevan con `POST /api/auth/refresh` al arrancar. El panel configura el backend con `VITE_API_URL`, conserva su token en el almacenamiento local del navegador y lo renueva al abrirse. El backend permite CORS en `/api/**` para `MANAGEMENT_PANEL_ORIGIN`, cuyo valor local por defecto es `http://localhost:5173`.

### Servicio de contexto

Está en `src/context-service` ([ADR-0022](adr/0022-servicios-de-incidencias-contexto-y-auditoria.md), [ADR-0027](adr/0027-contexto-como-instantanea-por-incidencia.md)). Usa Java 21, Spring Boot 4 y SQL directo con `JdbcClient`, sin JPA, porque casi todo su trabajo son consultas espaciales. Nunca lee la base de datos del backend.

- **Datos abiertos:** al arrancar y cada noche a las 04:00 (hora de Málaga) recarga los conjuntos cuya copia supera su frecuencia. Cada recarga sustituye el conjunto entero en una transacción; si falla, conserva la copia anterior, guarda el error y lo intenta de nuevo la noche siguiente. Un documento sin ningún elemento cuenta como fallo. Añadir otro conjunto GeoJSON es insertar una fila en `dataset`.
- **Eventos:** consume `ReportSubmitted` con `newIncident: true` y `ReportSplit` de la cola `context.reports`, y guarda el contexto con hasta 5 elementos por conjunto en un radio de 500 m y el estado `PENDING`. Después añade el tiempo sin detener los demás eventos, y solo entonces confirma el evento al broker: si el servicio se para a medias, lo recibe otra vez y termina el contexto. El *prefetch* (250) limita cuántos esperan el tiempo a la vez. Un evento repetido no cambia nada. Uno que falla espera en `context.reports.retry` y, al quinto fallo, pasa a `context.reports.dlq`; si ya había guardado los elementos cercanos, el contexto sigue `PENDING` hasta que alguien devuelve el mensaje a la cola ([ADR-0023](adr/0023-eventos-con-rabbitmq-y-outbox-transaccional.md)).
- **Tiempo:** lo pide a OpenWeatherMap una vez por celda de 0,01° (alrededor de 1 km) y lo guarda 30 minutos en Redis; las incidencias simultáneas de una celda comparten la petición, que lleva las coordenadas de la celda y no las del reporte. Si el evento tiene más de 1 hora, por ejemplo porque el servicio ha estado parado, no lo pide: el tiempo de ahora no sería el del reporte, y el contexto queda `PARTIAL`. Cada intento dura como máximo 3 s y hay hasta 5, con esperas de unos 2, 4, 8 y 16 s (±50 %). Una clave rechazada u otro error 4xx, salvo 408 y 429, no se reintenta ni cuenta para el *circuit breaker*. Con el tiempo, el contexto queda `COMPLETE`; sin él, `PARTIAL`, y no se vuelve a calcular. Un *circuit breaker* deja de llamar durante 10 s cuando falla la mitad de las últimas 10 llamadas (con 5 como mínimo); los intentos que impide también cuentan.
- **Sin Redis** el tiempo se pide directamente: cada operación espera como máximo 500 ms y, tras varios fallos, otro *circuit breaker* deja de intentarlo durante 10 s. **Sin `OPENWEATHERMAP_API_KEY`** los contextos quedan `PARTIAL`. En los dos casos el servicio sigue sano.
- **Sin RabbitMQ** el servicio sigue sano y responde a la API; el consumidor se reconecta solo.

| Tabla | Contenido | Índices | Crecimiento |
| --- | --- | --- | --- |
| `dataset` | Configuración y última recarga de cada conjunto | Clave primaria | Unas pocas filas |
| `dataset_feature` | Elementos urbanos con su geometría | GiST sobre `geom::geography` (el radio es en metros) y `dataset_id` | El tamaño de los conjuntos |
| `incident_context` | Contexto de cada incidencia, con una copia de los elementos cercanos y el tiempo | Clave primaria `incident_id` | Una por incidencia, siempre leída por clave |
| `processed_event` | Eventos ya procesados | Clave primaria y `processed_at` | Se purga a los 7 días |

## Nivel 3: Componentes del backend

El backend se mantiene como un monolito modular. La estructura separa responsabilidades en capas y agrupa el código por funcionalidad, evitando dependencias innecesarias entre módulos ([ADR-0006](adr/0006-arquitectura-monolitica-inicial.md), [ADR-0013](adr/0013-spring-boot-4-para-backend.md)).

| Componente previsto | Responsabilidad |
| --- | --- |
| Controladores REST | Recibir solicitudes HTTP, validar la entrada y devolver respuestas de la API. Implementados para autenticación, usuarios, reportes, incidencias, acciones del ciclo de vida, carga y descarga de fotografías, categorías e indicadores del dashboard. |
| Servicios de aplicación | Coordinar los casos de uso y las transacciones del dominio. Implementados para autenticación, envío y consulta de reportes (`ReportService`), fusión y separación (`ReportGroupingService`), consulta de incidencias, transiciones de estado, prioridad, historial, gestión de fotografías, categorías y técnicos. |
| Repositorios | Consultar y persistir entidades mediante Spring Data JPA. Implementados para `Incident`, `Report`, `StatusChange`, `Attachment`, `Category` y `User`. `UnconfirmedPhoto` y `OutboxEvent` se manejan con SQL en `UnconfirmedPhotoRepository` y `OutboxRepository`, y los indicadores se agregan con SQL en `DashboardRepository`. |
| Entidades y modelo de dominio | Representar incidencias, reportes, estados, cambios de estado, fotografías adjuntas, categorías y usuarios. `Incident` aplica las reglas de transición; el rol, estado y prioridad son enumeraciones. |
| Almacenamiento de ficheros | Guardar y borrar fotografías y firmar sus URLs a través de `PhotoStorage`. `CloudinaryPhotoStorage` sube con reintentos y *circuit breaker* (Resilience4j); `FileSystemPhotoStorage` las deja en disco sin servirlas, solo para los tests y las pruebas de carga. `IncidentPhotoService` sube las fotos entre dos transacciones cortas, sin retener una conexión ni un bloqueo: la primera comprueba el permiso y el límite, y la segunda bloquea el reporte (o la incidencia, si las fotos son del técnico), los vuelve a comprobar y guarda los registros. Antes de subirlas anota sus claves en `UnconfirmedPhoto`, y la segunda transacción las quita. `UnconfirmedPhotoCleaner` borra del almacenamiento, cada 30 segundos, las que llevan más de un minuto sin guardarse, y repite los borrados que fallan ([ADR-0026](adr/0026-fotos-en-cloudinary-con-urls-firmadas.md)). |
| Publicación de eventos | Guardar los eventos con el cambio que describen y enviarlos a RabbitMQ ([ADR-0023](adr/0023-eventos-con-rabbitmq-y-outbox-transaccional.md)). `Outbox.recordEvent` es la única entrada del paquete `outbox` y exige una transacción abierta: el evento existe si, y solo si, se confirma el cambio. La llaman `ReportService` (`ReportSubmitted`), `ReportGroupingService` (`IncidentsMerged` y `ReportSplit`), `IncidentService` (`IncidentStatusChanged`, `IncidentAssigned` e `IncidentPriorityChanged`) e `IncidentPhotoService` (`PhotoAttached`), con un `record` por tipo de `payload`. `OutboxPublisher` envía cada segundo los pendientes en lotes de hasta 100, sin esperar entre lotes llenos, y solo marca los que el broker confirma; los que rechaza se reintentan en el ciclo siguiente sin detener a los demás; un evento puede llegar dos veces con el mismo `eventId`. `OutboxPurge` borra cada hora los publicados hace más de 7 días, y nunca los pendientes. Cada tarea programada del backend tiene su hilo, para que borrar fotografías no retrase los eventos. |
| Indicadores del dashboard | Calcular las cifras con dos agregaciones SQL y guardarlas en Redis (paquete `dashboard`). `IndicatorsCache` busca cada petición por ámbito (`operator` o el técnico) y filtros. Las peticiones simultáneas con la misma clave comparten una búsqueda y un cálculo; por eso no usa Spring Cache, cuyo `sync` con Redis calcula una vez por petición o bloquea la caché entera. Cada operación de Redis espera como máximo 200 ms, y tras varios fallos un *circuit breaker* deja de llamarlo durante 10 segundos. |
| Migraciones Flyway | Crear y evolucionar el esquema. Las migraciones crean `Incident`, `Report`, `Attachment`, `UnconfirmedPhoto`, `OutboxEvent`, `Category`, `User`, `Role`, `Status` y `StatusChange`, y precargan categorías, roles y estados. Las cuentas de personal de desarrollo están en `db/dev-seed`, que solo activan Docker Compose y las pruebas. Flyway es la autoridad para modificar el esquema. |
| Integraciones externas | Consultar fuentes de datos urbanos u otros proveedores sin acoplar el dominio a sus formatos. |
| Seguridad | Validar el token de cada petición y aplicar los permisos por rol con Spring Security ([ADR-0016](adr/0016-autenticacion-con-jwt-propio.md)). |
| Documentación API | Generar documentación OpenAPI con springdoc-openapi. |

La API implementa los controladores y servicios para el contrato REST descrito abajo. La persistencia incluye `Incident`, `Report`, `StatusChange`, `Attachment`, `Category` y `User`, además de las migraciones Flyway.

## API

La API REST expone estas rutas. La columna «Acceso» indica quién puede usarlas: «público» no necesita token y «autenticado» admite cualquier rol.

| Método | Ruta | Acceso | Descripción |
| --- | --- | --- | --- |
| `POST` | `/api/auth/register` | Público | Crear una cuenta de ciudadano con nombre, email y contraseña. Devuelve 201 con el token; 409 si el email ya tiene cuenta. |
| `POST` | `/api/auth/login` | Público | Iniciar sesión con email y contraseña. Devuelve el token; 401 si las credenciales no son correctas. |
| `POST` | `/api/auth/refresh` | Autenticado | Cambiar un token todavía válido por otro nuevo de 7 días. |
| `GET` | `/api/users/me` | Autenticado | Consultar el usuario actual (identificador, nombre, email y rol). |
| `GET` | `/api/technicians?limit=` | Operador | Listar los técnicos por nombre. `limit` vale 50 por defecto y como máximo 200. |
| `POST` | `/api/reports` | Ciudadano | Enviar un reporte `{ id?, title, description, latitude, longitude, categoryId?, incidentId? }`, con una descripción de hasta 1000 caracteres. Sin `incidentId` crea también una incidencia en `REPORTED` con sus datos; con él, el reporte se suma a esa incidencia. Devuelve 201 con el reporte, su incidencia y el estado de esta. `id` es un UUIDv7 que genera el cliente: repetir la petición con el mismo devuelve 200 con el reporte existente, aunque la incidencia se haya cerrado. 400 si la incidencia está a más de 200 m de la localización del reporte; 404 si no existe; 409 si ya no está abierta, si el ciudadano ya tiene un reporte en ella o si el `id` es de otro ciudadano. |
| `GET` | `/api/reports/mine?page=…&size=…` | Ciudadano | Listar los reportes del ciudadano del token, del más reciente al más antiguo, con el estado de su incidencia (`incidentStatus`) y `mergedFromIncidentId`, la incidencia de la que vino el reporte por una fusión, o nulo. `size` vale 20 por defecto y como máximo 50; devuelve `reports`, `page`, `size` y `hasMore`, sin las fotografías. |
| `GET` | `/api/reports/{id}` | Ciudadano autor, operador o técnico asignado a su incidencia | Consultar un reporte con sus fotografías. Nunca indica quién lo envió. 403 y 404. |
| `POST` | `/api/reports/{id}/photos` | Ciudadano autor | Adjuntar hasta 3 fotografías por reporte, con las mismas reglas y errores que las de una incidencia. |
| `POST` | `/api/reports/{id}/split` | Operador | Separar un reporte: crea una incidencia en `REPORTED` con sus datos y sus fotografías, registrada en ese momento. El reporte conserva su fecha y su `mergedFromIncidentId` pasa a nulo; la incidencia original conserva sus datos aunque salga el reporte con el que se creó. Sin cuerpo. Devuelve 201 con la incidencia nueva; 403, 404 y 409 (incidencia no abierta, es su único reporte, u otro cambio simultáneo ya lo sacó de ella). |
| `GET` | `/api/incidents/{id}/reports?cursor=…&size=…` | Operador o técnico asignado | Reportes de una incidencia con su texto y sus fotografías, del más antiguo al más reciente. `size` vale 20 por defecto y como máximo 50; devuelve `reports`, `size`, `hasMore` y `nextCursor`. 400 si el cursor no es válido; 403 y 404. |
| `GET` | `/api/incidents/nearby?latitude=…&longitude=…` | Ciudadano | Hasta 10 incidencias abiertas a 200 m como máximo del punto, de la más cercana a la más lejana, para sumarse a una. El punto es el que el ciudadano marca en el mapa, no la posición del móvil. Solo devuelve `id`, `title`, `categoryId`, `categoryName`, `status`, `reportCount`, la localización redondeada a 4 decimales (unos 11 m) y `reportedByMe`, que indica si ya tiene un reporte en ella. |
| `POST` | `/api/incidents` | Ciudadano | Crear una incidencia con título, descripción, latitud, longitud y categoría opcional. Equivale a `POST /api/reports` sin `incidentId`; lo usa la app móvil actual. El ciudadano que la registra se toma del token. Devuelve la incidencia creada, con estado `REPORTED` (etiqueta visible: «Registrada») y fecha de registro `createdAt` en UTC con milisegundos (`2026-11-07T10:15:30.123Z`); los `GET` devuelven el mismo valor. |
| `GET` | `/api/incidents` | Ciudadano, Operador o Técnico | Devuelve `{ incidents, size, hasMore, nextCursor }`, con 20 resultados por defecto y un máximo de 100. `nextCursor` permite continuar desde el último resultado mediante comparación por tuplas y sin `OFFSET`; omítelo en la primera petición. `sortBy=createdAt\|priority`, `sortDirection=asc\|desc` (por defecto `createdAt desc`); las incidencias sin prioridad quedan al final en ambos sentidos. Filtros opcionales: `status`, `categoryId` o `uncategorized=true`, `priority`, `createdAfter` inclusiva y `createdBefore` exclusiva (instantes ISO-8601). Los parámetros `west`, `south`, `east` y `north` producen HTTP 400 y deben enviarse a `/api/incidents/map`. Operadores ven todas salvo las fusionadas, que no aparecen ni con `status=MERGED`; ciudadanos, aquellas en las que tienen un reporte, incluidos los estados finales; técnicos, las asignadas. Cada incidencia incluye `reportCount`, y el ciudadano recibe como `description` la de su propio reporte. |
| `GET` | `/api/incidents/map?west=…&south=…&east=…&north=…` | Ciudadano, Operador o Técnico | Consultar hasta 500 incidencias abiertas (`REPORTED`, `VALIDATED`, `ASSIGNED` o `IN_PROGRESS`) dentro del rectángulo visible WGS 84. Admite `categoryId` o `uncategorized=true`, `status`, `priority` y el rango de fechas; los cuatro límites son obligatorios y deben formar un rectángulo válido. Operadores ven todas, ciudadanos aquellas en las que tienen un reporte y técnicos las asignadas. La respuesta incluye `incidents` y `truncated`; la consulta usa `ST_Intersects` y un índice GiST parcial de la ubicación de las incidencias abiertas. |
| `GET` | `/api/incidents/assigned?page=…&size=…` | Técnico | Listar trabajos abiertos asignados al técnico autenticado, ordenados del más reciente al más antiguo con el identificador como desempate. `page` empieza en 0 y `size` vale 20 por defecto y como máximo 50; devuelve `incidents`, `page`, `size` y `hasMore`. |
| `GET` | `/api/incidents/mine?page=…&size=…` | Ciudadano | Listar las incidencias en las que tiene un reporte el ciudadano del token, incluidas las rechazadas y resueltas, ordenadas por la fecha del reporte, del más reciente al más antiguo, con el identificador como desempate. `page` empieza en 0 y `size` vale 20 por defecto y como máximo 50; devuelve `incidents`, `page`, `size` y `hasMore`. El ciudadano se toma siempre del token; no se acepta `userId`. |
| `POST` | `/api/incidents/{id}/validate` | Operador | `REPORTED` → `VALIDATED`. Cuerpo opcional `{ priority?, priorityJustification? }`; una justificación sin prioridad es 400. Devuelve 200 con la incidencia; 403, 404 y 409 (estado que no lo admite). |
| `POST` | `/api/incidents/{id}/reject` | Operador | `REPORTED` → `REJECTED` (final). Cuerpo `{ reason }` obligatorio, de hasta 1000 caracteres. Devuelve 200; 400, 403, 404 y 409. |
| `POST` | `/api/incidents/{id}/assign` | Operador | `VALIDATED` → `ASSIGNED`. Cuerpo `{ technicianId }`; 400 si el usuario no existe o no es técnico. No hay reasignación. Devuelve 200; 403, 404 y 409. |
| `PUT` | `/api/incidents/{id}/priority` | Operador | Cambiar prioridad y justificación en `VALIDATED`, `ASSIGNED` o `IN_PROGRESS`. Cuerpo `{ priority, justification? }`; la justificación sustituye a la anterior. No cambia el estado ni escribe en el historial. Devuelve 200; 400, 403, 404 y 409. |
| `POST` | `/api/incidents/{id}/start` | Técnico | `ASSIGNED` → `IN_PROGRESS`, solo el técnico asignado (403 si no). Sin cuerpo. Devuelve 200; 404 y 409. |
| `POST` | `/api/incidents/{id}/resolve` | Técnico | `IN_PROGRESS` → `RESOLVED` (final), solo el técnico asignado. Cuerpo `{ note }` obligatorio, de hasta 1000 caracteres. Devuelve 200; 400, 403, 404 y 409. |
| `POST` | `/api/incidents/{id}/merge` | Operador | Fusionar otra incidencia en `{id}`. Cuerpo `{ sourceIncidentId }`. Los reportes y las fotografías del origen pasan a `{id}`, que conserva su estado, su prioridad, su técnico y sus datos; el origen pasa a `MERGED` (final). `{id}` puede estar en cualquier estado abierto y el origen, solo en `REPORTED` o `VALIDATED`. La distancia no importa. Devuelve 200 con `{id}`; 400, 403, 404 y 409 (un estado que no lo admite, o son la misma). |
| `GET` | `/api/incidents/{id}/history` | Ciudadano, Operador o Técnico | Historial completo de estados, del más antiguo al más reciente y sin paginar porque el ciclo de vida de la incidencia lo acota: `[{ previousStatus, newStatus, changedAt, actorRole, note }]`. Lo leen los operadores, el técnico asignado y los ciudadanos con un reporte en ella (403 en otro caso); nunca expone el nombre ni el identificador de quien hizo el cambio. |
| `GET` | `/api/incidents/{id}` | Ciudadano, Operador o Técnico asignado | Consultar el detalle; los ciudadanos solo pueden leer las incidencias en las que tienen un reporte; los técnicos, las que tienen asignadas, también una vez resueltas; y los operadores, todas (403 en otro caso). Devuelve prioridad, justificación, técnico asignado (solo visible para personal), número de reportes (`reportCount`), `mergedIntoId` y metadatos de fotografías. Una incidencia fusionada solo la leen los operadores, con `reportCount` 0 y `mergedIntoId`, la incidencia en la que se fusionó, aunque esta se fusione después en otra; los ciudadanos de sus reportes leen la de destino. El personal recibe la descripción de la incidencia, las 3 primeras fotografías de los reportes y las del técnico; el ciudadano, el título de la incidencia, la descripción y las fotografías de su reporte y las del técnico. Cada fotografía indica en `fromTechnician` si es del técnico. Devuelve 404 si no existe. |
| `POST` | `/api/incidents/{id}/photos` | Técnico asignado | Adjuntar fotografías, hasta 3 por incidencia (`multipart/form-data`, campo `photos`) en formato JPEG, PNG o WebP, con un máximo de 5 MB cada una. Se guardan todas o ninguna. Devuelve 503 si Cloudinary no está disponible o no responde en 10 segundos. También acepta las de un ciudadano con un reporte en la incidencia, que es donde las envía la app móvil actual, y las guarda en su reporte con el límite de este. |
| `GET` | `/api/incidents/{id}/photos/{photoId}` | Ciudadano, Operador o Técnico asignado | Redirigir (302) a la URL firmada de la fotografía, que caduca a los 5 minutos. El ciudadano solo puede descargar las fotos de sus reportes y las del técnico; el técnico, todas las de las incidencias que tiene asignadas; y el operador, todas (403 en otro caso). |
| `GET` | `/api/dashboard/indicators` | Operador o Técnico | Indicadores de todas las incidencias (operador) o de las que tiene asignadas (técnico): `{ open, reportedToday, resolvedInPeriod, avgResolutionHours, byStatus: [{ status, count }], byCategory: [{ categoryId, categoryName, count }], refreshedAt }`. Filtros opcionales: `createdAfter`, `createdBefore`, `categoryId` y `priority`, con las reglas del listado. Las fechas filtran por el registro, salvo en `resolvedInPeriod` y `avgResolutionHours`, que usan la resolución y, sin fechas, los últimos 30 días; la media es nula si no se resolvió ninguna. `reportedToday` cuenta desde la medianoche de Madrid. Las rechazadas solo cuentan en `byStatus`, que incluye todos los estados, y en `byCategory`, que incluye las categorías con incidencias y, con identificador nulo, las que no tienen categoría. Las fusionadas no cuentan en ninguna cifra ni tienen entrada en `byStatus`. Las cifras pueden tener hasta 60 segundos; `refreshedAt` indica cuándo se calcularon. |
| `GET` | `/api/categories` | Autenticado | Listar categorías disponibles. |
| `GET` | `/api/audit/entries?incidentId=&actorId=&role=&type=&from=&to=&cursor=&size=` | Auditor o Administrador | Consultar entradas de auditoría, de la más reciente a la más antigua. `size` vale 50 por defecto y como máximo 100; `nextCursor` continúa por `(occurredAt, id)`. `from` se incluye y `to` se excluye. |
| `GET` | `/api/audit/incidents/{incidentId}/timeline?cursor=&size=` | Auditor o Administrador | Consultar una incidencia en orden cronológico, con el mismo límite y cursor. |

`{id}`, `{photoId}` y `technicianId` son UUID: uno mal formado recibe 400 y uno que no existe, 404 (400 en `technicianId`). Las categorías se identifican con enteros.

Registro, inicio de sesión y renovación devuelven la misma respuesta: `{ token, expiresAt, user: { id, name, email, role } }`. Las respuestas de incidencias no exponen quién las registró. Las acciones devuelven 409 con «La incidencia está «Validada» y no admite esta acción.» (con la etiqueta del estado actual) cuando el estado no las permite, y 409 con «Otra persona ha cambiado esta incidencia. Recárgala e inténtalo de nuevo.» cuando otro cambio simultáneo se les adelanta. El ciclo de vida está en el [ADR-0019](adr/0019-ciclo-de-vida-de-la-incidencia.md).

springdoc-openapi publica las operaciones de incidencias en `http://localhost:8081/swagger/incidents/`; las del servicio de contexto, en `http://localhost:8081/swagger/context/`; Nginx también reserva `/swagger/audit/` para el servicio de auditoría. Esas rutas usan `X-Forwarded-Prefix` y los servicios Spring deben respetar las cabeceras reenviadas. Las operaciones protegidas requieren el token en «Authorize».

El servicio de contexto expone estas rutas:

| Método | Ruta | Acceso | Descripción |
| --- | --- | --- | --- |
| `GET` | `/api/context/incidents/{incidentId}` | Operador, Técnico, Administrador | Contexto de la incidencia: `{ status, weather: { temperature, precipitation, condition, observedAt, source }, nearby: [{ dataset, type, name, distanceMeters }], attribution, computedAt }`. `nearby` va del más próximo al más lejano, con un máximo de 5 por conjunto. `status` es `PENDING` mientras se pide el tiempo o si su evento acabó en `context.reports.dlq`, `COMPLETE` si se obtuvo y `PARTIAL` si no; `weather` es nulo salvo en `COMPLETE`. La temperatura va en °C y la precipitación, lluvia y nieve, en mm/h. `attribution` incluye OpenWeather cuando hay tiempo. Devuelve 404 si aún no hay contexto. |
| `GET` | `/api/context/datasets` | Operador, Administrador | Conjuntos configurados, con su licencia, número de elementos, última recarga y último error. |

Valida los tokens que emite el backend con el mismo `JWT_SECRET`.

### Autenticación y roles

El backend emite y valida sus propios JWT, firmados con HS256 y el secreto `JWT_SECRET` ([ADR-0016](adr/0016-autenticacion-con-jwt-propio.md)). El token lleva el identificador del usuario (un UUID; con cualquier otro valor el token no es válido) y su rol, dura 7 días y se renueva con `/api/auth/refresh`; los clientes lo renuevan al arrancar. No hay sesiones en el servidor: cerrar sesión consiste en descartar el token. La aplicación móvil mantiene el token y la identidad mínima del usuario en el almacenamiento seguro del sistema operativo, nunca en el log ni en almacenamiento web. El backend no arranca si `JWT_SECRET` falta o tiene menos de 32 bytes.

Cada usuario tiene un único rol. Los ciudadanos crean su cuenta con `/api/auth/register`; en el listado, el mapa y el detalle solo pueden ver las incidencias en las que tienen un reporte, con la descripción de su reporte en lugar de la de la incidencia. De las demás incidencias abiertas solo conocen los datos mínimos de `GET /api/incidents/nearby`. Los operadores consultan todas las incidencias. Los técnicos ven en el listado, el mapa y el detalle solo las que tienen asignadas. Los ciudadanos solo pueden descargar las fotografías de sus reportes y las del técnico; los técnicos, todas las de sus incidencias asignadas; y los operadores, todas. Los indicadores del dashboard siguen la misma regla: el operador obtiene los de todas las incidencias, salvo las fusionadas, y el técnico, los de las asignadas. Cada ciudadano adjunta fotografías a su reporte y el técnico asignado, a la incidencia; los operadores solo las consultan. Los reportes de una incidencia los leen los operadores y su técnico asignado, sin saber quién los envió. Los administradores y los auditores inician sesión, consultan su usuario, leen las categorías y son los únicos que pueden leer el registro de auditoría, pero no tienen acceso a las incidencias ni a los reportes; el panel de gestión todavía no los admite. Las cuentas del personal existen de antemano; los operadores reciben en móvil la indicación de usar el panel web. El rol de analista todavía no existe.

Una petición sin token válido recibe 401 y una petición de un rol no permitido recibe 403, ambas con `ApiErrorResponse` y un mensaje en español. Las contraseñas se guardan con BCrypt y se normalizan a Unicode NFC, así que una letra con tilde coincide la envíe el teclado compuesta o descompuesta. Al registrarse deben tener al menos 8 caracteres y no pueden estar formadas solo por espacios; no hay reglas de composición. El backend rechaza también contraseñas que exceden el límite interno de BCrypt con un mensaje para elegir una más corta. El inicio de sesión no aplica las reglas de registro, solo compara: cualquier contraseña que no coincida recibe 401. El backend quita los espacios al principio y al final del email y lo compara sin distinguir mayúsculas y minúsculas. Los clientes envían la contraseña tal como la escribe el usuario, sin recortarla.

El backend registra en el log los registros de ciudadanos (`INFO`) y, como peticiones rechazadas (`WARN`), los inicios de sesión fallidos y los 403, con el email enmascarado (`a***@mail.com`). Nunca registra contraseñas, hashes ni tokens. El detalle está en los [logs del backend](observability.md#logs).

## Modelo de datos

El modelo completo está descrito en [DBML](data-model/urbanpulse.dbml) y [SQL](data-model/urbanpulse.sql). El [diagrama del esquema MVP](data-model/UrbanPulse-mvp.svg) muestra el subconjunto `Incident` y `Category`. El esquema persistido incluye además `Report`, `User`, `Role`, `Status`, `StatusChange`, `Attachment`, `UnconfirmedPhoto` y `OutboxEvent`; otras entidades se incorporarán con las funcionalidades que las necesiten.

| Entidad | Atributos principales previstos | Uso |
| --- | --- | --- |
| `Incident` | Identificador, título, descripción, `category_id`, ubicación, `status_id`, `priority`, `priority_justification`, `assignee_id`, `report_count`, `merged_into_id`, `version`, fecha de registro y fecha de actualización | Problema que agrupa uno o más reportes. El título, la descripción, la ubicación y la categoría se copian del primero y no cambian al fusionar o separar. `report_count` solo es 0 si está fusionada. Puede tener categoría, técnico asignado, fotografías adjuntas e historial de estados. |
| `Report` | Identificador, `incident_id`, `reporter_id`, título, descripción, ubicación, `category_id`, `merged_from_incident_id` y fecha de envío | Lo que envió un ciudadano. Pertenece a una incidencia y es la tabla que más crece. |
| `Category` | Identificador y nombre | Clasificación opcional de una incidencia. El MVP precarga seis categorías. |
| `User` | Identificador, nombre, email único, hash de la contraseña y `role_id` | Representa a ciudadanos y personal municipal. `nif` y `phone`, previstos en el modelo completo, no se crean hasta que algo los use. |
| `Role` | Identificador y nombre | Define permisos para los distintos tipos de usuario. Se precargan `CITIZEN`, `OPERATOR`, `TECHNICIAN`, `ADMINISTRATOR` y `AUDITOR`. |
| `Status` | Identificador y nombre | Estados del ciclo de vida. Se precargan `REPORTED`, `VALIDATED`, `REJECTED`, `ASSIGNED`, `IN_PROGRESS`, `RESOLVED` y `MERGED`. |
| `StatusChange` | Identificador, incidencia, estado anterior, estado nuevo, quién, cuándo y nota | Historial de estados de una incidencia, solo de adición. El estado anterior es nulo en la entrada inicial; la nota es el motivo de rechazo o la nota de resolución. |
| `Attachment` | Incidencia, reporte (`report_id`, nulo si la adjuntó el técnico), clave de almacenamiento (`storage_key`), tipo MIME (`file_type`), tamaño (`file_size`) y fecha de registro | Conserva los metadatos y la referencia a la fotografía guardada en Cloudinary (`storage_key` es su `public_id`). |
| `UnconfirmedPhoto` | Clave de almacenamiento (`storage_key`), intentos de borrado (`attempts`) y fecha del próximo (`delete_after`) | Fotografías enviadas a Cloudinary cuyo `Attachment` aún no se ha guardado. Solo tiene filas durante una subida o mientras queda una fotografía por borrar; el índice `(delete_after)` respalda la tarea que las borra. |
| `OutboxEvent` | Identificador (`eventId`), tipo, versión, fecha del hecho, incidencia, petición, actor y su rol, `payload` (`jsonb`) y `published_at` | Eventos pendientes de publicar y los publicados en los últimos 7 días. El índice parcial `(occurred_at, id)` respalda la lectura de pendientes y el parcial `(published_at)`, la purga. No tiene claves foráneas. |
| `Department` | Identificador y nombre | Representa a las unidades municipales responsables de atender incidencias. |
| `Assignment` | Incidencia, departamento o técnico asignado, fecha y estado | Registra quién debe atender una incidencia validada. |
| `UrbanAsset` | Identificador, tipo, ubicación y datos descriptivos | Representa activos urbanos que podrían asociarse a incidencias próximas. |

La relación entre entidades también es conceptual:

```mermaid
erDiagram
    USER ||--o{ REPORT : sends
    INCIDENT ||--o{ REPORT : groups
    INCIDENT |o--o{ INCIDENT : merged_into
    CATEGORY o|--o{ REPORT : proposed_in
    CATEGORY o|--o{ INCIDENT : classifies
    STATUS ||--o{ INCIDENT : tracks
    INCIDENT ||--o{ STATUS_CHANGE : records
    USER ||--o{ STATUS_CHANGE : changes
    USER o|--o{ INCIDENT : assigned_to
    INCIDENT ||--o{ ATTACHMENT : has
    REPORT o|--o{ ATTACHMENT : includes
    INCIDENT ||--o{ ASSIGNMENT : receives
    DEPARTMENT ||--o{ ASSIGNMENT : handles
    USER ||--o{ ASSIGNMENT : performs
    URBAN_ASSET o|--o{ INCIDENT : relates_to
```

La ubicación se almacena como `geometry(Point, 4326)` en PostGIS, usando WGS 84. La API expone las coordenadas como latitud y longitud y el backend las convierte al formato geoespacial de la base de datos ([ADR-0007](adr/0007-postgis-para-datos-geoespaciales.md)). `Incident.status_id` referencia la tabla `Status`, así que la base de datos rechaza estados desconocidos.

Las entidades que crean los usuarios (`User`, `Incident`, `Report`, `Attachment` y `StatusChange`) se identifican con un UUIDv7 que genera la aplicación (el de un reporte lo puede generar el cliente), y los catálogos que siembra Flyway (`Role`, `Status` y `Category`), con un entero ([ADR-0024](adr/0024-uuidv7-como-identificador-de-entidades.md)). Las columnas `id` no tienen valor por defecto porque PostgreSQL 17 no genera la versión 7: todo SQL que inserte filas tiene que indicarlo.

La persistencia cubre las incidencias, sus reportes, su historial de estados (`StatusChange`), sus fotografías (`Attachment`), sus categorías, los usuarios y sus roles. En `Report`, el índice `(reporter_id, created_at DESC, id DESC)` respalda los reportes de un ciudadano y «Mis incidencias»; `(incident_id, created_at, id)`, los reportes de una incidencia; y `(reporter_id, incident_id)`, saber si un ciudadano tiene un reporte en una incidencia, que decide lo que puede leer. Este último no es único porque una fusión puede dejar dos reportes del mismo ciudadano en una incidencia. El índice GiST parcial de las incidencias abiertas respalda tanto el mapa como las incidencias cercanas; el índice parcial `(assignee_id, created_at DESC, id DESC)` respalda la cola paginada de trabajos abiertos del técnico; los índices `(created_at DESC, id DESC)` y `(assignee_id, created_at DESC, id DESC)` respaldan el listado y, como incluyen estado, categoría y prioridad, también los recuentos de los indicadores sin leer la tabla; los parciales `(resolved_at)` y `(assignee_id, resolved_at)` respaldan las cifras de resolución; el índice `(incident_id, changed_at)` de `StatusChange` devuelve el historial completo ordenado; los índices `(incident_id, id)` y `(report_id, id)` de `Attachment` la carga ordenada de fotografías, el parcial `(incident_id, id)` de las que no tienen reporte la de las del técnico, y el índice `(role_id, name, id)` de `User` el listado de técnicos. Asignaciones, activos urbanos e integraciones de contexto se incorporarán cuando se implementen sus requisitos.

Sumarse bloquea la fila de la incidencia, y con ella bloqueada se comprueba que sigue abierta y que el ciudadano no tiene otro reporte, se guarda el reporte y se incrementa `report_count`. Así el contador coincide con los reportes aunque lleguen varios a la vez. El incremento no cambia `version`, para que los reportes que llegan no provoquen un 409 al operador que está cambiando la incidencia. Dos intentos simultáneos con el mismo `id` crean un solo reporte por la clave primaria.

Fusionar y separar usan el mismo orden de bloqueos en una transacción: primero las incidencias, por identificador; después, los reportes; y al final, sus fotografías. Así dos fusiones cruzadas no se bloquean entre sí. Subir una fotografía bloquea el reporte y lee entonces su incidencia, de modo que la fotografía termina siempre en la misma que el reporte. `merged_into_id` no tiene índice porque ninguna consulta busca por él.

## Atributos de calidad

Los siguientes atributos orientan el diseño. Son objetivos arquitectónicos y no garantías de funcionalidades ya implementadas.

| Atributo | Objetivo | Estrategia prevista |
| --- | --- | --- |
| Integridad y trazabilidad | Mantener coherente el ciclo de vida de una incidencia y poder explicar sus cambios. | Gestionar cambios de estado mediante transacciones y conservar actor, fecha y motivo en el historial. |
| Disponibilidad y degradación controlada | Permitir registrar una incidencia aunque una fuente externa no esté disponible. | Tratar los servicios externos como enriquecimiento opcional y aislar sus errores del flujo de registro ([RF26](requirements.md)). Los eventos esperan en la base de datos mientras RabbitMQ no está disponible ([ADR-0023](adr/0023-eventos-con-rabbitmq-y-outbox-transaccional.md)). |
| Seguridad y privacidad | Proteger datos personales, evidencias y operaciones administrativas. | Autenticar cada petición con JWT y aplicar permisos por rol ([ADR-0016](adr/0016-autenticacion-con-jwt-propio.md)); guardar las contraseñas con BCrypt; no exponer quién registró una incidencia ni registrar contraseñas, tokens o emails completos en el log. Validar el tipo MIME, la cabecera binaria (JPEG, PNG o WebP) y el tamaño máximo (5 MB) de las fotografías recibidas. Las fotografías solo se ven con una URL firmada de 5 minutos, que nunca se registra en el log. Los tokens no se pueden revocar. |
| Rendimiento | Responder de forma fluida, incluidas las consultas de incidencias próximas y su relación con territorios y activos urbanos, y medirlo frente a una línea base. | Utilizar PostGIS para operaciones espaciales e incorporar índices, también espaciales, cuando las consultas lo requieran ([ADR-0007](adr/0007-postgis-para-datos-geoespaciales.md)). En los mapas, cargar solo las incidencias del área visible y, en el panel de gestión, agrupar los marcadores ([ADR-0015](adr/0015-react-vite-y-leaflet-para-panel-de-gestion.md)). |
| Modificabilidad | Añadir capacidades al dominio sin acoplar toda la aplicación. | Mantener un monolito organizado por funcionalidades, con capas y dependencias claras ([ADR-0006](adr/0006-arquitectura-monolitica-inicial.md)). |
| Desplegabilidad | Reproducir el entorno local y separar la configuración del código. | Usar Docker Compose para backend y base de datos, y configurar puertos y credenciales mediante variables de entorno ([ADR-0012](adr/0012-docker-compose-para-desarrollo-local.md)). |
| Escalabilidad | Seguir siendo fluida con millones de incidencias. | Acotar las consultas (paginación, zona visible) y respaldarlas con índices. El backend se despliega como una única unidad; escalarlo o separar módulos en servicios solo se hará cuando una medición lo justifique, mediante una decisión arquitectónica posterior. |
| Disponibilidad cartográfica | Evitar que la disponibilidad del proveedor de mapas determine la persistencia de una incidencia. | Guardar las coordenadas independientemente de la carga de teselas; la cartografía base es una ayuda visual y tiene atribución visible ([ADR-0004](adr/0004-openstreetmap-como-fuente-de-mapas.md)). |
| Observabilidad | Medir el comportamiento del sistema y comparar los cambios frente a una línea base. | El backend escribe logs JSON (ECS) con identificador por petición y expone métricas Micrometer/Prometheus en un puerto de gestión separado. El perfil Compose `observability` añade Prometheus con retención de 15 días, que también scrapea las métricas de RabbitMQ, Loki y Alloy, que centralizan 7 días de logs de los contenedores, y Grafana con dashboards provisionados para API, saturación, PostgreSQL, k6 y logs; el perfil de benchmark ejecuta k6 con límites de 2 CPU y 2 GB para backend y base de datos, compara v0.3.0 con la versión actual en una misma sesión y conserva las mediciones. El detalle está en [observabilidad](observability.md). |

### Escenarios de calidad

Cada escenario concreta un atributo en un caso medible (estímulo, entorno, respuesta y medida). Todos suponen una base de datos con un millón de incidencias sintéticas. Las medidas que aún no se conocen se fijarán al obtener la línea base con pruebas de carga.

| ID | Atributo | Estímulo | Entorno | Respuesta | Medida |
| --- | --- | --- | --- | --- | --- |
| EC01 | Rendimiento | Un ciudadano abre el mapa de la aplicación móvil. | Un millón de incidencias. | Ve las incidencias de la zona visible, no todas. | Menos de 5 s. |
| EC02 | Rendimiento y escalabilidad | Un operador busca y filtra incidencias, o un técnico abre sus trabajos. | Un millón de incidencias. | Recibe resultados paginados y ordenados. | La medición reproducible de la cola del técnico compara `EXPLAIN (ANALYZE, BUFFERS)` con el índice parcial y con los escaneos de tabla desactivados; la línea base y el resultado quedan registrados en la PR que introduce la consulta. |
| EC03 | Escalabilidad | Muchos ciudadanos registran incidencias a la vez. | Carga sostenida. | Todas se guardan sin errores. | La concurrencia y el percentil 95 de latencia se fijarán con la línea base. |
| EC04 | Disponibilidad | Un ciudadano registra una incidencia. | Una fuente externa no responde. | Se guarda sin el enriquecimiento ([RF26](requirements.md)). | Ninguna incidencia perdida. |

## Decisiones de arquitectura

Las decisiones que fundamentan esta arquitectura se registran en [docs/adr/](adr/). El índice completo está en [docs/adr/README.md](adr/README.md). Las principales decisiones relacionadas con los componentes descritos son:

- [ADR-0001: PostgreSQL como base de datos](adr/0001-postgresql-como-base-de-datos.md).
- [ADR-0003: React Native con Expo para la aplicación móvil](adr/0003-react-native-con-expo-para-frontend.md).
- [ADR-0004: OpenStreetMap como fuente de cartografía](adr/0004-openstreetmap-como-fuente-de-mapas.md).
- [ADR-0005: react-native-maps como renderizador](adr/0005-react-native-maps-como-renderizador.md).
- [ADR-0006: Arquitectura monolítica inicial](adr/0006-arquitectura-monolitica-inicial.md).
- [ADR-0007: PostGIS para datos geoespaciales](adr/0007-postgis-para-datos-geoespaciales.md).
- [ADR-0012: Docker Compose para desarrollo local](adr/0012-docker-compose-para-desarrollo-local.md).
- [ADR-0013: Spring Boot 4 para el backend](adr/0013-spring-boot-4-para-backend.md).
- [ADR-0014: Aplicación móvil y panel de gestión web](adr/0014-aplicacion-movil-y-panel-de-gestion-web.md).
- [ADR-0015: React con Vite y Leaflet para el panel de gestión](adr/0015-react-vite-y-leaflet-para-panel-de-gestion.md).
- [ADR-0016: Autenticación con JWT emitidos por el propio backend](adr/0016-autenticacion-con-jwt-propio.md).
- [ADR-0017: Guardar y exponer los instantes en UTC con zona explícita](adr/0017-instantes-en-utc-con-zona-explicita.md).
- [ADR-0026: Fotos en Cloudinary con descarga por URL firmada](adr/0026-fotos-en-cloudinary-con-urls-firmadas.md).
- [ADR-0019: Ciclo de vida de la incidencia](adr/0019-ciclo-de-vida-de-la-incidencia.md).
- [ADR-0020: Paginación y filtros de incidencias en el servidor](adr/0020-paginacion-filtros-e-indices-de-incidencias.md).
- [ADR-0021: Generar datos sintéticos con SQL por lotes](adr/0021-carga-sintetica-por-lotes-con-postgresql.md).
- [ADR-0023: Eventos con RabbitMQ y outbox transaccional](adr/0023-eventos-con-rabbitmq-y-outbox-transaccional.md).
- [ADR-0024: UUIDv7 como identificador de las entidades](adr/0024-uuidv7-como-identificador-de-entidades.md).
