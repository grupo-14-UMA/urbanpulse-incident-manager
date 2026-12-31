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
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import com.jayway.jsonpath.JsonPath;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.report.ReportDriver.Sent;

/** Who reads each report, its photos and its incident: a citizen never sees what another one sent. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class ReportReadingApiTests {

	private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I',
			'F', 0, (byte) 0xFF, (byte) 0xD9 };

	@Autowired
	private RestTestClient client;

	private ReportDriver reports;
	private AuthResponse ana;
	private AuthResponse luis;
	private Sent anas;
	private Sent luiss;

	@BeforeEach
	void twoReportsOfTheSameIncident() {
		this.reports = new ReportDriver(this.client);
		this.ana = newCitizen(this.client);
		this.luis = newCitizen(this.client);
		this.anas = this.reports.submitted(this.ana, this.reports.draft("Bache enorme"));
		this.luiss = this.reports.submitted(this.luis,
				this.reports.joining(this.anas.incidentId(), "Socavón en la acera"));
	}

	@Test
	void mineListsTheCitizensReportsNewestFirstWithTheirIncidentsStatus() {
		Sent other = this.reports.submitted(this.luis, this.reports.draft("Farola fundida"));
		this.reports.reject(this.anas.incidentId());

		this.reports.get(this.luis, "/api/reports/mine").expectStatus().isOk().expectBody()
			.jsonPath("$.reports.length()").isEqualTo(2)
			.jsonPath("$.reports[0].id").isEqualTo(other.id().toString())
			.jsonPath("$.reports[0].incidentStatus").isEqualTo("REPORTED")
			.jsonPath("$.reports[1].id").isEqualTo(this.luiss.id().toString())
			.jsonPath("$.reports[1].title").isEqualTo("Socavón en la acera")
			.jsonPath("$.reports[1].incidentId").isEqualTo(this.anas.incidentId().toString())
			.jsonPath("$.reports[1].incidentStatus").isEqualTo("REJECTED")
			.jsonPath("$.reports[1].mergedFromIncidentId").isEmpty()
			.jsonPath("$.hasMore").isEqualTo(false);
	}

	@Test
	void mineIsPaginatedAndOnlyForCitizens() {
		this.reports.submitted(this.luis, this.reports.draft("Farola fundida"));

		this.reports.get(this.luis, "/api/reports/mine?size=1").expectBody()
			.jsonPath("$.reports.length()").isEqualTo(1).jsonPath("$.hasMore").isEqualTo(true);
		this.reports.get(this.luis, "/api/reports/mine?size=1&page=1").expectBody()
			.jsonPath("$.reports[0].id").isEqualTo(this.luiss.id().toString())
			.jsonPath("$.hasMore").isEqualTo(false);
		this.reports.get(this.luis, "/api/reports/mine?size=51").expectStatus().isBadRequest();
		this.reports.get(this.luis, "/api/reports/mine?page=-1").expectStatus().isBadRequest();
		this.reports.get(this.luis, "/api/reports/mine?page=107374183").expectStatus().isBadRequest();
		this.reports.get(this.reports.operator, "/api/reports/mine").expectStatus().isForbidden();
	}

	@Test
	void aReportIsReadByItsAuthorTheOperatorsAndTheAssignedTechnician() {
		String uri = "/api/reports/" + this.luiss.id();
		this.reports.get(this.luis, uri).expectStatus().isOk()
			.expectBody().jsonPath("$.description").isEqualTo("Descripción de Socavón en la acera");
		this.reports.get(this.reports.operator, uri).expectStatus().isOk()
			.expectBody().jsonPath("$.reporterId").doesNotExist().jsonPath("$.reporter").doesNotExist();
		this.reports.get(this.ana, uri).expectStatus().isForbidden();
		this.reports.get(this.reports.technician, uri).expectStatus().isForbidden();

		this.reports.assign(this.anas.incidentId());

		this.reports.get(this.reports.technician, uri).expectStatus().isOk();
		this.reports.get(this.reports.otherTechnician, uri).expectStatus().isForbidden();
		this.reports.get(this.luis, "/api/reports/{id}", UUID.randomUUID()).expectStatus().isNotFound();
	}

	@Test
	void theReportsOfAnIncidentComeOldestFirstWithTheirPhotos() {
		upload("/api/reports/" + this.luiss.id() + "/photos", this.luis, 2).expectStatus().isCreated();
		String uri = "/api/incidents/" + this.anas.incidentId() + "/reports";

		this.reports.get(this.reports.operator, uri).expectStatus().isOk().expectBody()
			.jsonPath("$.reports[0].id").isEqualTo(this.anas.id().toString())
			.jsonPath("$.reports[0].photos.length()").isEqualTo(0)
			.jsonPath("$.reports[1].description").isEqualTo("Descripción de Socavón en la acera")
			.jsonPath("$.reports[1].photos.length()").isEqualTo(2)
			.jsonPath("$.nextCursor").isEmpty();
		this.reports.get(this.luis, uri).expectStatus().isForbidden();
		this.reports.get(this.reports.technician, uri).expectStatus().isForbidden();

		this.reports.assign(this.anas.incidentId());

		this.reports.get(this.reports.technician, uri).expectStatus().isOk();
		this.reports.get(this.reports.otherTechnician, uri).expectStatus().isForbidden();
		this.reports.get(this.reports.operator, "/api/incidents/{id}/reports", UUID.randomUUID())
			.expectStatus().isNotFound();
	}

	@Test
	void theCursorVisitsEveryReportOfAnIncidentOnce() {
		List<String> sent = new ArrayList<>(List.of(this.anas.id().toString(), this.luiss.id().toString()));
		for (int i = 0; i < 3; i++) {
			sent.add(this.reports.submitted(newCitizen(this.client),
					this.reports.joining(this.anas.incidentId(), "Otro")).id().toString());
		}
		String uri = "/api/incidents/" + this.anas.incidentId() + "/reports?size=2";

		List<String> visited = new ArrayList<>();
		String cursor = "";
		while (cursor != null && visited.size() <= sent.size()) {
			String json = this.reports.get(this.reports.operator, uri + cursor).expectStatus().isOk()
				.expectBody(String.class).returnResult().getResponseBody();
			visited.addAll(JsonPath.<List<String>>read(json, "$.reports[*].id"));
			String next = JsonPath.read(json, "$.nextCursor");
			cursor = next == null ? null : "&cursor=" + next;
		}

		assertThat(visited).containsExactlyElementsOf(sent);
		this.reports.get(this.reports.operator, uri + "&cursor=nope").expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors.cursor").isEqualTo("El cursor no es válido.");
		this.reports.get(this.reports.operator, uri.replace("size=2", "size=51")).expectStatus().isBadRequest();
	}

	/** Every endpoint of incidents gives the citizen who joined the title of the incident and their own text. */
	@Test
	void whoeverJoinsReadsTheIncidentWithTheirOwnDescription() {
		String own = "Descripción de Socavón en la acera";
		String id = this.anas.incidentId().toString();
		String map = "/api/incidents/map?west=%s&south=%s&east=%s&north=%s".formatted(
				this.reports.longitude - 0.01, this.reports.latitude - 0.01,
				this.reports.longitude + 0.01, this.reports.latitude + 0.01);

		this.reports.get(this.luis, "/api/incidents/" + id).expectStatus().isOk().expectBody()
			.jsonPath("$.title").isEqualTo("Bache enorme")
			.jsonPath("$.description").isEqualTo(own)
			.jsonPath("$.reportCount").isEqualTo(2);
		this.reports.get(this.luis, "/api/incidents/" + id + "/history").expectStatus().isOk();
		for (String list : List.of("/api/incidents", "/api/incidents/mine", map)) {
			this.reports.get(this.luis, list).expectStatus().isOk().expectBody()
				.jsonPath("$.incidents.length()").isEqualTo(1)
				.jsonPath("$.incidents[0].id").isEqualTo(id)
				.jsonPath("$.incidents[0].description").isEqualTo(own)
				.jsonPath("$.incidents[0].reportCount").isEqualTo(2);
		}
		this.reports.get(this.reports.operator, map).expectBody()
			.jsonPath("$.incidents[0].description").isEqualTo("Descripción de Bache enorme");
	}

	@Test
	void whoeverHasNoReportInTheIncidentReadsNothing() {
		AuthResponse stranger = newCitizen(this.client);
		for (String path : List.of("", "/history", "/photos/" + UUID.randomUUID())) {
			this.reports.get(stranger, "/api/incidents/" + this.anas.incidentId() + path)
				.expectStatus().isForbidden();
		}
	}

	@Test
	void onlyTheAssignedTechnicianReadsTheDetailOfAnIncident() {
		String uri = "/api/incidents/" + this.anas.incidentId();
		expectForbidden(this.reports.technician, uri);

		this.reports.assign(this.anas.incidentId());

		this.reports.get(this.reports.technician, uri).expectStatus().isOk();
		expectForbidden(this.reports.otherTechnician, uri);

		this.reports.resolve(this.anas.incidentId());

		this.reports.get(this.reports.technician, uri).expectStatus().isOk();
		this.reports.get(this.reports.technician, "/api/incidents/{id}", UUID.randomUUID())
			.expectStatus().isNotFound();
	}

	@Test
	void onlyTheAssignedTechnicianDownloadsThePhotosOfAnIncident() {
		String photo = url(upload("/api/reports/" + this.anas.id() + "/photos", this.ana, 1));
		expectForbidden(this.reports.technician, photo);

		this.reports.assign(this.anas.incidentId());

		this.reports.get(this.reports.technician, photo).expectStatus().isFound();
		expectForbidden(this.reports.otherTechnician, photo);
		this.reports.get(this.reports.operator, photo).expectStatus().isFound();

		this.reports.resolve(this.anas.incidentId());

		this.reports.get(this.reports.technician, photo).expectStatus().isFound();
	}

	@Test
	void aCitizenSeesTheirPhotosAndTheTechniciansButNotAnotherCitizens() {
		String anasPhoto = url(upload("/api/reports/" + this.anas.id() + "/photos", this.ana, 1));
		String luissPhoto = url(upload("/api/reports/" + this.luiss.id() + "/photos", this.luis, 1));
		this.reports.assign(this.anas.incidentId());
		String techniciansPhoto = url(upload("/api/incidents/" + this.anas.incidentId() + "/photos",
				this.reports.technician, 1));

		assertThat(photosInDetail(this.luis)).containsExactly(luissPhoto, techniciansPhoto);
		assertThat(photosInDetail(this.ana)).containsExactly(anasPhoto, techniciansPhoto);
		assertThat(photosInDetail(this.reports.operator)).containsExactly(anasPhoto, luissPhoto, techniciansPhoto);
		for (AuthResponse reader : List.of(this.luis, this.reports.operator)) {
			assertThat(JsonPath.<List<String>>read(detail(reader), "$.photos[?(@.fromTechnician == true)].url"))
				.containsExactly(techniciansPhoto);
		}
		this.reports.get(this.luis, luissPhoto).expectStatus().isFound();
		this.reports.get(this.luis, techniciansPhoto).expectStatus().isFound();
		this.reports.get(this.luis, anasPhoto).expectStatus().isForbidden();
	}

	@Test
	void everyReportHasItsOwnLimitOfThreePhotosAndSoDoesTheTechnician() {
		String anasPhotos = "/api/reports/" + this.anas.id() + "/photos";
		String luissPhotos = "/api/reports/" + this.luiss.id() + "/photos";
		String incidentPhotos = "/api/incidents/" + this.anas.incidentId() + "/photos";
		this.reports.assign(this.anas.incidentId());

		upload(anasPhotos, this.ana, 3).expectStatus().isCreated();
		upload(anasPhotos, this.ana, 1).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.message").isEqualTo("No se pueden adjuntar más de 3 fotografías a un reporte.");
		upload(luissPhotos, this.luis, 3).expectStatus().isCreated();
		upload(incidentPhotos, this.reports.technician, 3).expectStatus().isCreated();
		upload(incidentPhotos, this.reports.technician, 1).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.message")
			.isEqualTo("No se pueden adjuntar más de 3 fotografías a una incidencia.");
	}

	/** What the current mobile app does, until #209. */
	@Test
	void photosSentByACitizenToTheIncidentGoToTheirReport() {
		upload("/api/incidents/" + this.anas.incidentId() + "/photos", this.luis, 2).expectStatus().isCreated();

		this.reports.get(this.luis, "/api/reports/" + this.luiss.id()).expectBody()
			.jsonPath("$.photos.length()").isEqualTo(2);
		upload("/api/reports/" + this.luiss.id() + "/photos", this.luis, 2).expectStatus().isBadRequest();
	}

	@Test
	void onlyTheAuthorAttachesPhotosToAReport() {
		String uri = "/api/reports/" + this.anas.id() + "/photos";
		upload(uri, this.luis, 1).expectStatus().isForbidden();
		upload(uri, this.reports.operator, 1).expectStatus().isForbidden();
		upload(uri, this.reports.technician, 1).expectStatus().isForbidden();
		upload("/api/reports/" + UUID.randomUUID() + "/photos", this.ana, 1).expectStatus().isNotFound();
	}

	private void expectForbidden(AuthResponse as, String uri) {
		this.reports.get(as, uri).expectStatus().isForbidden().expectBody()
			.jsonPath("$.message").isEqualTo("No tienes permiso para hacer esto.");
	}

	private RestTestClient.ResponseSpec upload(String uri, AuthResponse as, int count) {
		MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.IMAGE_JPEG);
		for (int i = 0; i < count; i++) {
			String filename = "foto-" + i + ".jpg";
			multipart.add("photos", new HttpEntity<>(new ByteArrayResource(JPEG) {
				@Override
				public String getFilename() {
					return filename;
				}
			}, headers));
		}
		return this.client.post().uri(uri).header("Authorization", bearer(as))
			.contentType(MediaType.MULTIPART_FORM_DATA).body(multipart).exchange();
	}

	private static String url(RestTestClient.ResponseSpec upload) {
		return JsonPath.read(upload.expectStatus().isCreated().expectBody(String.class).returnResult()
			.getResponseBody(), "$[0].url");
	}

	private List<String> photosInDetail(AuthResponse as) {
		return JsonPath.read(detail(as), "$.photos[*].url");
	}

	private String detail(AuthResponse as) {
		return this.reports.get(as, "/api/incidents/{id}", this.anas.incidentId())
			.expectBody(String.class).returnResult().getResponseBody();
	}

}
