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

import es.uma.urbanpulse.LogLines;
import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.report.ReportDriver.Sent;

/** Registering a report: with a new incident or joining an open one. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ReportSubmissionApiTests {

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
	void aReportWithoutAnIncidentCreatesOneInReportedWithItsData(CapturedOutput output) {
		Map<String, Object> draft = this.reports.draft("Bache enorme");
		draft.put("categoryId", 1);

		Sent sent = this.reports.submitted(this.ana, draft);

		assertThat(sent.id().version()).isEqualTo(7);
		this.reports.get(this.reports.operator, "/api/incidents/{id}", sent.incidentId())
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.title").isEqualTo("Bache enorme")
			.jsonPath("$.description").isEqualTo("Descripción de Bache enorme")
			.jsonPath("$.latitude").isEqualTo(this.reports.latitude)
			.jsonPath("$.longitude").isEqualTo(this.reports.longitude)
			.jsonPath("$.categoryId").isEqualTo(1)
			.jsonPath("$.status").isEqualTo("REPORTED")
			.jsonPath("$.reportCount").isEqualTo(1);
		this.reports.get(this.ana, "/api/incidents/{id}/history", sent.incidentId())
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.length()").isEqualTo(1)
			.jsonPath("$[0].newStatus").isEqualTo("REPORTED");
		assertThat(LogLines.withMessage(output, "Report submitted")).singleElement().satisfies(line -> {
			assertThat(line.get("reportId").asText()).isEqualTo(sent.id().toString());
			assertThat(line.get("incidentId").asText()).isEqualTo(sent.incidentId().toString());
			assertThat(line.toString()).doesNotContain("Bache enorme");
		});
	}

	@Test
	void joiningAddsTheReportWithoutChangingTheIncident() {
		Sent first = this.reports.submitted(this.ana, this.reports.draft("Bache enorme"));

		Sent joined = this.reports.submitted(this.luis,
				this.reports.joining(first.incidentId(), "Socavón en la acera"));

		assertThat(joined.incidentId()).isEqualTo(first.incidentId());
		assertThat(joined.id()).isNotEqualTo(first.id());
		this.reports.get(this.reports.operator, "/api/incidents/{id}", first.incidentId())
			.expectBody()
			.jsonPath("$.title").isEqualTo("Bache enorme")
			.jsonPath("$.reportCount").isEqualTo(2);
	}

	@Test
	void anIncidentInProgressStillAcceptsReports() {
		Sent first = this.reports.submitted(this.ana, this.reports.draft("Bache"));
		this.reports.assign(first.incidentId());
		this.reports.client.post().uri("/api/incidents/{id}/start", first.incidentId())
			.header("Authorization", "Bearer " + this.reports.technician.token())
			.exchange().expectStatus().isOk();

		this.reports.submit(this.luis, this.reports.joining(first.incidentId(), "Otro"))
			.expectStatus().isCreated();
	}

	@Test
	void joiningAClosedIncidentIsAConflict() {
		Sent first = this.reports.submitted(this.ana, this.reports.draft("Bache"));
		this.reports.reject(first.incidentId());

		this.reports.submit(this.luis, this.reports.joining(first.incidentId(), "Otro"))
			.expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.message").isEqualTo("La incidencia está «Rechazada» y no admite esta acción.");
		assertThat(this.reports.reportCount(first.incidentId())).isEqualTo(1);
	}

	@Test
	void joiningTwiceIsAConflict() {
		Sent first = this.reports.submitted(this.ana, this.reports.draft("Bache"));

		this.reports.submit(this.ana, this.reports.joining(first.incidentId(), "Otra vez"))
			.expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.message").isEqualTo("Ya has enviado un reporte de esta incidencia.");
		assertThat(this.reports.reportCount(first.incidentId())).isEqualTo(1);
	}

	@Test
	void joiningFromMoreThanTwoHundredMetresIsRejected() {
		Sent first = this.reports.submitted(this.ana, this.reports.draft("Bache"));
		Map<String, Object> near = this.reports.joining(first.incidentId(), "A 180 metros");
		near.put("latitude", this.reports.latitude + 180 / ReportDriver.METRES_PER_DEGREE);
		Map<String, Object> far = this.reports.joining(first.incidentId(), "A 220 metros");
		far.put("latitude", this.reports.latitude + 220 / ReportDriver.METRES_PER_DEGREE);

		this.reports.submit(this.luis, far)
			.expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors.incidentId")
			.isEqualTo("La incidencia está a más de 200 m de la localización del reporte.");
		this.reports.submit(this.luis, near).expectStatus().isCreated();
	}

	@Test
	void joiningAnIncidentThatDoesNotExistIsNotFound() {
		this.reports.submit(this.ana, this.reports.joining(UUID.randomUUID(), "Bache"))
			.expectStatus().isNotFound();
	}

	@Test
	void retryingWithTheSameIdReturnsTheExistingReportEvenIfTheIncidentClosed() {
		UUID id = UUID.randomUUID();
		Sent first = this.reports.submitted(this.ana, this.reports.draft("Bache"));
		Map<String, Object> draft = this.reports.joining(first.incidentId(), "Socavón");
		draft.put("id", id);
		assertThat(this.reports.submitted(this.luis, draft).id()).isEqualTo(id);
		this.reports.reject(first.incidentId());

		this.reports.submit(this.luis, draft)
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.id").isEqualTo(id.toString())
			.jsonPath("$.incidentId").isEqualTo(first.incidentId().toString())
			.jsonPath("$.incidentStatus").isEqualTo("REJECTED");
		assertThat(this.reports.reportCount(first.incidentId())).isEqualTo(2);
	}

	@Test
	void anIdThatBelongsToAnotherCitizenIsAConflict() {
		Map<String, Object> draft = this.reports.draft("Bache");
		draft.put("id", UUID.randomUUID());
		this.reports.submitted(this.ana, draft);

		this.reports.submit(this.luis, draft)
			.expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.message").isEqualTo("Ya existe un reporte con ese identificador.");
	}

	@Test
	void invalidDataAndUnknownCategoriesAreRejected() {
		Map<String, Object> blank = this.reports.draft(" ");
		this.reports.submit(this.ana, blank).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors.title").isEqualTo("El título es obligatorio.");

		Map<String, Object> unknownCategory = this.reports.draft("Bache");
		unknownCategory.put("categoryId", 9999);
		this.reports.submit(this.ana, unknownCategory).expectStatus().isBadRequest();
	}

	/** Lists and the map send many descriptions in one response. */
	@Test
	void aDescriptionHasAtMostAThousandCharacters() {
		Map<String, Object> report = this.reports.draft("Bache");
		report.put("description", "ñ".repeat(1000));
		this.reports.submit(this.ana, report).expectStatus().isCreated();

		report.put("description", "ñ".repeat(1001));
		this.client.post().uri("/api/reports").header("Authorization", bearer(this.ana)).body(report).exchange()
			.expectStatus().isBadRequest().expectBody().jsonPath("$.errors.description")
			.isEqualTo("La descripción no puede superar los 1000 caracteres.");
		this.client.post().uri("/api/incidents").header("Authorization", bearer(this.ana)).body(report).exchange()
			.expectStatus().isEqualTo(405);
	}

	@Test
	void onlyCitizensSubmitReports() {
		this.reports.submit(this.reports.operator, this.reports.draft("Bache")).expectStatus().isForbidden();
		this.reports.submit(this.reports.technician, this.reports.draft("Bache")).expectStatus().isForbidden();
	}

}
