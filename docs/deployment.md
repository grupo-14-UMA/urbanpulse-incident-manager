# Guía de despliegue

Cómo construir y desplegar UrbanPulse. El entorno de desarrollo está en [development.md](development.md).

UrbanPulse se ejecuta en local con Docker Compose y tiene un procedimiento de demostración en una instancia EC2. El despliegue de AWS es un intento de una sola instancia, sin alta disponibilidad ni despliegue automático.

## Requisitos

- Docker y Docker Compose

## Versionado

Cada entrega se publica con una etiqueta y una release de GitHub siguiendo [SemVer](https://semver.org/lang/es/): `v0.1.0` para la Entrega 1, `v0.2.0` para la siguiente, etc. La etiqueta lleva el prefijo `v`; los archivos del proyecto declaran solo la versión SemVer, por ejemplo `0.2.0`.

Cuando los demás PR de la entrega ya estén fusionados en `main`, abre una PR de versionado con la versión de esa entrega. Hay seis archivos de versión repartidos entre cinco componentes:

- **Aplicación móvil**: `src/frontend/package.json` y `src/frontend/app.json`.
- **Panel de gestión**: `src/management-panel/package.json`.
- **Backend**: `src/backend/pom.xml`.
- **Servicio de contexto**: `src/context-service/pom.xml`.
- **Servicio de auditoría**: `src/audit-service/pom.xml`.

Mantén también sincronizados `src/frontend/package-lock.json` y `src/management-panel/package-lock.json`. Desde `src/frontend` y `src/management-panel`, ejecuta `npm version 0.2.0 --no-git-tag-version` (sustituye `0.2.0` por la versión de la entrega); el comando actualiza `package.json` y su lockfile sin crear una etiqueta. Actualiza manualmente el campo `expo.version` de `src/frontend/app.json` y `<version>` de `src/backend/pom.xml`, `src/context-service/pom.xml` y `src/audit-service/pom.xml` con la misma versión, sin el prefijo `v`.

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

Compose construye las imágenes del backend, de los servicios de contexto y auditoría y del panel, y arranca dos PostgreSQL con PostGIS (`postgis/postgis`), el del backend (`db`) y el del servicio de contexto (`db-context`), y un PostgreSQL para el de auditoría (`db-audit`). También arranca RabbitMQ y Redis: RabbitMQ conserva sus datos en un volumen con nombre; Redis no persiste datos, limita su memoria a 128 MB y usa `allkeys-lru`. Ambos tienen healthchecks y límites de memoria. El backend espera a que la base de datos esté lista antes de arrancar, pero no a RabbitMQ: si está caído, el backend funciona y los eventos esperan en la base de datos hasta que vuelve. Tampoco espera a Redis: si está caído, el backend sigue `healthy` y calcula los indicadores del dashboard en cada petición, y vuelve a usar la caché solo, en menos de medio minuto. Si los logs muestran `Events without a queue`, ninguna cola recibió esos eventos; se pueden [reenviar](development.md#eventos-y-rabbitmq) durante 7 días. El servicio de contexto funciona igual: espera a su base de datos, pero no a RabbitMQ, y los eventos lo esperan en la cola; tampoco a Redis, y si está caído pide el tiempo en cada incidencia. Necesita salida HTTPS a `datosabiertos.malaga.eu` para cargar los datos abiertos; sin ella arranca y lo intenta de nuevo cada noche. También a `api.openweathermap.org` para el tiempo; sin ella, o sin `OPENWEATHERMAP_API_KEY`, los contextos quedan sin él. El de auditoría espera a `db-audit`, pero no a RabbitMQ: sin él se puede consultar el registro, y los eventos lo esperan en la cola. Los que agotan sus intentos se pueden [reprocesar](development.md#reprocesar-los-eventos-fallidos-de-auditoría). `context` y `audit` tienen un límite de memoria de 768 MB cada uno, y `db-context` y `db-audit`, de 512 MB. El panel se compila en una etapa Node y se sirve con Nginx en `http://localhost:8081`. Nginx es el único puerto publicado a la red: sirve React y enruta `/api/context/` al servicio de contexto, `/api/audit/` al servicio de auditoría y el resto de `/api/` al backend. Si falta un servicio, sus rutas devuelven 503 en formato `ApiErrorResponse` y el resto sigue funcionando. Las URLs upstream se configuran con `BACKEND_URL`, `CONTEXT_URL` y `AUDIT_URL`, que por defecto usan los nombres de servicio de Compose.

El backend, PostgreSQL y las bases de datos de contexto y auditoría publican sus puertos en `127.0.0.1` para desarrollo local; los servicios de contexto y auditoría solo son accesibles a través de Nginx. RabbitMQ (AMQP y gestión) y Redis también quedan limitados a `127.0.0.1` mediante `RABBITMQ_PORT`, `RABBITMQ_MANAGEMENT_PORT` y `REDIS_PORT`. Prometheus y Grafana también quedan limitados a `127.0.0.1` al activar el perfil `observability`. Desde otro dispositivo de la red se accede al panel y a la API por la IP del equipo que ejecuta Compose y el puerto de Nginx.

Compose comprueba la disponibilidad del backend y de los servicios de contexto y auditoría con `GET /actuator/health` en su puerto de gestión interno (8081; el del backend se puede cambiar); este puerto no se publica al host. Para ejecutar Prometheus, Loki, Alloy y Grafana junto al resto de servicios, usa `docker compose --profile observability up -d --build --wait`. Prometheus se publica en `http://localhost:9090` y Grafana en `http://localhost:3000` por defecto, solo en el equipo local; Loki no publica ningún puerto. Grafana provisiona los datasources de Prometheus y Loki y los dashboards de API, saturación, PostgreSQL, k6 y logs. El acceso anónimo está desactivado; las credenciales locales predeterminadas son `admin` / `urbanpulse`, configurables con `GRAFANA_ADMIN_USER` y `GRAFANA_ADMIN_PASSWORD`. Cambia la contraseña predeterminada fuera del entorno de desarrollo. Grafana solo aplica `GF_SECURITY_ADMIN_PASSWORD` al crear la base de datos del volumen `grafana_data`; cambiar `.env` después no cambia la contraseña guardada. Para restablecerla en una instancia existente, ejecuta `docker compose exec grafana grafana cli admin reset-admin-password '<nueva-contraseña>'`. Los puertos se pueden cambiar con `MANAGEMENT_SERVER_PORT`, `PROMETHEUS_PORT` y `GRAFANA_PORT` en `.env`. Prometheus scrapea el endpoint interno de RabbitMQ en el puerto 15692. Consulta [observabilidad](observability.md) para las métricas y los dashboards.

Las migraciones V7 y V8 del listado de incidencias requieren una ventana de mantenimiento en bases de datos con información. V7 añade columnas generadas almacenadas y PostgreSQL puede reescribir toda la tabla `Incident`; V8 crea los índices de paginación. Detén las instancias del backend que aceptan escrituras mientras se aplican ambas migraciones y vuelve a iniciarlas cuando Flyway termine. La duración depende del tamaño de la tabla y del almacenamiento. V10 sustituye el índice espacial y bloquea las escrituras en `Incident` mientras lo construye: alrededor de un segundo con un millón de incidencias. V11 cambia los identificadores a UUID y **vacía las tablas `User`, `Incident`, `Attachment` y `StatusChange`**, sin conservar sus datos ([ADR-0024](adr/0024-uuidv7-como-identificador-de-entidades.md)). En local, `docker compose down -v` lo deja todo limpio.

La migración V13 separa los reportes de las incidencias y borra las incidencias guardadas, con su historial y sus fotografías, que la tarea de `UnconfirmedPhoto` borra de Cloudinary; los usuarios se conservan. Se aplica sola al arrancar el backend sobre un volumen anterior.

La migración V16 añade `resolved_at` a `Incident`, lo rellena y construye cuatro índices. Bloquea las escrituras en la tabla mientras dura; solo los índices tardan unos 3 segundos con un millón de incidencias.

La migración V17 añade el estado `MERGED` y `merged_into_id` a `Incident`. Bloquea las escrituras en la tabla mientras comprueba las filas existentes contra sus restricciones nuevas.

Las fotografías se guardan en Cloudinary. Define `CLOUDINARY_URL` como secreto del entorno; sin ella todo funciona salvo subir y ver fotografías, que responden 503. El backend necesita salida HTTPS a `api.cloudinary.com`, y los clientes también, porque descargan de allí las fotografías.

El panel también puede ejecutarse en modo desarrollo con Vite en `http://localhost:5173`. Para ese modo, establece `MANAGEMENT_PANEL_ORIGIN=http://localhost:5173` en `.env` y recrea el backend; el valor predeterminado autoriza el origen del panel servido por Compose (`http://localhost:8081`).

Para detenerlo:

```bash
docker compose down       # los datos se conservan en el volumen
docker compose down -v    # borra también los datos
```

## Demostración en AWS con EC2

Este procedimiento describe la demostración de la issue [#211](https://github.com/grupo-14-UMA/urbanpulse-incident-manager/issues/211) y la decisión aceptada en [ADR-0029](adr/0029-despliegue-de-demostracion-en-aws.md). No sustituye a un despliegue de producción. La cuenta, el operador y las incidencias de la prueba son desechables y contienen solo datos sintéticos.

### Parámetros de la instancia

La referencia de la demostración es una instancia EC2 `t3.small` Ubuntu Server LTS x86-64 en `eu-north-1`, con 2 vCPU, 2 GiB de memoria y disco raíz gp3 de 20 GiB. Es una sola máquina, sin alta disponibilidad. El gasto depende del plan, el tiempo encendida, la dirección IPv4 pública y el almacenamiento. Antes de crear recursos, revisa los precios vigentes y configura una alerta de presupuesto; la alerta no detiene recursos. Al terminar, comprueba Billing y elimina los recursos que ya no uses.

El backend, los servicios de contexto y auditoría y el panel se construyen fuera de EC2 para `linux/amd64`, se etiquetan con el commit desplegado y se cargan desde un archivo local. `compose.aws.yaml` desactiva `build` y las descargas de estas cuatro imágenes. Docker Compose descarga PostGIS y PostgreSQL si aún no están en EC2. El stack expone solo Nginx en 80/443; las bases de datos, el backend y los servicios de contexto y auditoría quedan en la red privada de Compose.

La configuración consta de `docker-compose.yml`, `deploy/aws/compose.aws.yaml`, la plantilla `deploy/aws/nginx-https.conf.template`, los dos hooks `deploy/aws/certbot-*.sh`, `observability/postgres/monitor-role.sh` y `deploy/postgres/audit-users.sh`. Copia todos esos archivos conservando sus rutas relativas antes de arrancar Compose. Si falta un archivo montado, Docker puede crear un directorio en su lugar y el servicio no arrancará correctamente.

Recién arrancado en local, el stack sin auditoría usa unos **1.070 MiB**: el backend, 494; el servicio de contexto, 277; RabbitMQ, 121; cada base de datos, unos 75; Redis, 12; y el panel, 10. `audit` y `db-audit` pueden usar hasta 768 y 512 MiB más; son límites, no consumo medido. La instancia de referencia tiene 2 GiB: mide el conjunto antes de desplegarlo. Esta medición no representa una carga real en AWS ni demuestra capacidad de producción; esta demo no sustituye las pruebas de rendimiento del proyecto.

### Actualizar las imágenes desplegadas

Comprueba siempre qué commit y qué migraciones hay desplegados antes de actualizar la base. La release `v0.2.0` contiene migraciones V1–V8; `v0.3.0` contiene V1–V10. La V11 del código posterior convierte los IDs de usuarios e incidencias a UUID y vacía las tablas `User`, `Incident`, `Attachment` y `StatusChange`. **No despliegues una imagen que incluya V11 sobre datos que quieras conservar.** La etiqueta de imagen en EC2 debe ser el SHA del commit, no `latest` ni el número de versión del repositorio.

Para registrar el estado real de una instancia, inspecciona el contenedor y consulta el historial de Flyway antes de cargar una imagen nueva:

```bash
cd ~/urbanpulse
BACKEND_CONTAINER=$(docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml ps -q backend)
docker inspect "$BACKEND_CONTAINER" --format 'configured_image={{.Config.Image}} image_id={{.Image}}'
docker image inspect "$(docker inspect "$BACKEND_CONTAINER" --format '{{.Image}}')" --format '{{json .Config.Labels}}'
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml exec -T db sh -lc 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT version, description, installed_on FROM flyway_schema_history WHERE success ORDER BY installed_rank"'
```

El SHA solo se puede identificar desde la etiqueta o los metadatos de la imagen si se guardó al construirla. Si la imagen existente no incluye el SHA, no lo deduzcas del número SemVer: anota el ID de imagen y deja el commit como no identificado.

Antes de migrar, confirma que aceptas perder las cuentas, incidencias, adjuntos e historial actuales: Flyway V11 ejecuta `TRUNCATE` sobre esas tablas al convertir sus IDs a UUID. El volcado siguiente conserva una copia por si hace falta recuperar datos, pero no evita esa migración ni se debe restaurar sobre el esquema nuevo.

Desde la raíz del repositorio, en PowerShell:

```powershell
$ImageTag = (git rev-parse --short=12 HEAD).Trim()
docker buildx build --platform linux/amd64 --load -t "urbanpulse-incident-manager-backend:$ImageTag" .\src\backend
docker buildx build --platform linux/amd64 --load -t "urbanpulse-incident-manager-context:$ImageTag" .\src\context-service
docker buildx build --platform linux/amd64 --load -t "urbanpulse-incident-manager-audit:$ImageTag" .\src\audit-service
docker buildx build --platform linux/amd64 --load -t "urbanpulse-incident-manager-panel:$ImageTag" .\src\management-panel
docker save -o ".\urbanpulse-$ImageTag-images.tar" "urbanpulse-incident-manager-backend:$ImageTag" "urbanpulse-incident-manager-context:$ImageTag" "urbanpulse-incident-manager-audit:$ImageTag" "urbanpulse-incident-manager-panel:$ImageTag"
scp -i "<ruta-a-la-clave.pem>" ".\urbanpulse-$ImageTag-images.tar" ubuntu@<ELASTIC_IP>:~/urbanpulse/
```

Antes de ejecutar cualquier comando Compose con el override actualizado, edita `~/urbanpulse/.env`, comprueba que tiene todas las variables de la [tabla](#variables-privadas-de-la-ec2) y añade o sustituye `AWS_IMAGE_TAG` por el mismo SHA corto usado al construir las imágenes. Copia también los ficheros actualizados de Compose según el paso 3 de «Preparar y arrancar». Hay que definir el tag antes del respaldo: si falta, Compose falla al resolver la configuración incluso cuando solo se ejecuta `pg_dump`.

En la EC2, guarda el estado actual y carga las imágenes nuevas:

```bash
cd ~/urbanpulse
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml exec -T db sh -lc 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' > ~/urbanpulse/pre-v11-backup.sql
chmod 600 ~/urbanpulse/pre-v11-backup.sql
docker load -i ~/urbanpulse/urbanpulse-<COMMIT>-images.tar
docker image inspect urbanpulse-incident-manager-backend:<COMMIT> urbanpulse-incident-manager-context:<COMMIT> urbanpulse-incident-manager-audit:<COMMIT> urbanpulse-incident-manager-panel:<COMMIT> --format '{{.RepoTags}} {{.Id}}'
```

Recrea backend, servicios de contexto y auditoría y panel; el backend aplicará V11 y las migraciones posteriores:

```bash
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml up -d --no-build --force-recreate --wait backend context audit panel
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml ps
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml logs --tail=100 backend context audit panel
```

Cuando `backend` esté healthy, vuelve a crear el operador con el SQL UUIDv7 de la sección siguiente y registra de nuevo datos sintéticos. Después verifica login, API, HTTPS y las publicaciones de puertos. Borra el archivo `.tar` después de cargarlo; conserva o elimina el respaldo SQL según la política de la demo.

### Red y TLS

El Security Group debe permitir:

| Puerto | Entrada | Uso |
| --- | --- | --- |
| TCP 80 | Internet | Redirección a HTTPS y validación HTTP-01 de Certbot durante la renovación |
| TCP 443 | Internet | Panel y API con TLS |
| TCP 22 | Solo la IP administrativa actual con máscara `/32` | SSH; actualiza esta regla si cambia la IP. No publiques el rango en el repositorio. |

No abras puertos para PostgreSQL (`5432`), backend (`8080`), gestión (`8081`), Grafana (`3000`), RabbitMQ o Redis. El Compose de AWS elimina las publicaciones host de las bases de datos y del backend. Los contenedores se comunican por la red privada de Compose.

Configura un registro DNS para el hostname público elegido y apunta a la Elastic IP. Si usas Cloudflare, deja el proxy desactivado durante la primera emisión del certificado; después de configurar TLS, activa el proxy y el modo SSL/TLS **Full (strict)**. Certbot guarda los certificados bajo `/etc/letsencrypt/live/<PUBLIC_HOSTNAME>/`. Verifica que `certbot.timer` y los hooks de parada/reinicio del panel están activos para renovar con HTTP-01. Revisa el coste de IPv4 pública en Billing y libera la dirección al eliminar la demo.

### Variables privadas de la EC2

Crea `~/urbanpulse/.env` directamente en la EC2 y dale permisos `600`. No copies valores reales al repositorio, a un chat, ni a las imágenes. Genera contraseñas nuevas para este entorno; no reutilices las del ejemplo.

Variables que necesita el Compose de AWS:

| Variable | Contenido que debes configurar |
| --- | --- |
| `POSTGRES_DB` | Nombre de la base de datos de la demo |
| `POSTGRES_USER` | Usuario de la aplicación en PostgreSQL |
| `POSTGRES_PASSWORD` | Contraseña aleatoria exclusiva para esta base |
| `POSTGRES_MONITOR_USER` | Usuario de monitorización creado por el init script de PostgreSQL |
| `POSTGRES_MONITOR_PASSWORD` | Contraseña aleatoria exclusiva para el usuario de monitorización |
| `CONTEXT_DB_NAME` | Nombre de la base de datos del servicio de contexto |
| `CONTEXT_DB_USER` | Usuario de esa base de datos |
| `CONTEXT_DB_PASSWORD` | Contraseña aleatoria exclusiva para esa base de datos |
| `AUDIT_POSTGRES_DB` | Base aislada de auditoría |
| `AUDIT_MIGRATION_USER` / `AUDIT_MIGRATION_PASSWORD` | Cuenta de Flyway del servicio de auditoría |
| `AUDIT_DB_USER` / `AUDIT_DB_PASSWORD` | Cuenta de ejecución de auditoría, limitada a leer e insertar |
| `RABBITMQ_USER` | Usuario de RabbitMQ |
| `RABBITMQ_PASSWORD` | Contraseña aleatoria exclusiva para RabbitMQ |
| `REDIS_PASSWORD` | Contraseña aleatoria exclusiva para Redis |
| `JWT_SECRET` | Secreto aleatorio de al menos 32 bytes para firmar tokens |
| `CLOUDINARY_URL` | Credencial secreta `cloudinary://<api_key>:<api_secret>@<cloud_name>` |
| `OPENWEATHERMAP_API_KEY` | Clave secreta de OpenWeatherMap. Opcional: sin ella los contextos no tienen tiempo |
| `PUBLIC_HOSTNAME` | Hostname DNS público, por ejemplo `urbanpulse.example.com` |
| `AWS_IMAGE_TAG` | SHA corto del commit usado para construir las cuatro imágenes |
| `MANAGEMENT_PANEL_ORIGIN` | `https://<PUBLIC_HOSTNAME>` |
| `BACKEND_URL` | `http://backend:8080` |
| `CONTEXT_URL` | `http://context:8080` |
| `AUDIT_URL` | `http://audit:8080` |
| `MANAGEMENT_SERVER_PORT` | `8081`, solo interno para healthcheck |
| `LOG_LEVEL` | `INFO` |

No pongas `SPRING_FLYWAY_LOCATIONS` en `.env`: el override de AWS fija `classpath:db/migration`, así las cuentas de `db/dev-seed` no se insertan en una base nueva. Si ya arrancaste Compose con la configuración de desarrollo en EC2, verifica primero si su volumen contiene datos; para una demo nueva, bórralo solo después de confirmar que todo lo que contiene es desechable. El comando de borrado completo está en «Parar y borrar la demostración».

Genera secretos hexadecimales para que se puedan escribir en `.env` sin caracteres especiales de Compose:

```bash
openssl rand -hex 32
```

Ejecuta el comando por separado para `POSTGRES_PASSWORD`, `POSTGRES_MONITOR_PASSWORD`, `CONTEXT_DB_PASSWORD`, `RABBITMQ_PASSWORD`, `REDIS_PASSWORD` y `JWT_SECRET`. No reutilices valores entre variables. Pega `CLOUDINARY_URL`, desde el panel de Cloudinary, y `OPENWEATHERMAP_API_KEY`, desde el de OpenWeather, solo en el `.env` de la EC2.

### Preparar y arrancar

1. Crea una instancia EC2 con Ubuntu Server LTS x86-64, una clave SSH y un Security Group con TCP 22 limitado a tu IP `/32` y TCP 80/443 abierto. Reserva una Elastic IP y asígnala a la instancia. Comprueba en AWS Pricing/Billing el coste de EC2, EBS e IPv4 y activa una alerta de presupuesto.

2. Instala Docker Engine, el plugin Compose y Certbot en EC2. En Ubuntu puedes usar los paquetes de la distribución; confirma que `docker compose version` funciona y que `certbot --version` responde. Habilita Docker al iniciar el sistema:

   ```bash
   sudo apt update
   sudo apt install -y docker.io docker-compose-v2 certbot
   sudo systemctl enable --now docker
   sudo usermod -aG docker "$USER"
   ```

   Cierra y vuelve a abrir SSH para que se aplique el grupo `docker`. En el proveedor DNS, crea un registro A para `<PUBLIC_HOSTNAME>` que apunte a la Elastic IP. Con Cloudflare, mantén el proxy desactivado hasta emitir el certificado.

3. En PowerShell, genera primero el archivo `.tar` con los comandos de construcción y guardado de imágenes de [«Actualizar las imágenes desplegadas»](#actualizar-las-im%C3%A1genes-desplegadas). Después crea el directorio remoto y copia **todos** los archivos requeridos y ese `.tar`, conservando su estructura. Sustituye `<ELASTIC_IP>`, `<ruta-a-la-clave.pem>` y `<COMMIT>`:

   ```powershell
   $RemoteHost = "ubuntu@<ELASTIC_IP>"
   ssh -i "<ruta-a-la-clave.pem>" $RemoteHost "mkdir -p ~/urbanpulse/deploy/aws ~/urbanpulse/observability/postgres"
   scp -i "<ruta-a-la-clave.pem>" .\docker-compose.yml "${RemoteHost}:~/urbanpulse/"
   scp -i "<ruta-a-la-clave.pem>" .\deploy\aws\compose.aws.yaml .\deploy\aws\nginx-https.conf.template .\deploy\aws\certbot-pre-renew.sh .\deploy\aws\certbot-post-renew.sh "${RemoteHost}:~/urbanpulse/deploy/aws/"
   scp -i "<ruta-a-la-clave.pem>" .\observability\postgres\monitor-role.sh "${RemoteHost}:~/urbanpulse/observability/postgres/"
   scp -i "<ruta-a-la-clave.pem>" .\urbanpulse-<COMMIT>-images.tar "${RemoteHost}:~/urbanpulse/"
   ```

4. Desde PowerShell, abre una sesión SSH y crea `~/urbanpulse/.env` con los valores privados descritos arriba. Escribe `AWS_IMAGE_TAG=<COMMIT>`, configura un hostname que resuelva a la Elastic IP y fija permisos `600`:

   ```powershell
   ssh -i "<ruta-a-la-clave.pem>" ubuntu@<ELASTIC_IP>
   ```

   En la EC2, edita el fichero y guarda los valores de la tabla. No pegues secretos en comandos que queden en el historial del shell:

   ```bash
   cd ~/urbanpulse
   nano .env
   chmod 600 .env
   ```

   Comprueba los permisos del `.env`:

   ```bash
   cd ~/urbanpulse
   stat -c '%a %n' .env
   ```

   Debe mostrar `600 .env`. Instala los hooks del repositorio y activa el temporizador de Certbot para que las renovaciones liberen el puerto 80 antes de iniciar el servidor temporal. `install -D` crea los directorios de hooks en una instancia limpia:

   ```bash
   cd ~/urbanpulse
   sudo install -D -m 755 deploy/aws/certbot-pre-renew.sh /etc/letsencrypt/renewal-hooks/pre/urbanpulse-stop-panel.sh
   sudo install -D -m 755 deploy/aws/certbot-post-renew.sh /etc/letsencrypt/renewal-hooks/post/urbanpulse-start-panel.sh
   sudo systemctl enable --now certbot.timer
   sudo systemctl list-timers certbot.timer
   ```

5. Carga las imágenes y solicita el certificado antes de arrancar el panel TLS. Sustituye `<PUBLIC_HOSTNAME>` por el mismo nombre que guardaste en `.env`:

   ```bash
   cd ~/urbanpulse
   docker load -i urbanpulse-<COMMIT>-images.tar
   sudo certbot certonly --standalone -d "<PUBLIC_HOSTNAME>"
   ```

   Certbot necesita que el DNS apunte a la Elastic IP y que el puerto 80 llegue al host. Después, configura Cloudflare en **Full (strict)** si usas su proxy.

6. Valida la configuración, descarga PostgreSQL si hace falta y arranca sin construir imágenes:

   ```bash
   cd ~/urbanpulse
   sudo systemctl enable --now docker
   docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml config --quiet
   docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml pull db db-context db-audit
   docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml up -d --no-build --wait
   docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml ps
   ```

### Crear el operador de demostración

El endpoint público `/api/auth/register` solo crea ciudadanos. No habilites `db/dev-seed` para obtener un operador. Para esta demo, inserta una cuenta `OPERATOR` directamente desde una sesión local de `psql`; la base no publica su puerto en la red y PostgreSQL guarda únicamente el hash BCrypt. La contraseña se solicita oculta y no se escribe en el repositorio.

No uses las credenciales `dev` / `urbanpulse`: son fáciles de adivinar y este panel es público. Crea un operador desechable con un correo propio de prueba y una contraseña aleatoria, y guárdala en tu gestor de contraseñas.

Genera un UUIDv7 para la cuenta en la EC2:

```bash
python3 -c 'import secrets,time,uuid; ms=int(time.time()*1000); n=(ms<<80)|(0x7<<76)|(secrets.randbits(12)<<64)|(0b10<<62)|secrets.randbits(62); print(uuid.UUID(int=n))'
```

Genera también una contraseña temporal distinta para el operador y guárdala solo en tu gestor de contraseñas mientras haces la prueba:

```bash
openssl rand -base64 32
```

Lee la contraseña sin mostrarla en el terminal, expórtala solo para la sesión y abre `psql` dentro del contenedor. Al salir, elimina la variable del entorno:

```bash
cd ~/urbanpulse
read -r -s -p 'Contraseña temporal del operador: ' OP_PASSWORD
printf '\n'
export OP_PASSWORD
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml exec -it -e OP_PASSWORD db sh -lc 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
unset OP_PASSWORD
```

En el prompt de `psql`, ejecuta el bloque. Sustituye `<UUIDv7-generado>` por el UUID que acabas de generar. `\getenv` lee la contraseña del entorno que Docker pasa al contenedor; no la escribas en el prompt ni en el historial:

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
\prompt 'Nombre del operador: ' operator_name
\prompt 'Email del operador: ' operator_email
\getenv operator_password OP_PASSWORD
INSERT INTO "User" ("id", "name", "email", "password_hash", "role_id")
VALUES ('<UUIDv7-generado>', btrim(:'operator_name'), lower(btrim(:'operator_email')),
        crypt(:'operator_password', gen_salt('bf', 12)), 2);
\unset operator_password
```

El `2` corresponde al rol `OPERATOR` de la migración V2. Sal de `psql` con `\q`; el comando de shell elimina `OP_PASSWORD` al volver. Si el correo ya existe o `pgcrypto` no está disponible, detente y revisa el error; no cambies el rol de una cuenta ciudadana. Esta cuenta es temporal y no debe reutilizarse fuera de la demo.

Para probar el panel, usa `https://<PUBLIC_HOSTNAME>`. Crea primero un ciudadano desechable y unas incidencias sintéticas desde la app o la API; el despliegue no incluye datos sembrados. Inicia sesión como operador y confirma que la lista y el detalle del panel muestran esas incidencias y sus cambios de estado; verificar solo el login no comprueba el flujo de gestión. Comprueba también que HTTP redirige a HTTPS y que solo los puertos 80/443 son públicos, además del SSH restringido.

### Parar y borrar la demostración

Para limpiar los datos locales de la EC2, ejecuta esto solo si la base contiene exclusivamente datos sintéticos de la demo:

```bash
cd ~/urbanpulse
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml down -v --remove-orphans
```

Después, en la consola EC2, termina la instancia y comprueba que el volumen raíz gp3 se elimina con ella. Ve a **EC2 → Network & Security → Elastic IP addresses**, desasocia y libera la Elastic IP para detener su facturación. Revisa y elimina cualquier volumen EBS o snapshot que haya quedado. Elimina las reglas y el Security Group si ya no los usa otra instancia. El presupuesto puede quedarse activo como protección.

Si se subieron fotos de prueba, bórralas también en Cloudinary: eliminar la base de datos de EC2 no elimina recursos del servicio externo. El borrado de la EC2 tampoco elimina el registro DNS; el responsable del dominio debe quitar o actualizar el registro A.

Al cerrar la prueba, anota en la PR el coste que muestre AWS Billing, el commit/versión que se desplegó, las comprobaciones realizadas y si todos los recursos se borraron. Los créditos restantes no sustituyen esa medición de coste.

## Configuración

Compose lee las variables del fichero `.env` de la raíz:

| Variable | Descripción | Valor por defecto |
| --- | --- | --- |
| `POSTGRES_DB` | Nombre de la base de datos | `urbanpulse` |
| `POSTGRES_USER` | Usuario de la base de datos | `urbanpulse` |
| `POSTGRES_PASSWORD` | Contraseña de la base de datos | `urbanpulse` |
| `CONTEXT_DB_NAME`, `CONTEXT_DB_USER`, `CONTEXT_DB_PASSWORD` | Nombre, usuario y contraseña de la base de datos del servicio de contexto | `urbanpulse_context` |
| `CONTEXT_DB_PORT` | Puerto local (`127.0.0.1`) en el que se publica la base de datos de contexto | `5434` |
| `AUDIT_POSTGRES_DB` | Nombre de la base aislada de auditoría | `urbanaudit` |
| `AUDIT_MIGRATION_USER` / `AUDIT_MIGRATION_PASSWORD` | Cuenta de Flyway y dueña de la función de particiones | `audit_migrator` / `audit_migrator_dev` |
| `AUDIT_DB_USER` / `AUDIT_DB_PASSWORD` | Cuenta de ejecución de auditoría con permisos de lectura e inserción | `audit_service` / `audit_service_dev` |
| `AUDIT_DB_PORT_HOST` | Puerto local de la base de auditoría | `5433` |
| `CONTEXT_RADIUS_METERS`, `CONTEXT_RETRY_DELAY` | Radio de los elementos cercanos y espera entre intentos de un evento que falla; están en [development.md](development.md) | `500`, `30s` |
| `OPENWEATHERMAP_API_KEY` | Clave secreta de OpenWeatherMap, solo para el servicio de contexto. Sin ella los contextos no tienen tiempo | Vacío |
| `OPENWEATHERMAP_URL` | URL del proveedor del tiempo | `https://api.openweathermap.org` |
| `DB_PORT` | Puerto local (`127.0.0.1`) en el que se publica PostgreSQL | `5432` |
| `SERVER_PORT` | Puerto local (`127.0.0.1`) en el que se publica el backend | `8080` |
| `MANAGEMENT_SERVER_PORT` | Puerto de gestión del backend dentro del contenedor; no se publica | `8081` |
| `MANAGEMENT_PANEL_PORT` | Puerto del equipo, publicado a la red, para el panel y la API | `8081` |
| `BACKEND_URL` | URL del backend que usa Nginx | `http://backend:8080` |
| `CONTEXT_URL` | URL del servicio de contexto que usa Nginx | `http://context:8080` |
| `AUDIT_URL` | URL del servicio de auditoría que usa Nginx | `http://audit:8080` |
| `PUBLIC_HOSTNAME` | Hostname de AWS para Nginx TLS; en `.env.example` usa `urbanpulse.example.com` | `urbanpulse.example.com` |
| `AWS_IMAGE_TAG` | SHA corto de las imágenes de backend, contexto, auditoría y panel en el Compose de AWS | Solo AWS |
| `PROMETHEUS_PORT` | Puerto local (`127.0.0.1`) de Prometheus con el perfil `observability` | `9090` |
| `GRAFANA_PORT` | Puerto local (`127.0.0.1`) de Grafana con el perfil `observability` | `3000` |
| `RABBITMQ_USER` / `RABBITMQ_PASSWORD` | Credenciales locales del broker, que también usan el backend y el servicio de contexto; valores solo para desarrollo. Solo se aplican al crear `rabbitmq_data`; para cambiar la contraseña después, ejecuta `docker compose exec rabbitmq rabbitmqctl change_password <usuario> <nueva-contraseña>` | `urbanpulse` |
| `RABBITMQ_PORT` | Puerto AMQP publicado en `127.0.0.1` | `5672` |
| `RABBITMQ_MANAGEMENT_PORT` | Puerto de la interfaz web publicado en `127.0.0.1` | `15672` |
| `REDIS_PASSWORD` | Contraseña local de Redis, que también usan el backend y el servicio de contexto; valor solo para desarrollo | `urbanpulse` |
| `REDIS_PORT` | Puerto Redis publicado en `127.0.0.1` | `6379` |
| `GRAFANA_ADMIN_USER` | Usuario administrador local de Grafana | `admin` |
| `GRAFANA_ADMIN_PASSWORD` | Contraseña administrador local de Grafana; valor predeterminado solo para desarrollo | `urbanpulse` |
| `MANAGEMENT_PANEL_ORIGIN` | Origen permitido por CORS para el panel; por defecto sigue `MANAGEMENT_PANEL_PORT` | `http://localhost:8081` |

Dentro de Compose el backend siempre se conecta a `db:5432` y escucha en el puerto `8080`; `DB_HOST` solo se usa al ejecutar el backend fuera de Docker.

El fichero `.env` no se versiona. Los valores por defecto solo sirven para el entorno local.

## Comprobaciones tras el despliegue

- [ ] `docker compose ps` muestra `db`, `db-context`, `db-audit`, `rabbitmq`, `redis`, `backend`, `context` y `audit` como `healthy`, y `panel` en marcha.
- [ ] El panel carga en `http://localhost:8081` y puede iniciar sesión y consultar la API.
- [ ] El healthcheck de Compose consulta `/actuator/health` en el puerto de gestión del backend y de los servicios de contexto y auditoría.
- [ ] `docker compose logs context` muestra un `Dataset refreshed` por conjunto de datos.
- [ ] Si se activa el perfil `observability`, Prometheus carga en `http://localhost:9090` y sus objetivos del backend y de los servicios de contexto y auditoría aparecen `UP` en `/targets`.
- [ ] Grafana carga en `http://localhost:3000`, solicita autenticación y muestra los cinco dashboards provisionados.
- [ ] En Grafana Explore, la fuente Loki devuelve líneas con `{service="backend"}`.
- [ ] Las Swagger UI de incidencias, contexto y auditoría cargan en `http://localhost:8081/swagger/incidents/`, `http://localhost:8081/swagger/context/` y `http://localhost:8081/swagger/audit/`.
- [ ] `docker compose logs panel` muestra los logs de acceso de Nginx en JSON.
- [ ] No hay errores en `docker compose logs backend context audit`.

## Integración continua

Los workflows de GitHub Actions se ejecutan en los pull requests dirigidos a `main`:

- `.github/workflows/backend-ci.yml` prepara Java 21 y lanza `./mvnw verify` en `src/backend`, que compila el backend y ejecuta sus pruebas contra PostgreSQL con PostGIS mediante Testcontainers.
- `.github/workflows/context-service-ci.yml` hace lo mismo en `src/context-service`, solo si el pull request lo toca.
- `.github/workflows/audit-service-ci.yml`, igual en `src/audit-service`.
- `.github/workflows/management-panel-ci.yml` instala las dependencias del panel con `npm ci` y ejecuta `npm run build`.
- `.github/workflows/mobile-app-ci.yml` instala las dependencias de la aplicación móvil con `npm ci` y ejecuta `npm run lint` y `npm test -- --runInBand`.

El despliegue no está automatizado.
