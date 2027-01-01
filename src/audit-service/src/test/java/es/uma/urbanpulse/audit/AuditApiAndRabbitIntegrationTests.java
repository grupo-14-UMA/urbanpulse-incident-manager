package es.uma.urbanpulse.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import tools.jackson.databind.ObjectMapper;
import static org.awaitility.Awaitility.await;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class AuditApiAndRabbitIntegrationTests {

	@Container
	static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine")
			.withDatabaseName("urbanaudit")
			.withUsername("audit_migrator")
			.withPassword("audit_migrator_test")
			.withInitScript("audit-test-init.sql");

	@Container
	static final GenericContainer<?> rabbit = new GenericContainer<>(DockerImageName.parse("rabbitmq:4.4.2-management"))
			.withExposedPorts(5672).withEnv("RABBITMQ_DEFAULT_USER", "urbanpulse_test")
			.withEnv("RABBITMQ_DEFAULT_PASS", "urbanpulse_test_password");

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("AUDIT_DB_HOST", postgres::getHost);
		registry.add("AUDIT_DB_PORT", postgres::getFirstMappedPort);
		registry.add("AUDIT_DB_USER", () -> "audit_service");
		registry.add("AUDIT_DB_PASSWORD", () -> "audit_service_test");
		registry.add("AUDIT_MIGRATION_USER", postgres::getUsername);
		registry.add("AUDIT_MIGRATION_PASSWORD", postgres::getPassword);
		registry.add("RABBITMQ_HOST", rabbit::getHost);
		registry.add("RABBITMQ_PORT", () -> rabbit.getMappedPort(5672));
		registry.add("RABBITMQ_USER", () -> "urbanpulse_test");
		registry.add("RABBITMQ_PASSWORD", () -> "urbanpulse_test_password");
		registry.add("JWT_SECRET", () -> "audit-integration-test-secret-at-least-32-bytes");
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	AuditEventRepository repository;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	ObjectMapper objectMapper;

	@Autowired
	RabbitTemplate rabbitTemplate;

	@Autowired
	RabbitAdmin rabbitAdmin;

	@Test
	void apiRequiresAuditorOrAdministratorAndKeepsSpringFourHundredStatuses() throws Exception {
		mvc.perform(get("/api/audit/entries")).andExpect(status().isUnauthorized());
	}

	@Test
	void apiRejectsOtherRoles() throws Exception {
		mvc.perform(withRole(get("/api/audit/entries"), "OPERATOR")).andExpect(status().isForbidden());
	}

	@Test
	void apiFiltersOrdersAndContinuesWithCursorAtOneHundredMaximum() throws Exception {
		UUID incident = UUID.randomUUID();
		UUID actor = UUID.randomUUID();
		var eventIds = new java.util.ArrayList<UUID>();
		for (int index = 0; index < 3; index++) {
			Instant occurredAt = Instant.parse("2027-01-02T10:05:00Z").plusSeconds(index);
			UUID eventId = UUID.randomUUID();
			eventIds.add(eventId);
			AuditEvent event = new AuditEvent(eventId, "IncidentStatusChanged", 1, occurredAt, incident,
					"request-api", new AuditEvent.Actor(actor, "OPERATOR"), objectMapper.createObjectNode().put("to", "VALIDATED"));
			assertThat(repository.insert(event, null, event.payload())).isTrue();
		}

		String firstCursor = mvc.perform(withRole(get("/api/audit/entries"), "AUDITOR").queryParam("incidentId", incident.toString())
				.queryParam("actorId", actor.toString()).queryParam("role", "OPERATOR")
				.queryParam("type", "IncidentStatusChanged").queryParam("from", "2027-01-02T10:05:00Z")
				.queryParam("to", "2027-01-02T10:06:00Z").queryParam("size", "1"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].eventId").value(eventIds.get(2).toString()))
				.andReturn().getResponse().getContentAsString();
		String cursor = objectMapper.readTree(firstCursor).get("nextCursor").asText();
		assertThat(cursor).isNotBlank();
		mvc.perform(withRole(get("/api/audit/entries"), "AUDITOR").queryParam("incidentId", incident.toString())
				.queryParam("cursor", cursor).queryParam("size", "100"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.items[0].eventId").value(eventIds.get(1).toString()))
				.andExpect(jsonPath("$.items[1].eventId").value(eventIds.get(0).toString()));
		mvc.perform(withRole(get("/api/audit/entries"), "AUDITOR").queryParam("size", "101"))
				.andExpect(status().isBadRequest());
		mvc.perform(withRole(get("/api/audit/no-existe"), "AUDITOR")).andExpect(status().isNotFound());
		mvc.perform(withRole(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/audit/entries"), "AUDITOR"))
				.andExpect(status().isMethodNotAllowed());
	}

	@Test
	void administratorCanReadAuditTimeline() throws Exception {
		UUID incident = UUID.randomUUID();
		AuditEvent earlier = new AuditEvent(UUID.randomUUID(), "UnknownFutureEvent", 1,
				Instant.parse("2027-01-02T10:05:00Z"), incident, "request-admin", null,
				objectMapper.createObjectNode().put("future", true));
		AuditEvent later = new AuditEvent(UUID.randomUUID(), "UnknownFutureEvent", 1,
				Instant.parse("2027-01-02T10:05:01Z"), incident, "request-admin", null,
				objectMapper.createObjectNode().put("future", true));
		repository.insert(later, null, later.payload());
		repository.insert(earlier, null, earlier.payload());
		mvc.perform(withRole(get("/api/audit/incidents/{incidentId}/timeline", incident), "ADMINISTRATOR"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].eventId").value(earlier.eventId().toString()))
				.andExpect(jsonPath("$.items[1].eventId").value(later.eventId().toString()));
	}

	private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder withRole(
			org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String role) throws Exception {
		String header = Base64.getUrlEncoder().withoutPadding().encodeToString(
				"{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
		String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(("{\"sub\":\""
				+ UUID.randomUUID() + "\",\"role\":\"" + role + "\",\"iat\":" + Instant.now().getEpochSecond()
				+ ",\"exp\":" + Instant.now().plusSeconds(60).getEpochSecond() + "}").getBytes(StandardCharsets.UTF_8));
		String content = header + "." + payload;
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec("audit-integration-test-secret-at-least-32-bytes".getBytes(StandardCharsets.UTF_8),
				"HmacSHA256"));
		String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
		return request.header("Authorization", "Bearer " + content + "." + signature);
	}

	@Test
	void rabbitEventsAreStoredIdempotentlyAndPoisonMessagesDoNotStopTheConsumer() throws Exception {
		UUID incident = UUID.randomUUID();
		UUID eventId = UUID.randomUUID();
		String validEvent = """
				{"eventId":"%s","type":"IncidentPriorityChanged","version":1,"occurredAt":"2027-01-02T10:05:00.123Z","incidentId":"%s","requestId":"request-rabbit","actor":{"userId":"%s","role":"OPERATOR"},"payload":{"from":"LOW","to":"HIGH","justification":"Riesgo"}}
				""".formatted(eventId, incident, UUID.randomUUID());
		var message = MessageBuilder.withBody(validEvent.getBytes(java.nio.charset.StandardCharsets.UTF_8))
				.setContentType("application/json").build();
		rabbitTemplate.send("urbanpulse.events", "IncidentPriorityChanged", message);
		rabbitTemplate.send("urbanpulse.events", "IncidentPriorityChanged", message);
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM audit_entry WHERE event_id = ?", Integer.class, eventId)).isEqualTo(1));

		rabbitTemplate.send("urbanpulse.events", "UnknownFutureEvent",
				MessageBuilder.withBody("not-json".getBytes(java.nio.charset.StandardCharsets.UTF_8))
						.setContentType("application/json").build());
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(rabbitAdmin.getQueueInfo("audit.events.dlq")
				.getMessageCount()).isGreaterThanOrEqualTo(1));

		UUID laterEventId = UUID.randomUUID();
		String laterEvent = validEvent.replace(eventId.toString(), laterEventId.toString());
		rabbitTemplate.send("urbanpulse.events", "IncidentPriorityChanged",
				MessageBuilder.withBody(laterEvent.getBytes(java.nio.charset.StandardCharsets.UTF_8))
						.setContentType("application/json").build());
		await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM audit_entry WHERE event_id = ?", Integer.class, laterEventId)).isEqualTo(1));
		assertThat(rabbitAdmin.getQueueInfo("audit.events.dlq").getMessageCount()).isGreaterThanOrEqualTo(1);
	}

}
