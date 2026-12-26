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

## Decisión

Se elige la opción 2 con **Cloudinary**:

- La subida sigue pasando por el backend, con la validación actual: de 1 a 3 fotos, hasta 5 MB, tipo MIME `image/jpeg`, `image/png` o `image/webp` coherente con sus *magic bytes*. Los ciudadanos adjuntan fotos a su reporte (`POST /api/reports/{id}/photos`, máximo 3 por reporte) y el técnico asignado, a la incidencia (`POST /api/incidents/{id}/photos`, máximo 3 por incidencia). El límite se protege bloqueando la fila del reporte o de la incidencia.
- Una implementación `CloudinaryPhotoStorage` de `PhotoStorage` sube las fotos como recursos de **entrega autenticada**, nunca públicos. `Attachment` guarda solo los metadatos y el `public_id` como `storage_key`.
- `GET /api/incidents/{id}/photos/{photoId}` comprueba los permisos y responde `302` a una URL firmada que caduca a los 5 minutos (provisional). La URL es la de descarga de la API de Cloudinary (`privateDownload` con `type` `authenticated` y `expires_at`), porque una URL firmada normal no caduca. Se calcula localmente, sin llamar a Cloudinary. El ciudadano solo accede a las fotos de su reporte y a las del técnico.
- La subida reintenta los fallos temporales hasta 2 veces con espera exponencial y *jitter*, con un máximo de 10 s en total, y tiene un *circuit breaker*; si Cloudinary sigue fallando responde 503 y el reporte ya guardado no se ve afectado.

## Consecuencias

- \+ No quedan binarios en los servidores propios, y el backend no transporta las lecturas.
- \+ Se conservan la validación de contenido y el control de acceso.
- − Una dependencia externa con los límites de su plan gratuito. Las URLs que caducan no pasan por la CDN, consumen el doble de ancho de banda y no admiten miniaturas desde el SDK.
- − Quien tenga una URL firmada puede ver la foto mientras no caduque.
- − Las URLs firmadas no deben aparecer en los logs.
