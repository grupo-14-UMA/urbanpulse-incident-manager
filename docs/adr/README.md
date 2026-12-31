# Decisiones de arquitectura (ADRs)

Cada ADR recoge una decisión relevante: su contexto, las opciones consideradas, la decisión y sus consecuencias.

## Cómo añadir un ADR

1. Copia [`0000-plantilla.md`](0000-plantilla.md) como `NNNN-titulo-en-kebab-case.md`, con el siguiente número libre.
2. Rellena las secciones y deja `status: proposed`.
3. Ábrelo en un PR. Cuando el equipo lo acepte, cambia a `status: accepted`.
4. Si una decisión sustituye a otra, marca la antigua como `status: superseded` y enlaza la nueva.
5. Si la decisión sale de un [documento de diseño](../design-docs/README.md), enlázalo en el ADR, y el documento enlaza el ADR en su sección de decisiones.

## Índice

| ADR | Decisión | Estado |
| --- | --- | --- |
| [0001](0001-postgresql-como-base-de-datos.md) | PostgreSQL como base de datos | accepted |
| [0002](0002-spring-boot-para-backend.md) | Spring Boot para el backend | superseded por [0013](0013-spring-boot-4-para-backend.md) |
| [0003](0003-react-native-con-expo-para-frontend.md) | React Native con Expo para la aplicación móvil | accepted |
| [0004](0004-openstreetmap-como-fuente-de-mapas.md) | OpenStreetMap como fuente de mapas | accepted |
| [0005](0005-react-native-maps-como-renderizador.md) | react-native-maps como renderizador | accepted |
| [0006](0006-arquitectura-monolitica-inicial.md) | Arquitectura monolítica inicial | superseded por [0022](0022-servicios-de-incidencias-contexto-y-auditoria.md) |
| [0007](0007-postgis-para-datos-geoespaciales.md) | PostGIS para datos geoespaciales | accepted |
| [0008](0008-datos-abiertos-del-ayuntamiento-de-malaga.md) | Datos abiertos del Ayuntamiento de Málaga | accepted |
| [0009](0009-openweathermap-para-meteorologia.md) | OpenWeatherMap para meteorología | accepted |
| [0010](0010-gemini-y-chatgpt-como-ia-principal.md) | Gemini y ChatGPT como IA principal | accepted |
| [0011](0011-mapa-especifico-por-categoria.md) | Mapa específico por categoría | accepted |
| [0012](0012-docker-compose-para-desarrollo-local.md) | Docker Compose para el desarrollo local | accepted |
| [0013](0013-spring-boot-4-para-backend.md) | Spring Boot 4 para el backend | accepted |
| [0014](0014-aplicacion-movil-y-panel-de-gestion-web.md) | Aplicación móvil y panel de gestión web | accepted |
| [0015](0015-react-vite-y-leaflet-para-panel-de-gestion.md) | React con Vite y Leaflet para el panel de gestión | accepted |
| [0016](0016-autenticacion-con-jwt-propio.md) | Autenticación con JWT emitidos por el propio backend | accepted |
| [0017](0017-instantes-en-utc-con-zona-explicita.md) | Instantes en UTC con zona explícita | accepted |
| [0018](0018-almacenamiento-de-fotos-en-volumen-detras-de-interfaz.md) | Almacenamiento de fotografías en un volumen detrás de una interfaz | superseded por [0026](0026-fotos-en-cloudinary-con-urls-firmadas.md) |
| [0019](0019-ciclo-de-vida-de-la-incidencia.md) | Ciclo de vida de la incidencia | accepted |
| [0020](0020-paginacion-filtros-e-indices-de-incidencias.md) | Paginación y filtros de incidencias en el servidor | accepted |
| [0021](0021-carga-sintetica-por-lotes-con-postgresql.md) | Generar datos sintéticos con SQL por lotes | accepted |
| [0022](0022-servicios-de-incidencias-contexto-y-auditoria.md) | Servicios de incidencias, contexto y auditoría | accepted |
| [0023](0023-eventos-con-rabbitmq-y-outbox-transaccional.md) | Eventos con RabbitMQ y outbox transaccional | accepted |
| [0024](0024-uuidv7-como-identificador-de-entidades.md) | UUIDv7 como identificador de las entidades | accepted |
| [0025](0025-reporte-e-incidencia-normalizada.md) | Reporte e incidencia normalizada | accepted |
| [0026](0026-fotos-en-cloudinary-con-urls-firmadas.md) | Fotos en Cloudinary con descarga por URL firmada | accepted |
| [0027](0027-contexto-como-instantanea-por-incidencia.md) | Contexto como instantánea por incidencia | accepted |
| [0028](0028-metricas-del-backend-con-prometheus.md) | Métricas del backend con Micrometer y Prometheus | accepted |
| [0029](0029-despliegue-de-demostracion-en-aws.md) | Despliegue de demostración en AWS con EC2 y Compose | accepted |
