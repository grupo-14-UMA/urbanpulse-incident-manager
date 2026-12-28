package es.uma.urbanpulse;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.client.RestTestClient;

import es.uma.urbanpulse.api.RequestIdFilter;
import es.uma.urbanpulse.incident.api.IncidentResponse;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class BackendLoggingApiTests {

	private static final String TITLE = "Farola fundida en la plaza";
	private static final String DESCRIPTION = "La farola lleva varias noches sin encenderse.";

	@Autowired
	private RestTestClient client;

	@Test
	void creatingAnIncidentLogsOneLineWithItsIdsAndNoFreeText(CapturedOutput output) {
		IncidentResponse created = this.client.post()
			.uri("/api/incidents")
			.header("Authorization", bearer(TestAccounts.newCitizen(this.client)))
			.body(Map.of("title", TITLE, "description", DESCRIPTION, "latitude", 36.7196, "longitude", -4.4216))
			.exchange()
			.expectStatus()
			.isCreated()
			.expectBody(IncidentResponse.class)
			.returnResult()
			.getResponseBody();

		assertThat(created).isNotNull();
		assertThat(LogLines.withMessage(output, "Incident created"))
			.singleElement()
			.satisfies(line -> {
				assertThat(LogLines.level(line)).isEqualTo("INFO");
				assertThat(line.get("incidentId").asText()).isEqualTo(created.id().toString());
				assertThat(line.has("categoryId")).isTrue();
				assertThat(line.has("userId")).isTrue();
			});
		assertThat(output.getAll()).doesNotContain(TITLE).doesNotContain(DESCRIPTION);
	}

	@Test
	void anInvalidRequestLogsOneRejectedWarning(CapturedOutput output) {
		createWithoutTitle(null).expectStatus().isBadRequest();

		assertThat(LogLines.withMessage(output, "Request rejected"))
			.singleElement()
			.satisfies(line -> {
				assertThat(LogLines.level(line)).isEqualTo("WARN");
				assertThat(line.get("status").asInt()).isEqualTo(400);
				assertThat(line.get("method").asString()).isEqualTo("POST");
				assertThat(line.get("path").asString()).isEqualTo("/api/incidents");
				assertThat(line.get("errorType").asString()).isEqualTo("MethodArgumentNotValidException");
				assertThat(line.get("userId").isString()).isTrue();
				assertThat(line.get("role").asString()).isEqualTo("CITIZEN");
				assertThat(line.get("fields").toString()).contains("title");
			});
	}

	@Test
	void aValidRequestIdIsReturnedAndTagsEveryLineOfItsRequest(CapturedOutput output) {
		createWithoutTitle("test-req-123")
			.expectStatus()
			.isBadRequest()
			.expectHeader()
			.valueEquals(RequestIdFilter.HEADER, "test-req-123");

		assertThat(LogLines.withMessage(output, "Request rejected"))
			.singleElement()
			.satisfies(line -> assertThat(line.get("requestId").asString()).isEqualTo("test-req-123"));
	}

	@Test
	void anInvalidRequestIdIsReplacedByAGeneratedOne() {
		for (String invalid : new String[] { "x".repeat(65), "has space" }) {
			String returned = createWithoutTitle(invalid)
				.expectStatus()
				.isBadRequest()
				.returnResult(Void.class)
				.getResponseHeaders()
				.getFirst(RequestIdFilter.HEADER);
			assertThat(returned).isNotBlank().isNotEqualTo(invalid);
		}
	}

	@Test
	void everyResponseCarriesARequestId() {
		this.client.get()
			.uri("/api/incidents/1")
			.exchange()
			.expectStatus()
			.isUnauthorized()
			.expectHeader()
			.exists(RequestIdFilter.HEADER);
	}

	@Test
	void aMalformedPathParameterIsRejectedWithoutNamingItInTheMessage() {
		this.client.get()
			.uri("/api/incidents/abc")
			.header("Authorization", bearer(TestAccounts.newCitizen(this.client)))
			.exchange()
			.expectStatus()
			.isBadRequest()
			.expectBody()
			.jsonPath("$.message").isEqualTo("La solicitud contiene datos no válidos.")
			.jsonPath("$.errors.id").isEqualTo("Formato no válido.");
	}

	@Test
	void anUnknownRouteKeepsItsNotFoundStatus(CapturedOutput output) {
		this.client.get()
			.uri("/api/does-not-exist")
			.header("Authorization", bearer(TestAccounts.newCitizen(this.client)))
			.exchange()
			.expectStatus()
			.isNotFound()
			.expectBody()
			.jsonPath("$.message").isEqualTo("El recurso solicitado no existe.");

		assertThat(LogLines.withMessage(output, "Request failed")).isEmpty();
	}

	@Test
	void aFailedLoginLogsTheMaskedEmailOnly(CapturedOutput output) {
		String email = "login-" + UUID.randomUUID() + "@mail.com";
		String password = "contraseña-equivocada-" + UUID.randomUUID();
		this.client.post()
			.uri("/api/auth/register")
			.body(Map.of("name", "Ana García", "email", email, "password", "contraseña-segura"))
			.exchange()
			.expectStatus()
			.isCreated();

		this.client.post()
			.uri("/api/auth/login")
			.body(Map.of("email", email, "password", password))
			.exchange()
			.expectStatus()
			.isUnauthorized();

		assertThat(LogLines.withMessage(output, "Request rejected"))
			.singleElement()
			.satisfies(line -> {
				assertThat(line.get("status").asInt()).isEqualTo(401);
				assertThat(line.get("email").asString()).isEqualTo("l***@mail.com");
				assertThat(line.get("reason").asString()).isEqualTo("wrong password");
			});
		assertThat(output.getAll()).doesNotContain(email).doesNotContain(password);
	}

	private RestTestClient.ResponseSpec createWithoutTitle(String requestId) {
		RestTestClient.RequestBodySpec request = this.client.post()
			.uri("/api/incidents")
			.header("Authorization", bearer(TestAccounts.newCitizen(this.client)));
		if (requestId != null) {
			request = request.header(RequestIdFilter.HEADER, requestId);
		}
		return request.body(Map.of("description", DESCRIPTION, "latitude", 36.7196, "longitude", -4.4216)).exchange();
	}

}
