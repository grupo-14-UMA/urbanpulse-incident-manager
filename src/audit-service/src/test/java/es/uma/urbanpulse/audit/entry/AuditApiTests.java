package es.uma.urbanpulse.audit.entry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import es.uma.urbanpulse.audit.IntegrationTest;
import es.uma.urbanpulse.audit.LogLines;
import es.uma.urbanpulse.audit.TestTokens;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(OutputCaptureExtension.class)
class AuditApiTests extends IntegrationTest {

	private static final String ENTRIES = "/api/audit/entries";
	private static final String TIMELINE = "/api/audit/incidents/{incidentId}/timeline";
	private static final String INDICATORS = "/api/audit/indicators";
	private static final Instant FROM = Instant.parse("2027-01-02T10:05:00Z");
	private static final Instant TO = Instant.parse("2027-01-02T10:06:00Z");

	@Autowired
	MockMvc mvc;

	@Autowired
	AuditEventRepository repository;

	@Autowired
	ObjectMapper json;

	@Test
	void withoutATokenItAnswers401() throws Exception {
		mvc.perform(get(ENTRIES)).andExpect(status().isUnauthorized());
		mvc.perform(get(TIMELINE, UUID.randomUUID())).andExpect(status().isUnauthorized());
		mvc.perform(get(INDICATORS)).andExpect(status().isUnauthorized());
	}

	@ParameterizedTest
	@CsvSource({ "AUDITOR,200", "ADMINISTRATOR,200", "OPERATOR,403", "TECHNICIAN,403", "CITIZEN,403" })
	void onlyAuditorsAndAdministratorsRead(String role, int expected) throws Exception {
		mvc.perform(as(role, get(ENTRIES))).andExpect(status().is(expected));
		mvc.perform(as(role, get(TIMELINE, UUID.randomUUID()))).andExpect(status().is(expected));
		mvc.perform(as(role, get(INDICATORS))).andExpect(status().is(expected));
	}

	/** Each of the other entries fails exactly one filter, so a filter that stops working lets its entry in. */
	@Test
	void everyFilterLeavesOutTheEntriesThatDoNotMatchIt() throws Exception {
		UUID incident = UUID.randomUUID();
		UUID actor = UUID.randomUUID();
		UUID matching = store("IncidentStatusChanged", FROM, incident, actor, "OPERATOR");
		store("IncidentStatusChanged", FROM, UUID.randomUUID(), actor, "OPERATOR");
		store("IncidentStatusChanged", FROM, incident, UUID.randomUUID(), "OPERATOR");
		store("IncidentStatusChanged", FROM, incident, actor, "TECHNICIAN");
		store("IncidentAssigned", FROM, incident, actor, "OPERATOR");
		store("IncidentStatusChanged", FROM.minusMillis(1), incident, actor, "OPERATOR");
		store("IncidentStatusChanged", TO, incident, actor, "OPERATOR");

		JsonNode page = read(get(ENTRIES).queryParam("incidentId", incident.toString())
				.queryParam("actorId", actor.toString())
				.queryParam("role", "OPERATOR")
				.queryParam("type", "IncidentStatusChanged")
				.queryParam("from", FROM.toString())
				.queryParam("to", TO.toString()));

		assertThat(eventIds(page)).containsExactly(matching);
	}

	@Test
	void theLogGoesFromNewestToOldestAcrossPages() throws Exception {
		UUID incident = UUID.randomUUID();
		List<UUID> stored = storeFive(incident);

		assertThat(readAll(() -> get(ENTRIES).queryParam("incidentId", incident.toString())))
				.containsExactlyElementsOf(stored.reversed());
	}

	@Test
	void theTimelineGoesFromOldestToNewestAcrossPages() throws Exception {
		UUID incident = UUID.randomUUID();
		List<UUID> stored = storeFive(incident);
		store("IncidentAssigned", FROM, UUID.randomUUID(), null, null);

		assertThat(readAll(() -> get(TIMELINE, incident))).containsExactlyElementsOf(stored);
	}

	@Test
	void aPageHasAtMostOneHundredEntries() throws Exception {
		UUID incident = UUID.randomUUID();
		for (int index = 0; index < 101; index++) {
			store("IncidentAssigned", FROM.plusMillis(index), incident, null, null);
		}

		JsonNode page = read(get(TIMELINE, incident).queryParam("size", "100"));

		assertThat(eventIds(page)).hasSize(100);
		assertThat(page.path("nextCursor").asString()).isNotBlank();
		for (String size : List.of("0", "101")) {
			mvc.perform(as("AUDITOR", get(ENTRIES).queryParam("size", size))).andExpect(status().isBadRequest());
			mvc.perform(as("AUDITOR", get(TIMELINE, incident).queryParam("size", size)))
					.andExpect(status().isBadRequest());
		}
	}

