---
status: accepted
---

# ADR-0026: Fotos en Cloudinary con descarga por URL firmada

Sustituye al [ADR-0018](0018-almacenamiento-de-fotos-en-volumen-detras-de-interfaz.md). Sale del [DD-001](../design-docs/DD-001-segunda-fase.md) (secciones 6.8 y 7.4).

## Contexto

RF28 pide guardar las imágenes en un servicio externo; el profesor pone Cloudinary como ejemplo. Hoy se guardan en un volumen de Docker detrás de la interfaz `PhotoStorage`, que no sirve para un despliegue en la nube, y el backend transporta los bytes de cada lectura, que son mucho más frecuentes que las subidas. El equipo no tiene experiencia con Amazon S3, y las fotos no deben depender del intento de despliegue en AWS.

## Opciones consideradas

1. Subida y descarga a través del backend.
2. Subida a través del backend y descarga con `302` a una URL firmada de corta duración.
3. Subida y descarga directas desde el cliente, firmadas por el backend.

Para coordinar la subida con la base de datos:

1. Subir dentro de la transacción que bloquea la fila. Es lo más simple, pero retiene una conexión y el bloqueo hasta 10 s si Cloudinary va lento.
2. Subir entre dos transacciones cortas y, si algo falla, intentar borrar las fotos después de responder. Si el backend se cae o el borrado falla, quedan fotos huérfanas en Cloudinary.
3. Como la 2, pero anotando cada foto en la base de datos antes de subirla; una tarea periódica borra las que no se llegan a guardar.

## Decisión

Se elige la descarga con `302` (opción 2) con **Cloudinary**, y la subida con las fotos anotadas (opción 3):

- La subida sigue pasando por el backend, con la validación actual: de 1 a 3 fotos, hasta 5 MB, tipo MIME `image/jpeg`, `image/png` o `image/webp` coherente con sus *magic bytes*. Los ciudadanos adjuntan fotos a su reporte (`POST /api/reports/{id}/photos`, máximo 3 por reporte) y el técnico asignado, a la incidencia (`POST /api/incidents/{id}/photos`, máximo 3 por incidencia). El límite se protege bloqueando la fila del reporte o de la incidencia.
- La subida a Cloudinary se hace **entre dos transacciones cortas**: la primera comprueba el permiso y el límite sin bloquear; la segunda bloquea la fila, los vuelve a comprobar y guarda los registros. Se guardan todas las fotos de la petición o ninguna.
- **Ninguna foto queda huérfana.** Antes de subirlas, sus claves se anotan en la tabla `UnconfirmedPhoto`, y la segunda transacción las quita al guardar los registros. Una tarea del backend mira la tabla cada 30 s y borra de Cloudinary, de una en una y en lotes de 20, las que llevan más de 1 minuto anotadas. Si el borrado falla, lo repite con esperas crecientes, de 2 minutos a alrededor de 1 hora, hasta que Cloudinary lo acepta. Una foto cuyo borrado ha empezado ya no se puede guardar: la subida responde 503.
- Una implementación `CloudinaryPhotoStorage` de `PhotoStorage` sube las fotos como recursos de **entrega autenticada**, nunca públicos. `Attachment` guarda solo los metadatos y el `public_id` como `storage_key`.
- `GET /api/incidents/{id}/photos/{photoId}` comprueba los permisos y responde `302` a una URL firmada que caduca a los 5 minutos (provisional). La URL es la de descarga de la API de Cloudinary (`privateDownload` con `type` `authenticated` y `expires_at`), porque una URL firmada normal no caduca. Se calcula localmente, sin llamar a Cloudinary. El ciudadano solo accede a las fotos de su reporte y a las del técnico.
- La subida reintenta los fallos temporales hasta 2 veces con espera exponencial y *jitter*, con un máximo de 10 s en total por petición, y tiene un *circuit breaker*; si Cloudinary sigue fallando responde 503 y el reporte ya guardado no se ve afectado.

## Consecuencias

- \+ No quedan binarios en los servidores propios, y el backend no transporta las lecturas.
- \+ Se conservan la validación de contenido y el control de acceso.
- \+ Un Cloudinary lento no retiene conexiones de la base de datos ni bloquea la fila.
- \+ Una foto sin registro acaba borrada aunque el backend se caiga o Cloudinary falle.
- − Una tabla, una tarea periódica y dos escrituras cortas más por subida. La foto descartada sigue en Cloudinary alrededor de un minuto y medio, o más si el borrado falla; mientras, no es visible sin firma.
- − Si otra petición completa el límite durante la subida, las fotos se suben para nada y se borran.
- − Una dependencia externa con los límites de su plan gratuito. Las URLs que caducan no pasan por la CDN, consumen el doble de ancho de banda y no admiten miniaturas desde el SDK.
- − Quien tenga una URL firmada puede ver la foto mientras no caduque.
- − Las URLs firmadas no deben aparecer en los logs.
