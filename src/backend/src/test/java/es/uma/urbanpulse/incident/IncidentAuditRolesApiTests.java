package es.uma.urbanpulse.incident;

import static es.uma.urbanpulse.TestAccounts.ADMINISTRATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.AUDITOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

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

	private static final String[] ACCESSIBLE = {
			"POST /api/auth/register",
			"POST /api/auth/login",
			"POST /api/auth/refresh",
			"GET /api/users/me",
			"GET /api/categories" };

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

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	/** Walks every endpoint of the API, so a new one fails here until its access is decided. */
	@ParameterizedTest
	@ValueSource(strings = { ADMINISTRATOR_EMAIL, AUDITOR_EMAIL })
	void haveNoAccessToAnyOtherEndpoint(String email) {
		AuthResponse user = login(this.client, email);
		List<String> accessible = new ArrayList<>();

		for (String endpoint : endpoints()) {
			String[] methodAndPath = endpoint.split(" ");
			String uri = methodAndPath[1].replaceAll("\\{[^/]+}", UUID.randomUUID().toString());
			var response = send(user, HttpMethod.valueOf(methodAndPath[0]), uri)
				.expectBody(String.class)
				.returnResult();
			if (response.getStatus().value() != 403) {
				accessible.add(endpoint);
			}
			else {
				assertThat(response.getResponseBody()).as(endpoint).contains("No tienes permiso para hacer esto.");
			}
		}

		assertThat(accessible)
			.as("Endpoints open to %s: restrict the new ones in SecurityConfiguration or add them to ACCESSIBLE", email)
			.containsExactlyInAnyOrder(ACCESSIBLE);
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

	/** The endpoints of our controllers, such as "GET /api/incidents/{id}". */
	private List<String> endpoints() {
		return this.handlerMapping.getHandlerMethods()
			.entrySet()
			.stream()
			.filter(entry -> entry.getValue().getBeanType().getPackageName().startsWith("es.uma.urbanpulse"))
			.map(Map.Entry::getKey)
			.flatMap(mapping -> mapping.getMethodsCondition()
				.getMethods()
				.stream()
				.flatMap(method -> mapping.getPatternValues().stream().map(path -> method + " " + path)))
			.toList();
	}

	private RestTestClient.ResponseSpec send(AuthResponse user, HttpMethod method, String uri) {
		RestTestClient.RequestBodySpec request = this.client.method(method)
			.uri(uri)
			.header("Authorization", bearer(user));
		return (method == HttpMethod.GET ? request : request.body(Map.of())).exchange();
	}

}
