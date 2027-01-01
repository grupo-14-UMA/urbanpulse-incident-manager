package es.uma.urbanpulse.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import es.uma.urbanpulse.LogLines;
import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.RabbitContainerConfiguration;
import es.uma.urbanpulse.api.RequestIdFilter;
import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.user.Role;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Events go in through {@link Outbox} and are observed in a queue of a real broker. */
@SpringBootTest
@Import({ PostgisContainerConfiguration.class, RabbitContainerConfiguration.class })
@ExtendWith(OutputCaptureExtension.class)
class OutboxTests {

	private static final String EXCHANGE = "urbanpulse.events";
	private static final String QUEUE = "test.events";
	private static final String REJECTING_QUEUE = "test.rejecting";
	private static final UUID INCIDENT_ID = UUID.fromString("01941f29-7c00-7000-8000-000000000002");
	private static final TokenSubject OPERATOR = new TokenSubject(
			UUID.fromString("01941f29-7c00-7000-8000-000000000003"), Role.OPERATOR);

	private final JsonMapper json = JsonMapper.builder().build();

	@Autowired
	private Outbox outbox;

	@Autowired
	private OutboxPublisher publisher;

	@Autowired
	private OutboxPurge purge;

	@Autowired
	private OutboxMetrics metrics;

	@Autowired
	private MeterRegistry registry;

	@Autowired
	private TransactionTemplate transaction;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private RabbitTemplate rabbit;

	@Autowired
	private AmqpAdmin admin;

	@Autowired
	private RabbitMQContainer broker;

	@Autowired
	private HealthEndpoint health;

	@BeforeEach
	void listenToEveryKnownType() {
		this.jdbc.sql("TRUNCATE \"OutboxEvent\"").update();
		declare(new Queue(QUEUE), "Known.#");
	}

	@AfterEach
	void deleteQueues() {
		MDC.clear();
		this.admin.deleteQueue(QUEUE);
		this.admin.deleteQueue(REJECTING_QUEUE);
	}

	@Test
	void aCommittedEventReachesTheExchangeWithTheEnvelope() {
		MDC.put(RequestIdFilter.MDC_KEY, "5f0c");
		Instant before = Instant.now();
		this.transaction.executeWithoutResult(status -> this.outbox.recordEvent("Known.StatusChanged", INCIDENT_ID,
				OPERATOR, new StatusPayload("REPORTED", "VALIDATED", null)));
		MDC.clear();

		this.publisher.publishPending();

		Message message = this.rabbit.receive(QUEUE, 2_000);
		assertThat(message).isNotNull();
		assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo("Known.StatusChanged");
		assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
		assertThat(message.getMessageProperties().getReceivedDeliveryMode())
			.isEqualTo(MessageDeliveryMode.PERSISTENT);
		JsonNode envelope = this.json.readTree(message.getBody());
		UUID eventId = UUID.fromString(envelope.get("eventId").asString());
		assertThat(eventId.version()).isEqualTo(7);
		assertThat(Instant.parse(envelope.get("occurredAt").asString()))
			.isBetween(before.minusMillis(1), Instant.now());
		assertThat(envelope).isEqualTo(this.json.readTree("""
				{
				  "eventId": "%s",
				  "type": "Known.StatusChanged",
				  "version": 1,
				  "occurredAt": "%s",
				  "incidentId": "01941f29-7c00-7000-8000-000000000002",
				  "requestId": "5f0c",
				  "actor": { "userId": "01941f29-7c00-7000-8000-000000000003", "role": "OPERATOR" },
				  "payload": { "from": "REPORTED", "to": "VALIDATED", "note": null }
				}
				""".formatted(eventId, envelope.get("occurredAt").asString())));
	}

	@Test
	void aRollbackLeavesNoEvent() {
		this.transaction.executeWithoutResult(status -> {
			record("Known.RolledBack", 1);
			status.setRollbackOnly();
		});
		commit("Known.Committed", 2);

		this.publisher.publishPending();

		assertThat(receivedNumbers()).containsExactly(2);
	}

