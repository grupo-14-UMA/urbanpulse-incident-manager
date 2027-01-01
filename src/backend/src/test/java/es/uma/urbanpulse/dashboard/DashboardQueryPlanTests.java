package es.uma.urbanpulse.dashboard;

import static es.uma.urbanpulse.TestAccounts.OPERATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.RedisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;

/** The queries that the endpoint sends use their indexes, according to the usage that PostgreSQL counts. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import({ PostgisContainerConfiguration.class, RedisContainerConfiguration.class })
class DashboardQueryPlanTests {

	private static final Duration STATISTICS_DELAY = Duration.ofSeconds(15);

	@Autowired
	private RestTestClient client;

	@Autowired
	private JdbcTemplate jdbc;

	/** 20,000 incidents over the last 200 days, half of them resolved. The technician has 5 %. */
	@BeforeEach
	void syntheticIncidents() {
		this.jdbc.execute("TRUNCATE \"Attachment\", \"StatusChange\", \"Report\", \"Incident\"");
		UUID technicianId = login(this.client, TECHNICIAN_EMAIL).user().id();
		this.jdbc.update("""
				INSERT INTO "Incident" (id, title, location, status_id, category_id, assignee_id, created_at,
					updated_at, resolved_at)
				SELECT gen_random_uuid(), 'plan-' || n, ST_SetSRID(ST_MakePoint(-4.42, 36.72), 4326),
					CASE WHEN n % 2 = 0 THEN 6 ELSE 1 END, n % 6 + 1, CASE WHEN n % 20 < 2 THEN ?::uuid END,
					now() - n * interval '864 seconds', now(),
					CASE WHEN n % 2 = 0 THEN now() - n * interval '432 seconds' END
				FROM generate_series(1, 20000) n
				""", technicianId);
		this.jdbc.execute("VACUUM ANALYZE \"Incident\"");
	}

	@Test
	void aPeriodOfEveryIncidentUsesTheIndexesByDate() {
		assertUses(OPERATOR_EMAIL, "idx_incident_created_at_id", "idx_incident_resolved_at");
	}

	@Test
	void aTechnicianUsesTheIndexesByAssignee() {
		assertUses(TECHNICIAN_EMAIL, "idx_incident_assignee_created_at_id", "idx_incident_assignee_resolved_at");
	}

	private void assertUses(String email, String... indexes) {
		AuthResponse caller = login(this.client, email);
		long[] before = new long[indexes.length];
		for (int i = 0; i < indexes.length; i++) {
			before[i] = scans(indexes[i]);
		}

		this.client.get()
			.uri("/api/dashboard/indicators?createdAfter=" + Instant.now().minus(Duration.ofDays(10)))
			.header("Authorization", bearer(caller))
			.exchange()
			.expectStatus()
			.isOk();

		for (int i = 0; i < indexes.length; i++) {
			assertThat(awaitMoreScans(indexes[i], before[i])).as("scans of " + indexes[i]).isGreaterThan(before[i]);
		}
	}

	/** Each connection publishes its statistics with some delay. */
	private long awaitMoreScans(String index, long before) {
		Instant deadline = Instant.now().plus(STATISTICS_DELAY);
		long scans = scans(index);
		while (scans <= before && Instant.now().isBefore(deadline)) {
			this.jdbc.queryForObject("SELECT 1 FROM pg_sleep(0.2)", Integer.class);
			scans = scans(index);
		}
		return scans;
	}

	private long scans(String index) {
		return this.jdbc.queryForObject("SELECT idx_scan FROM pg_stat_user_indexes WHERE indexrelname = ?",
				Long.class, index);
	}

}
