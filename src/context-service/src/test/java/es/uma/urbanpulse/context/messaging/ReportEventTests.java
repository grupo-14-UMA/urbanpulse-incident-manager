package es.uma.urbanpulse.context.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

import es.uma.urbanpulse.context.IntegrationTest;
import es.uma.urbanpulse.context.LogLines;
import es.uma.urbanpulse.context.incident.ContextStatus;
import es.uma.urbanpulse.context.incident.IncidentContextResponse;
import es.uma.urbanpulse.context.incident.IncidentContextService;
import es.uma.urbanpulse.context.incident.NearbyElement;
import io.micrometer.core.instrument.MeterRegistry;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ReportEventTests {

	private static final double LATITUDE = 36.72;
	private static final double LONGITUDE = -4.42;

	@Autowired
	private RabbitTemplate rabbit;

	@Autowired
	private AmqpAdmin admin;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private IncidentContextService contexts;

	@Autowired
	private MeterRegistry registry;

	@BeforeEach
	void clean() {
		this.admin.purgeQueue(MessagingTopology.DEAD_LETTER_QUEUE);
		this.jdbc.sql("DELETE FROM dataset_feature").update();
		this.jdbc.sql("DELETE FROM incident_context").update();
		this.jdbc.sql("DELETE FROM processed_event").update();
	}

	@Test
	void aNewIncidentGetsTheFiveNearestElementsOfEachDatasetWithinTheRadius() {
		for (int metres = 700; metres >= 50; metres -= 50) {
			feature(1, "Ropa " + metres, metres);
		}
		feature(2, "Aceite 120", 120);
		feature(3, "Corte 501", 501);
		UUID incidentId = UUID.randomUUID();

		publish(submitted(UUID.randomUUID(), incidentId, true));

		IncidentContextResponse context = awaitContext(incidentId);
		assertThat(context.status()).isEqualTo(ContextStatus.PARTIAL);
		assertThat(context.weather()).isNull();
		assertThat(context.computedAt()).isBetween(Instant.now().minusSeconds(60), Instant.now());
		assertThat(context.attribution()).containsExactly("Datos abiertos del Ayuntamiento de Málaga (CC BY-SA 4.0)");
		assertThat(context.nearby()).extracting(NearbyElement::name)
			.containsExactly("Ropa 50", "Ropa 100", "Aceite 120", "Ropa 150", "Ropa 200", "Ropa 250");
		assertThat(context.nearby().getFirst())
			.isEqualTo(new NearbyElement("Contenedores de ropa usada", "Tipo", "Ropa 50", 50));
	}

	@Test
	void theContextIsASnapshotThatAReloadDoesNotChange() {
		feature(1, "Ropa", 100);
		UUID incidentId = UUID.randomUUID();
		publish(submitted(UUID.randomUUID(), incidentId, true));
		awaitContext(incidentId);

		this.jdbc.sql("DELETE FROM dataset_feature").update();

		assertThat(this.contexts.find(incidentId).nearby()).hasSize(1);
	}

	@Test
	void aSplitGivesContextToTheNewIncidentAndNotToTheOriginalOne() {
		UUID original = UUID.randomUUID();
		UUID created = UUID.randomUUID();

		publish("ReportSplit", """
				{"eventId":"%s","type":"ReportSplit","version":1,"occurredAt":"%s","incidentId":"%s","requestId":null,
				 "actor":{"userId":"%s","role":"OPERATOR"},
				 "payload":{"reportId":"%s","fromIncidentId":"%s","newIncidentId":"%s","latitude":36.72,"longitude":-4.42}}
				""".formatted(UUID.randomUUID(), Instant.now(), original, UUID.randomUUID(), UUID.randomUUID(), original, created));

		assertThat(awaitContext(created).nearby()).isEmpty();
		assertThat(contextCount(original)).isZero();
	}

	@Test
	void theSameEventTwiceAndTwoEventsOfOneIncidentLeaveASingleContext() {
		UUID eventId = UUID.randomUUID();
		UUID incidentId = UUID.randomUUID();
		double before = counter("events.duplicates");

		publish(submitted(eventId, incidentId, true));
		publish(submitted(eventId, incidentId, true));
		publish(submitted(UUID.randomUUID(), incidentId, true));

		await().untilAsserted(() -> assertThat(counter("events.duplicates")).isEqualTo(before + 2));
		assertThat(contextCount(incidentId)).isEqualTo(1);
		assertThat(messagesIn(MessagingTopology.DEAD_LETTER_QUEUE)).isZero();
	}

	@Test
	void joiningAnIncidentDoesNotCreateAContext() {
		UUID joined = UUID.randomUUID();
		UUID next = UUID.randomUUID();

		publish(submitted(UUID.randomUUID(), joined, false));
		publish(submitted(UUID.randomUUID(), next, true));

		awaitContext(next);
		assertThat(contextCount(joined)).isZero();
	}

	@Test
	void anEventThatFailsFiveTimesGoesToTheDeadLetterQueueWithoutBlockingTheOthers(CapturedOutput output) {
		UUID eventId = UUID.randomUUID();
		UUID broken = UUID.randomUUID();
		UUID healthy = UUID.randomUUID();
		String body = submitted(eventId, broken, true).replace("36.72", "136.72");

		publish(body);
		publish(submitted(UUID.randomUUID(), healthy, true));

		awaitContext(healthy);
		await().atMost(Duration.ofSeconds(20))
			.untilAsserted(() -> assertThat(messagesIn(MessagingTopology.DEAD_LETTER_QUEUE)).isEqualTo(1));
		Message dead = this.rabbit.receive(MessagingTopology.DEAD_LETTER_QUEUE);
		assertThat(dead.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
		assertThat(new String(dead.getBody(), StandardCharsets.UTF_8)).isEqualTo(body);
		assertThat(contextCount(broken)).isZero();
		assertThat(this.jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = :id").param("id", eventId)
			.query(Integer.class).single()).isZero();
		assertThat(LogLines.withMessage(output, "Event processing failed"))
			.filteredOn(line -> eventId.toString().equals(line.path("eventId").asString()))
			.extracting(line -> line.path("attempt").asInt())
			.containsExactly(1, 2, 3, 4);
		assertThat(LogLines.withMessage(output, "Event dead-lettered")).singleElement().satisfies(line -> {
			assertThat(LogLines.level(line)).isEqualTo("ERROR");
			assertThat(line.path("attempt").asInt()).isEqualTo(5);
			assertThat(line.path("requestId").asString()).isEqualTo("request-1");
			assertThat(line.path("incidentId").asString()).isEqualTo(broken.toString());
		});
	}

	@Test
	void anUnreadableMessageAndAnUnknownVersionAreDeadLetteredToo() {
		publish("no es json");
		publish(submitted(UUID.randomUUID(), UUID.randomUUID(), true).replace("\"version\":1", "\"version\":2"));

		await().atMost(Duration.ofSeconds(20))
			.untilAsserted(() -> assertThat(messagesIn(MessagingTopology.DEAD_LETTER_QUEUE)).isEqualTo(2));
	}

	@Test
	void aTemporaryFailureRecoversWithTheRetries() {
		UUID incidentId = UUID.randomUUID();
		double before = counter("events.failed");
		this.jdbc.sql("ALTER TABLE processed_event RENAME TO processed_event_away").update();
		try {
			publish(submitted(UUID.randomUUID(), incidentId, true));
			await().until(() -> counter("events.failed") > before);
		}
		finally {
			this.jdbc.sql("ALTER TABLE processed_event_away RENAME TO processed_event").update();
		}

		awaitContext(incidentId);
		assertThat(messagesIn(MessagingTopology.DEAD_LETTER_QUEUE)).isZero();
	}

	@Test
	void purgesTheProcessedEventsOlderThanSevenDays() {
		this.jdbc.sql("""
				INSERT INTO processed_event VALUES (gen_random_uuid(), now() - interval '8 days'),
				                                   (gen_random_uuid(), now() - interval '6 days')
				""").update();

		assertThat(this.contexts.purgeProcessedEvents()).isEqualTo(1);
		assertThat(this.jdbc.sql("SELECT count(*) FROM processed_event").query(Integer.class).single()).isEqualTo(1);
	}

	/** An element that many metres to the north of the incident. */
	private void feature(int datasetId, String name, int metres) {
		this.jdbc.sql("""
				INSERT INTO dataset_feature (dataset_id, type, name, geom, attributes)
				VALUES (:dataset, 'Tipo', :name,
				        ST_Project(ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography, :metres, 0)::geometry, '{}')
				""")
			.param("dataset", datasetId).param("name", name).param("metres", metres)
			.param("longitude", LONGITUDE).param("latitude", LATITUDE)
			.update();
	}

	private static String submitted(UUID eventId, UUID incidentId, boolean newIncident) {
		return """
				{"eventId":"%s","type":"ReportSubmitted","version":1,"occurredAt":"%s","incidentId":"%s","requestId":"request-1",
				 "actor":{"userId":"%s","role":"CITIZEN"},
				 "payload":{"reportId":"%s","newIncident":%s,"latitude":36.72,"longitude":-4.42,"categoryId":null}}
				""".formatted(eventId, Instant.now(), incidentId, UUID.randomUUID(), UUID.randomUUID(), newIncident);
	}

	private void publish(String body) {
		publish("ReportSubmitted", body);
	}

	private void publish(String type, String body) {
		this.rabbit.send(MessagingTopology.EXCHANGE, type, MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
			.setContentType("application/json").build());
	}

	private IncidentContextResponse awaitContext(UUID incidentId) {
		await().atMost(Duration.ofSeconds(20)).until(() -> contextCount(incidentId) == 1
				&& this.contexts.find(incidentId).status() != ContextStatus.PENDING);
		return this.contexts.find(incidentId);
	}

	private int contextCount(UUID incidentId) {
		return this.jdbc.sql("SELECT count(*) FROM incident_context WHERE incident_id = :id").param("id", incidentId)
			.query(Integer.class).single();
	}

	private long messagesIn(String queue) {
		return this.admin.getQueueInfo(queue).getMessageCount();
	}

	private double counter(String name) {
		return this.registry.find(name).counters().stream().mapToDouble(counter -> counter.count()).sum();
	}

}
