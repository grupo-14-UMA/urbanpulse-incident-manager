# Guía de despliegue

Cómo construir y desplegar UrbanPulse. El entorno de desarrollo está en [development.md](development.md).

UrbanPulse se ejecuta en local con Docker Compose y tiene un procedimiento de demostración en una instancia EC2. El despliegue de AWS es un intento de una sola instancia, sin alta disponibilidad ni despliegue automático.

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

Compose construye la imagen del backend y la del panel, y arranca PostgreSQL con PostGIS (`postgis/postgis`). El backend espera a que la base de datos esté lista antes de arrancar. El panel se compila en una etapa Node y se sirve con Nginx en `http://localhost:8081`. Nginx es el único puerto publicado a la red: sirve React y enruta `/api/context/` al servicio de contexto, `/api/audit/` al servicio de auditoría y el resto de `/api/` al backend. Los dos servicios nuevos pueden no estar en el Compose todavía; en ese caso, sus rutas devuelven 503 en formato `ApiErrorResponse` y el panel y el backend siguen funcionando. Las URLs upstream se configuran con `BACKEND_URL`, `CONTEXT_URL` y `AUDIT_URL`, que por defecto usan los nombres de servicio de Compose.

El backend y PostgreSQL publican sus puertos en `127.0.0.1` para desarrollo local. Prometheus y Grafana también quedan limitados a `127.0.0.1` al activar el perfil `observability`. Desde otro dispositivo de la red se accede al panel y a la API por la IP del equipo que ejecuta Compose y el puerto de Nginx.

Compose comprueba la disponibilidad del backend con `GET /actuator/health` en el puerto de gestión interno (8081 por defecto); este puerto no se publica al host. Para ejecutar Prometheus, Loki, Alloy y Grafana junto al resto de servicios, usa `docker compose --profile observability up -d --build --wait`. Prometheus se publica en `http://localhost:9090` y Grafana en `http://localhost:3000` por defecto, solo en el equipo local; Loki no publica ningún puerto. Grafana provisiona los datasources de Prometheus y Loki y los dashboards de API, saturación, PostgreSQL, k6 y logs. El acceso anónimo está desactivado; las credenciales locales predeterminadas son `admin` / `urbanpulse`, configurables con `GRAFANA_ADMIN_USER` y `GRAFANA_ADMIN_PASSWORD`. Cambia la contraseña predeterminada fuera del entorno de desarrollo. Grafana solo aplica `GF_SECURITY_ADMIN_PASSWORD` al crear la base de datos del volumen `grafana_data`; cambiar `.env` después no cambia la contraseña guardada. Para restablecerla en una instancia existente, ejecuta `docker compose exec grafana grafana cli admin reset-admin-password '<nueva-contraseña>'`. Los puertos se pueden cambiar con `MANAGEMENT_SERVER_PORT`, `PROMETHEUS_PORT` y `GRAFANA_PORT` en `.env`. Consulta [observabilidad](observability.md) para las métricas y los dashboards.

Las migraciones V7 y V8 del listado de incidencias requieren una ventana de mantenimiento en bases de datos con información. V7 añade columnas generadas almacenadas y PostgreSQL puede reescribir toda la tabla `Incident`; V8 crea los índices de paginación. Detén las instancias del backend que aceptan escrituras mientras se aplican ambas migraciones y vuelve a iniciarlas cuando Flyway termine. La duración depende del tamaño de la tabla y del almacenamiento. V10 sustituye el índice espacial y bloquea las escrituras en `Incident` mientras lo construye: alrededor de un segundo con un millón de incidencias. V11 cambia los identificadores a UUID y **vacía las tablas `User`, `Incident`, `Attachment` y `StatusChange`**, sin conservar sus datos ([ADR-0024](adr/0024-uuidv7-como-identificador-de-entidades.md)). En local, `docker compose down -v` lo deja todo limpio.

La migración V13 separa los reportes de las incidencias y borra las incidencias guardadas, con su historial y sus fotografías, que la tarea de `UnconfirmedPhoto` borra de Cloudinary; los usuarios se conservan. Se aplica sola al arrancar el backend sobre un volumen anterior.

