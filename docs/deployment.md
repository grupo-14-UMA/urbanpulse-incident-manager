# Guía de despliegue

Cómo construir y desplegar UrbanPulse. El entorno de desarrollo está en [development.md](development.md).

Por ahora UrbanPulse solo se despliega en local con Docker Compose. Esta guía se ampliará cuando se implementen el despliegue en la nube y la distribución de la aplicación móvil.

## Requisitos

- Docker y Docker Compose

## Versionado

Cada entrega se publica con una etiqueta y una release de GitHub siguiendo [SemVer](https://semver.org/lang/es/): `v0.1.0` para la Entrega 1, `v0.2.0` para la siguiente, etc. La etiqueta lleva el prefijo `v`; los archivos del proyecto declaran solo la versión SemVer, por ejemplo `0.2.0`.

Cuando los demás PR de la entrega ya estén fusionados en `main`, abre una PR de versionado con la versión de esa entrega. Hay cuatro archivos de versión repartidos entre tres componentes:

- **Aplicación móvil**: `src/frontend/package.json` y `src/frontend/app.json`.
- **Panel de gestión**: `src/management-panel/package.json`.
- **Backend**: `src/backend/pom.xml`.

Mantén también sincronizados `src/frontend/package-lock.json` y `src/management-panel/package-lock.json`. Desde `src/frontend` y `src/management-panel`, ejecuta `npm version 0.2.0 --no-git-tag-version` (sustituye `0.2.0` por la versión de la entrega); el comando actualiza `package.json` y su lockfile sin crear una etiqueta. Actualiza manualmente el campo `expo.version` de `src/frontend/app.json` y `<version>` de `src/backend/pom.xml` con la misma versión, sin el prefijo `v`.

Fusiona la PR de versionado en `main` antes de crear la etiqueta. No muevas etiquetas de releases anteriores. La release la crea el Maintainer cuando todos los PR de la entrega, incluida la actualización de versiones, están fusionados en `main`. Para la Entrega 2, por ejemplo:

```bash
gh release create v0.2.0 --target main --title "v0.2.0 - Entrega 2" --generate-notes
```

El comando crea la etiqueta sobre `main` y genera las notas a partir de los PR fusionados.

Cada entrega tiene un issue de release (`chore: release vX.Y.Z`) bloqueado por todos los issues de la entrega, así que solo se puede empezar cuando están cerrados. Tras publicar la release, el Maintainer cierra el issue de release, el epic de la entrega y su milestone:

```bash
gh issue close <release> --comment "Publicada v0.2.0"
gh issue close <epic> --comment "Entrega 2 publicada en v0.2.0"
gh api --method PATCH repos/{owner}/{repo}/milestones/<n> -f state=closed
```

## Construir el backend

```bash
git switch main
git pull
cd src/backend
./mvnw verify
```

## Despliegue local con Docker Compose

```bash
cp .env.example .env
docker compose up -d --build
docker compose ps
```

Compose construye la imagen del backend y la del panel, y arranca PostgreSQL con PostGIS (`postgis/postgis`). También arranca RabbitMQ y Redis: RabbitMQ conserva sus datos en un volumen con nombre; Redis no persiste datos, limita su memoria a 128 MB y usa `allkeys-lru`. Ambos tienen healthchecks y límites de memoria. El backend espera a que la base de datos esté lista antes de arrancar. El panel se compila en una etapa Node y se sirve con Nginx en `http://localhost:8081`. Nginx es el único puerto publicado a la red: sirve React y enruta `/api/context/` al servicio de contexto, `/api/audit/` al servicio de auditoría y el resto de `/api/` al backend. Los dos servicios nuevos pueden no estar en el Compose todavía; en ese caso, sus rutas devuelven 503 en formato `ApiErrorResponse` y el panel y el backend siguen funcionando. Las URLs upstream se configuran con `BACKEND_URL`, `CONTEXT_URL` y `AUDIT_URL`, que por defecto usan los nombres de servicio de Compose.

El backend y PostgreSQL publican sus puertos en `127.0.0.1` para desarrollo local. RabbitMQ (AMQP y gestión) y Redis también quedan limitados a `127.0.0.1` mediante `RABBITMQ_PORT`, `RABBITMQ_MANAGEMENT_PORT` y `REDIS_PORT`. Prometheus y Grafana también quedan limitados a `127.0.0.1` al activar el perfil `observability`. Desde otro dispositivo de la red se accede al panel y a la API por la IP del equipo que ejecuta Compose y el puerto de Nginx.

Compose comprueba la disponibilidad del backend con `GET /actuator/health` en el puerto de gestión interno (8081 por defecto); este puerto no se publica al host. Para ejecutar Prometheus, Loki, Alloy y Grafana junto al resto de servicios, usa `docker compose --profile observability up -d --build --wait`. Prometheus se publica en `http://localhost:9090` y Grafana en `http://localhost:3000` por defecto, solo en el equipo local; Loki no publica ningún puerto. Grafana provisiona los datasources de Prometheus y Loki y los dashboards de API, saturación, PostgreSQL, k6 y logs. El acceso anónimo está desactivado; las credenciales locales predeterminadas son `admin` / `urbanpulse`, configurables con `GRAFANA_ADMIN_USER` y `GRAFANA_ADMIN_PASSWORD`. Cambia la contraseña predeterminada fuera del entorno de desarrollo. Grafana solo aplica `GF_SECURITY_ADMIN_PASSWORD` al crear la base de datos del volumen `grafana_data`; cambiar `.env` después no cambia la contraseña guardada. Para restablecerla en una instancia existente, ejecuta `docker compose exec grafana grafana cli admin reset-admin-password '<nueva-contraseña>'`. Los puertos se pueden cambiar con `MANAGEMENT_SERVER_PORT`, `PROMETHEUS_PORT` y `GRAFANA_PORT` en `.env`. Prometheus scrapea el endpoint interno de RabbitMQ en el puerto 15692. Consulta [observabilidad](observability.md) para las métricas y los dashboards.

Las migraciones V7 y V8 del listado de incidencias requieren una ventana de mantenimiento en bases de datos con información. V7 añade columnas generadas almacenadas y PostgreSQL puede reescribir toda la tabla `Incident`; V8 crea los índices de paginación. Detén las instancias del backend que aceptan escrituras mientras se aplican ambas migraciones y vuelve a iniciarlas cuando Flyway termine. La duración depende del tamaño de la tabla y del almacenamiento. V10 sustituye el índice espacial y bloquea las escrituras en `Incident` mientras lo construye: alrededor de un segundo con un millón de incidencias. V11 cambia los identificadores a UUID y **vacía las tablas `User`, `Incident`, `Attachment` y `StatusChange`**, sin conservar sus datos ([ADR-0024](adr/0024-uuidv7-como-identificador-de-entidades.md)). En local, `docker compose down -v` lo deja todo limpio.

La migración V13 separa los reportes de las incidencias y borra las incidencias guardadas, con su historial y sus fotografías, que la tarea de `UnconfirmedPhoto` borra de Cloudinary; los usuarios se conservan. Se aplica sola al arrancar el backend sobre un volumen anterior.

Las fotografías se guardan en Cloudinary. Define `CLOUDINARY_URL` como secreto del entorno; sin ella todo funciona salvo subir y ver fotografías, que responden 503. El backend necesita salida HTTPS a `api.cloudinary.com`, y los clientes también, porque descargan de allí las fotografías.

El panel también puede ejecutarse en modo desarrollo con Vite en `http://localhost:5173`. Para ese modo, establece `MANAGEMENT_PANEL_ORIGIN=http://localhost:5173` en `.env` y recrea el backend; el valor predeterminado autoriza el origen del panel servido por Compose (`http://localhost:8081`).

Para detenerlo:

```bash
docker compose down       # los datos se conservan en el volumen
docker compose down -v    # borra también los datos
```

## Configuración

Compose lee las variables del fichero `.env` de la raíz:

| Variable | Descripción | Valor por defecto |
| --- | --- | --- |
| `POSTGRES_DB` | Nombre de la base de datos | `urbanpulse` |
| `POSTGRES_USER` | Usuario de la base de datos | `urbanpulse` |
| `POSTGRES_PASSWORD` | Contraseña de la base de datos | `urbanpulse` |
| `DB_PORT` | Puerto local (`127.0.0.1`) en el que se publica PostgreSQL | `5432` |
| `SERVER_PORT` | Puerto local (`127.0.0.1`) en el que se publica el backend | `8080` |
| `MANAGEMENT_SERVER_PORT` | Puerto de gestión del backend dentro del contenedor; no se publica | `8081` |
| `MANAGEMENT_PANEL_PORT` | Puerto del equipo, publicado a la red, para el panel y la API | `8081` |
| `BACKEND_URL` | URL del backend que usa Nginx | `http://backend:8080` |
| `CONTEXT_URL` | URL del servicio de contexto que usa Nginx | `http://context:8080` |
| `AUDIT_URL` | URL del servicio de auditoría que usa Nginx | `http://audit:8080` |
| `PROMETHEUS_PORT` | Puerto local (`127.0.0.1`) de Prometheus con el perfil `observability` | `9090` |
| `GRAFANA_PORT` | Puerto local (`127.0.0.1`) de Grafana con el perfil `observability` | `3000` |
| `RABBITMQ_USER` / `RABBITMQ_PASSWORD` | Credenciales locales del broker; valores solo para desarrollo | `urbanpulse` |
| `RABBITMQ_PORT` | Puerto AMQP publicado en `127.0.0.1` | `5672` |
| `RABBITMQ_MANAGEMENT_PORT` | Puerto de la interfaz web publicado en `127.0.0.1` | `15672` |
| `REDIS_PASSWORD` | Contraseña local de Redis; valor solo para desarrollo | `urbanpulse` |
| `REDIS_PORT` | Puerto Redis publicado en `127.0.0.1` | `6379` |
| `GRAFANA_ADMIN_USER` | Usuario administrador local de Grafana | `admin` |
| `GRAFANA_ADMIN_PASSWORD` | Contraseña administrador local de Grafana; valor predeterminado solo para desarrollo | `urbanpulse` |
| `MANAGEMENT_PANEL_ORIGIN` | Origen permitido por CORS para el panel; por defecto sigue `MANAGEMENT_PANEL_PORT` | `http://localhost:8081` |

Dentro de Compose el backend siempre se conecta a `db:5432` y escucha en el puerto `8080`; `DB_HOST` solo se usa al ejecutar el backend fuera de Docker.

El fichero `.env` no se versiona. Los valores por defecto solo sirven para el entorno local.

## Comprobaciones tras el despliegue

- [ ] `docker compose ps` muestra `db` como `healthy`, `backend` y `panel` en marcha.
- [ ] El panel carga en `http://localhost:8081` y puede iniciar sesión y consultar la API.
- [ ] El healthcheck de Compose consulta `/actuator/health` en el puerto de gestión del backend.
- [ ] Si se activa el perfil `observability`, Prometheus carga en `http://localhost:9090` y su objetivo del backend aparece `UP` en `/targets`.
- [ ] Grafana carga en `http://localhost:3000`, solicita autenticación y muestra los cinco dashboards provisionados.
- [ ] En Grafana Explore, la fuente Loki devuelve líneas con `{service="backend"}`.
- [ ] Swagger UI de incidencias carga en `http://localhost:8081/swagger/incidents/`.
- [ ] Cuando los servicios existan, sus Swagger UI cargan en `http://localhost:8081/swagger/context/` y `http://localhost:8081/swagger/audit/`.
- [ ] `docker compose logs panel` muestra los logs de acceso de Nginx en JSON.
- [ ] No hay errores en `docker compose logs backend`.

## Integración continua

Los tres workflows de GitHub Actions se ejecutan en cada pull request dirigido a `main`:

- `.github/workflows/backend-ci.yml` prepara Java 21 y lanza `./mvnw verify` en `src/backend`, que compila el backend y ejecuta sus pruebas contra PostgreSQL con PostGIS mediante Testcontainers.
- `.github/workflows/management-panel-ci.yml` instala las dependencias del panel con `npm ci` y ejecuta `npm run build`.
- `.github/workflows/mobile-app-ci.yml` instala las dependencias de la aplicación móvil con `npm ci` y ejecuta `npm run lint` y `npm test -- --runInBand`.

El despliegue no está automatizado.
