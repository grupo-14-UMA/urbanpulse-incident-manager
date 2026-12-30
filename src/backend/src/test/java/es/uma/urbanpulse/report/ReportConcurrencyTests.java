package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;

/** Requests that arrive at once: no report is lost or repeated, and the count matches the reports. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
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
				waitUntilSomeoneIsBlocked();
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

	private void waitUntilSomeoneIsBlocked() {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (this.jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) == 0) {
			assertThat(System.nanoTime()).as("the join never waited for the incident").isLessThan(deadline);
			Thread.onSpinWait();
		}
	}

	private void assertCount(int expected) {
		assertThat(this.reports.reportCount(this.incidentId)).isEqualTo(expected);
		this.reports.get(this.reports.operator, "/api/incidents/{id}/reports", this.incidentId)
			.expectBody().jsonPath("$.reports.length()").isEqualTo(expected);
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
