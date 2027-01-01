package es.uma.urbanpulse.incident;

import static es.uma.urbanpulse.TestAccounts.OPERATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_2_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.incident.api.IncidentPhotoResponse;
import es.uma.urbanpulse.incident.api.IncidentResponse;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class IncidentPhotoApiTests {

	private static final byte[] SAMPLE_JPEG = new byte[] {
			(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, (byte) 0xFF,
			(byte) 0xD9
	};

	private static final byte[] SAMPLE_PNG = new byte[] {
			(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 'I', 'H', 'D', 'R'
	};

	private static final byte[] SAMPLE_WEBP = new byte[] {
			'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '
	};

	@Autowired
	private RestTestClient client;

	@Autowired
	private UnconfirmedPhotoCleaner cleaner;

	@Autowired
	private JdbcTemplate jdbc;

	private final Map<UUID, UUID> reportIdsByIncident = new HashMap<>();

	@Value("${urbanpulse.storage.photos-dir}")
	private Path photosDirectory;

	@Test
	void uploadsPhotosIncludesThemInIncidentDetailAndRedirectsToThem() {
		AuthResponse citizen = newCitizen(this.client);
		IncidentResponse incident = createIncident(citizen);
		assertThat(incident.photos()).isEmpty();

		MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
		multipart.add("photos", filePart("farola.jpg", MediaType.IMAGE_JPEG, SAMPLE_JPEG));
		multipart.add("photos", filePart("poste.png", MediaType.IMAGE_PNG, SAMPLE_PNG));
		multipart.add("photos", filePart("acera.webp", MediaType.parseMediaType("image/webp"), SAMPLE_WEBP));

		List<IncidentPhotoResponse> uploaded = this.client.post()
				.uri("/api/reports/{id}/photos", reportIdFor(incident.id()))
				.header("Authorization", bearer(citizen))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(multipart)
				.exchange()
				.expectStatus()
				.isCreated()
				.expectBody(new ParameterizedTypeReference<List<IncidentPhotoResponse>>() {
				})
				.returnResult()
				.getResponseBody();

		assertThat(incident.id().version()).isEqualTo(7);
		assertThat(uploaded).hasSize(3);
		assertThat(uploaded).allSatisfy(photo -> assertThat(photo.id().version()).isEqualTo(7));
		assertThat(uploaded).extracting(IncidentPhotoResponse::contentType)
				.containsExactly("image/jpeg", "image/png", "image/webp");
		assertThat(uploaded).extracting(IncidentPhotoResponse::sizeBytes)
				.containsExactly((long) SAMPLE_JPEG.length, (long) SAMPLE_PNG.length, (long) SAMPLE_WEBP.length);

		IncidentResponse detail = this.client.get()
				.uri("/api/incidents/{id}", incident.id())
				.header("Authorization", bearer(citizen))
				.exchange()
				.expectStatus()
				.isOk()
				.expectBody(IncidentResponse.class)
				.returnResult()
				.getResponseBody();

		assertThat(detail).isNotNull();
		assertThat(detail.photos()).isEqualTo(uploaded);

		this.client.get()
				.uri(uploaded.get(0).url())
				.header("Authorization", bearer(login(this.client, OPERATOR_EMAIL)))
				.exchange()
				.expectStatus()
				.isFound()
				.expectHeader()
				.cacheControl(CacheControl.noStore())
				.expectHeader()
				.value("Location", location -> assertThat(location).contains("incidents/" + incident.id() + "/"));
		assertThat(storedFiles(incident.id())).hasSize(3);
	}

	@Test
	void aCitizenCannotDownloadAnotherCitizensIncidentPhoto() {
		AuthResponse reporter = newCitizen(this.client);
		AuthResponse otherCitizen = newCitizen(this.client);
		IncidentResponse incident = createIncident(reporter);
		MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
		multipart.add("photos", filePart("privada.jpg", MediaType.IMAGE_JPEG, SAMPLE_JPEG));

		List<IncidentPhotoResponse> uploaded = this.client.post()
			.uri("/api/reports/{id}/photos", reportIdFor(incident.id()))
			.header("Authorization", bearer(reporter))
			.contentType(MediaType.MULTIPART_FORM_DATA)
			.body(multipart)
			.exchange()
			.expectStatus()
			.isCreated()
			.expectBody(new ParameterizedTypeReference<List<IncidentPhotoResponse>>() {
			})
			.returnResult()
			.getResponseBody();

		this.client.get()
			.uri(uploaded.get(0).url())
			.header("Authorization", bearer(otherCitizen))
			.exchange()
			.expectStatus()
			.isForbidden();
	}

	@Test
	void rejectsWrongFileTypesDisguisedFilesAndMissingOrMismatchedMimeTypes() {
		AuthResponse citizen = newCitizen(this.client);
		IncidentResponse incident = createIncident(citizen);
		byte[] textBytes = "not-an-image".getBytes(StandardCharsets.UTF_8);

		List<HttpEntity<ByteArrayResource>> invalidParts = List.of(
				filePart("archivo.txt", MediaType.TEXT_PLAIN, textBytes),
				filePart("falso.jpg", MediaType.IMAGE_JPEG, textBytes),
				filePart("binario.bin", MediaType.APPLICATION_OCTET_STREAM, SAMPLE_JPEG),
				filePart("incoherente.png", MediaType.IMAGE_PNG, SAMPLE_JPEG));

		for (HttpEntity<ByteArrayResource> part : invalidParts) {
			MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
			multipart.add("photos", part);

			this.client.post()
					.uri("/api/reports/{id}/photos", reportIdFor(incident.id()))
					.header("Authorization", bearer(citizen))
					.contentType(MediaType.MULTIPART_FORM_DATA)
					.body(multipart)
					.exchange()
					.expectStatus()
					.isBadRequest()
					.expectBody()
					.jsonPath("$.message").isEqualTo("Solo se permiten fotografías en formato JPEG, PNG o WebP.");
		}

		assertThatThrownBy(() -> PhotoFormat.validate(null, SAMPLE_JPEG))
				.hasMessage("Solo se permiten fotografías en formato JPEG, PNG o WebP.");
		assertThatThrownBy(() -> PhotoFormat.validate("   ", SAMPLE_JPEG))
				.hasMessage("Solo se permiten fotografías en formato JPEG, PNG o WebP.");
	}

	@Test
	void rejectsEmptyAndOversizedFiles() {
		AuthResponse citizen = newCitizen(this.client);
		IncidentResponse incident = createIncident(citizen);

		MultiValueMap<String, Object> emptyMultipart = new LinkedMultiValueMap<>();
		emptyMultipart.add("photos", filePart("vacia.jpg", MediaType.IMAGE_JPEG, new byte[0]));

		this.client.post()
				.uri("/api/reports/{id}/photos", reportIdFor(incident.id()))
				.header("Authorization", bearer(citizen))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(emptyMultipart)
				.exchange()
				.expectStatus()
				.isBadRequest()
				.expectBody()
				.jsonPath("$.message").isEqualTo("El archivo de la fotografía está vacío.");

		byte[] oversized = new byte[(int) PhotoFormat.MAX_PHOTO_SIZE_BYTES + 1];
		System.arraycopy(SAMPLE_JPEG, 0, oversized, 0, SAMPLE_JPEG.length);
		MultiValueMap<String, Object> oversizedMultipart = new LinkedMultiValueMap<>();
		oversizedMultipart.add("photos", filePart("grande.jpg", MediaType.IMAGE_JPEG, oversized));

		this.client.post()
				.uri("/api/reports/{id}/photos", reportIdFor(incident.id()))
				.header("Authorization", bearer(citizen))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(oversizedMultipart)
				.exchange()
				.expectStatus()
				.isBadRequest()
				.expectBody()
				.jsonPath("$.message").isEqualTo("Cada fotografía puede ocupar como máximo 5 MB.");
	}

	@Test
	void rejectsMoreThanThreePhotosPerReport() {
		AuthResponse citizen = newCitizen(this.client);
		IncidentResponse incident = createIncident(citizen);

		MultiValueMap<String, Object> fourPhotos = new LinkedMultiValueMap<>();
		for (int i = 0; i < 4; i++) {
			fourPhotos.add("photos", filePart("foto-" + i + ".jpg", MediaType.IMAGE_JPEG, SAMPLE_JPEG));
		}

		this.client.post()
				.uri("/api/reports/{id}/photos", reportIdFor(incident.id()))
				.header("Authorization", bearer(citizen))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(fourPhotos)
				.exchange()
				.expectStatus()
				.isBadRequest()
				.expectBody()
				.jsonPath("$.message").isEqualTo("No se pueden adjuntar más de 3 fotografías a un reporte.");
	}

	@Test
	void enforcesThreePhotoLimitUnderConcurrentUploads() throws Exception {
		AuthResponse citizen = newCitizen(this.client);
		IncidentResponse incident = createIncident(citizen);

		int threadCount = 5;
		ExecutorService pool = Executors.newFixedThreadPool(threadCount);
		CountDownLatch ready = new CountDownLatch(threadCount);
		CountDownLatch start = new CountDownLatch(1);
		List<Callable<Integer>> tasks = new ArrayList<>(threadCount);

		for (int i = 0; i < threadCount; i++) {
			int index = i;
			tasks.add(() -> {
				MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
				multipart.add("photos", filePart("concurrent-" + index + ".jpg", MediaType.IMAGE_JPEG, SAMPLE_JPEG));
				ready.countDown();
				start.await(5, TimeUnit.SECONDS);
				return this.client.post()
						.uri("/api/reports/{id}/photos", reportIdFor(incident.id()))
						.header("Authorization", bearer(citizen))
						.contentType(MediaType.MULTIPART_FORM_DATA)
						.body(multipart)
						.exchange()
						.returnResult()
						.getStatus()
						.value();
			});
		}

		try {
			List<Future<Integer>> futures = new ArrayList<>(threadCount);
			for (Callable<Integer> task : tasks) {
				futures.add(pool.submit(task));
			}
			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			start.countDown();

			List<Integer> statuses = new ArrayList<>(threadCount);
			for (Future<Integer> future : futures) {
				statuses.add(future.get(10, TimeUnit.SECONDS));
			}

			assertThat(statuses).containsExactlyInAnyOrder(201, 201, 201, 400, 400);
		}
		finally {
			pool.shutdownNow();
		}

		IncidentResponse detail = this.client.get()
				.uri("/api/incidents/{id}", incident.id())
				.header("Authorization", bearer(citizen))
				.exchange()
				.expectStatus()
				.isOk()
				.expectBody(IncidentResponse.class)
				.returnResult()
				.getResponseBody();

		assertThat(detail).isNotNull();
		assertThat(detail.photos()).hasSize(3);
		// The clean-up deletes the uploads that lost the race once their grace period ends.
		this.jdbc.update("UPDATE \"UnconfirmedPhoto\" SET delete_after = now()");
		this.cleaner.deleteDue();
		assertThat(storedFiles(incident.id())).hasSize(3);
	}

	@Test
	void technicianCanAttachResolutionPhoto() {
		LifecycleDriver flow = new LifecycleDriver(this.client);
		UUID incidentId = flow.inProgress();

		MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
		multipart.add("photos", filePart("reparacion.jpg", MediaType.IMAGE_JPEG, SAMPLE_JPEG));

		this.client.post()
				.uri("/api/incidents/{id}/photos", incidentId)
				.header("Authorization", bearer(flow.technician))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(multipart)
				.exchange()
				.expectStatus().isCreated()
				.expectBody()
				.jsonPath("$[0].contentType").isEqualTo("image/jpeg");

		flow.get(incidentId, flow.technician)
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.status").isEqualTo("IN_PROGRESS")
			.jsonPath("$.photos.length()").isEqualTo(1);
	}

	@Test
	void technicianCannotAttachPhotosToAnIncidentAssignedToSomeoneElse() {
		LifecycleDriver flow = new LifecycleDriver(this.client);
		UUID incidentId = flow.inProgress();
		AuthResponse otherTechnician = login(this.client, TECHNICIAN_2_EMAIL);

		MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
		multipart.add("photos", filePart("reparacion.jpg", MediaType.IMAGE_JPEG, SAMPLE_JPEG));

		this.client.post()
				.uri("/api/incidents/{id}/photos", incidentId)
				.header("Authorization", bearer(otherTechnician))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(multipart)
				.exchange()
				.expectStatus().isForbidden();
	}

	@Test
	void forbidsOtherCitizensAndOperatorsFromUploadingPhotos() {
		AuthResponse reporter = newCitizen(this.client);
		AuthResponse otherCitizen = newCitizen(this.client);
		AuthResponse operator = login(this.client, OPERATOR_EMAIL);
		IncidentResponse incident = createIncident(reporter);

		for (AuthResponse unauthorized : List.of(otherCitizen, operator)) {
			MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
			multipart.add("photos", filePart("foto.jpg", MediaType.IMAGE_JPEG, SAMPLE_JPEG));

			this.client.post()
					.uri("/api/incidents/{id}/photos", incident.id())
					.header("Authorization", bearer(unauthorized))
					.contentType(MediaType.MULTIPART_FORM_DATA)
					.body(multipart)
					.exchange()
					.expectStatus()
					.isForbidden()
					.expectBody()
					.jsonPath("$.message").isEqualTo("No tienes permiso para hacer esto.");
		}
	}

	@Test
	void fileSystemPhotoStoragePreventsPathTraversal(@TempDir Path tempDir) {
		FileSystemPhotoStorage storage = new FileSystemPhotoStorage(tempDir);
		storage.store("incidents/10/sample", SAMPLE_JPEG, "image/jpeg", Duration.ofSeconds(1));

		assertThat(tempDir.resolve("incidents/10/sample")).hasBinaryContent(SAMPLE_JPEG);
		assertThatThrownBy(() -> storage.store("../outside", SAMPLE_JPEG, "image/jpeg", Duration.ofSeconds(1)))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private List<Path> storedFiles(UUID incidentId) {
		try (Stream<Path> files = Files.list(this.photosDirectory.resolve("incidents/" + incidentId))) {
			return files.toList();
		}
		catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	private IncidentResponse createIncident(AuthResponse citizen) {
		es.uma.urbanpulse.report.api.ReportResponse report = this.client.post()
				.uri("/api/reports")
				.header("Authorization", bearer(citizen))
				.body(Map.of(
						"title", "Farola fundida",
						"description", "La farola lleva varias noches sin encenderse.",
						"latitude", 36.7196,
						"longitude", -4.4216))
				.exchange()
				.expectStatus()
				.isCreated()
				.expectBody(es.uma.urbanpulse.report.api.ReportResponse.class)
				.returnResult()
				.getResponseBody();
		assertThat(report).isNotNull();
		this.reportIdsByIncident.put(report.incidentId(), report.id());
		return this.client.get().uri("/api/incidents/{id}", report.incidentId())
			.header("Authorization", bearer(citizen)).exchange().expectStatus().isOk()
			.expectBody(IncidentResponse.class).returnResult().getResponseBody();
	}

	private UUID reportIdFor(UUID incidentId) {
		return this.reportIdsByIncident.get(incidentId);
	}

	private static HttpEntity<ByteArrayResource> filePart(String filename, MediaType contentType, byte[] bytes) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(contentType);
		ByteArrayResource resource = new ByteArrayResource(bytes) {
			@Override
			public String getFilename() {
				return filename;
			}
		};
		return new HttpEntity<>(resource, headers);
	}

}
