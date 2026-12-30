---
status: proposed
---

# ADR-0029: Despliegue de demostración en AWS con EC2 y Compose

## Contexto

La issue [#211](https://github.com/grupo-14-UMA/urbanpulse-incident-manager/issues/211) pide una demostración pública de UrbanPulse en AWS dentro de los créditos disponibles, o documentar con evidencia dónde se detuvo el intento. Este diseño desarrolla la topología de despliegue prevista en [DD-001, sección 7.6](../design-docs/DD-001-segunda-fase.md#76-operación-y-despliegue). El equipo ya tiene una cuenta AWS Free plan, una instancia EC2 `t3.small` en `eu-north-1` y los artefactos de backend y panel cargados localmente en Docker.

El Compose de desarrollo activa `db/dev-seed` y usa valores de desarrollo. No se debe arrancar así en AWS: el despliegue no puede crear las cuentas de personal de desarrollo ni usar secretos compartidos del ejemplo. El registro HTTP de la aplicación solo crea ciudadanos; la primera cuenta `OPERATOR` se provisionará manualmente en PostgreSQL, accesible solo desde la EC2, con un hash BCrypt generado por `pgcrypto`.

El entorno tiene el subdominio `urbanpulse.alfonsoramos.dev`. La Elastic IP `13.51.49.198` está asociada a la instancia EC2 y el DNS de Cloudflare apunta a ella. La dirección sustituye la IPv4 pública automática, por lo que se mantiene el coste de una IPv4 pública. Hay que vigilar Billing y liberar la Elastic IP al borrar la demo.

## Opciones consideradas

1. **Una EC2 con Docker Compose.** Reutiliza el Compose, las imágenes y el flujo de desarrollo existentes. Tiene poca configuración inicial y permite que el backend y PostgreSQL se comuniquen por la red privada de Docker. La instancia es un único punto de fallo y requiere operar el sistema anfitrión.
2. **ECS/Fargate.** Evita administrar una máquina virtual y permite desplegar contenedores por servicio. Requiere definir tareas, redes, permisos y almacenamiento por separado; el coste y el número de recursos no encajan con el intento acotado de la issue.
3. **AWS App Runner u otra plataforma gestionada para web.** Simplifica servir una aplicación web, pero no ejecuta el Compose completo con PostgreSQL/PostGIS y las dependencias del backend sin cambios adicionales.
4. **No desplegar y documentar el límite.** Cumple la alternativa explícita de la issue, pero no aprovecha la cuenta y la instancia que ya están preparadas.

## Decisión

Se propone una sola instancia `t3.small` en `eu-north-1` con Docker Compose. Las imágenes de backend y panel se construyen fuera de EC2 y se copian al equipo; Compose no debe construirlas ni descargarlas. PostgreSQL conserva su volumen local de Docker.

El usuario administra el DNS de `urbanpulse.alfonsoramos.dev`, que apuntará a una Elastic IP asociada a EC2. Nginx en el contenedor `panel` será el único servicio publicado: el puerto 80 redirige a HTTPS y el 443 sirve el panel y la API. El certificado se obtiene con Certbot en el host, con validación HTTP-01; los hooks de renovación detienen y vuelven a iniciar `panel` para liberar brevemente el puerto 80. SSH queda permitido solo desde la IP administrativa conocida. El puerto 443 del Security Group solo se considera útil después de instalar el certificado y arrancar la configuración TLS.

El archivo de Compose de AWS usa las imágenes locales `urbanpulse-incident-manager-backend:latest` y `urbanpulse-incident-manager-panel:latest`, desactiva `build`, activa `restart: unless-stopped`, elimina las publicaciones de puertos de backend y base de datos, y limita la configuración de Flyway a `classpath:db/migration`. No inicia el perfil de observabilidad.

Las credenciales de PostgreSQL, `JWT_SECRET` y `CLOUDINARY_URL` viven únicamente en `.env` de la EC2 con permisos de lectura para el usuario de despliegue. La cuenta de operador temporal se crea mediante una sesión local de `psql`: el comando solicita la contraseña sin mostrarla y almacena solo `crypt(..., gen_salt('bf', 12))`. El registro público sigue creando únicamente ciudadanos. La cuenta y los datos de la demostración son desechables.

El HTTP en claro no se expone para las sesiones de aplicación: Nginx redirige el puerto 80 a HTTPS. Let's Encrypt renueva el certificado mediante el temporizador del host y los hooks de Certbot. La demostración solo usa cuentas y datos sintéticos.

## Consecuencias

- \+ Reutiliza las imágenes ya construidas y mantiene una sola entrada pública para panel y API.
- \+ Evita que la instancia pequeña tenga que construir las imágenes y evita publicar PostgreSQL o el backend.
- \+ TLS protege el login de la demostración; la Elastic IP mantiene el destino DNS al parar e iniciar EC2.
- − EC2 y PostgreSQL en un único nodo no ofrecen alta disponibilidad ni recuperación ante pérdida de la instancia.
- − La IPv4 pública reservada mantiene el coste vigente de AWS; hay que vigilarlo y liberar la Elastic IP al limpiar la demo. La renovación TLS requiere procedimientos del host.
- − La cuenta de operador se provisiona manualmente. No hay un endpoint de producción para crear operadores; el procedimiento no añade una API pública.
- − El coste real no se puede inferir de los créditos disponibles ni del tipo de instancia. Debe anotarse desde AWS Billing después de ejecutar la demostración.
- − La muestra de memoria local no representa una carga de producción y no valida disponibilidad ni rendimiento bajo carga.