	@Test
	void recordingOutsideATransactionFails() {
		assertThatThrownBy(() -> record("Known.Event", 1)).isInstanceOf(IllegalTransactionStateException.class);
	}

	@Test
	void anEventIsPublishedOnceAndCanBeSentAgainWithTheSameId() {
		commit("Known.Event", 1);
		this.publisher.publishPending();
		this.publisher.publishPending();
		List<JsonNode> first = receiveAll();

		// What is left when the process dies before marking the event, and how it is sent again by hand.
		this.jdbc.sql("UPDATE \"OutboxEvent\" SET \"published_at\" = NULL").update();
		this.publisher.publishPending();

		assertThat(first).hasSize(1);
		assertThat(receiveAll()).isEqualTo(first);
	}

	@Test
	void oneCyclePublishesEveryFullBatchInOrder() {
		this.transaction.executeWithoutResult(
				status -> IntStream.range(0, 250).forEach(number -> record("Known.Event", number)));

		this.publisher.publishPending();

		assertThat(receivedNumbers()).containsExactlyElementsOf(IntStream.range(0, 250).boxed().toList());
	}

	@Test
	void eventsWaitWhileTheBrokerIsDownAndAreSentInOrderWhenItReturns(CapturedOutput output) throws Exception {
		double failures = count("outbox.publish.failures");
		broker("stop_app");
		try {
			commit("Known.Event", 1);
			this.publisher.publishPending();
			commit("Known.Event", 2);
			this.publisher.publishPending();
			this.metrics.countPending();

			assertThat(this.health.health().getStatus()).isEqualTo(Status.UP);
			assertThat(this.registry.get("outbox.pending").gauge().value()).isEqualTo(2);
			assertThat(count("outbox.publish.failures") - failures).isEqualTo(3);
		}
		finally {
			broker("start_app");
		}
		this.publisher.publishPending();
		this.metrics.countPending();

		assertThat(receivedNumbers()).containsExactly(1, 2);
		assertThat(this.registry.get("outbox.pending").gauge().value()).isZero();
		assertThat(LogLines.withMessage(output, "Event publishing failed")).singleElement().satisfies(line -> {
			assertThat(LogLines.level(line)).isEqualTo("WARN");
			assertThat(line.get("count").asInt()).isEqualTo(1);
			assertThat(line.has("reason")).isTrue();
		});
		assertThat(LogLines.withMessage(output, "Event publishing recovered")).singleElement()
			.satisfies(line -> assertThat(LogLines.level(line)).isEqualTo("INFO"));
		// The client would write one for each attempt, that is, every second.
		assertThat(output.getAll()).doesNotContain("Attempting to connect");
	}

	@Test
	void anEventWithoutAQueueIsReportedAndDoesNotBlockTheRest(CapturedOutput output) {
		double unroutable = count("outbox.unroutable");
		double published = count("outbox.published");
		commit("Unknown.Event", 1);
		commit("Known.Event", 2);

		this.publisher.publishPending();
		this.publisher.publishPending();

		assertThat(receivedNumbers()).containsExactly(2);
		assertThat(count("outbox.unroutable") - unroutable).isEqualTo(1);
		assertThat(count("outbox.published") - published).isEqualTo(2);
		assertThat(LogLines.withMessage(output, "Events without a queue")).singleElement().satisfies(line -> {
			assertThat(LogLines.level(line)).isEqualTo("WARN");
			assertThat(line.get("count").asInt()).isEqualTo(1);
		});
		assertThat(output.getAll()).doesNotContain("Returned message");
	}

	@Test
	void anEventTheBrokerRejectsIsRetriedAndDoesNotStopTheNextOnes() {
		declare(QueueBuilder.durable(REJECTING_QUEUE).maxLength(0L)
			.overflow(QueueBuilder.Overflow.rejectPublish).build(), "Known.Rejected");
		commit("Known.Rejected", 1);
		commit("Known.Event", 2);

		this.publisher.publishPending();
		// The healthy queue receives the rejected event too: a consumer discards it by its id when it is repeated.
		assertThat(receivedNumbers()).containsExactly(1, 2);

		this.admin.deleteQueue(REJECTING_QUEUE);
		this.publisher.publishPending();
		this.publisher.publishPending();

		assertThat(receivedNumbers()).containsExactly(1);
	}

