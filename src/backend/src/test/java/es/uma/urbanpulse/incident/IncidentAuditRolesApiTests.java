package es.uma.urbanpulse.incident;

import static es.uma.urbanpulse.TestAccounts.ADMINISTRATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.AUDITOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.client.RestTestClient;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.incident.api.IncidentAccessDeniedException;
import es.uma.urbanpulse.incident.api.IncidentMapQueryParameters;
import es.uma.urbanpulse.incident.api.IncidentQueryParameters;
import es.uma.urbanpulse.user.Role;

/** The roles that read the audit log have no access to incidents. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class IncidentAuditRolesApiTests {

	@Autowired
	private RestTestClient client;

	@Autowired
	private IncidentService incidentService;

	@ParameterizedTest
	@ValueSource(strings = { ADMINISTRATOR_EMAIL, AUDITOR_EMAIL })
	void cannotReadIncidents(String email) {
		AuthResponse user = login(this.client, email);
		UUID id = new LifecycleDriver(this.client).report();

		for (String uri : new String[] {
				"/api/incidents",
				"/api/incidents/map?west=-4.45&south=36.68&east=-4.38&north=36.77",
				"/api/incidents/assigned",
				"/api/incidents/mine",
				"/api/incidents/" + id,
				"/api/incidents/" + id + "/history",
				"/api/incidents/" + id + "/photos/" + UUID.randomUUID() }) {
			expectForbidden(this.client.get().uri(uri).header("Authorization", bearer(user)).exchange());
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { ADMINISTRATOR_EMAIL, AUDITOR_EMAIL })
	void cannotCreateOrChangeIncidents(String email) {
		AuthResponse user = login(this.client, email);
		LifecycleDriver flow = new LifecycleDriver(this.client);
		String reported = "/api/incidents/" + flow.report();
		String validated = "/api/incidents/" + flow.validated();
		String assigned = "/api/incidents/" + flow.assigned();

		expectForbidden(send(user, HttpMethod.POST, "/api/incidents", LifecycleDriver.NEW_INCIDENT));
		expectForbidden(send(user, HttpMethod.POST, reported + "/validate", Map.of()));
		expectForbidden(send(user, HttpMethod.POST, reported + "/reject", Map.of("reason", "Duplicada.")));
		expectForbidden(send(user, HttpMethod.POST, reported + "/photos", Map.of()));
		expectForbidden(send(user, HttpMethod.POST, validated + "/assign",
				Map.of("technicianId", flow.technician.user().id())));
		expectForbidden(send(user, HttpMethod.PUT, validated + "/priority", Map.of("priority", "HIGH")));
		expectForbidden(send(user, HttpMethod.POST, assigned + "/start", Map.of()));
		expectForbidden(send(user, HttpMethod.POST, assigned + "/resolve", Map.of("note", "Reparada.")));
	}

	/** Without the rule of the route, the queries must not treat them as an operator either. */
	@ParameterizedTest
	@EnumSource(value = Role.class, names = { "ADMINISTRATOR", "AUDITOR" })
	void theQueriesRejectThemToo(Role role) {
		TokenSubject caller = new TokenSubject(UUID.randomUUID(), role);
		IncidentMapQueryParameters map = new IncidentMapQueryParameters();
		map.setWest(-4.45);
		map.setSouth(36.68);
		map.setEast(-4.38);
		map.setNorth(36.77);

		assertThatExceptionOfType(IncidentAccessDeniedException.class)
			.isThrownBy(() -> this.incidentService.findWithinBounds(map, caller));
		assertThatExceptionOfType(IncidentAccessDeniedException.class)
			.isThrownBy(() -> this.incidentService.findPage(new IncidentQueryParameters(), caller));
	}

	@Test
	void theyReadTheCategories() {
		for (String email : new String[] { ADMINISTRATOR_EMAIL, AUDITOR_EMAIL }) {
			this.client.get()
				.uri("/api/categories")
				.header("Authorization", bearer(login(this.client, email)))
				.exchange()
				.expectStatus()
				.isOk();
		}
	}

	private RestTestClient.ResponseSpec send(AuthResponse user, HttpMethod method, String uri, Object body) {
		return this.client.method(method).uri(uri).header("Authorization", bearer(user)).body(body).exchange();
	}

	private static void expectForbidden(RestTestClient.ResponseSpec response) {
		response.expectStatus()
			.isForbidden()
			.expectBody()
			.jsonPath("$.message").isEqualTo("No tienes permiso para hacer esto.");
	}

}
