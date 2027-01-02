package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.jayway.jsonpath.JsonPath;

import es.uma.urbanpulse.LogLines;
import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.report.ReportDriver.Sent;

/** Requests that arrive at once: no report is lost or repeated, and the count matches the reports. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ReportConcurrencyTests {

	@Autowired
	private RestTestClient client;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TransactionTemplate transaction;

	private ReportDriver reports;
	private AuthResponse ana;
	private UUID incidentId;

	@BeforeEach
	void newIncident() {
		this.reports = new ReportDriver(this.client);
		this.ana = newCitizen(this.client);
		this.incidentId = this.reports.submitted(this.ana, this.reports.draft("Bache")).incidentId();
	}

	@Test
	void everyCitizenWhoJoinsAtOnceIsCounted() throws Exception {
		List<Callable<Integer>> joins = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			AuthResponse citizen = newCitizen(this.client);
			joins.add(() -> status(this.reports.submit(citizen, this.reports.joining(this.incidentId, "Otro"))));
		}

		assertThat(atOnce(joins)).containsOnly(201);
		assertCount(9);
	}

	@RepeatedTest(5)
	void theSameCitizenJoinsOnlyOnce() throws Exception {
		AuthResponse luis = newCitizen(this.client);
		Callable<Integer> join = () -> status(
				this.reports.submit(luis, this.reports.joining(this.incidentId, "Otro")));

		assertThat(atOnce(List.of(join, join))).containsExactlyInAnyOrder(201, 409);
		assertCount(2);
	}

	@RepeatedTest(5)
	void simultaneousRetriesOfAJoinCreateOneReport() throws Exception {
		AuthResponse luis = newCitizen(this.client);
		Map<String, Object> draft = this.reports.joining(this.incidentId, "Otro");
		draft.put("id", UUID.randomUUID());
		Callable<Integer> join = () -> status(this.reports.submit(luis, draft));

		assertThat(atOnce(List.of(join, join))).containsExactlyInAnyOrder(200, 201);
		assertCount(2);
	}

	@RepeatedTest(5)
	void simultaneousRetriesOfANewReportCreateOneIncident() throws Exception {
		Map<String, Object> draft = this.reports.draft("Farola fundida");
		draft.put("id", UUID.randomUUID());
		AuthResponse luis = newCitizen(this.client);
		Callable<Integer> submit = () -> status(this.reports.submit(luis, draft));

		assertThat(atOnce(List.of(submit, submit))).containsExactlyInAnyOrder(200, 201);
		this.reports.get(luis, "/api/incidents").expectBody().jsonPath("$.incidents.length()").isEqualTo(1);
	}

	/** Whoever wins, the report is either in the incident or answered with a 409, and the operator never fails. */
	@RepeatedTest(5)
	void joiningWhileTheIncidentClosesEitherEntersOrIsAConflict() throws Exception {
		AuthResponse luis = newCitizen(this.client);

		List<Integer> statuses = atOnce(List.of(
				() -> status(this.reports.submit(luis, this.reports.joining(this.incidentId, "Otro"))),
				() -> status(this.client.post().uri("/api/incidents/{id}/reject", this.incidentId)
					.header("Authorization", bearer(this.reports.operator))
					.body(Map.of("reason", "No procede.")).exchange())));

		assertThat(statuses.get(1)).isEqualTo(200);
		assertThat(statuses.get(0)).isIn(201, 409);
		assertCount(statuses.get(0) == 201 ? 2 : 1);
	}

	/** The incident closes in a transaction that is still open when the citizen joins. */
	@Test
	void joiningWaitsForAChangeInProgressAndSeesIt() throws Exception {
		AuthResponse luis = newCitizen(this.client);
		try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
			Future<Integer> join = this.transaction.execute(status -> {
				this.jdbc.update("UPDATE \"Incident\" SET status_id = 3 WHERE id = ?", this.incidentId);
				Future<Integer> pending = pool.submit(() -> status(
						this.reports.submit(luis, this.reports.joining(this.incidentId, "Otro"))));
				waitUntilBlocked(1);
				return pending;
			});
			assertThat(join.get(10, TimeUnit.SECONDS)).isEqualTo(409);
		}
		assertCount(1);
	}

	@Test
	void reportsThatJoinDoNotMakeTheOperatorsChangeFail() throws Exception {
		List<Callable<Integer>> requests = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			AuthResponse citizen = newCitizen(this.client);
			requests.add(() -> status(this.reports.submit(citizen, this.reports.joining(this.incidentId, "Otro"))));
		}
		requests.add(() -> status(this.client.post().uri("/api/incidents/{id}/validate", this.incidentId)
			.header("Authorization", bearer(this.reports.operator)).body(Map.of()).exchange()));

		List<Integer> statuses = atOnce(requests);

		assertThat(statuses).last().isEqualTo(200);
		assertThat(statuses.subList(0, 6)).containsOnly(201);
		assertCount(7);
	}

	/** Each one merges into the other: without a single order of locks, they would wait for each other. */
	@RepeatedTest(10)
	void oppositeMergesEndWithOneWinner() throws Exception {
		Sent other = this.reports.submitted(newCitizen(this.client), this.reports.draft("Agujero"));

		List<Integer> statuses = atOnce(List.of(
				() -> status(this.reports.merge(this.incidentId, other.incidentId())),
				() -> status(this.reports.merge(other.incidentId(), this.incidentId))));

		assertThat(statuses).containsExactlyInAnyOrder(200, 409);
		boolean intoOther = statuses.get(0) == 200;
		assertCount(intoOther ? other.incidentId() : this.incidentId, 2);
		assertCount(intoOther ? this.incidentId : other.incidentId(), 0);
	}

	/** Three incidents in a ring while citizens join them: every accepted report is in exactly one incident. */
	@RepeatedTest(5)
	void simultaneousMergesAndJoinsLoseNoReport() throws Exception {
		List<UUID> ring = List.of(this.incidentId,
				this.reports.submitted(newCitizen(this.client), this.reports.draft("Agujero")).incidentId(),
				this.reports.submitted(newCitizen(this.client), this.reports.draft("Socavón")).incidentId());
		List<Callable<Integer>> requests = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			UUID source = ring.get(i);
			UUID target = ring.get((i + 1) % 3);
			AuthResponse citizen = newCitizen(this.client);
			requests.add(() -> status(this.reports.merge(source, target)));
			requests.add(() -> status(this.reports.submit(citizen, this.reports.joining(source, "Otro"))));
		}

		List<Integer> statuses = atOnce(requests);

		assertThat(statuses).containsOnlyElementsOf(List.of(200, 201, 409)).contains(200);
		int accepted = 3 + Collections.frequency(statuses, 201);
		Set<UUID> found = new HashSet<>();
		for (UUID id : ring) {
			List<UUID> reportIds = this.reports.reportIdsOf(id);
			assertThat(this.reports.reportCount(id)).isEqualTo(reportIds.size());
			found.addAll(reportIds);
		}
		assertThat(found).hasSize(accepted);
	}

	@RepeatedTest(5)
	void twoSplitsOfAnIncidentWithTwoReportsLeaveOneInIt() throws Exception {
		UUID first = this.reports.reportIdsOf(this.incidentId).getFirst();
		UUID second = this.reports.submitted(newCitizen(this.client), this.reports.joining(this.incidentId, "Otro")).id();

		assertThat(atOnce(List.of(
				() -> status(this.reports.split(first)),
				() -> status(this.reports.split(second))))).containsExactlyInAnyOrder(201, 409);

		assertCount(1);
	}

	@RepeatedTest(5)
	void theSameReportIsSplitOnlyOnce() throws Exception {
		UUID first = this.reports.reportIdsOf(this.incidentId).getFirst();
		this.reports.submitted(newCitizen(this.client), this.reports.joining(this.incidentId, "Otro"));
		this.reports.submitted(newCitizen(this.client), this.reports.joining(this.incidentId, "Otro más"));
		Callable<Integer> split = () -> status(this.reports.split(first));

		assertThat(atOnce(List.of(split, split))).containsExactlyInAnyOrder(201, 409);

		assertCount(2);
	}

	/** Both requests are waiting for the report at the same moment, whichever arrives first. */
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void aPhotoUploadedDuringAMergeEndsWithItsReport(boolean photoFirst, CapturedOutput output) throws Exception {
		UUID target = this.reports.submitted(newCitizen(this.client), this.reports.draft("Agujero")).incidentId();
		UUID reportId = this.reports.reportIdsOf(this.incidentId).getFirst();

		assertThat(whileUploadingAPhoto(reportId, photoFirst,
				() -> status(this.reports.merge(this.incidentId, target)))).isEqualTo(200);

		assertPhotoIsIn(target, reportId);
		// The log names the incident where the photo was stored, which is the source only if the photo came first.
		assertThat(LogLines.withMessage(output, "Incident photo stored"))
			.extracting(line -> line.path("incidentId").asString())
			.containsExactly((photoFirst ? this.incidentId : target).toString());
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void aPhotoUploadedDuringASplitEndsWithItsReport(boolean photoFirst) throws Exception {
		UUID reportId = this.reports.reportIdsOf(this.incidentId).getFirst();
		this.reports.submitted(newCitizen(this.client), this.reports.joining(this.incidentId, "Otro"));

		assertThat(whileUploadingAPhoto(reportId, photoFirst,
				() -> status(this.reports.split(reportId)))).isEqualTo(201);

		UUID created = UUID.fromString(
				JsonPath.read(this.reports.json(this.ana, "/api/reports/{id}", reportId), "$.incidentId"));
		assertThat(created).isNotEqualTo(this.incidentId);
		assertPhotoIsIn(created, reportId);
	}

	/** Holds the report until the upload and the change wait for it, in the given order. */
	private int whileUploadingAPhoto(UUID reportId, boolean photoFirst, Callable<Integer> change) throws Exception {
		Callable<Integer> upload = () -> status(this.reports.uploadPhoto(this.ana, reportId));
		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			List<Future<Integer>> pending = this.transaction.execute(status -> {
				this.jdbc.queryForList("SELECT 1 FROM \"Report\" WHERE id = ? FOR UPDATE", reportId);
				Future<Integer> first = pool.submit(photoFirst ? upload : change);
				waitUntilBlocked(1);
				Future<Integer> second = pool.submit(photoFirst ? change : upload);
				waitUntilBlocked(2);
				return photoFirst ? List.of(first, second) : List.of(second, first);
			});
			assertThat(pending.get(0).get(10, TimeUnit.SECONDS)).isEqualTo(201);
			return pending.get(1).get(10, TimeUnit.SECONDS);
		}
	}

	private void assertPhotoIsIn(UUID incidentId, UUID reportId) {
		String report = this.reports.json(this.ana, "/api/reports/{id}", reportId);
		assertThat(JsonPath.<List<String>>read(report, "$.photos[*].url")).singleElement().asString()
			.startsWith("/api/incidents/" + incidentId + "/");
		String incident = this.reports.json(this.reports.operator, "/api/incidents/{id}", incidentId);
		assertThat(JsonPath.<List<String>>read(incident, "$.photos[*].id")).hasSize(1);
	}

	private void waitUntilBlocked(int requests) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (this.jdbc.queryForObject("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted", Integer.class)
				< requests) {
			assertThat(System.nanoTime()).as("the requests never waited").isLessThan(deadline);
			Thread.onSpinWait();
		}
	}

	private void assertCount(int expected) {
		assertCount(this.incidentId, expected);
	}

	private void assertCount(UUID id, int expected) {
		assertThat(this.reports.reportCount(id)).isEqualTo(expected);
		assertThat(this.reports.reportIdsOf(id)).hasSize(expected);
	}

	private static int status(RestTestClient.ResponseSpec response) {
		return response.returnResult().getStatus().value();
	}

	private static List<Integer> atOnce(List<Callable<Integer>> requests) throws Exception {
		CyclicBarrier start = new CyclicBarrier(requests.size());
		try (ExecutorService pool = Executors.newFixedThreadPool(requests.size())) {
			List<Future<Integer>> futures = requests.stream().map(request -> pool.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				return request.call();
			})).toList();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> future : futures) {
				statuses.add(future.get(20, TimeUnit.SECONDS));
			}
			return statuses;
		}
	}

}
