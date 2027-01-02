package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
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

import com.jayway.jsonpath.JsonPath;

import es.uma.urbanpulse.LogLines;
import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.report.ReportDriver.Sent;
import io.micrometer.core.instrument.MeterRegistry;

/** An operator takes a report out of its incident and creates a new one with it. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ReportSplitApiTests {

	@Autowired
	private RestTestClient client;

	@Autowired
	private MeterRegistry registry;

	private ReportDriver reports;
	private AuthResponse ana;
	private AuthResponse luis;
	private UUID original;
	private Sent first;
	private Sent second;

	@BeforeEach
	void anIncidentWithTwoReports() {
		this.reports = new ReportDriver(this.client);
		this.ana = newCitizen(this.client);
		this.luis = newCitizen(this.client);
		Map<String, Object> bache = this.reports.draft("Bache");
		bache.put("categoryId", 1);
		this.first = this.reports.submitted(this.ana, bache);
		this.original = this.first.incidentId();
		Map<String, Object> agujero = this.reports.joining(this.original, "Agujero");
		agujero.put("categoryId", 2);
		agujero.put("latitude", this.reports.latitude + 50 / ReportDriver.METRES_PER_DEGREE);
		this.second = this.reports.submitted(this.luis, agujero);
	}

	@Test
	void theNewIncidentHasTheDataOfTheReport() {
		String sentAt = JsonPath.read(this.reports.json(this.luis, "/api/reports/{id}", this.second.id()),
				"$.createdAt");

		var response = this.reports.split(this.second.id()).expectStatus().isCreated()
			.expectBody(String.class).returnResult();

		String created = response.getResponseBody();
		String newId = JsonPath.read(created, "$.id");
		assertThat(newId).isNotEqualTo(this.original.toString());
		assertThat(response.getResponseHeaders().getLocation()).hasToString("/api/incidents/" + newId);
		assertThat(JsonPath.<String>read(created, "$.status")).isEqualTo("REPORTED");
		assertThat(JsonPath.<String>read(created, "$.title")).isEqualTo("Agujero");
		assertThat(JsonPath.<String>read(created, "$.description")).isEqualTo("Descripción de Agujero");
		assertThat(JsonPath.<Integer>read(created, "$.categoryId")).isEqualTo(2);
		assertThat(JsonPath.<Number>read(created, "$.latitude").doubleValue())
			.isEqualTo(this.reports.latitude + 50 / ReportDriver.METRES_PER_DEGREE);
		assertThat(JsonPath.<Integer>read(created, "$.reportCount")).isEqualTo(1);
		// The incident is registered now, and the report keeps its own date.
		assertThat(Instant.parse(JsonPath.read(created, "$.createdAt"))).isAfter(Instant.parse(sentAt));
		this.reports.get(this.luis, "/api/reports/{id}", this.second.id()).expectBody()
			.jsonPath("$.incidentId").isEqualTo(newId)
			.jsonPath("$.createdAt").isEqualTo(sentAt);
		assertThat(this.reports.reportIdsOf(UUID.fromString(newId))).containsExactly(this.second.id());
	}

	@Test
	void theHistoryOfTheNewIncidentStartsWithTheOperator() {
		UUID created = splitOff(this.second.id());

		this.reports.get(this.luis, "/api/incidents/{id}/history", created).expectStatus().isOk().expectBody()
			.jsonPath("$.length()").isEqualTo(1)
			.jsonPath("$[0].previousStatus").isEmpty()
			.jsonPath("$[0].newStatus").isEqualTo("REPORTED")
			.jsonPath("$[0].actorRole").isEqualTo("OPERATOR");
	}

	@Test
	void theOriginalKeepsItsDataEvenWithoutTheReportItWasCreatedWith() {
		this.reports.assign(this.original);

		splitOff(this.first.id());

		this.reports.get(this.reports.operator, "/api/incidents/{id}", this.original).expectBody()
			.jsonPath("$.status").isEqualTo("ASSIGNED")
			.jsonPath("$.title").isEqualTo("Bache")
			.jsonPath("$.description").isEqualTo("Descripción de Bache")
			.jsonPath("$.latitude").isEqualTo(this.reports.latitude)
			.jsonPath("$.categoryId").isEqualTo(1)
			.jsonPath("$.reportCount").isEqualTo(1);
		assertThat(this.reports.reportIdsOf(this.original)).containsExactly(this.second.id());
		this.reports.get(this.ana, "/api/incidents/{id}", this.original).expectStatus().isForbidden();
	}

	@Test
	void onlyThePhotosOfTheReportGoWithIt() {
		this.reports.uploadPhoto(this.ana, this.first.id()).expectStatus().isCreated();
		this.reports.uploadPhoto(this.luis, this.second.id()).expectStatus().isCreated();

		UUID created = splitOff(this.second.id());

		String url = JsonPath.read(this.reports.json(this.luis, "/api/reports/{id}", this.second.id()),
				"$.photos[0].url");
		assertThat(url).startsWith("/api/incidents/" + created);
		this.reports.get(this.luis, url).expectStatus().isFound();
		this.reports.get(this.reports.operator, "/api/incidents/{id}", this.original)
			.expectBody().jsonPath("$.photos.length()").isEqualTo(1);
		this.reports.get(this.ana, "/api/reports/{id}", this.first.id())
			.expectBody().jsonPath("$.photos[0].url").value(String.class,
					kept -> assertThat(kept).startsWith("/api/incidents/" + this.original));
	}

	@Test
	void aReportThatCameFromAMergeForgetsIt() {
		Sent third = this.reports.submitted(newCitizen(this.client), this.reports.draft("Socavón"));
		this.reports.merge(third.incidentId(), this.original).expectStatus().isOk();

		splitOff(third.id());

		this.reports.get(this.reports.operator, "/api/reports/{id}", third.id()).expectBody()
			.jsonPath("$.mergedFromIncidentId").isEmpty();
	}

	@Test
	void theOnlyReportCannotLeave() {
		splitOff(this.second.id());

		this.reports.split(this.first.id()).expectStatus().isEqualTo(409);
		this.reports.split(this.second.id()).expectStatus().isEqualTo(409);
		assertThat(this.reports.reportCount(this.original)).isEqualTo(1);
	}

	@Test
	void aClosedIncidentKeepsItsReports() {
		this.reports.reject(this.original);

		this.reports.split(this.second.id()).expectStatus().isEqualTo(409);

		assertThat(this.reports.reportCount(this.original)).isEqualTo(2);
	}

	@Test
	void theReportMustExistAndOnlyOperatorsSplit() {
		this.reports.split(UUID.randomUUID()).expectStatus().isNotFound();
		for (AuthResponse other : List.of(this.luis, this.reports.technician)) {
			this.client.post().uri("/api/reports/{id}/split", this.second.id())
				.header("Authorization", bearer(other)).exchange().expectStatus().isForbidden();
		}
	}

	@Test
	void aSplitIsCountedAndLogged(CapturedOutput output) {
		double before = this.registry.counter("reports.split").count();

		UUID created = splitOff(this.second.id());

		assertThat(this.registry.counter("reports.split").count()).isEqualTo(before + 1);
		assertThat(LogLines.withMessage(output, "Report split"))
			.filteredOn(line -> this.second.id().toString().equals(line.path("reportId").asString()))
			.singleElement().satisfies(line -> {
				assertThat(LogLines.level(line)).isEqualTo("INFO");
				assertThat(line.path("fromIncidentId").asString()).isEqualTo(this.original.toString());
				assertThat(line.path("newIncidentId").asString()).isEqualTo(created.toString());
			});
	}

	private UUID splitOff(UUID reportId) {
		String json = this.reports.split(reportId).expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody();
		return UUID.fromString(JsonPath.read(json, "$.id"));
	}

}