Las fotografías se guardan en Cloudinary. Define `CLOUDINARY_URL` como secreto del entorno; sin ella todo funciona salvo subir y ver fotografías, que responden 503. El backend necesita salida HTTPS a `api.cloudinary.com`, y los clientes también, porque descargan de allí las fotografías.

El panel también puede ejecutarse en modo desarrollo con Vite en `http://localhost:5173`. Para ese modo, establece `MANAGEMENT_PANEL_ORIGIN=http://localhost:5173` en `.env` y recrea el backend; el valor predeterminado autoriza el origen del panel servido por Compose (`http://localhost:8081`).

Para detenerlo:

```bash
docker compose down       # los datos se conservan en el volumen
docker compose down -v    # borra también los datos
```

## Demostración en AWS con EC2

Este procedimiento describe la demostración de la issue [#211](https://github.com/grupo-14-UMA/urbanpulse-incident-manager/issues/211) y la decisión propuesta en [ADR-0029](adr/0029-despliegue-de-demostracion-en-aws.md). No sustituye a un despliegue de producción. La cuenta, el operador y las incidencias de la prueba son desechables y contienen solo datos sintéticos.

### Estado y evidencia de la instancia

Datos comunicados desde la consola AWS para la demostración el 30 de diciembre de 2026:

| Recurso o medida | Evidencia |
| --- | --- |
| Plan | AWS Free plan; la consola mostraba 100 USD en créditos y 183 días restantes. Los créditos y el plan pueden cambiar; comprueba el panel Billing antes de usar recursos. |
| Alerta de presupuesto | Activa antes de lanzar la instancia. Una alerta informa del gasto; no detiene automáticamente los recursos. |
| Región | `eu-north-1` (Estocolmo) |
| Versión de los componentes en el repositorio | `0.3.0`; los tags `latest` no identifican por sí solos un commit fuente |
| Backend observado en EC2 | `v0.2.0`; Flyway V1–V10; `User.id` es `integer` |
| Instancia | `urbanpulse-ec2`, `t3.small`, 2 vCPU y 2 GiB de memoria |
| Sistema | Ubuntu 26.04.1 LTS, x86_64 |
| Docker en EC2 | Docker `29.1.3`; Compose `2.40.3+ds1-0ubuntu1` |
| Disco raíz | 20 GiB gp3; la consola mostraba 18,25 GB disponibles en `/` |
| ID de instancia | `i-0520c175c26eb69b3` |
| Elastic IP | `13.51.49.198`, asociada a `urbanpulse-ec2`; sustituye la IPv4 automática `16.16.203.76` |
| Dominio de la demo | `urbanpulse.alfonsoramos.dev`; DNS gestionado por Cloudflare con proxy activado |
| Backend cargado en Docker | `urbanpulse-incident-manager-backend:latest`, ID corto `cf6d8a845ad9`, 598 MB |
| Panel cargado en Docker | `urbanpulse-incident-manager-panel:latest`, ID corto `7a79fcc34f5b`, 74,3 MB |
| Estado del stack | Desplegado y comprobado: `db` y `backend` healthy, `panel` arriba. Solo el panel publica 80/443. Login del operador y redirección HTTP → HTTPS verificados. El coste real aún debe comprobarse en Billing. |

La versión activa del backend en EC2 es `v0.2.0`, anterior a la versión `0.3.0` del repositorio. La V11 del repositorio cambia los identificadores de usuarios e incidencias de `integer` a UUID y trunca esas tablas. **No actualices esta base al backend con V11 sin aceptar la pérdida de los datos actuales y preparar de nuevo las cuentas e incidencias de prueba.** El operador temporal ya creado corresponde al esquema entero de V1–V10; no ejecutes en esa base el SQL de alta UUIDv7 que aparece más abajo, pues es para el esquema posterior a V11.

Las imágenes se construyen fuera de la EC2 y se copian al host. `compose.aws.yaml` elimina `build`, y `pull_policy: never` evita descargar versiones remotas de backend y panel. Docker Compose sí puede descargar la imagen PostGIS si todavía no está en la instancia.

El Compose actual contiene `panel`, `backend` y `db`; los servicios `context` y `audit` todavía no están en este archivo. Sus rutas Nginx responden 503 hasta que sus servicios estén disponibles. La consulta y gestión básica de incidencias usa el backend y no depende de exponerlos.

La medición local comunicada con `docker stats` fue:

| Contenedor | Memoria observada |
| --- | ---: |
| Backend | 488,1 MiB |
| PostgreSQL/PostGIS | 66,21 MiB |
| Panel/Nginx | 9,42 MiB |
| Total medido | ~564 MiB |

La estimación comunicada, incluyendo Ubuntu, Docker y margen, es inferior a 1,3 GiB. La instancia tiene 2 GiB; queda menos de 0,7 GiB de margen estimado. Esta medición es local, no es un pico de carga en AWS y no demuestra capacidad para producción.

### Verificación observada en AWS

| Comprobación | Resultado comunicado |
| --- | --- |
| HTTP → HTTPS | `curl.exe -I http://urbanpulse.alfonsoramos.dev` devolvió `301 Moved Permanently` hacia `https://urbanpulse.alfonsoramos.dev/` |
| TLS | Certificado Let's Encrypt válido hasta `2027-03-30`; `certbot.timer` y hooks de parada/reinicio del panel instalados |
| Contenedores | `db` healthy, `backend` healthy, `panel` Up |
| Puertos | Solo `panel` publica 80/443; backend 8080 y PostgreSQL 5432 son internos a Compose |
| Acceso | Login del operador temporal verificado por HTTPS; la cuenta tiene `role_id = 2` |
| Escaneos externos | Se observaron bots pidiendo `.env` y rutas comunes; el fallback del panel devuelve `index.html` y `/api/*` sin autenticación responde 401. No se observó contenido del `.env` en esas respuestas. |

El init script `observability/postgres/monitor-role.sh` existe en el repositorio, pero no estaba en EC2 cuando se creó el contenedor. Compose montó un directorio vacío en `/docker-entrypoint-initdb.d/10-monitor-role.sh`. No afecta al stack actual porque el perfil de observabilidad no está activo y la base ya está inicializada. Copia el script al host antes de inicializar una base vacía o activar observabilidad en un despliegue nuevo.

### Actualizar las imágenes desplegadas

La EC2 observada todavía ejecuta el backend `v0.2.0`, aunque este checkout es `0.3.0`. El override de AWS usa `pull_policy: never`, así que editar o actualizar el repositorio no cambia las imágenes que ya están cargadas en Docker. Para desplegar el checkout actual, construye ambas imágenes para la arquitectura x86-64 de EC2, cópialas y cárgalas manualmente.

Antes de migrar, confirma que aceptas perder las cuentas, incidencias, adjuntos e historial actuales: Flyway V11 ejecuta `TRUNCATE` sobre esas tablas al convertir sus IDs a UUID. El volcado siguiente conserva una copia por si hace falta recuperar datos, pero no evita esa migración ni se debe restaurar sobre el esquema nuevo.

Desde la raíz del repositorio, en PowerShell:

```powershell
docker buildx build --platform linux/amd64 --load -t urbanpulse-incident-manager-backend:0.3.0 -t urbanpulse-incident-manager-backend:latest .\src\backend
docker buildx build --platform linux/amd64 --load -t urbanpulse-incident-manager-panel:0.3.0 -t urbanpulse-incident-manager-panel:latest .\src\management-panel
docker save -o .\urbanpulse-0.3.0-images.tar urbanpulse-incident-manager-backend:latest urbanpulse-incident-manager-panel:latest
scp -i "<ruta-a-la-clave.pem>" .\urbanpulse-0.3.0-images.tar ubuntu@13.51.49.198:~/urbanpulse/
```

En la EC2, primero guarda el estado actual y carga las imágenes nuevas:

```bash
cd ~/urbanpulse
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml exec -T db sh -lc 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' > ~/urbanpulse/pre-v11-backup.sql
chmod 600 ~/urbanpulse/pre-v11-backup.sql
docker load -i ~/urbanpulse/urbanpulse-0.3.0-images.tar
docker image inspect urbanpulse-incident-manager-backend:latest urbanpulse-incident-manager-panel:latest --format '{{.RepoTags}} {{.Id}}'
```

Recrea backend y panel; el backend aplicará V11 y las migraciones posteriores:

```bash
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml up -d --no-build --force-recreate --wait backend panel
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml ps
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml logs --tail=100 backend panel
```

Cuando `backend` esté healthy, vuelve a crear el operador con el SQL UUIDv7 de la sección siguiente y registra de nuevo datos sintéticos. Después verifica login, API, HTTPS y las publicaciones de puertos. Borra el archivo `.tar` después de cargarlo; conserva o elimina el respaldo SQL según la política de la demo.

### Red y TLS

El Security Group debe permitir:

| Puerto | Entrada | Uso |
| --- | --- | --- |
| TCP 80 | Internet | Redirección a HTTPS y validación HTTP-01 de Certbot durante la renovación |
| TCP 443 | Internet | Panel y API con TLS |
| TCP 22 | Solo la IP administrativa actual con máscara `/32` | SSH; actualiza esta regla si cambia la IP. No publiques el rango en el repositorio. |

No abras puertos para PostgreSQL (`5432`), backend (`8080`), gestión (`8081`), Grafana (`3000`), RabbitMQ o Redis. El Compose de AWS elimina las publicaciones host de PostgreSQL y del backend. Los contenedores se comunican por la red privada de Compose.

La Elastic IP `13.51.49.198` está asociada a `urbanpulse-ec2` y el registro DNS de Cloudflare tiene el proxy activado. Con el proxy naranja, `Resolve-DnsName` devuelve direcciones de Cloudflare en vez de la IP de origen; confirma la Elastic IP en la consola EC2 y el registro de origen en Cloudflare. El certificado Let's Encrypt ya se emitió correctamente y está en `/etc/letsencrypt/live/urbanpulse.alfonsoramos.dev/`; la caducidad indicada es `2027-03-30`. Verifica que `certbot.timer` y los hooks de parada/reinicio del panel están activos para renovar con HTTP-01. AWS cobra las IPv4 públicas según su tarifa vigente; revisa Billing y libera la dirección al eliminar la demo.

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
| `JWT_SECRET` | Secreto aleatorio de al menos 32 bytes para firmar tokens |
| `CLOUDINARY_URL` | Credencial secreta `cloudinary://<api_key>:<api_secret>@<cloud_name>` |
| `PUBLIC_HOSTNAME` | `urbanpulse.alfonsoramos.dev` |
| `MANAGEMENT_PANEL_ORIGIN` | `https://urbanpulse.alfonsoramos.dev` |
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

Ejecuta el comando por separado para `POSTGRES_PASSWORD`, `POSTGRES_MONITOR_PASSWORD` y `JWT_SECRET`. No uses el mismo valor para los tres. Pega `CLOUDINARY_URL` desde el panel de Cloudinary solo en el `.env` de la EC2.

### Preparar y arrancar

1. La Elastic IP, el registro DNS y el certificado ya están configurados. Desde la raíz local del repositorio, copia el override AWS de esta rama a la ruta canónica que espera el Compose. Sustituye la ruta de la clave por la ubicación de tu archivo `.pem`:

   ```powershell
   ssh -i "<ruta-a-la-clave.pem>" ubuntu@13.51.49.198 "mkdir -p ~/urbanpulse/deploy/aws"
   scp -i "<ruta-a-la-clave.pem>" .\deploy\aws\compose.aws.yaml ubuntu@13.51.49.198:~/urbanpulse/deploy/aws/compose.aws.yaml
   ```

   Aunque ya haya un `compose.aws.yaml` en `~/urbanpulse/`, usa la copia actual en `~/urbanpulse/deploy/aws/compose.aws.yaml`: esa es la ruta que montan los comandos siguientes y la plantilla Nginx.

2. Desde PowerShell, abre una sesión SSH:

   ```powershell
   ssh -i "<ruta-a-la-clave.pem>" ubuntu@13.51.49.198
   ```

   En la EC2, comprueba los permisos del `.env`:

   ```bash
   cd ~/urbanpulse
   stat -c '%a %n' .env
   ```

   Debe mostrar `600 .env`. Instala los hooks del repositorio y activa el temporizador de Certbot para que las renovaciones liberen el puerto 80 antes de iniciar el servidor temporal:

   ```bash
   cd ~/urbanpulse
   sudo install -m 755 deploy/aws/certbot-pre-renew.sh /etc/letsencrypt/renewal-hooks/pre/urbanpulse-stop-panel.sh
   sudo install -m 755 deploy/aws/certbot-post-renew.sh /etc/letsencrypt/renewal-hooks/post/urbanpulse-start-panel.sh
   sudo systemctl enable --now certbot.timer
   sudo systemctl list-timers certbot.timer
   ```

3. Valida la configuración, descarga PostgreSQL si hace falta y arranca sin construir imágenes:

   ```bash
   cd ~/urbanpulse
   sudo systemctl enable --now docker
   docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml config --quiet
   docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml pull db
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

Abre `psql` dentro del contenedor:

```bash
cd ~/urbanpulse
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml exec db sh -lc 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
```

En el prompt de `psql`, ejecuta el siguiente bloque. Sustituye `<UUIDv7-generado>` por el UUID que acabas de generar. Cuando aparezca la petición de contraseña, pega la contraseña temporal; `psql` no la muestra:

```sql
CREATE EXTENSION IF NOT EXISTS pgcrypto;
\prompt 'Nombre del operador: ' operator_name
\prompt 'Email del operador: ' operator_email
\prompt -s 'Contraseña temporal (no se mostrará): ' operator_password
INSERT INTO "User" ("id", "name", "email", "password_hash", "role_id")
VALUES ('<UUIDv7-generado>', btrim(:'operator_name'), lower(btrim(:'operator_email')),
        crypt(:'operator_password', gen_salt('bf', 12)), 2);
\unset operator_password
```

El `2` corresponde al rol `OPERATOR` de la migración V2. Sal de `psql` con `\q`. Si el correo ya existe o `pgcrypto` no está disponible, detente y revisa el error; no cambies el rol de una cuenta ciudadana. Esta cuenta es temporal y no debe reutilizarse fuera de la demo.

Para probar el panel, usa `https://urbanpulse.alfonsoramos.dev`. Crea primero un ciudadano desechable y unas incidencias sintéticas desde la app o la API; el despliegue no incluye datos sembrados. Comprueba también que HTTP redirige a HTTPS y que solo los puertos 80/443 son públicos, además del SSH restringido.

### Parar y borrar la demostración

Para limpiar los datos locales de la EC2, ejecuta esto solo si la base contiene exclusivamente datos sintéticos de la demo:

```bash
cd ~/urbanpulse
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml down -v --remove-orphans
```

Después, en la consola EC2, termina `urbanpulse-ec2` y comprueba que el volumen raíz gp3 se elimina con la instancia. Ve a **EC2 → Network & Security → Elastic IP addresses**, desasocia y libera la Elastic IP para detener su facturación. Revisa y elimina cualquier volumen EBS o snapshot que haya quedado. Elimina las reglas y el Security Group si ya no los usa otra instancia. El presupuesto puede quedarse activo como protección.

Si se subieron fotos de prueba, bórralas también en Cloudinary: eliminar la base de datos de EC2 no elimina recursos del servicio externo. El borrado de la EC2 tampoco elimina el registro DNS; el responsable del dominio debe quitar o actualizar el registro A.

Al cerrar la prueba, anota en la PR el coste que muestre AWS Billing, el commit/versión que se desplegó, las comprobaciones realizadas y si todos los recursos se borraron. Los créditos restantes no sustituyen esa medición de coste.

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
