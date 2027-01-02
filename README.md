# UrbanPulse

Plataforma cloud para comunicar, gestionar y analizar incidencias urbanas en Málaga, enriquecidas con datos de contexto de la ciudad. El ciudadano y el técnico usan una aplicación móvil; el operador, el administrador, el auditor y el analista, un panel de gestión web.

## Características principales

- [x] Mapas móvil y web con consultas limitadas al área visible (máximo 500 incidencias); el panel requiere una cuenta con rol Operador.
- [x] Dashboard operativo en la página inicial del panel, con indicadores por estado y categoría, filtros compartidos con el mapa y actualización automática.
- [x] Detalle de una incidencia: título, descripción, categoría, estado, fecha, fotos adjuntas e historial; el operador puede validar, rechazar, priorizar y asignar según el estado.
- [x] Registro de incidencias con ubicación (GPS o seleccionada en el mapa), categoría opcional y subida de hasta 3 fotografías en el backend.
- [x] Reportes en la API: varios ciudadanos informan del mismo problema en una única incidencia. El ciudadano busca las incidencias abiertas a 200 m del punto que marca y se suma a una o crea una nueva.
- [x] "Mis incidencias" en la app móvil: el ciudadano consulta en páginas acotadas todas las incidencias que ha registrado, incluidas las rechazadas y resueltas, y en su detalle ve el historial completo de cambios de estado, con el motivo del rechazo y la nota de resolución.
- [x] Lista de incidencias en el panel con filtros por estado, categoría, prioridad y fechas, orden por fecha o prioridad y paginación por cursor (máximo 100 por página).
- [x] Trabajo del técnico en la app móvil: consulta las incidencias que tiene asignadas, las empieza y las resuelve con una nota de resolución.
- [x] «Mi resumen» para el técnico: indicadores de sus incidencias y mapa acotado con filtros por estado y prioridad.
- [x] Cuentas de usuario con roles (ciudadano, operador, técnico, administrador y auditor) y autenticación con token en la API.
- [x] Servicio de auditoría con base de datos propia: registra eventos de forma inmutable y ofrece búsquedas filtradas y cronología por incidencia a auditores y administradores.
- [x] Documentación interactiva de la API (Swagger UI).
- [x] Observabilidad del backend y auditoría: logs estructurados en JSON (ECS), correlación por `X-Request-Id` y métricas de HTTP, JVM, consumidor y negocio en formato Prometheus.
- [x] Dashboards provisionados en Grafana para API, saturación, PostgreSQL, logs y pruebas de carga k6.
- [x] Logs de los contenedores centralizados en Loki y consultables en un dashboard de Grafana por servicio, nivel, texto e id de petición.
- [x] Generador de un dataset sintético de millones de incidencias y pruebas de carga reproducibles con k6 sobre 1k, 10k, 100k y 1M incidencias.

## Tecnologías