	@ParameterizedTest
	@CsvSource({ "incidentId,not-a-uuid", "type,'\0'", "role,'\0'", "from,+999999999-12-31T23:59:59Z",
			"to,-999999999-01-01T00:00:00Z", "cursor,not-a-cursor" })
	void aParameterThatCannotBeUsedAnswers400AndNamesIt(String parameter, String value, CapturedOutput output)
			throws Exception {
		UUID user = UUID.randomUUID();
		mvc.perform(get(ENTRIES).queryParam(parameter, value)
				.header("Authorization", TestTokens.bearer("AUDITOR", user))).andExpect(status().isBadRequest());

		JsonNode line = rejectionOf(user, output);
		assertThat(line.path("status").asInt()).isEqualTo(400);
		assertThat(line.path("fields").toString()).contains(parameter);
	}

	@Test
	void aCursorWithAnImpossibleDateAnswers400() throws Exception {
		String cursor = Base64.getUrlEncoder().withoutPadding().encodeToString(
				("+999999999-12-31T23:59:59Z|" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));
		mvc.perform(as("AUDITOR", get(ENTRIES).queryParam("cursor", cursor))).andExpect(status().isBadRequest());
	}

	@ParameterizedTest
	@ValueSource(ints = { 403, 404, 405 })
	void everyRejectionLeavesOneWarningWithTheCaller(int expected, CapturedOutput output) throws Exception {
		UUID user = UUID.randomUUID();
		String role = expected == 403 ? "OPERATOR" : "AUDITOR";
		MockHttpServletRequestBuilder request = switch (expected) {
			case 404 -> get("/api/audit/no-existe");
			case 405 -> post(ENTRIES);
			default -> get(ENTRIES);
		};

		mvc.perform(request.header("Authorization", TestTokens.bearer(role, user))).andExpect(status().is(expected));

		JsonNode line = rejectionOf(user, output);
		assertThat(LogLines.level(line)).isEqualTo("WARN");
		assertThat(line.path("status").asInt()).isEqualTo(expected);
		assertThat(line.path("method").asString()).isEqualTo(expected == 405 ? "POST" : "GET");
		assertThat(line.path("path").asString()).startsWith("/api/audit/");
		assertThat(line.path("errorType").asString()).isNotBlank();
		assertThat(line.path("role").asString()).isEqualTo(role);
		assertThat(line.path("requestId").asString()).isNotBlank();
	}

	private static JsonNode rejectionOf(UUID user, CapturedOutput output) {
		List<JsonNode> lines = LogLines.withMessage(output, "Request rejected").stream()
				.filter(line -> user.toString().equals(line.path("userId").asString()))
				.toList();
		assertThat(lines).hasSize(1);
		return lines.getFirst();
	}

	/** Two of the five share their instant, so the order also depends on the identifier. */
	private List<UUID> storeFive(UUID incident) {
		List<UUID> ids = new ArrayList<>();
		long[] offsets = { 0, 1, 1, 2, 3 };
		for (int index = 0; index < offsets.length; index++) {
			UUID id = UUID.fromString("018f0000-0000-7000-8000-%012x"
					.formatted((incident.getLeastSignificantBits() & 0xffffffffffL) * 16 + index));
			insert(id, "IncidentAssigned", FROM.plusSeconds(offsets[index]), incident, null, null);
			ids.add(id);
		}
		return ids;
	}

	private UUID store(String type, Instant occurredAt, UUID incident, UUID actor, String role) {
		UUID id = UUID.randomUUID();
		insert(id, type, occurredAt, incident, actor, role);
		return id;
	}

	private void insert(UUID id, String type, Instant occurredAt, UUID incident, UUID actor, String role) {
		AuditEvent event = new AuditEvent(id, type, 1, occurredAt, incident, "request-api",
				actor == null ? null : new AuditEvent.Actor(actor, role), json.createObjectNode());
		assertThat(repository.insert(event, null, event.payload())).isTrue();
	}

	private List<UUID> readAll(Supplier<MockHttpServletRequestBuilder> request) throws Exception {
		JsonNode page = read(request.get().queryParam("size", "2"));
		List<UUID> ids = new ArrayList<>(eventIds(page));
		while (page.hasNonNull("nextCursor")) {
			assertThat(ids).hasSizeLessThan(10);
			page = read(request.get().queryParam("size", "2")
					.queryParam("cursor", page.path("nextCursor").asString()));
			ids.addAll(eventIds(page));
		}
		return ids;
	}

	private JsonNode read(MockHttpServletRequestBuilder request) throws Exception {
		return json.readTree(mvc.perform(as("AUDITOR", request)).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString());
	}

	private static List<UUID> eventIds(JsonNode page) {
		List<UUID> ids = new ArrayList<>();
		page.path("items").forEach(item -> ids.add(UUID.fromString(item.path("eventId").asString())));
		return ids;
	}

	private static MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) {
		HttpHeaders headers = new HttpHeaders();
		headers.set(HttpHeaders.AUTHORIZATION, TestTokens.bearer(role));
		return request.headers(headers);
	}

}
