package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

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

/** An operator merges an incident into another one: its reports move and it becomes MERGED. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class IncidentMergeApiTests {

	@Autowired
	private RestTestClient client;

	@Autowired
	private MeterRegistry registry;

	private ReportDriver reports;
	private AuthResponse ana;
	private AuthResponse luis;
	private Sent target;
	private Sent source;

	@BeforeEach
	void twoIncidents() {
		this.reports = new ReportDriver(this.client);
		this.ana = newCitizen(this.client);
		this.luis = newCitizen(this.client);
		Map<String, Object> bache = this.reports.draft("Bache");
		bache.put("categoryId", 1);
		this.target = this.reports.submitted(this.ana, bache);
		// Far from the target: the distance does not limit a merge.
		Map<String, Object> agujero = this.reports.draft("Agujero");
		agujero.put("latitude", this.reports.latitude + 1);
		agujero.put("categoryId", 2);
		this.source = this.reports.submitted(this.luis, agujero);
	}

	@Test
	void theTargetGetsTheReportsAndKeepsItsOwnData() {
		this.reports.assign(this.target.incidentId());
		this.reports.prioritize(this.target.incidentId(), "HIGH");

		this.reports.merge(this.source.incidentId(), this.target.incidentId()).expectStatus().isOk().expectBody()
			.jsonPath("$.id").isEqualTo(this.target.incidentId().toString())
			.jsonPath("$.status").isEqualTo("ASSIGNED")
			.jsonPath("$.priority").isEqualTo("HIGH")
			.jsonPath("$.assignee.id").isEqualTo(this.reports.technician.user().id().toString())
			.jsonPath("$.title").isEqualTo("Bache")
			.jsonPath("$.description").isEqualTo("Descripción de Bache")
			.jsonPath("$.latitude").isEqualTo(this.reports.latitude)
			.jsonPath("$.categoryId").isEqualTo(1)
			.jsonPath("$.mergedIntoId").isEmpty()
			.jsonPath("$.reportCount").isEqualTo(2);

		assertThat(this.reports.reportIdsOf(this.target.incidentId()))
			.containsExactly(this.target.id(), this.source.id());
	}

	@Test
	void theSourceEndsMergedAndPointsToTheTarget() {
		this.reports.act(this.source.incidentId(), "validate", this.reports.operator, Map.of());

		this.reports.merge(this.source.incidentId(), this.target.incidentId()).expectStatus().isOk();

		this.reports.get(this.reports.operator, "/api/incidents/{id}", this.source.incidentId())
			.expectStatus().isOk().expectBody()
			.jsonPath("$.status").isEqualTo("MERGED")
			.jsonPath("$.mergedIntoId").isEqualTo(this.target.incidentId().toString())
			.jsonPath("$.title").isEqualTo("Agujero")
			.jsonPath("$.reportCount").isEqualTo(0);
		assertThat(this.reports.reportIdsOf(this.source.incidentId())).isEmpty();
		this.reports.get(this.reports.operator, "/api/incidents/{id}/history", this.source.incidentId())
			.expectBody()
			.jsonPath("$.length()").isEqualTo(3)
			.jsonPath("$[2].previousStatus").isEqualTo("VALIDATED")
			.jsonPath("$[2].newStatus").isEqualTo("MERGED")
			.jsonPath("$[2].actorRole").isEqualTo("OPERATOR");
		this.reports.get(this.reports.operator, "/api/incidents/{id}/history", this.target.incidentId())
			.expectBody().jsonPath("$.length()").isEqualTo(1);
	}

	@Test
	void thePhotosGoWithTheirReports() {
		this.reports.uploadPhoto(this.luis, this.source.id()).expectStatus().isCreated();

		this.reports.merge(this.source.incidentId(), this.target.incidentId()).expectStatus().isOk()
			.expectBody().jsonPath("$.photos.length()").isEqualTo(1);

		String report = this.reports.json(this.luis, "/api/reports/{id}", this.source.id());
		String url = JsonPath.read(report, "$.photos[0].url");
		assertThat(url).startsWith("/api/incidents/" + this.target.incidentId());
		this.reports.get(this.luis, url).expectStatus().isFound();
	}

	@Test
	void theCitizenOfTheSourceFollowsTheTarget() {
		this.reports.assign(this.target.incidentId());

		this.reports.merge(this.source.incidentId(), this.target.incidentId()).expectStatus().isOk();

		this.reports.get(this.luis, "/api/reports/mine").expectBody()
			.jsonPath("$.reports[0].id").isEqualTo(this.source.id().toString())
			.jsonPath("$.reports[0].title").isEqualTo("Agujero")
			.jsonPath("$.reports[0].incidentId").isEqualTo(this.target.incidentId().toString())
			.jsonPath("$.reports[0].incidentStatus").isEqualTo("ASSIGNED")
			.jsonPath("$.reports[0].mergedFromIncidentId").isEqualTo(this.source.incidentId().toString());
		this.reports.get(this.luis, "/api/incidents/{id}", this.target.incidentId()).expectStatus().isOk()
			.expectBody().jsonPath("$.description").isEqualTo("Descripción de Agujero");
		this.reports.get(this.luis, "/api/incidents/{id}", this.source.incidentId()).expectStatus().isForbidden();
		this.reports.get(this.luis, "/api/incidents/{id}/history", this.source.incidentId())
			.expectStatus().isForbidden();
		this.reports.get(this.ana, "/api/reports/mine").expectBody()
			.jsonPath("$.reports[0].mergedFromIncidentId").isEmpty();
	}

	@Test
	void mergingAgainMovesTheReportsButNotTheFirstPointer() {
		Sent last = this.reports.submitted(newCitizen(this.client), this.reports.draft("Socavón"));
		this.reports.merge(this.source.incidentId(), this.target.incidentId()).expectStatus().isOk();

		this.reports.merge(this.target.incidentId(), last.incidentId()).expectStatus().isOk()
			.expectBody().jsonPath("$.reportCount").isEqualTo(3);

		this.reports.get(this.reports.operator, "/api/incidents/{id}", this.source.incidentId())
			.expectBody().jsonPath("$.mergedIntoId").isEqualTo(this.target.incidentId().toString());
		this.reports.get(this.luis, "/api/reports/{id}", this.source.id()).expectBody()
			.jsonPath("$.incidentId").isEqualTo(last.incidentId().toString())
			.jsonPath("$.mergedFromIncidentId").isEqualTo(this.target.incidentId().toString());
	}

	@Test
	void onlyAnOpenIncidentWithoutATechnicianCanBeTheSource() {
		UUID id = this.source.incidentId();
		this.reports.assign(id);
		expectConflict(id, this.target.incidentId(), "Asignada");
		this.reports.act(id, "start", this.reports.technician, Map.of());
		expectConflict(id, this.target.incidentId(), "En curso");
		this.reports.act(id, "resolve", this.reports.technician, Map.of("note", "Arreglada."));
		expectConflict(id, this.target.incidentId(), "Resuelta");

		assertThat(this.reports.reportCount(id)).isEqualTo(1);
		assertThat(this.reports.reportCount(this.target.incidentId())).isEqualTo(1);
	}

	@Test
	void aClosedIncidentCannotBeTheTarget() {
		this.reports.reject(this.target.incidentId());

		expectConflict(this.source.incidentId(), this.target.incidentId(), "Rechazada");
	}

	@Test
	void aMergedIncidentAcceptsNothingElse() {
		UUID merged = this.source.incidentId();
		this.reports.merge(merged, this.target.incidentId()).expectStatus().isOk();

		expectConflict(merged, this.target.incidentId(), "Fusionada");
		expectConflict(this.target.incidentId(), merged, "Fusionada");
		this.reports.submit(newCitizen(this.client), this.reports.joining(merged, "Otro"))
			.expectStatus().isEqualTo(409);
		this.client.post().uri("/api/incidents/{id}/validate", merged)
			.header("Authorization", bearer(this.reports.operator)).body(Map.of()).exchange()
			.expectStatus().isEqualTo(409);
	}

	@Test
	void anIncidentCannotBeMergedIntoItself() {
		expectConflict(this.target.incidentId(), this.target.incidentId(), "misma");
	}

	@Test
	void bothIncidentsMustExistAndTheSourceIsRequired() {
		this.reports.merge(UUID.randomUUID(), this.target.incidentId()).expectStatus().isNotFound();
		this.reports.merge(this.source.incidentId(), UUID.randomUUID()).expectStatus().isNotFound();
		this.client.post().uri("/api/incidents/{id}/merge", this.target.incidentId())
			.header("Authorization", bearer(this.reports.operator)).body(Map.of()).exchange()
			.expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors.sourceIncidentId").exists();
	}

	@Test
	void onlyOperatorsMerge() {
		for (AuthResponse other : List.of(this.ana, this.reports.technician)) {
			this.client.post().uri("/api/incidents/{id}/merge", this.target.incidentId())
				.header("Authorization", bearer(other))
				.body(Map.of("sourceIncidentId", this.source.incidentId())).exchange()
				.expectStatus().isForbidden();
		}
	}

	@Test
	void mergedIncidentsAreInNoList() {
		this.reports.merge(this.source.incidentId(), this.target.incidentId()).expectStatus().isOk();
		String around = "west=%s&east=%s&south=%s&north=%s".formatted(
				this.reports.longitude - 0.1, this.reports.longitude + 0.1,
				this.reports.latitude - 0.1, this.reports.latitude + 1.1);

		String list = this.reports.json(this.reports.operator, "/api/incidents?size=100");
		assertThat(JsonPath.<List<String>>read(list, "$.incidents[*].id"))
			.contains(this.target.incidentId().toString())
			.doesNotContain(this.source.incidentId().toString());
		this.reports.get(this.reports.operator, "/api/incidents?status=MERGED").expectStatus().isOk()
			.expectBody().jsonPath("$.incidents").isEmpty().jsonPath("$.hasMore").isEqualTo(false);
		String map = this.reports.json(this.reports.operator, "/api/incidents/map?" + around);
		assertThat(JsonPath.<List<String>>read(map, "$.incidents[*].id"))
			.containsExactly(this.target.incidentId().toString());
		this.reports.get(this.reports.operator, "/api/incidents/map?status=MERGED&" + around)
			.expectBody().jsonPath("$.incidents").isEmpty();
		this.reports.get(this.ana, "/api/incidents/nearby?latitude={lat}&longitude={lon}",
				this.reports.latitude + 1, this.reports.longitude)
			.expectStatus().isOk().expectBody().jsonPath("$").isEmpty();
	}

	@Test
	void aMergeIsCountedAndLogged(CapturedOutput output) {
		double before = this.registry.counter("incidents.merged").count();

		this.reports.merge(this.source.incidentId(), this.target.incidentId()).expectStatus().isOk();

		assertThat(this.registry.counter("incidents.merged").count()).isEqualTo(before + 1);
		assertThat(LogLines.withMessage(output, "Incidents merged"))
			.filteredOn(line -> this.source.incidentId().toString().equals(line.path("sourceIncidentId").asString()))
			.singleElement().satisfies(line -> {
				assertThat(LogLines.level(line)).isEqualTo("INFO");
				assertThat(line.path("targetIncidentId").asString())
					.isEqualTo(this.target.incidentId().toString());
				assertThat(line.path("count").asInt()).isEqualTo(1);
			});
	}

	private void expectConflict(UUID sourceId, UUID targetId, String reason) {
		String body = this.reports.merge(sourceId, targetId).expectStatus().isEqualTo(409)
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat(body).contains(reason);
	}

}