| Tecnología | Uso | Decisión |
| --- | --- | --- |
| Java 21 + Spring Boot 4 | Backend, servicio de contexto y servicio de auditoría | [ADR-0013](docs/adr/0013-spring-boot-4-para-backend.md), [ADR-0022](docs/adr/0022-servicios-de-incidencias-contexto-y-auditoria.md) |
| PostgreSQL + PostGIS | Persistencia de incidencias y base separada para contexto; PostgreSQL independiente para auditoría | [ADR-0001](docs/adr/0001-postgresql-como-base-de-datos.md), [ADR-0007](docs/adr/0007-postgis-para-datos-geoespaciales.md), [ADR-0022](docs/adr/0022-servicios-de-incidencias-contexto-y-auditoria.md) |
| RabbitMQ | Broker persistente: el backend publica eventos y contexto y auditoría consumen sus colas durables | [ADR-0023](docs/adr/0023-eventos-con-rabbitmq-y-outbox-transaccional.md) |
| Redis | Caché de los indicadores del dashboard y del tiempo, con memoria limitada y expulsión LRU | [ADR-0027](docs/adr/0027-contexto-como-instantanea-por-incidencia.md) |
| Spring Security + JWT | Autenticación y permisos por rol en la API | [ADR-0016](docs/adr/0016-autenticacion-con-jwt-propio.md) |
| Hibernate Spatial | Mapeo JPA de geometrías PostGIS | [ADR-0007](docs/adr/0007-postgis-para-datos-geoespaciales.md) |
| Flyway | Migraciones del esquema de base de datos | [ADR-0013](docs/adr/0013-spring-boot-4-para-backend.md) |
| Spring Boot Actuator + Micrometer + Prometheus | Métricas del backend y auditoría y su recogida en local | [ADR-0028](docs/adr/0028-metricas-del-backend-con-prometheus.md) |
| Loki + Alloy | Recogida y consulta de los logs en local | [ADR-0028](docs/adr/0028-metricas-del-backend-con-prometheus.md) |
| k6 | Pruebas de carga cuyas métricas recoge Prometheus | [ADR-0028](docs/adr/0028-metricas-del-backend-con-prometheus.md) |
| springdoc-openapi | Documentación de la API y Swagger UI | [#9](https://github.com/grupo-14-UMA/urbanpulse-incident-manager/issues/9) |
| Testcontainers | Pruebas del backend y contexto con PostgreSQL/PostGIS, RabbitMQ y Redis; pruebas de auditoría con PostgreSQL, RabbitMQ, API, permisos y particiones | [#9](https://github.com/grupo-14-UMA/urbanpulse-incident-manager/issues/9), [#199](https://github.com/grupo-14-UMA/urbanpulse-incident-manager/issues/199) |
| React Native + Expo | Aplicación móvil | [ADR-0003](docs/adr/0003-react-native-con-expo-para-frontend.md) |
| React + Vite + Leaflet | Panel de gestión web | [ADR-0014](docs/adr/0014-aplicacion-movil-y-panel-de-gestion-web.md), [ADR-0015](docs/adr/0015-react-vite-y-leaflet-para-panel-de-gestion.md) |
| react-native-maps + OpenStreetMap | Mapa de incidencias en la aplicación móvil | [ADR-0004](docs/adr/0004-openstreetmap-como-fuente-de-mapas.md), [ADR-0005](docs/adr/0005-react-native-maps-como-renderizador.md) |
| Docker Compose | Entorno local | [ADR-0012](docs/adr/0012-docker-compose-para-desarrollo-local.md) |
| Cloudinary | Almacenamiento de las fotografías | [ADR-0026](docs/adr/0026-fotos-en-cloudinary-con-urls-firmadas.md) |
| Resilience4j | Reintentos y *circuit breaker* de las llamadas a Cloudinary y a OpenWeatherMap | [ADR-0026](docs/adr/0026-fotos-en-cloudinary-con-urls-firmadas.md), [ADR-0027](docs/adr/0027-contexto-como-instantanea-por-incidencia.md) |

## Puesta en marcha rápida

```bash
cp .env.example .env
docker compose up -d --build  # bases de datos, RabbitMQ, Redis, backend, auditoría y panel web
cd src/frontend && npx expo start
```

Para levantar Prometheus (`http://localhost:9090`), Loki, Alloy y Grafana (`http://localhost:3000`), añade el perfil `observability`: `docker compose --profile observability up -d --build`.

Con el perfil `observability`, Grafana queda disponible en `http://localhost:3000` (usuario y contraseña de desarrollo: `admin` / `urbanpulse`). La guía completa está en [docs/development.md](docs/development.md).
El panel web queda disponible en `http://localhost:8081`. Para desarrollarlo con Vite, se puede ejecutar aparte desde `src/management-panel` con `npm ci` y `npm run dev`.

## Estructura del repositorio

```text
src/backend/    Backend Spring Boot (sus pruebas están en src/backend/src/test/)
src/context-service/ Servicio de contexto urbano (Spring Boot)
src/frontend/   Aplicación móvil React Native (Expo)
src/management-panel/ Panel web React (Vite + Leaflet)
scripts/        Generador del dataset sintético y scripts que preparan y ejecutan las pruebas de carga
load-tests/     Escenarios k6 y utilidades para pruebas de carga
observability/  Configuración de Prometheus, Loki y Alloy, y dashboards provisionados de Grafana
docs/           Documentación: arquitectura, desarrollo, despliegue, ADRs, documentos de diseño, requisitos y material de la asignatura
```

## Documentación

- [Arquitectura](docs/architecture.md)
- [Guía de desarrollo](docs/development.md)
- [Gestión de errores](docs/error-handling.md)
- [Observabilidad: logs, métricas y pruebas de carga](docs/observability.md)
- [Modelo de datos](docs/data-model/)
- [Mediciones de rendimiento](docs/benchmarks/)
- [Guía de despliegue](docs/deployment.md)
- [Decisiones de arquitectura (ADRs)](docs/adr/)
- [Documentos de diseño](docs/design-docs/)
- [Requisitos](docs/requirements.md)
- [Material de la asignatura](docs/course/)
- [Glosario](GLOSSARY.md)
- [Cómo contribuir](CONTRIBUTING.md)

## Licencia

El código de este proyecto se distribuye bajo la [licencia MIT](LICENSE). Los datos abiertos del Ayuntamiento de Málaga se rigen por [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), y los datos cartográficos de OpenStreetMap por la [Open Database License (ODbL)](https://www.openstreetmap.org/copyright). Estas licencias de datos no están cubiertas por la licencia del proyecto.

## Equipo

| Miembro | Rol | Área de desarrollo |
| --- | --- | --- |
| Alfonso ([@alraro](https://github.com/alraro)) | Team Leader y Product Owner | Core & Security Engineer |
| Andrea ([@apr2004](https://github.com/apr2004)) | Reviewer | Data & Performance Engineer |
| María ([@mmartinmaria](https://github.com/mmartinmaria)) | Tester | Mobile Engineer |
| Daniel ([@daniiroblees](https://github.com/daniiroblees)) | Maintainer | Ops Panel Engineer |

Proyecto de la asignatura: Desarrollo Software en Plataforma en la Nube, Universidad de Málaga.
