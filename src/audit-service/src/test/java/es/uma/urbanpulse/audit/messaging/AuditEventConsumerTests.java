package es.uma.urbanpulse.audit.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import es.uma.urbanpulse.audit.IntegrationTest;
import es.uma.urbanpulse.audit.LogLines;
import es.uma.urbanpulse.audit.entry.AuditEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
class AuditEventConsumerTests extends IntegrationTest {

	@MockitoSpyBean
	AuditEventRepository repository;

	@Autowired
	RabbitTemplate rabbit;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void aRepeatedEventLeavesOneEntryAndAnUnknownTypeIsStored() {
		UUID repeated = UUID.randomUUID();
		UUID unknown = UUID.randomUUID();
		publish("IncidentStatusChanged", repeated);
		publish("IncidentStatusChanged", repeated);
		publish("UnknownFutureEvent", unknown);

		awaitEntries(unknown, 1);
		verify(this.repository, times(2)).insert(argThat(event -> event.eventId().equals(repeated)), any(), any());
		assertThat(entries(repeated)).isEqualTo(1);
	}

	/** The type does not fit in its column, so the database rejects the event on every attempt. */
	@Test
	void anEventThatFailsFiveTimesIsDeadLetteredAndDoesNotStopTheRest(CapturedOutput output) {
		UUID failing = UUID.randomUUID();
		UUID next = UUID.randomUUID();
		publish("x".repeat(121), failing);
		publish("IncidentAssigned", next);

		Message dead = this.rabbit.receive(AuditRabbitConfiguration.DEAD_LETTER_QUEUE, 30_000);
		assertThat(dead).isNotNull();
		assertThat(new String(dead.getBody(), StandardCharsets.UTF_8)).contains(failing.toString());
		awaitEntries(next, 1);

		verify(this.repository, times(5)).insert(argThat(event -> event.eventId().equals(failing)), any(), any());
		List<JsonNode> retries = linesOf(failing, "Event processing failed", output);
		assertThat(retries).extracting(line -> line.path("attempt").asInt()).containsExactly(1, 2, 3, 4);
		assertThat(retries).allMatch(line -> LogLines.level(line).equals("WARN"));
		assertThat(linesOf(failing, "Event dead-lettered", output)).singleElement().satisfies(line -> {
			assertThat(LogLines.level(line)).isEqualTo("ERROR");
			assertThat(line.path("attempt").asInt()).isEqualTo(5);
			assertThat(line.path("incidentId").asString()).isNotBlank();
			assertThat(line.path("requestId").asString()).isEqualTo("request-rabbit");
		});
	}

	@Test
	void aPriorityChangeKeepsBothPrioritiesAndTheJustification() {
		AuditEventRepository entries = mock(AuditEventRepository.class);
		AuditEventConsumer consumer = new AuditEventConsumer(new ObjectMapper(), entries, new SimpleMeterRegistry());

		consumer.consume(message("""
				{"eventId":"%s","type":"IncidentPriorityChanged","version":1,"occurredAt":"2027-01-02T10:05:00Z","payload":{"from":"LOW","to":"HIGH","justification":"Riesgo para peatones"}}
				""".formatted(UUID.randomUUID())));

		verify(entries).insert(any(), argThat(before -> before.path("priority").asString().equals("LOW")),
				argThat(after -> after.path("priority").asString().equals("HIGH")
						&& after.path("justification").asString().equals("Riesgo para peatones")));
	}

	@Test
	void anInvalidEventDoesNotLeaveItsIdentifiersInTheThread() {
		AuditEventConsumer consumer = new AuditEventConsumer(new ObjectMapper(), mock(AuditEventRepository.class),
				new SimpleMeterRegistry());
		Message withoutEventId = message("""
				{"type":"IncidentAssigned","version":1,"occurredAt":"2027-01-02T10:05:00Z","incidentId":"%s","requestId":"leaked"}
				""".formatted(UUID.randomUUID()));

		assertThatThrownBy(() -> consumer.consume(withoutEventId)).isInstanceOf(IllegalArgumentException.class);

		assertThat(MDC.get("requestId")).isNull();
		assertThat(MDC.get("incidentId")).isNull();
	}

	private static List<JsonNode> linesOf(UUID eventId, String message, CapturedOutput output) {
		return LogLines.withMessage(output, message).stream()
				.filter(line -> eventId.toString().equals(line.path("eventId").asString()))
				.toList();
	}

	private void awaitEntries(UUID eventId, int expected) {
		await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(entries(eventId)).isEqualTo(expected));
	}

	private int entries(UUID eventId) {
		return this.jdbc.queryForObject("SELECT count(*) FROM audit_entry WHERE event_id = ?", Integer.class, eventId);
	}

	private void publish(String type, UUID eventId) {
		this.rabbit.send("urbanpulse.events", type.substring(0, Math.min(type.length(), 60)), message("""
				{"eventId":"%s","type":"%s","version":1,"occurredAt":"2027-01-02T10:05:00.123Z","incidentId":"%s","requestId":"request-rabbit","actor":{"userId":"%s","role":"OPERATOR"},"payload":{"from":"REPORTED","to":"VALIDATED"}}
				""".formatted(eventId, type, UUID.randomUUID(), UUID.randomUUID())));
	}

	private static Message message(String body) {
		return MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8)).setContentType("application/json").build();
	}

}
