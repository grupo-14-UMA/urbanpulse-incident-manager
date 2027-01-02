package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.jayway.jsonpath.JsonPath;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;

/** Citizen report history is private, bounded and carries the current incident status. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class ReportMineApiTests {

	@Autowired
	private RestTestClient client;

	private ReportDriver reports;
	private AuthResponse citizen;

	@BeforeEach
	void setup() {
		this.reports = new ReportDriver(this.client);
		this.citizen = newCitizen(this.client);
	}

	@Test
	void listsOnlyTheCitizensOwnReportsWithTheirIncidentStatus() {
		ReportDriver.Sent own = this.reports.submitted(this.citizen, this.reports.draft("Bache"));
		this.reports.reject(own.incidentId());
		AuthResponse other = newCitizen(this.client);
		this.reports.submitted(other, this.reports.draft("Farola"));

		this.client.get().uri("/api/reports/mine?page=0&size=20")
			.header("Authorization", bearer(this.citizen)).exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.reports.length()").isEqualTo(1)
			.jsonPath("$.reports[0].id").isEqualTo(own.id().toString())
			.jsonPath("$.reports[0].incidentStatus").isEqualTo("REJECTED")
			.jsonPath("$.hasMore").isEqualTo(false);
	}

	@Test
	void paginatesCitizenReportsInPagesOfTwenty() {
		List<UUID> sent = new ArrayList<>();
		for (int i = 0; i < 21; i++) {
			sent.add(this.reports.submitted(this.citizen, this.reports.draft("Reporte " + i)).id());
		}

		String first = this.client.get().uri("/api/reports/mine?page=0&size=20")
			.header("Authorization", bearer(this.citizen)).exchange().expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		List<String> firstIds = JsonPath.read(first, "$.reports[*].id");
		assertThat(firstIds).hasSize(20);
		assertThat(JsonPath.<Boolean>read(first, "$.hasMore")).isTrue();

		String second = this.client.get().uri("/api/reports/mine?page=1&size=20")
			.header("Authorization", bearer(this.citizen)).exchange().expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		List<String> secondIds = JsonPath.read(second, "$.reports[*].id");
		assertThat(secondIds).hasSize(1);
		assertThat(JsonPath.<Boolean>read(second, "$.hasMore")).isFalse();
		List<String> visited = new ArrayList<>(firstIds);
		visited.addAll(secondIds);
		assertThat(visited).containsExactlyInAnyOrderElementsOf(sent.stream().map(UUID::toString).toList());
	}

	@Test
	void rejectsTheRemovedIncidentMineEndpoint() {
		this.client.get().uri("/api/incidents/mine").header("Authorization", bearer(this.citizen))
			.exchange().expectStatus().isBadRequest();
	}
}
