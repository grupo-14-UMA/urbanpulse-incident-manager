package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.OPERATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_2_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import com.jayway.jsonpath.JsonPath;

import es.uma.urbanpulse.auth.AuthResponse;

/** Sends reports with real tokens. Each driver works on its own spot, so that no other test is nearby. */
final class ReportDriver {

	/** Metres of one degree of latitude, to place a point at a known distance. */
	static final double METRES_PER_DEGREE = 111_000;

	private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I',
			'F', 0x00, (byte) 0xFF, (byte) 0xD9 };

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

	void prioritize(UUID incidentId, String priority) {
		this.client.put().uri("/api/incidents/{id}/priority", incidentId)
			.header("Authorization", bearer(this.operator)).body(Map.of("priority", priority)).exchange()
			.expectStatus().isOk();
	}

	RestTestClient.ResponseSpec merge(UUID sourceId, UUID targetId) {
		return this.client.post().uri("/api/incidents/{id}/merge", targetId)
			.header("Authorization", bearer(this.operator)).body(Map.of("sourceIncidentId", sourceId)).exchange();
	}

	RestTestClient.ResponseSpec split(UUID reportId) {
		return this.client.post().uri("/api/reports/{id}/split", reportId)
			.header("Authorization", bearer(this.operator)).exchange();
	}

	RestTestClient.ResponseSpec uploadPhoto(AuthResponse as, UUID reportId) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.IMAGE_JPEG);
		MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
		parts.add("photos", new HttpEntity<>(new ByteArrayResource(JPEG) {
			@Override
			public String getFilename() {
				return "foto.jpg";
			}
		}, headers));
		return this.client.post().uri("/api/reports/{id}/photos", reportId)
			.header("Authorization", bearer(as)).body(parts).exchange();
	}

	int reportCount(UUID incidentId) {
		return JsonPath.read(json(this.operator, "/api/incidents/{id}", incidentId), "$.reportCount");
	}

	/** The first 50 reports of the incident, oldest first. */
	List<UUID> reportIdsOf(UUID incidentId) {
		String json = json(this.operator, "/api/incidents/{id}/reports?size=50", incidentId);
		return JsonPath.<List<String>>read(json, "$.reports[*].id").stream().map(UUID::fromString).toList();
	}

	String json(AuthResponse as, String uri, Object... variables) {
		String json = get(as, uri, variables).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat(json).isNotNull();
		return json;
	}

	record Sent(UUID id, UUID incidentId) {
	}

}
