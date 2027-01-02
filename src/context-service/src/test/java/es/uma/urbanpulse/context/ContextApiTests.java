package es.uma.urbanpulse.context;

import static es.uma.urbanpulse.context.TestTokens.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

import es.uma.urbanpulse.context.api.RequestIdFilter;
import es.uma.urbanpulse.context.incident.IncidentContextService;
import es.uma.urbanpulse.context.weather.Weather;

@IntegrationTest
class ContextApiTests {

	private static final String CONTEXT = "/api/context/incidents/{id}";
	private static final String DATASETS = "/api/context/datasets";

	@Autowired
	private RestTestClient client;

	@Autowired
	private IncidentContextService contexts;

	@Autowired
	private JdbcClient jdbc;

	@LocalManagementPort
	private int managementPort;

	@ParameterizedTest
	@CsvSource({ "OPERATOR,200,200", "ADMINISTRATOR,200,200", "TECHNICIAN,200,403", "CITIZEN,403,403", "AUDITOR,403,403" })
	void eachRoleReadsOnlyWhatItIsAllowedTo(String role, int contextStatus, int datasetsStatus) {
		UUID incidentId = UUID.randomUUID();
		this.contexts.register(UUID.randomUUID(), incidentId, 36.72, -4.42);

		this.client.get().uri(CONTEXT, incidentId).header("Authorization", bearer(role)).exchange()
			.expectStatus().isEqualTo(contextStatus);
		this.client.get().uri(DATASETS).header("Authorization", bearer(role)).exchange()
			.expectStatus().isEqualTo(datasetsStatus);
	}

	@Test
	void rejectsMissingExpiredAndForeignTokens() {
		this.client.get().uri(DATASETS).exchange().expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.message").isEqualTo("Tu sesión ha caducado. Vuelve a iniciar sesión.");
		this.client.get().uri(DATASETS).header("Authorization", TestTokens.expired("OPERATOR")).exchange()
			.expectStatus().isUnauthorized();
		this.client.get().uri(DATASETS).header("Authorization", TestTokens.signedByAnother("OPERATOR")).exchange()
			.expectStatus().isUnauthorized();
	}

	@Test
	void returnsTheContextWithoutWeather() {
		UUID incidentId = UUID.randomUUID();
		this.contexts.register(UUID.randomUUID(), incidentId, 36.72, -4.42);
		this.client.get().uri(CONTEXT, incidentId).header("Authorization", bearer("OPERATOR")).exchange()
			.expectBody().jsonPath("$.status").isEqualTo("PENDING");
		this.contexts.complete(incidentId, Optional.empty());

		this.client.get().uri(CONTEXT, incidentId).header("Authorization", bearer("OPERATOR"))
			.header(RequestIdFilter.HEADER, "context-1").exchange()
			.expectStatus().isOk()
			.expectHeader().valueEquals(RequestIdFilter.HEADER, "context-1")
			.expectBody()
			.jsonPath("$.status").isEqualTo("PARTIAL")
			.jsonPath("$.weather").isEmpty()
			.jsonPath("$.nearby").isArray()
			.jsonPath("$.attribution[0]").isEqualTo("Datos abiertos del Ayuntamiento de Málaga (CC BY-SA 4.0)")
			.jsonPath("$.attribution.length()").isEqualTo(1)
			.jsonPath("$.computedAt").exists();
	}

	@Test
	void returnsTheContextWithItsWeather() {
		UUID incidentId = UUID.randomUUID();
		this.contexts.register(UUID.randomUUID(), incidentId, 36.72, -4.42);
		this.contexts.complete(incidentId, Optional.of(
				new Weather(18.4, 0.6, "lluvia ligera", Instant.parse("2027-01-02T10:00:00Z"), "OpenWeatherMap")));

		this.client.get().uri(CONTEXT, incidentId).header("Authorization", bearer("OPERATOR")).exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.status").isEqualTo("COMPLETE")
			.jsonPath("$.weather.temperature").isEqualTo(18.4)
			.jsonPath("$.weather.precipitation").isEqualTo(0.6)
			.jsonPath("$.weather.condition").isEqualTo("lluvia ligera")
			.jsonPath("$.weather.observedAt").isEqualTo("2027-01-02T10:00:00Z")
			.jsonPath("$.weather.source").isEqualTo("OpenWeatherMap")
			.jsonPath("$.attribution[1]").isEqualTo("Weather data provided by OpenWeather (ODbL)");
	}

	@Test
	void answers404WithoutContextAnd400WithAnInvalidId() {
		this.client.get().uri(CONTEXT, UUID.randomUUID()).header("Authorization", bearer("OPERATOR")).exchange()
			.expectStatus().isNotFound()
			.expectBody().jsonPath("$.message").isEqualTo("Todavía no hay contexto para esta incidencia.");
		this.client.get().uri(CONTEXT, "7").header("Authorization", bearer("OPERATOR")).exchange()
			.expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors.incidentId").isEqualTo("Formato no válido.");
	}

	@Test
	void listsTheDatasetsWithTheirLastReload() {
		this.jdbc.sql("UPDATE dataset SET refreshed_at = NULL, last_error = 'Fallo', last_error_at = now() WHERE id = 1").update();

		this.client.get().uri(DATASETS).header("Authorization", bearer("OPERATOR")).exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.length()").isEqualTo(3)
			.jsonPath("$[0].name").isEqualTo("Contenedores de ropa usada")
			.jsonPath("$[0].refreshEveryDays").isEqualTo(14)
			.jsonPath("$[0].featureCount").isNumber()
			.jsonPath("$[0].refreshedAt").isEmpty()
			.jsonPath("$[0].lastError").isEqualTo("Fallo")
			.jsonPath("$[2].refreshEveryDays").isEqualTo(1);
	}

	@Test
	void theManagementPortServesHealthAndMetrics() {
		RestTestClient management = RestTestClient.bindToServer().baseUrl("http://localhost:" + this.managementPort).build();

		management.get().uri("/actuator/health").exchange().expectStatus().isOk()
			.expectBody().jsonPath("$.status").isEqualTo("UP");
		management.get().uri("/actuator/prometheus").exchange().expectStatus().isOk()
			.expectBody(String.class).value(metrics -> assertThat(metrics)
				.contains("application=\"urbanpulse-context\"")
				.contains("context_dataset_age_seconds{")
				.contains("context_dataset_features{")
				.contains("context_dataset_refresh_total{"));
		management.get().uri("/actuator/env").exchange().expectStatus().isUnauthorized();
		this.client.get().uri("/actuator/prometheus").exchange().expectStatus().isUnauthorized();
	}

	@Test
	void swaggerUiWorksBehindThePrefixOfTheGateway() {
		this.client.get().uri("/swagger-ui.html").header("X-Forwarded-Prefix", "/swagger/context").exchange()
			.expectStatus().is3xxRedirection()
			.expectHeader().value("Location", location -> assertThat(location).contains("/swagger/context/swagger-ui/"));
	}

	@Test
	void documentsTheApi() {
		this.client.get().uri("/v3/api-docs").exchange().expectStatus().isOk()
			.expectBody()
			.jsonPath("$.components.securitySchemes.bearerAuth.scheme").isEqualTo("bearer")
			.jsonPath("$.paths['/api/context/incidents/{incidentId}'].get").exists()
			.jsonPath("$.paths['/api/context/datasets'].get").exists();
	}

}
