package es.uma.urbanpulse.outbox;

import static es.uma.urbanpulse.TestAccounts.OPERATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.RabbitContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The events of each operation of the API, read from a queue of a real broker. The expected types and payloads are
 * the ones of the table of DD-001, section 7.2.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import({ PostgisContainerConfiguration.class, RabbitContainerConfiguration.class })
class EventCatalogueTests {

	private static final String QUEUE = "test.catalogue";
	private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I',
			'F', 0x00, (byte) 0xFF, (byte) 0xD9 };

	private final JsonMapper json = JsonMapper.builder().build();

	@Autowired
	private RestTestClient client;

	@Autowired
	private OutboxPublisher publisher;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private RabbitTemplate rabbit;

	@Autowired
	private AmqpAdmin admin;

	@Autowired
	private TransactionTemplate transaction;

	private AuthResponse citizen;
	private AuthResponse operator;
	private AuthResponse technician;

	@BeforeEach
	void listenToEveryEvent() {
		this.jdbc.sql("TRUNCATE \"OutboxEvent\"").update();
		Queue queue = new Queue(QUEUE);
		this.admin.declareQueue(queue);
		this.admin.declareBinding(BindingBuilder.bind(queue).to(new TopicExchange(EventExchange.NAME)).with("#"));
		this.citizen = newCitizen(this.client);
		this.operator = login(this.client, OPERATOR_EMAIL);
		this.technician = login(this.client, TECHNICIAN_EMAIL);
	}

	@AfterEach
	void deleteQueue() {
		this.admin.deleteQueue(QUEUE);
	}

	@Test
	void aReportThatCreatesAnIncident() {
		Map<String, Object> draft = draft();
		draft.put("categoryId", 1);

		Response report = send(HttpMethod.POST, "/api/reports", this.citizen, draft, 201);

		assertThat(events()).containsExactly(report.event("ReportSubmitted", report.uuid("incidentId"), """
				{ "reportId": "%s", "newIncident": true, "latitude": 36.7196, "longitude": -4.4216, "categoryId": 1 }
				""".formatted(report.uuid("id"))));
	}

	@Test
	void aReportThatJoinsAnIncident() {
		UUID incidentId = reported();
		Map<String, Object> draft = draft();
		draft.put("incidentId", incidentId);

		Response report = send(HttpMethod.POST, "/api/reports", newCitizen(this.client), draft, 201);

		assertThat(events()).containsExactly(report.event("ReportSubmitted", incidentId, """
				{ "reportId": "%s", "newIncident": false, "latitude": 36.7196, "longitude": -4.4216, "categoryId": null }
				""".formatted(report.uuid("id"))));
	}

	@Test
	void retryingAStoredReportRecordsNothing() {
		Map<String, Object> draft = draft();
		draft.put("id", UUID.randomUUID());
		send(HttpMethod.POST, "/api/reports", this.citizen, draft, 201);
		assertThat(events()).hasSize(1);

		send(HttpMethod.POST, "/api/reports", this.citizen, draft, 200);

		assertThat(events()).isEmpty();
	}

	@Test
	void eachStepOfTheLifecycle() {
		UUID id = reported();

		Response validated = act(id, "validate", this.operator, Map.of());
		assertThat(events()).containsExactly(validated.event("IncidentStatusChanged", id, """
				{ "from": "REPORTED", "to": "VALIDATED", "note": null }
				"""));

		UUID technicianId = this.technician.user().id();
		Response assigned = act(id, "assign", this.operator, Map.of("technicianId", technicianId));
		assertThat(events()).containsExactly(
				assigned.event("IncidentStatusChanged", id, """
						{ "from": "VALIDATED", "to": "ASSIGNED", "note": null }
						"""),
				assigned.event("IncidentAssigned", id, """
						{ "technicianId": "%s" }
						""".formatted(technicianId)));

		Response started = act(id, "start", this.technician, null);
		assertThat(events()).containsExactly(started.event("IncidentStatusChanged", id, """
				{ "from": "ASSIGNED", "to": "IN_PROGRESS", "note": null }
				"""));

		Response resolved = act(id, "resolve", this.technician, Map.of("note", "Arreglada."));
		assertThat(events()).containsExactly(resolved.event("IncidentStatusChanged", id, """
				{ "from": "IN_PROGRESS", "to": "RESOLVED", "note": "Arreglada." }
				"""));
	}

	@Test
	void aRejectionCarriesItsReason() {
		UUID id = reported();

		Response rejected = act(id, "reject", this.operator, Map.of("reason", "No procede."));

		assertThat(events()).containsExactly(rejected.event("IncidentStatusChanged", id, """
				{ "from": "REPORTED", "to": "REJECTED", "note": "No procede." }
				"""));
	}

	@Test
	void validatingWithAPriorityAlsoRecordsThePriority() {
		UUID id = reported();

		Response validated = act(id, "validate", this.operator,
				Map.of("priority", "HIGH", "priorityJustification", "Junto a un colegio."));

		assertThat(events()).containsExactly(
				validated.event("IncidentStatusChanged", id, """
						{ "from": "REPORTED", "to": "VALIDATED", "note": null }
						"""),
				validated.event("IncidentPriorityChanged", id, """
						{ "from": null, "to": "HIGH", "justification": "Junto a un colegio." }
						"""));
	}

	@Test
	void changingThePriorityOrOnlyItsJustification() {
		UUID id = validated();

		Response first = prioritize(id, Map.of("priority", "LOW"), 200);
		assertThat(events()).containsExactly(first.event("IncidentPriorityChanged", id, """
				{ "from": null, "to": "LOW", "justification": null }
				"""));

		Map<String, Object> urgent = Map.of("priority", "HIGH", "justification", "Cables al aire.");
		Response raised = prioritize(id, urgent, 200);
		assertThat(events()).containsExactly(raised.event("IncidentPriorityChanged", id, """
				{ "from": "LOW", "to": "HIGH", "justification": "Cables al aire." }
				"""));

		prioritize(id, urgent, 200);
		assertThat(events()).isEmpty();

		Response justified = prioritize(id, Map.of("priority", "HIGH", "justification", "Hay heridos."), 200);
		assertThat(events()).containsExactly(justified.event("IncidentPriorityChanged", id, """
				{ "from": "HIGH", "to": "HIGH", "justification": "Hay heridos." }
				"""));
	}

	@Test
	void eachPhotoOfACitizenCarriesItsReport() {
		Response report = send(HttpMethod.POST, "/api/reports", this.citizen, draft(), 201);
		events();

		Response photos = upload("/api/reports/" + report.uuid("id") + "/photos", this.citizen, 201, JPEG, JPEG);

		assertThat(events()).containsExactly(
				photoAttached(photos, 0, report.uuid("incidentId"), report.uuid("id")),
				photoAttached(photos, 1, report.uuid("incidentId"), report.uuid("id")));
	}

	@Test
	void aPhotoOfTheTechnicianHasNoReport() {
		UUID id = validated();
		act(id, "assign", this.operator, Map.of("technicianId", this.technician.user().id()));
		events();

		Response photos = upload("/api/incidents/" + id + "/photos", this.technician, 201, JPEG);

		assertThat(events()).containsExactly(photoAttached(photos, 0, id, null));
	}

	/** Each incident gets an event of its own, so that both timelines are complete. */
	@Test
	void aMergeIsAnEventOfEachIncident() {
		Response target = send(HttpMethod.POST, "/api/reports", this.citizen, draft(), 201);
		Response source = send(HttpMethod.POST, "/api/reports", newCitizen(this.client), draft(), 201);
		Map<String, Object> joining = draft();
		joining.put("incidentId", source.uuid("incidentId"));
		Response joined = send(HttpMethod.POST, "/api/reports", this.citizen, joining, 201);
		events();

		Response merged = act(target.uuid("incidentId"), "merge", this.operator,
				Map.of("sourceIncidentId", source.uuid("incidentId")));

		assertThat(events()).containsExactlyInAnyOrder(
				merged.event("IncidentsMerged", target.uuid("incidentId"), """
						{ "sourceIncidentId": "%s", "targetIncidentId": "%s", "movedReportIds": ["%s", "%s"] }
						""".formatted(source.uuid("incidentId"), target.uuid("incidentId"), source.uuid("id"),
						joined.uuid("id"))),
				merged.event("IncidentStatusChanged", source.uuid("incidentId"), """
						{ "from": "REPORTED", "to": "MERGED", "note": null }
						"""));
	}

	/** The context service needs the coordinates, and the audit one, the start of the new incident. */
	@Test
	void aSplitIsAnEventOfEachIncident() {
		UUID original = reported();
		Map<String, Object> joining = draft();
		joining.put("incidentId", original);
		joining.put("latitude", 36.7197);
		UUID reportId = send(HttpMethod.POST, "/api/reports", newCitizen(this.client), joining, 201).uuid("id");
		events();

		Response split = send(HttpMethod.POST, "/api/reports/" + reportId + "/split", this.operator, null, 201);

		assertThat(events()).containsExactlyInAnyOrder(
				split.event("ReportSplit", original, """
						{ "reportId": "%s", "fromIncidentId": "%s", "newIncidentId": "%s", "latitude": 36.7197,
						  "longitude": -4.4216 }
						""".formatted(reportId, original, split.uuid("id"))),
				split.event("IncidentStatusChanged", split.uuid("id"), """
						{ "from": null, "to": "REPORTED", "note": null }
						"""));
	}

	@Test
	void aRejectedMergeOrSplitRecordsNothing() {
		Response only = send(HttpMethod.POST, "/api/reports", this.citizen, draft(), 201);
		events();

		send(HttpMethod.POST, "/api/reports/" + only.uuid("id") + "/split", this.operator, null, 409);
		send(HttpMethod.POST, "/api/incidents/" + only.uuid("incidentId") + "/merge", this.operator,
				Map.of("sourceIncidentId", only.uuid("incidentId")), 409);

		assertThat(events()).isEmpty();
	}

	@Test
	void anInvalidTransitionRecordsNothing() {
		UUID id = reported();

		send(HttpMethod.POST, "/api/incidents/" + id + "/assign", this.operator,
				Map.of("technicianId", this.technician.user().id()), 409);
		prioritize(id, Map.of("priority", "HIGH"), 409);

		assertThat(events()).isEmpty();
	}

	@Test
	void aRejectedPhotoRecordsNothingEvenForTheValidOnes() {
		Response report = send(HttpMethod.POST, "/api/reports", this.citizen, draft(), 201);
		events();
		String photos = "/api/reports/" + report.uuid("id") + "/photos";

		upload(photos, this.citizen, 400, JPEG, "no es una imagen".getBytes(StandardCharsets.UTF_8));
		upload(photos, this.citizen, 400, JPEG, JPEG, JPEG, JPEG);

		assertThat(events()).isEmpty();
	}

	/** Both requests read the incident before any of them writes it, so the second write is stale. */
	@Test
	void onlyTheWinnerOfTwoSimultaneousChangesRecordsAnEvent() throws Exception {
		UUID id = validated();
		List<Future<Integer>> changes = new ArrayList<>();
		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			this.transaction.executeWithoutResult(status -> {
				this.jdbc.sql("SELECT 1 FROM \"Incident\" WHERE \"id\" = :id FOR UPDATE").param("id", id)
					.query(Integer.class).single();
				for (String priority : List.of("LOW", "HIGH")) {
					changes.add(pool.submit(() -> this.client.put().uri("/api/incidents/{id}/priority", id)
						.header("Authorization", bearer(this.operator))
						.body(Map.of("priority", priority))
						.exchange().returnResult().getStatus().value()));
				}
				waitUntilBlocked(2);
			});
			assertThat(List.of(changes.get(0).get(10, TimeUnit.SECONDS), changes.get(1).get(10, TimeUnit.SECONDS)))
				.containsExactlyInAnyOrder(200, 409);
		}

		String winner = changes.get(0).get() == 200 ? "LOW" : "HIGH";
		assertThat(events()).singleElement().satisfies(event -> {
			assertThat(event.type()).isEqualTo("IncidentPriorityChanged");
			assertThat(event.payload().get("to").asString()).isEqualTo(winner);
		});
	}

	private void waitUntilBlocked(int requests) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (this.jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'")
			.query(Integer.class).single() < requests) {
			assertThat(System.nanoTime()).as("the changes never waited for the incident").isLessThan(deadline);
			// pg_stat_activity keeps the same snapshot during a transaction.
			this.jdbc.sql("SELECT pg_stat_clear_snapshot()").query((row, number) -> 0).list();
			Thread.onSpinWait();
		}
	}

	/** A new incident whose events have already been read. */
	private UUID reported() {
		UUID incidentId = send(HttpMethod.POST, "/api/reports", this.citizen, draft(), 201).uuid("incidentId");
		events();
		return incidentId;
	}

	private UUID validated() {
		UUID incidentId = reported();
		act(incidentId, "validate", this.operator, Map.of());
		events();
		return incidentId;
	}

	private Response prioritize(UUID incidentId, Map<String, Object> body, int expectedStatus) {
		return send(HttpMethod.PUT, "/api/incidents/" + incidentId + "/priority", this.operator, body, expectedStatus);
	}

	private Response act(UUID incidentId, String action, AuthResponse as, Object body) {
		return send(HttpMethod.POST, "/api/incidents/" + incidentId + "/" + action, as, body, 200);
	}

	private Response upload(String uri, AuthResponse as, int expectedStatus, byte[]... photos) {
		MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
		for (byte[] photo : photos) {
			HttpHeaders headers = new HttpHeaders();
			headers.setContentType(MediaType.IMAGE_JPEG);
			parts.add("photos", new HttpEntity<>(new ByteArrayResource(photo) {
				@Override
				public String getFilename() {
					return "foto.jpg";
				}
			}, headers));
		}
		return send(HttpMethod.POST, uri, as, parts, expectedStatus);
	}

	private static Event photoAttached(Response upload, int index, UUID incidentId, UUID reportId) {
		String photoId = upload.body().get(index).get("id").asString();
		return upload.event("PhotoAttached", incidentId, """
				{ "photoId": "%s", "reportId": %s }
				""".formatted(photoId, reportId == null ? null : "\"" + reportId + "\""));
	}

	private static Map<String, Object> draft() {
		return new HashMap<>(Map.of(
				"title", "Farola fundida",
				"description", "La farola lleva varias noches sin encenderse.",
				"latitude", 36.7196,
				"longitude", -4.4216));
	}

	private Response send(HttpMethod method, String uri, AuthResponse as, Object body, int expectedStatus) {
		String requestId = UUID.randomUUID().toString();
		var request = this.client.method(method).uri(uri)
			.header("Authorization", bearer(as))
			.header("X-Request-Id", requestId);
		String answer = (body == null ? request : request.body(body)).exchange()
			.expectStatus().isEqualTo(expectedStatus)
			.expectBody(String.class).returnResult().getResponseBody();
		return new Response(requestId, as, this.json.readTree(answer));
	}

	/** Publishes what is pending and returns what the queue has received since the last call, in order. */
	private List<Event> events() {
		this.publisher.publishPending();
		// The publisher waits for the confirmations, so the events are already in the queue.
		List<Event> events = new ArrayList<>();
		for (Message message = this.rabbit.receive(QUEUE); message != null; message = this.rabbit.receive(QUEUE)) {
			JsonNode envelope = this.json.readTree(message.getBody());
			events.add(new Event(
					envelope.get("type").asString(),
					UUID.fromString(envelope.get("incidentId").asString()),
					envelope.get("requestId").asString(),
					UUID.fromString(envelope.get("actor").get("userId").asString()),
					envelope.get("actor").get("role").asString(),
					envelope.get("payload")));
		}
		return events;
	}

	private record Event(String type, UUID incidentId, String requestId, UUID actorId, String actorRole,
			JsonNode payload) {
	}

	/** The answer to a request, which knows what the events of that request must carry. */
	private record Response(String requestId, AuthResponse caller, JsonNode body) {

		UUID uuid(String field) {
			return UUID.fromString(this.body.get(field).asString());
		}

		Event event(String type, UUID incidentId, String payload) {
			return new Event(type, incidentId, this.requestId, this.caller.user().id(),
					this.caller.user().role().name(), JsonMapper.shared().readTree(payload));
		}

	}

}
