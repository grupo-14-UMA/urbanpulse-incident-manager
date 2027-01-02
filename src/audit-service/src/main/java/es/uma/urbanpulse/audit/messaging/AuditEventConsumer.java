package es.uma.urbanpulse.audit.messaging;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.support.ListenerExecutionFailedException;
import org.springframework.stereotype.Component;

import es.uma.urbanpulse.audit.entry.AuditEvent;
import es.uma.urbanpulse.audit.entry.AuditEventRepository;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
class AuditEventConsumer {

	static final String ID = "audit-events";
	static final int MAX_ATTEMPTS = 5;

	private static final String ATTEMPT_HEADER = "x-audit-attempt";

	private static final Logger log = LoggerFactory.getLogger(AuditEventConsumer.class);
	private final ObjectMapper objectMapper;
	private final AuditEventRepository repository;
	private final MeterRegistry metrics;

	AuditEventConsumer(ObjectMapper objectMapper, AuditEventRepository repository, MeterRegistry metrics) {
		this.objectMapper = objectMapper;
		this.repository = repository;
		this.metrics = metrics;
	}

	/** Starts once the partitions exist (StartupAndDailyJobs). The listener factory retries each message. */
	@RabbitListener(id = ID, queues = AuditRabbitConfiguration.QUEUE, autoStartup = "false")
	void consume(Message message) {
		int attempt = nextAttempt(message);
		try {
			AuditEvent event = objectMapper.readValue(message.getBody(), AuditEvent.class);
			putInLogs(event);
			event.validate();
			process(event);
		}
		catch (RuntimeException exception) {
			if (attempt < MAX_ATTEMPTS) {
				count("retried");
				log.atWarn().setMessage("Event processing failed")
						.addKeyValue("attempt", attempt)
						.addKeyValue("errorType", exception.getClass().getSimpleName())
						.log();
			}
			throw exception;
		}
		finally {
			clearLogs();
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
				((ObjectNode) after).set("note", payload.get("note"));
			}
		}
		else if (before == null && after == null && "IncidentPriorityChanged".equals(event.type())) {
			before = field(payload, "from", "priority");
			ObjectNode newValues = objectMapper.createObjectNode();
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

	/** Called after the last attempt, just before the broker moves the message to the dead-letter queue. */
	void deadLetter(Message message, Throwable failure) {
		count("dead_lettered");
		Throwable cause = failure instanceof ListenerExecutionFailedException && failure.getCause() != null
				? failure.getCause() : failure;
		try {
			putInLogs(objectMapper.readValue(message.getBody(), AuditEvent.class));
		}
		catch (RuntimeException unreadable) {
			// The body is not an event, so the line goes without identifiers.
		}
		try {
			log.atError().setMessage("Event dead-lettered")
					.addKeyValue("attempt", MAX_ATTEMPTS)
					.addKeyValue("errorType", cause.getClass().getSimpleName())
					.setCause(cause)
					.log();
		}
		finally {
			clearLogs();
		}
	}

	/** The retries of a delivery receive the same message object, which never goes back to the broker. */
	private static int nextAttempt(Message message) {
		Integer previous = message.getMessageProperties().getHeader(ATTEMPT_HEADER);
		int attempt = previous == null ? 1 : previous + 1;
		message.getMessageProperties().setHeader(ATTEMPT_HEADER, attempt);
		return attempt;
	}

	private void count(String result) {
		metrics.counter("events.failed", "service", "audit", "result", result).increment();
	}

	private static void putInLogs(AuditEvent event) {
		putInLogs("requestId", event.requestId());
		putInLogs("incidentId", event.incidentId());
		putInLogs("eventId", event.eventId());
	}

	private static void putInLogs(String key, Object value) {
		if (value != null) {
			MDC.put(key, value.toString());
		}
	}

	private static void clearLogs() {
		MDC.remove("requestId");
		MDC.remove("incidentId");
		MDC.remove("eventId");
	}

	private JsonNode field(JsonNode payload, String source, String name) {
		ObjectNode node = objectMapper.createObjectNode();
		node.set(name, value(payload, source));
		return node;
	}

	private JsonNode value(JsonNode payload, String name) {
		return payload == null ? null : payload.get(name);
	}

}
