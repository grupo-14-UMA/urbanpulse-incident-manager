package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.OPERATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_2_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.test.web.servlet.client.RestTestClient;

import com.jayway.jsonpath.JsonPath;

import es.uma.urbanpulse.auth.AuthResponse;

/** Sends reports with real tokens. Each driver works on its own spot, so that no other test is nearby. */
final class ReportDriver {

	/** Metres of one degree of latitude, to place a point at a known distance. */
	static final double METRES_PER_DEGREE = 111_000;

	final RestTestClient client;
	final AuthResponse operator;
	final AuthResponse technician;
	final AuthResponse otherTechnician;
	final double latitude = ThreadLocalRandom.current().nextDouble(-60, 60);
	final double longitude = ThreadLocalRandom.current().nextDouble(-170, 170);

	ReportDriver(RestTestClient client) {
		this.client = client;
		this.operator = login(client, OPERATOR_EMAIL);
		this.technician = login(client, TECHNICIAN_EMAIL);
		this.otherTechnician = login(client, TECHNICIAN_2_EMAIL);
	}

	/** A valid report on the spot of the driver, which each test changes as it needs. */
	Map<String, Object> draft(String title) {
		Map<String, Object> draft = new HashMap<>();
		draft.put("title", title);
		draft.put("description", "Descripción de " + title);
		draft.put("latitude", this.latitude);
		draft.put("longitude", this.longitude);
		return draft;
	}

	Map<String, Object> joining(UUID incidentId, String title) {
		Map<String, Object> draft = draft(title);
		draft.put("incidentId", incidentId);
		return draft;
	}

	RestTestClient.ResponseSpec submit(AuthResponse as, Map<String, Object> body) {
		return this.client.post().uri("/api/reports").header("Authorization", bearer(as)).body(body).exchange();
	}

	Sent submitted(AuthResponse as, Map<String, Object> body) {
		String json = submit(as, body).expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody();
		return new Sent(UUID.fromString(JsonPath.read(json, "$.id")),
				UUID.fromString(JsonPath.read(json, "$.incidentId")));
	}

	RestTestClient.ResponseSpec get(AuthResponse as, String uri, Object... variables) {
		return this.client.get().uri(uri, variables).header("Authorization", bearer(as)).exchange();
	}

	void act(UUID incidentId, String action, AuthResponse as, Object body) {
		this.client.post().uri("/api/incidents/{id}/" + action, incidentId)
			.header("Authorization", bearer(as)).body(body).exchange().expectStatus().isOk();
	}

	void reject(UUID incidentId) {
		act(incidentId, "reject", this.operator, Map.of("reason", "No procede."));
	}

	void assign(UUID incidentId) {
		act(incidentId, "validate", this.operator, Map.of());
		act(incidentId, "assign", this.operator, Map.of("technicianId", this.technician.user().id()));
	}

	/** Starts and resolves an assigned incident. */
	void resolve(UUID incidentId) {
		act(incidentId, "start", this.technician, Map.of());
		act(incidentId, "resolve", this.technician, Map.of("note", "Arreglada."));
	}

	int reportCount(UUID incidentId) {
		String json = get(this.operator, "/api/incidents/{id}", incidentId).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat(json).isNotNull();
		return JsonPath.read(json, "$.reportCount");
	}

	record Sent(UUID id, UUID incidentId) {
	}

}
