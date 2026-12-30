package es.uma.urbanpulse.incident;

import static es.uma.urbanpulse.TestAccounts.ADMINISTRATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.AUDITOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Map;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.client.RestTestClient;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.incident.api.IncidentAccessDeniedException;
import es.uma.urbanpulse.incident.api.IncidentMapQueryParameters;
import es.uma.urbanpulse.incident.api.IncidentQueryParameters;
import es.uma.urbanpulse.report.ReportRepository;
import es.uma.urbanpulse.report.ReportService;
import es.uma.urbanpulse.user.Role;

/** The roles that read the audit log have no access to incidents or reports. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class IncidentAuditRolesApiTests {

	@Autowired
	private RestTestClient client;

	@Autowired
	private IncidentService incidentService;

	@Autowired
	private IncidentPhotoService photoService;

	@Autowired
	private ReportService reportService;

	@Autowired
	private ReportRepository reportRepository;

	@ParameterizedTest
	@ValueSource(strings = { ADMINISTRATOR_EMAIL, AUDITOR_EMAIL })
	void cannotReadIncidentsOrReports(String email) {
		AuthResponse user = login(this.client, email);
		UUID id = new LifecycleDriver(this.client).report();
		UUID reportId = reportOf(id);

		for (String uri : new String[] {
				"/api/incidents",
				"/api/incidents/map?west=-4.45&south=36.68&east=-4.38&north=36.77",
				"/api/incidents/assigned",
				"/api/incidents/mine",
				"/api/incidents/nearby?latitude=36.72&longitude=-4.42",
				"/api/reports/mine",
				"/api/reports/" + reportId,
				"/api/incidents/" + id + "/reports",
				"/api/incidents/" + id,
				"/api/incidents/" + id + "/history",
				"/api/incidents/" + id + "/photos/" + UUID.randomUUID() }) {
			expectForbidden(this.client.get().uri(uri).header("Authorization", bearer(user)).exchange());
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { ADMINISTRATOR_EMAIL, AUDITOR_EMAIL })
	void cannotCreateOrChangeIncidentsOrReports(String email) {
		AuthResponse user = login(this.client, email);
		LifecycleDriver flow = new LifecycleDriver(this.client);
		UUID reportedId = flow.report();
		String reported = "/api/incidents/" + reportedId;
		String validated = "/api/incidents/" + flow.validated();
		String assigned = "/api/incidents/" + flow.assigned();

		expectForbidden(send(user, HttpMethod.POST, "/api/incidents", LifecycleDriver.NEW_INCIDENT));
		expectForbidden(send(user, HttpMethod.POST, "/api/reports", LifecycleDriver.NEW_INCIDENT));
		expectForbidden(send(user, HttpMethod.POST, "/api/reports/" + reportOf(reportedId) + "/photos", Map.of()));
		expectForbidden(send(user, HttpMethod.POST, reported + "/validate", Map.of()));
		expectForbidden(send(user, HttpMethod.POST, reported + "/reject", Map.of("reason", "Duplicada.")));
		expectForbidden(send(user, HttpMethod.POST, reported + "/photos", Map.of()));
		expectForbidden(send(user, HttpMethod.POST, validated + "/assign",
				Map.of("technicianId", flow.technician.user().id())));
		expectForbidden(send(user, HttpMethod.PUT, validated + "/priority", Map.of("priority", "HIGH")));
		expectForbidden(send(user, HttpMethod.POST, assigned + "/start", Map.of()));
		expectForbidden(send(user, HttpMethod.POST, assigned + "/resolve", Map.of("note", "Reparada.")));
	}

	/** Without the rule of the route, the services must not treat them as staff who manage incidents either. */
	@ParameterizedTest
	@EnumSource(value = Role.class, names = { "ADMINISTRATOR", "AUDITOR" })
	void theServicesRejectThemToo(Role role) {
		UUID id = new LifecycleDriver(this.client).report();
		UUID reportId = reportOf(id);
		TokenSubject caller = new TokenSubject(UUID.randomUUID(), role);
		IncidentMapQueryParameters map = new IncidentMapQueryParameters();
		map.setWest(-4.45);
		map.setSouth(36.68);
		map.setEast(-4.38);
		map.setNorth(36.77);

		expectDenied(() -> this.incidentService.findWithinBounds(map, caller));
		expectDenied(() -> this.incidentService.findPage(new IncidentQueryParameters(), caller));
		expectDenied(() -> this.incidentService.findById(id, caller));
		expectDenied(() -> this.incidentService.findHistory(id, caller));
		expectDenied(() -> this.photoService.temporaryUrl(id, UUID.randomUUID(), caller));
		expectDenied(() -> this.reportService.findById(reportId, caller));
		expectDenied(() -> this.reportService.findByIncident(id, null, 20, caller));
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

	private UUID reportOf(UUID incidentId) {
		return this.reportRepository.findByIncident_IdOrderByCreatedAtAscIdAsc(incidentId, Limit.of(1))
			.getFirst()
			.getId();
	}

	private static void expectDenied(ThrowingCallable read) {
		assertThatExceptionOfType(IncidentAccessDeniedException.class).isThrownBy(read);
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
