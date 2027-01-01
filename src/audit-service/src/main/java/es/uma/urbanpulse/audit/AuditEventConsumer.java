package es.uma.urbanpulse.audit;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.MeterRegistry;

@Component
class AuditEventConsumer {

	private static final Logger log = LoggerFactory.getLogger(AuditEventConsumer.class);
	private final ObjectMapper objectMapper;
	private final AuditEventRepository repository;
	private final MeterRegistry metrics;

	AuditEventConsumer(ObjectMapper objectMapper, AuditEventRepository repository, MeterRegistry metrics) {
		this.objectMapper = objectMapper;
		this.repository = repository;
		this.metrics = metrics;
	}

	@RabbitListener(queues = "audit.events")
	void consume(byte[] message) throws Exception {
		AuditEvent event = objectMapper.readValue(message, AuditEvent.class);
		if (event.requestId() != null) {
			MDC.put("requestId", event.requestId());
		}
		if (event.incidentId() != null) {
			MDC.put("incidentId", event.incidentId().toString());
		}
		MDC.put("eventId", event.eventId().toString());
		try {
			process(event);
		}
		finally {
			MDC.remove("requestId");
			MDC.remove("incidentId");
			MDC.remove("eventId");
		}
	}

	void process(AuditEvent event) {
		JsonNode payload = event.payload();
		JsonNode before = payload == null ? null : payload.get("before");
		JsonNode after = payload == null ? null : payload.get("after");
		if (before == null && after == null && "IncidentStatusChanged".equals(event.type())) {
			before = field(payload, "from", "status");
			after = objectMapper.createObjectNode().set("status", value(payload, "to"));
			if (payload != null && payload.has("note")) {
				((tools.jackson.databind.node.ObjectNode) after).set("note", payload.get("note"));
			}
		}
		else if (before == null && after == null && "IncidentPriorityChanged".equals(event.type())) {
			before = field(payload, "from", "priority");
			tools.jackson.databind.node.ObjectNode newValues = objectMapper.createObjectNode();
			newValues.set("priority", value(payload, "to"));
			if (payload != null && payload.has("justification")) {
				newValues.set("justification", payload.get("justification"));
			}
			after = newValues;
		}
		else if (before == null && after == null) {
			after = payload;
		}

		boolean inserted = repository.insert(event, before, after);
		if (inserted) {
			metrics.counter("audit.entries.recorded", "type", event.type()).increment();
		}
		else {
			metrics.counter("events.duplicates", "service", "audit").increment();
		}
		metrics.counter("events.consumed", "type", event.type(), "service", "audit").increment();
		metrics.timer("events.lag.seconds", "service", "audit").record(Duration.between(event.occurredAt(), Instant.now()));
	}

	void deadLetter(byte[] message, Throwable failure) {
		metrics.counter("events.failed", "service", "audit").increment();
		try {
			AuditEvent event = objectMapper.readValue(message, AuditEvent.class);
			log.atError().setMessage("Audit event moved to dead-letter queue")
				.addKeyValue("requestId", event.requestId() == null ? "unknown" : event.requestId())
				.addKeyValue("incidentId", event.incidentId() == null ? "unknown" : event.incidentId())
				.addKeyValue("eventId", event.eventId())
					.setCause(failure).log();
		}
		catch (Exception exception) {
			log.atError().setMessage("Invalid audit event moved to dead-letter queue")
					.addKeyValue("requestId", "unknown").addKeyValue("incidentId", "unknown")
					.addKeyValue("eventId", "unknown").setCause(exception).log();
		}
	}

	private JsonNode field(JsonNode payload, String source, String name) {
		tools.jackson.databind.node.ObjectNode node = objectMapper.createObjectNode();
		node.set(name, value(payload, source));
		return node;
	}

	private JsonNode value(JsonNode payload, String name) {
		return payload == null ? null : payload.get(name);
	}

}
