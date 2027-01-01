package es.uma.urbanpulse;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.incident.IncidentRepository;
import es.uma.urbanpulse.incident.api.IncidentQueryParameters;
import es.uma.urbanpulse.user.Role;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "management.server.port=0")
@Import(PostgisContainerConfiguration.class)
class PrometheusMetricsApiTests {

	@Autowired
	private IncidentRepository incidentRepository;

	@LocalManagementPort
	private int managementPort;

	@LocalServerPort
	private int serverPort;

	@Test
	void managementPortScrapesHttpAndCustomRepositoryMetricsWithoutExposingActuatorOnPublicPort() throws Exception {
		this.incidentRepository.findWithinBounds(-180, -90, 180, 90, null, null,
			 false, null, Instant.EPOCH, Instant.now(), 501);
		this.incidentRepository.findNextPage(new IncidentQueryParameters(), new TokenSubject(UUID.randomUUID(), Role.OPERATOR), null,
			"createdAt", "desc", IncidentQueryParameters.DEFAULT_PAGE_SIZE + 1);

		HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
		HttpResponse<String> registration = client.send(HttpRequest.newBuilder()
			.uri(URI.create("http://localhost:" + this.serverPort + "/api/auth/register"))
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString("""
				{"name":"Metric Test","email":"metric-%s@example.com","password":"safe-test-password"}
				""".formatted(UUID.randomUUID())))
			.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(registration.statusCode()).isEqualTo(201);
		String token = new ObjectMapper().readTree(registration.body()).get("token").asText();
		HttpResponse<String> createdReport = client.send(HttpRequest.newBuilder()
			.uri(URI.create("http://localhost:" + this.serverPort + "/api/reports"))
			.header("Authorization", "Bearer " + token)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString("""
				{"title":"Metrics test","description":"Metrics test incident","latitude":36.72,"longitude":-4.42}
				"""))
			.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(createdReport.statusCode()).isEqualTo(201);
		String incidentId = new ObjectMapper().readTree(createdReport.body()).get("incidentId").asText();
		HttpResponse<String> detail = client.send(HttpRequest.newBuilder()
			.uri(URI.create("http://localhost:" + this.serverPort + "/api/incidents/" + incidentId))
			.header("Authorization", "Bearer " + token)
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertThat(detail.statusCode()).isEqualTo(200);

		HttpResponse<String> scrape = client.send(HttpRequest.newBuilder()
			.uri(URI.create("http://localhost:" + this.managementPort + "/actuator/prometheus"))
			.GET().build(), HttpResponse.BodyHandlers.ofString());

		assertThat(scrape.statusCode()).isEqualTo(200);
		assertThat(scrape.body())
			.contains("application=\"urbanpulse-backend\"")
			.contains("http_server_requests_seconds_bucket")
			.contains("spring_data_repository_invocations_seconds_bucket")
			.contains("method=\"findWithinBounds\"")
			.contains("method=\"findNextPage\"")
			.contains("uri=\"/api/incidents/{id}\"")
			.contains("incidents_created_events_total{application=\"urbanpulse-backend\",category=\"uncategorized\"}")
			.contains("reports_submitted_total{application=\"urbanpulse-backend\",newIncident=\"true\"}");
		assertThat(scrape.body()).doesNotContain("uri=\"/api/incidents/" + incidentId + "\"");
		assertThat(scrape.body())
			.contains("jvm_memory_used_bytes")
			.contains("jvm_threads_live_threads")
			.contains("process_cpu_usage")
			.contains("system_cpu_usage")
			.contains("hikaricp_connections_active")
			.contains("hikaricp_connections_idle")
			.contains("hikaricp_connections_pending")
			.contains("hikaricp_connections_max")
			.contains("hikaricp_connections_timeout_total");
		assertThat(scrape.body().lines()
			.filter(line -> line.startsWith("http_server_requests_seconds_bucket{")).count())
			.isLessThan(3_000);
		assertThat(scrape.body().lines()
			.filter(line -> line.startsWith("spring_data_repository_invocations_seconds_bucket{")).count())
			.isLessThan(1_000);
		assertManagementEndpoint(client, "/actuator/health", this.managementPort, null, 200);
		assertManagementEndpoint(client, "/actuator/env", this.managementPort, token, 404);

		HttpResponse<String> unauthenticatedPublicActuator = client.send(HttpRequest.newBuilder()
			.uri(URI.create("http://localhost:" + this.serverPort + "/actuator/prometheus"))
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertThat(unauthenticatedPublicActuator.statusCode()).isEqualTo(401);

		HttpResponse<String> publicActuator = client.send(HttpRequest.newBuilder()
			.uri(URI.create("http://localhost:" + this.serverPort + "/actuator/prometheus"))
			.header("Authorization", "Bearer " + token)
			.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertThat(publicActuator.statusCode()).isEqualTo(404);
	}

	private static void assertManagementEndpoint(
			HttpClient client, String path, int port, String token, int expectedStatus) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder()
			.uri(URI.create("http://localhost:" + port + path));
		if (token != null) {
			request.header("Authorization", "Bearer " + token);
		}
		HttpResponse<String> response = client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(expectedStatus);
		if (path.equals("/actuator/health")) {
			assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("components");
		}
	}

}
