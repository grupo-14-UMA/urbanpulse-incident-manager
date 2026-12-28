package es.uma.urbanpulse;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class ApiDocumentationTests {

	@Autowired
	private RestTestClient client;

	@Test
	void servesTheOpenApiDocument() {
		this.client.get().uri("/v3/api-docs").exchange().expectStatus().isOk();
	}

	@Test
	void documentsTheBearerTokenAndThePublicAuthOperations() {
		this.client.get()
			.uri("/v3/api-docs")
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.components.securitySchemes.bearerAuth.scheme").isEqualTo("bearer")
			.jsonPath("$.security[0].bearerAuth").exists()
			.jsonPath("$.paths['/api/auth/login'].post.security").isEmpty()
			.jsonPath("$.paths['/api/auth/register'].post.security").isEmpty();
	}

	@Test
	void documentsEntityIdsAsUuids() {
		this.client.get()
			.uri("/v3/api-docs")
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody()
			.jsonPath("$.paths['/api/incidents/{id}'].get.parameters[0].schema.format").isEqualTo("uuid")
			.jsonPath("$.paths['/api/incidents/{id}/photos/{photoId}'].get.parameters[1].schema.format").isEqualTo("uuid")
			.jsonPath("$.components.schemas.IncidentResponse.properties.id.format").isEqualTo("uuid")
			.jsonPath("$.components.schemas.AssignIncidentRequest.properties.technicianId.format").isEqualTo("uuid");
	}

	@Test
	void servesSwaggerUi() {
		URI swaggerUiPage = this.client.get()
			.uri("/swagger-ui.html")
			.exchange()
			.expectStatus()
			.is3xxRedirection()
			.returnResult()
			.getResponseHeaders()
			.getLocation();

		this.client.get()
			.uri(swaggerUiPage)
			.exchange()
			.expectStatus()
			.isOk()
			.expectBody(String.class)
			.value((page) -> assertThat(page).contains("Swagger UI"));
	}

}
