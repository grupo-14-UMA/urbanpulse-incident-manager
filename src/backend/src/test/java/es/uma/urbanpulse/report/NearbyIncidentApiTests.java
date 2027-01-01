package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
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

/** The open incidents a citizen can join around the point of their report. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class NearbyIncidentApiTests {

	private static final String NEARBY = "/api/incidents/nearby?latitude={latitude}&longitude={longitude}";

	@Autowired
	private RestTestClient client;

	private ReportDriver reports;
	private AuthResponse ana;
	private AuthResponse luis;

	@BeforeEach
	void newSpot() {
		this.reports = new ReportDriver(this.client);
		this.ana = newCitizen(this.client);
		this.luis = newCitizen(this.client);
	}

	@Test
	void returnsTheOpenIncidentsWithinTwoHundredMetresNearestFirst() {
		reportNorthAt(180, "A 180");
		reportNorthAt(50, "A 50");
		reportNorthAt(220, "A 220");
		this.reports.reject(reportNorthAt(10, "Cerrada"));
		reportEastAt(120, "Este 120");
		reportEastAt(190, "Este 190");
		reportEastAt(220, "Este 220");

		assertThat(titlesNearby()).containsExactly("A 50", "Este 120", "A 180", "Este 190");
	}

	@Test
	void showsOnlyTheMinimumDataWithTheLocationRounded() {
		Map<String, Object> draft = this.reports.draft("Bache");
		draft.put("categoryId", 1);
		UUID id = this.reports.submitted(this.ana, draft).incidentId();
		this.reports.submitted(newCitizen(this.client), this.reports.joining(id, "El mismo"));

		String json = nearby(this.luis);

		assertThat(JsonPath.<Map<String, Object>>read(json, "$[0]")).containsOnlyKeys("id", "title", "categoryId",
				"categoryName", "status", "reportCount", "latitude", "longitude", "reportedByMe", "ownReportId");
		assertThat(JsonPath.<String>read(json, "$[0].id")).isEqualTo(id.toString());
		assertThat(JsonPath.<String>read(json, "$[0].status")).isEqualTo("REPORTED");
		assertThat(JsonPath.<Integer>read(json, "$[0].categoryId")).isEqualTo(1);
		assertThat(JsonPath.<Integer>read(json, "$[0].reportCount")).isEqualTo(2);
		assertThat(decimalsOf(JsonPath.read(json, "$[0].latitude"))).isLessThanOrEqualTo(4);
		assertThat(decimalsOf(JsonPath.read(json, "$[0].longitude"))).isLessThanOrEqualTo(4);
		assertThat(JsonPath.<Double>read(json, "$[0].latitude"))
			.isCloseTo(this.reports.latitude, org.assertj.core.data.Offset.offset(0.0001));
	}

	@Test
	void marksTheIncidentsTheCitizenAlreadyReported() {
		ReportDriver.Sent own = this.reports.submitted(this.ana, this.reports.draft("Bache"));

		assertThat(JsonPath.<Boolean>read(nearby(this.ana), "$[0].reportedByMe")).isTrue();
		assertThat(JsonPath.<String>read(nearby(this.ana), "$[0].ownReportId")).isEqualTo(own.id().toString());
		assertThat(JsonPath.<Boolean>read(nearby(this.luis), "$[0].reportedByMe")).isFalse();
	}

	@Test
	void returnsAtMostTheTenNearest() {
		for (int metres = 120; metres >= 10; metres -= 10) {
			reportNorthAt(metres, "A " + metres);
		}

		assertThat(titlesNearby()).containsExactly("A 10", "A 20", "A 30", "A 40", "A 50", "A 60", "A 70", "A 80",
				"A 90", "A 100");
	}

	@Test
	void rejectsMissingOrInvalidCoordinates() {
		this.reports.get(this.ana, "/api/incidents/nearby?latitude=36.7").expectStatus().isBadRequest();
		this.reports.get(this.ana, NEARBY, "NaN", "0").expectStatus().isBadRequest();
		this.reports.get(this.ana, NEARBY, "91", "0").expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors.latitude").isEqualTo("La latitud debe estar entre -90 y 90.");
	}

	@Test
	void worksAtTheEdgesOfTheMap() {
		for (String[] point : new String[][] { { "90", "0" }, { "-90", "180" }, { "0", "-180" } }) {
			this.reports.get(this.ana, NEARBY, point[0], point[1]).expectStatus().isOk();
		}
	}

	@Test
	void onlyCitizensUseIt() {
		this.reports.get(this.reports.operator, NEARBY, 36.7, -4.4).expectStatus().isForbidden();
		this.reports.get(this.reports.technician, NEARBY, 36.7, -4.4).expectStatus().isForbidden();
	}

	private UUID reportNorthAt(double metres, String title) {
		Map<String, Object> draft = this.reports.draft(title);
		draft.put("latitude", this.reports.latitude + metres / ReportDriver.METRES_PER_DEGREE);
		return this.reports.submitted(this.ana, draft).incidentId();
	}

	/** A degree of longitude gets shorter with the latitude, so the search cannot measure in degrees. */
	private UUID reportEastAt(double metres, String title) {
		Map<String, Object> draft = this.reports.draft(title);
		draft.put("longitude", this.reports.longitude + metres
				/ (ReportDriver.METRES_PER_DEGREE * Math.cos(Math.toRadians(this.reports.latitude))));
		return this.reports.submitted(this.ana, draft).incidentId();
	}

	private List<String> titlesNearby() {
		return JsonPath.read(nearby(this.luis), "$[*].title");
	}

	private String nearby(AuthResponse as) {
		return this.reports.get(as, NEARBY, this.reports.latitude, this.reports.longitude)
			.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	private static int decimalsOf(double value) {
		return Math.max(0, new java.math.BigDecimal(Double.toString(value)).stripTrailingZeros().scale());
	}

}
