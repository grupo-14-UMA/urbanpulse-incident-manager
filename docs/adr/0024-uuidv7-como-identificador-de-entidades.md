---
status: accepted
---

# ADR-0024: UUIDv7 como identificador de las entidades

Sale del [DD-001](../design-docs/DD-001-segunda-fase.md) (sección 6.7).

## Contexto

RA02 exige que la incidencia tenga un UUID con el que seguirla entre los microservicios. Hoy todas las entidades usan identificadores `Integer` secuenciales, que se pueden enumerar y que no sirven para que el cliente reintente una creación de forma idempotente. No hay datos en producción que migrar.

## Opciones consideradas

1. UUID solo en Incidencia, Reporte y Fotografía.
2. UUIDv7 en todas las entidades y entero en los catálogos fijos.
3. Entero como clave primaria y una columna `uuid` pública.
4. UUID también en los catálogos.

## Decisión

Se elige la opción 2. La regla es: **lo que crean los usuarios lleva UUIDv7; lo que siembra Flyway (`Role`, `Status`, `Category`), entero.** El mismo UUID identifica la incidencia en la API, en los eventos y en las bases de datos de contexto y auditoría.

Se usa la versión 7 porque empieza por una marca de tiempo: los valores nuevos se insertan al final del índice y no lo fragmentan como un UUID aleatorio. Un `id` generado por el cliente al registrar un reporte hace el reintento idempotente. Las migraciones cambian los tipos sin conservar datos, porque las bases de datos locales se pueden recrear.

## Consecuencias

- \+ Un identificador global para seguir una incidencia entre servicios (RA02).
- \+ Nada que crece se puede enumerar, y los clientes pueden reintentar las creaciones sin duplicarlas.
- \+ Una regla sencilla, sin un segundo identificador.
- − Las claves e índices ocupan 16 bytes en lugar de 4. Su efecto sobre las consultas del [ADR-0020](0020-paginacion-filtros-e-indices-de-incidencias.md) se medirá con un millón de incidencias.
- − Cambian las rutas de la API, así que la app móvil y el panel se actualizan a la vez que el servicio.
