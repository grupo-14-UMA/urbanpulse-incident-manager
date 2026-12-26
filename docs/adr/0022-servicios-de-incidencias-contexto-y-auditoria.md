---
status: accepted
---

# ADR-0022: Servicios de incidencias, contexto y auditoría

Sustituye al [ADR-0006](0006-arquitectura-monolitica-inicial.md). Sale del [DD-001](../design-docs/DD-001-segunda-fase.md) (secciones 6.1, 6.4, 6.5 y 6.9).

## Contexto

RF30 y RF31 exigen un microservicio de contexto y otro de auditoría, cada uno con su propia base de datos, y RA03 pide que la caída de un componente no impida registrar ni gestionar incidencias. El monolito del ADR-0006 no cumple ninguno de los dos requisitos. Las pautas del proyecto piden la arquitectura más sencilla que los cumpla y justificar con una medición cada separación adicional.

## Opciones consideradas

1. El monolito pasa a ser el servicio de incidencias y se añaden solo los servicios de contexto y de auditoría.
2. Además, separar identidad y/o fotos.
3. Un microservicio por agregado (reportes, incidencias, usuarios, dashboard).

Para el punto de entrada se consideraron Nginx como proxy inverso, el servicio de incidencias como fachada y que los clientes llamaran directamente a cada servicio. Para la autenticación, que cada servicio valide el JWT o que solo lo valide el gateway y pase la identidad en cabeceras. Para las bases de datos, un servidor PostgreSQL con tres bases de datos o un contenedor por servicio.

## Decisión

Se elige la opción 1:

- **Tres servicios Spring Boot:** incidencias (el backend actual), contexto y auditoría.
- **Una base de datos por servicio, en su propio contenedor PostgreSQL.** Cada servicio es el único dueño de la suya: ningún servicio lee ni escribe en la de otro; la información viaja por eventos ([ADR-0023](0023-eventos-con-rabbitmq-y-outbox-transaccional.md)) o por la API.
- **Nginx como único punto de entrada** para la app móvil y el panel: `/api/context/**` va al servicio de contexto, `/api/audit/**` al de auditoría y el resto de `/api/**` al de incidencias. Solo Nginx publica puertos hacia los clientes; los servicios, las bases de datos y el broker solo son accesibles en la red interna o, para desarrollar, desde el propio equipo.
- **Cada servicio valida el mismo JWT** (HS256 con `JWT_SECRET`, [ADR-0016](0016-autenticacion-con-jwt-propio.md)). Solo el servicio de incidencias emite tokens.

## Consecuencias

- \+ Cumple RF30 y RF31 con el mínimo de servicios y conserva las transacciones locales del ciclo de vida.
- \+ La caída de contexto o de auditoría no afecta al registro ni a la gestión; cada base de datos aísla sus recursos y sus fallos.
- \+ Los clientes conocen una sola URL; la topología puede cambiar sin publicar otra versión del móvil.
- − Tres despliegues, tres bases de datos que vigilar y respaldar por separado, y más RAM en los portátiles.
- − El secreto del JWT se comparte entre tres servicios.
- − El servicio de incidencias sigue escalando como un bloque, y su base de datos es un punto único de fallo.
