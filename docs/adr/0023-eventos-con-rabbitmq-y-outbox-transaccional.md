---
status: accepted
---

# ADR-0023: Eventos con RabbitMQ y outbox transaccional

Sale del [DD-001](../design-docs/DD-001-segunda-fase.md) (secciones 6.2, 6.3, 7.2 y 7.4).

## Contexto

Con los servicios del [ADR-0022](0022-servicios-de-incidencias-contexto-y-auditoria.md), cada cambio de una incidencia tiene que llegar a auditoría y cada incidencia nueva al servicio de contexto. RF31 exige que ningún cambio quede sin auditar y RA03, que la caída de auditoría o de contexto no bloquee la operación. Una llamada REST síncrona obliga a elegir entre bloquear la operación o perder el registro, y un reintento en memoria se pierde si el servicio reinicia.

## Opciones consideradas

1. REST síncrono del servicio de incidencias hacia auditoría y contexto.
2. Eventos a través de un broker, publicados desde un outbox transaccional.
3. Outbox sin broker: los consumidores consultan cada pocos segundos un *feed* `GET /internal/events?after=`.

Como broker se compararon RabbitMQ, Apache Kafka y Redis Streams.

## Decisión

Se elige la opción 2 con **RabbitMQ**:

- El servicio de incidencias escribe cada evento en la tabla `outbox` **en la misma transacción** que el cambio. Un publicador lee lotes de hasta 100 eventos pendientes cada segundo, en orden de `occurred_at`, y marca `published_at` solo cuando el broker confirma la recepción (*publisher confirms*). Los publicados se borran a los 7 días.
- Un *topic exchange* `urbanpulse.events` enruta por tipo de evento. La cola `audit.events` recibe todos; la cola `context.reports`, solo los que crean incidencias: `ReportSubmitted` y `ReportSplit`. Cada cola tiene su cola de fallidos (`*.dlq`), a la que pasa un mensaje tras 5 intentos.
- Los eventos comparten un sobre JSON (`eventId`, `type`, `version`, `occurredAt`, `incidentId`, `requestId`, `actor { userId, role }`, `payload`). No llevan datos personales ni el texto de los reportes. Un cambio incompatible crea una versión nueva y los consumidores aceptan las dos durante la transición.
- La entrega es **al menos una vez**: los consumidores son idempotentes mediante restricciones únicas (`event_id` en auditoría, `incident_id` en contexto).
- RabbitMQ se elige por su sencillez, su integración con Spring (`spring-boot-starter-amqp`), sus colas de fallidos de serie y sus métricas para Prometheus. Kafka está sobredimensionado para este volumen y Redis Streams mezclaría eventos que no se pueden perder con una caché que sí.

## Consecuencias

- \+ Ninguna operación falla ni espera porque esté caído el broker, auditoría o contexto: los eventos esperan en el outbox o en la cola.
- \+ No se pierden eventos, y añadir un consumidor (por ejemplo, notificaciones) no cambia el servicio de incidencias.
- − Un componente nuevo que operar y que el equipo no conoce.
- − Consistencia eventual: auditoría y contexto van segundos por detrás.
- − Los consumidores tienen que ser idempotentes, y los mensajes de la cola de fallidos se reprocesan a mano.
- − RabbitMQ no permite releer mensajes ya consumidos; el histórico lo conserva auditoría.