	@Test
	void aFullBatchOfRejectedEventsDoesNotStopTheNextOnes(CapturedOutput output) {
		double failures = count("outbox.publish.failures");
		declare(QueueBuilder.durable(REJECTING_QUEUE).maxLength(0L)
			.overflow(QueueBuilder.Overflow.rejectPublish).build(), "Rejected.Event");
		this.transaction.executeWithoutResult(status -> IntStream.range(0, OutboxPublisher.BATCH_SIZE)
			.forEach(number -> record("Rejected.Event", number)));

		commit("Known.Event", 1_000);
		this.publisher.publishPending();
		assertThat(receivedNumbers()).containsExactly(1_000);

		commit("Known.Event", 1_001);
		this.publisher.publishPending();
		assertThat(receivedNumbers()).containsExactly(1_001);

		assertThat(count("outbox.publish.failures") - failures).isEqualTo(2 * OutboxPublisher.BATCH_SIZE);
		assertThat(LogLines.withMessage(output, "Event publishing failed")).hasSize(1);
		assertThat(LogLines.withMessage(output, "Event publishing recovered")).isEmpty();

		this.admin.deleteQueue(REJECTING_QUEUE);
		this.publisher.publishPending();
		this.metrics.countPending();
		assertThat(this.registry.get("outbox.pending").gauge().value()).isZero();
		assertThat(LogLines.withMessage(output, "Event publishing recovered")).hasSize(1);
	}

	@Test
	void thePurgeDeletesOnlyTheEventsPublishedMoreThanSevenDaysAgo() {
		commit("Known.Old", 1);
		commit("Known.Recent", 2);
		commit("Known.Pending", 3);
		this.jdbc.sql("UPDATE \"OutboxEvent\" SET \"occurred_at\" = now() - interval '30 days'").update();
		publishedAgo("Known.Old", 7 * 24 + 1);
		publishedAgo("Known.Recent", 7 * 24 - 1);

		this.purge.deleteExpired();

		assertThat(this.jdbc.sql("SELECT \"type\" FROM \"OutboxEvent\"").query(String.class).list())
			.containsExactlyInAnyOrder("Known.Recent", "Known.Pending");
	}

	private record StatusPayload(String from, String to, String note) {
	}

	private void record(String type, int number) {
		this.outbox.recordEvent(type, INCIDENT_ID, OPERATOR, Map.of("number", number));
	}

	private void commit(String type, int number) {
		this.transaction.executeWithoutResult(status -> record(type, number));
	}

	private void publishedAgo(String type, int hours) {
		this.jdbc.sql("""
				UPDATE "OutboxEvent" SET "published_at" = now() - make_interval(hours => :hours) WHERE "type" = :type
				""").param("hours", hours).param("type", type).update();
	}

	private void declare(Queue queue, String routingKey) {
		this.admin.declareQueue(queue);
		this.admin.declareBinding(BindingBuilder.bind(queue).to(new TopicExchange(EXCHANGE)).with(routingKey));
	}

	private List<JsonNode> receiveAll() {
		List<JsonNode> envelopes = new ArrayList<>();
		for (Message message = this.rabbit.receive(QUEUE, 1_000); message != null;
				message = this.rabbit.receive(QUEUE, 200)) {
			envelopes.add(this.json.readTree(message.getBody()));
		}
		return envelopes;
	}

	private List<Integer> receivedNumbers() {
		return receiveAll().stream().map(envelope -> envelope.get("payload").get("number").asInt()).toList();
	}

	private double count(String name) {
		return this.registry.get(name).counter().count();
	}

	private void broker(String command) throws Exception {
		assertThat(this.broker.execInContainer("rabbitmqctl", command).getExitCode()).isZero();
	}

}
