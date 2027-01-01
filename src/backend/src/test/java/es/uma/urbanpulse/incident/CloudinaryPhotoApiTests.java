package es.uma.urbanpulse.incident;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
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
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;

import com.zaxxer.hikari.HikariDataSource;

import es.uma.urbanpulse.LogLines;
import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;

/** The photos against a simulated Cloudinary, with the real retry and circuit breaker configuration and shorter times. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
		"urbanpulse.storage.provider=cloudinary",
		"urbanpulse.storage.attempt-timeout=1500ms",
		"urbanpulse.storage.upload-time-limit=4s",
		"resilience4j.circuitbreaker.instances.photoStorage.wait-duration-in-open-state=1s" })
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class CloudinaryPhotoApiTests {

	private static final String UNAVAILABLE =
			"El servicio de fotografías no está disponible. Inténtalo de nuevo en unos minutos.";
	private static final byte[] JPEG = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00 };
	private static final FakeCloudinary CLOUDINARY = new FakeCloudinary();

	@Autowired
	private RestTestClient client;

	@Autowired
	private CircuitBreakerRegistry circuitBreakers;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private HikariDataSource dataSource;

	@Autowired
	private MeterRegistry meters;

	@Autowired
	private UnconfirmedPhotoCleaner cleaner;

	private AuthResponse citizen;
	private UUID incidentId;
	private UUID reportId;

	@DynamicPropertySource
	static void cloudinary(DynamicPropertyRegistry registry) {
		registry.add("urbanpulse.storage.cloudinary-url", CLOUDINARY::url);
	}

	@AfterAll
	static void stopCloudinary() {
		CLOUDINARY.stop();
	}

	@BeforeEach
	void createIncident() {
		CLOUDINARY.reset();
		breaker().reset();
		this.jdbc.update("DELETE FROM \"UnconfirmedPhoto\"");
		this.citizen = newCitizen(this.client);
		es.uma.urbanpulse.report.api.ReportResponse created = this.client.post().uri("/api/reports")
				.header("Authorization", bearer(this.citizen))
				.body(Map.of("title", "Farola fundida", "description", "No se enciende.",
						"latitude", 36.7196, "longitude", -4.4216))
				.exchange().expectStatus().isCreated()
				.expectBody(es.uma.urbanpulse.report.api.ReportResponse.class).returnResult().getResponseBody();
		this.incidentId = created.incidentId();
		this.reportId = created.id();
	}

	@Test
	void storesTheOriginalWithRestrictedAccessAndRedirectsToAnExpiringUrl(CapturedOutput output) {
		upload(1).expectStatus().isCreated();
		assertThat(unconfirmed()).isEmpty();

		FakeCloudinary.Call call = CLOUDINARY.calls("upload").getFirst();
		assertThat(call.field("type")).isEqualTo("authenticated");
		assertThat(call.field("public_id")).startsWith("incidents/" + this.incidentId + "/");
		assertThat(call.field("api_key")).isEqualTo("test-key");
		assertThat(call.field("signature")).isNotBlank();
		assertThat(call.body()).doesNotContain("test-secret");

		int callsBefore = CLOUDINARY.calls().size();
		AtomicReference<String> location = new AtomicReference<>();
		this.client.get().uri("/api/incidents/{id}/photos/{photoId}", this.incidentId, photoIds().getFirst())
				.header("Authorization", bearer(this.citizen))
				.exchange().expectStatus().isFound()
				.expectHeader().value("Location", location::set);

		Map<String, String> query = UriComponentsBuilder.fromUri(URI.create(location.get())).build()
				.getQueryParams().asSingleValueMap();
		assertThat(query).containsEntry("type", "authenticated").containsEntry("format", "jpg")
				.containsKeys("signature", "public_id");
		assertThat(Long.parseLong(query.get("expires_at")))
				.isBetween(Instant.now().getEpochSecond() + 290, Instant.now().getEpochSecond() + 301);
		assertThat(CLOUDINARY.calls()).hasSize(callsBefore);
		assertThat(output.getAll()).doesNotContain("test-secret").doesNotContain(query.get("signature"));
	}

	@Test
	void retriesATemporaryFailureOverTheSamePhoto() {
		AtomicInteger attempts = new AtomicInteger();
		CLOUDINARY.answerWith(call -> attempts.incrementAndGet() == 1 ? 429 : attempts.get() == 2 ? 503 : 200);

		upload(1).expectStatus().isCreated();

		assertThat(CLOUDINARY.calls("upload")).hasSize(3)
				.extracting(call -> call.field("public_id")).containsOnly(CLOUDINARY.calls().getFirst().field("public_id"));
		assertThat(photoIds()).hasSize(1);
	}

	@Test
	void givesUpAfterTwoRetriesAndLeavesTheIncidentIntact(CapturedOutput output) {
		CLOUDINARY.answerWith(call -> call.action().equals("upload") ? 500 : 200);
		double failuresBefore = uploads("http_500");

		expectUnavailable(upload(1));

		assertThat(CLOUDINARY.calls("upload")).hasSize(3);
		assertThat(photoIds()).isEmpty();
		assertThat(uploads("http_500")).isEqualTo(failuresBefore + 1);
		assertThat(LogLines.withMessage(output, "Request rejected")).filteredOn(line ->
				line.path("status").asInt() == 503 && line.path("reason").asString().equals("http_500")).hasSize(1);
	}

	@Test
	void doesNotRetryAnErrorThatWouldNotChange() {
		CLOUDINARY.answerWith(call -> 401);

		expectUnavailable(upload(1));

		assertThat(CLOUDINARY.calls()).hasSize(1);
		assertThat(photoIds()).isEmpty();
		assertThat(unconfirmed()).isEmpty();
	}

	@Test
	void answersWithinTheTimeLimitWhenCloudinaryHangsAndDiscardsThePhoto() {
		CLOUDINARY.answerWith(call -> {
			if (call.action().equals("upload")) {
				sleep(6000);
			}
			return 200;
		});
		long startedAt = System.nanoTime();

		expectUnavailable(upload(3));

		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofMillis(5000));
		assertThat(photoIds()).isEmpty();
		// Cloudinary may have stored it although it never answered.
		String key = CLOUDINARY.calls("upload").getFirst().field("public_id");
		cleanUpAfterTheGracePeriod();
		assertThat(deletedKeys()).contains(key);
	}

	@Test
	void opensTheCircuitAfterRepeatedFailuresAndRecoversByItself() {
		CLOUDINARY.answerWith(call -> call.action().equals("upload") ? 500 : 200);
		expectUnavailable(upload(1));
		expectUnavailable(upload(1));
		assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

		int uploadsBefore = CLOUDINARY.calls("upload").size();
		expectUnavailable(upload(1));
		assertThat(CLOUDINARY.calls("upload")).hasSize(uploadsBefore);

		CLOUDINARY.answerWith(call -> 200);
		sleep(1100);
		upload(1).expectStatus().isCreated();
		upload(1).expectStatus().isCreated();
		assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

	@Test
	void holdsNoConnectionAndNoLockWhileUploading() {
		AtomicInteger activeConnections = new AtomicInteger(-1);
		AtomicReference<Object> lockedRow = new AtomicReference<>();
		CLOUDINARY.answerWith(call -> {
			// Only the first call: later ones could count the connection of the query below.
			activeConnections.compareAndSet(-1, this.dataSource.getHikariPoolMXBean().getActiveConnections());
			// NOWAIT fails if another transaction holds the row.
			lockedRow.set(this.jdbc.queryForObject(
					"SELECT id FROM \"Incident\" WHERE id = ? FOR UPDATE NOWAIT", UUID.class, this.incidentId));
			return 200;
		});

		upload(1).expectStatus().isCreated();

		assertThat(activeConnections).hasValue(0);
		assertThat(lockedRow).hasValue(this.incidentId);
	}

	@Test
	void discardsEveryPhotoWhenOneOfThemFails() {
		AtomicInteger uploads = new AtomicInteger();
		CLOUDINARY.answerWith(call -> call.action().equals("upload") && uploads.incrementAndGet() == 2 ? 400 : 200);

		expectUnavailable(upload(2));

		assertThat(photoIds()).isEmpty();
		String storedKey = CLOUDINARY.calls("upload").getFirst().field("public_id");
		assertThat(unconfirmed()).containsExactly(storedKey);
		this.cleaner.deleteDue();
		assertThat(CLOUDINARY.calls("destroy")).as("before the grace period").isEmpty();
		cleanUpAfterTheGracePeriod();
		assertThat(deletedKeys()).containsExactly(storedKey);
		assertThat(unconfirmed()).isEmpty();
	}

	@Test
	void checksThePermissionAgainAfterUploadingAndDiscardsThePhoto() {
		LifecycleDriver flow = new LifecycleDriver(this.client);
		UUID assigned = flow.inProgress();
		CLOUDINARY.answerWith(call -> {
			this.jdbc.update("UPDATE \"Incident\" SET assignee_id = "
					+ "(SELECT id FROM \"User\" WHERE email = ?) WHERE id = ?",
					es.uma.urbanpulse.TestAccounts.TECHNICIAN_2_EMAIL, assigned);
			return 200;
		});

		upload(assigned, flow.technician, 1).expectStatus().isForbidden();

		cleanUpAfterTheGracePeriod();
		assertThat(deletedKeys()).hasSize(1);
		assertThat(this.jdbc.queryForObject("SELECT count(*) FROM \"Attachment\" WHERE incident_id = ?",
				Integer.class, assigned)).isZero();
	}

	@Test
	void repeatsTheDeletionUntilCloudinaryAcceptsIt(CapturedOutput output) {
		AtomicInteger uploads = new AtomicInteger();
		CLOUDINARY.answerWith(call ->
				call.action().equals("destroy") ? 500 : uploads.incrementAndGet() == 2 ? 400 : 200);
		expectUnavailable(upload(2));
		String storedKey = CLOUDINARY.calls("upload").getFirst().field("public_id");

		cleanUpAfterTheGracePeriod();
		assertThat(unconfirmed()).containsExactly(storedKey);
		assertThat(LogLines.withMessage(output, "Unconfirmed photo not deleted")).singleElement().satisfies(line -> {
			assertThat(LogLines.level(line)).isEqualTo("WARN");
			assertThat(line.path("storageKey").asString()).isEqualTo(storedKey);
		});
		this.cleaner.deleteDue();
		assertThat(deletedKeys()).as("waits before trying again").hasSize(1);

		CLOUDINARY.answerWith(call -> 200);
		cleanUpAfterTheGracePeriod();
		assertThat(deletedKeys()).containsExactly(storedKey, storedKey);
		assertThat(unconfirmed()).isEmpty();
	}

	@Test
	void knowsThePhotoBeforeSendingItInCaseTheBackendStops() {
		AtomicReference<List<String>> knownWhileUploading = new AtomicReference<>();
		CLOUDINARY.answerWith(call -> {
			// Another connection: it only sees what is already committed.
			knownWhileUploading.set(unconfirmed());
			return 200;
		});

		upload(1).expectStatus().isCreated();

		assertThat(knownWhileUploading.get())
				.containsExactly(CLOUDINARY.calls("upload").getFirst().field("public_id"));
	}

	@Test
	void savesNoPhotoWhoseDeletionHasStarted() {
		CLOUDINARY.answerWith(call -> {
			if (call.action().equals("upload")) {
				cleanUpAfterTheGracePeriod();
			}
			return 200;
		});

		expectUnavailable(upload(1));

		assertThat(photoIds()).isEmpty();
	}

	@Test
	void deletesInBoundedBatches() {
		this.jdbc.update("INSERT INTO \"UnconfirmedPhoto\" SELECT 'incidents/batch/' || n, 0, now() "
				+ "FROM generate_series(1, ?) n", UnconfirmedPhotoCleaner.BATCH_SIZE + 5);

		this.cleaner.deleteDue();
		assertThat(deletedKeys()).hasSize(UnconfirmedPhotoCleaner.BATCH_SIZE);
		this.cleaner.deleteDue();
		assertThat(deletedKeys()).hasSize(UnconfirmedPhotoCleaner.BATCH_SIZE + 5).doesNotHaveDuplicates();
		assertThat(unconfirmed()).isEmpty();
	}

	@Test
	void publishesTheRetryAndCircuitBreakerMetrics() {
		upload(1).expectStatus().isCreated();

		assertThat(uploads("stored")).isPositive();
		assertThat(this.meters.get("photos.upload.duration").timer().count()).isPositive();
		assertThat(this.meters.get("resilience4j.circuitbreaker.state").tag("name", "photoStorage")
				.tag("state", "closed").gauge().value()).isEqualTo(1);
		assertThat(this.meters.get("resilience4j.retry.calls").tag("name", "photoStorage").meters()).isNotEmpty();
	}

	private RestTestClient.ResponseSpec upload(int photos) {
		return upload("/api/reports/{id}/photos", this.reportId, this.citizen, photos);
	}

	private RestTestClient.ResponseSpec upload(UUID incident, AuthResponse account, int photos) {
		return upload("/api/incidents/{id}/photos", incident, account, photos);
	}

	private RestTestClient.ResponseSpec upload(String path, UUID target, AuthResponse account, int photos) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.IMAGE_JPEG);
		MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
		for (int i = 0; i < photos; i++) {
			multipart.add("photos", new HttpEntity<>(new ByteArrayResource(JPEG) {
				@Override
				public String getFilename() {
					return "foto.jpg";
				}
			}, headers));
		}
		return this.client.post().uri(path, target)
				.header("Authorization", bearer(account))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(multipart)
				.exchange();
	}

	private static void expectUnavailable(RestTestClient.ResponseSpec response) {
		response.expectStatus().isEqualTo(503).expectBody().jsonPath("$.message").isEqualTo(UNAVAILABLE);
	}

	private List<UUID> photoIds() {
		return this.jdbc.queryForList(
				"SELECT id FROM \"Attachment\" WHERE incident_id = ?", UUID.class, this.incidentId);
	}

	private List<String> unconfirmed() {
		return this.jdbc.queryForList("SELECT storage_key FROM \"UnconfirmedPhoto\"", String.class);
	}

	private void cleanUpAfterTheGracePeriod() {
		this.jdbc.update("UPDATE \"UnconfirmedPhoto\" SET delete_after = now()");
		this.cleaner.deleteDue();
	}

	private static List<String> deletedKeys() {
		return CLOUDINARY.calls("destroy").stream().map(call -> call.field("public_id")).toList();
	}

	private double uploads(String result) {
		return this.meters.counter("photos.upload", "result", result).count();
	}

	private CircuitBreaker breaker() {
		return this.circuitBreakers.circuitBreaker("photoStorage");
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

}
