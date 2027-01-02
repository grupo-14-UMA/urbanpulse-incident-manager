package es.uma.urbanpulse.audit.entry;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.uma.urbanpulse.audit.Containers;

/** Opt-in check of the plans of the indicators against 600,000 entries spread over six months. */
@Testcontainers
@EnabledIfSystemProperty(named = "urbanpulse.performance-tests", matches = "true")
class AuditIndicatorsQueryPlanTests {

	@Container
	static final PostgreSQLContainer postgres = Containers.postgres();

	/** With the owner of the table, the only one that can analyze it. */
	static JdbcClient jdbc;

	@BeforeAll
	static void load() {
		DriverManagerDataSource owner = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword());
		Flyway.configure().dataSource(owner).placeholders(Map.of("audit-db-user", "audit_service")).load().migrate();
		jdbc = JdbcClient.create(owner);
		jdbc.sql("""
				SELECT create_audit_partition(month::date)
				FROM generate_series('2025-12-01'::date, '2026-05-01', '1 month') AS month
				""").query().listOfRows();
		// One of every four entries is a status change.
		jdbc.sql("""
				INSERT INTO audit_entry (id, event_id, type, incident_id, actor_role, occurred_at, before, after)
				SELECT gen_random_uuid(), gen_random_uuid(),
				    CASE n % 4 WHEN 0 THEN 'IncidentStatusChanged' WHEN 1 THEN 'ReportSubmitted'
				        WHEN 2 THEN 'PhotoAttached' ELSE 'IncidentAssigned' END,
				    md5((n / 4)::text)::uuid, 'OPERATOR',
				    '2025-12-01T00:00:00Z'::timestamptz + n * (interval '180 days' / 600000),
				    '{"status": "REPORTED"}', '{"status": "VALIDATED", "newIncident": true}'
				FROM generate_series(0, 599999) AS n
				""").update();
		jdbc.sql("ANALYZE audit_entry").update();
	}

	@Test
	void aShortPeriodUsesTheIndexesOfItsPartition() {
		Instant start = Instant.parse("2026-03-09T23:00:00Z");
		Instant end = Instant.parse("2026-03-10T23:00:00Z");

		assertThat(plan(AuditIndicatorsRepository.CHANGE_COUNTS, start, end))
				.contains("audit_entry_202603_occurred_at_id_idx").doesNotContain("Seq Scan");
		assertThat(plan(AuditIndicatorsRepository.AVERAGE_TIMES, start, end))
				.contains("audit_entry_202603_type_occurred_at_idx").doesNotContain("Seq Scan");
	}

	/** Whole months are read in sequence, since almost all their rows count. */
	@Test
	void theLongestPeriodOnlyReadsItsPartitions() {
		Instant start = Instant.parse("2026-02-28T23:00:00Z");
		Instant end = Instant.parse("2026-05-29T22:00:00Z");

		for (String sql : new String[] { AuditIndicatorsRepository.CHANGE_COUNTS, AuditIndicatorsRepository.AVERAGE_TIMES }) {
			assertThat(plan(sql, start, end))
					.contains("audit_entry_202602", "audit_entry_202603", "audit_entry_202604", "audit_entry_202605")
					.doesNotContain("audit_entry_202512", "audit_entry_202601", "audit_entry_202606");
		}
	}

	private static String plan(String sql, Instant start, Instant end) {
		String plan = String.join("\n", jdbc.sql("EXPLAIN (ANALYZE, BUFFERS) " + sql)
				.param("start", Timestamp.from(start))
				.param("end", Timestamp.from(end))
				.query(String.class).list());
		System.out.println(plan);
		return plan;
	}

}
