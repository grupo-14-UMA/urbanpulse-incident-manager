package es.uma.urbanpulse.report;

import static es.uma.urbanpulse.TestAccounts.OPERATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.jayway.jsonpath.JsonPath;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.incident.IncidentSqlCaptureInspector;

/** The SQL that the endpoints send uses its index, also with a citizen or an incident with many reports. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
		"spring.jpa.properties.hibernate.session_factory.statement_inspector="
				+ "es.uma.urbanpulse.incident.IncidentSqlCaptureInspector" })
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class ReportQueryPlanTests {

	private static final Logger LOGGER = LoggerFactory.getLogger(ReportQueryPlanTests.class);

	@Autowired
	private RestTestClient client;

	@Autowired
	private JdbcTemplate jdbc;

	private AuthResponse citizen;
	private UUID citizenId;
	private UUID popularIncident;

	/** 20,000 open and closed incidents over the city. The citizen reported 2 % and one of them has 2,000 reports. */
	@BeforeEach
	void syntheticReports() {
		this.jdbc.execute("TRUNCATE \"Attachment\", \"StatusChange\", \"Report\", \"Incident\"");
		this.citizen = newCitizen(this.client);
		this.citizenId = this.citizen.user().id();
		this.jdbc.update("""
				INSERT INTO "User" (id, name, email, password_hash, role_id)
				SELECT gen_random_uuid(), 'Plan', 'plan-' || n || '@urbanpulse.test', '', 1 FROM generate_series(1, 20) n
				ON CONFLICT (email) DO NOTHING
				""");
		this.jdbc.update("""
				INSERT INTO "Incident" (id, title, location, status_id, created_at, updated_at)
				SELECT gen_random_uuid(), 'plan-' || n,
					ST_SetSRID(ST_MakePoint(-4.55 + (n % 200) * 0.0015, 36.60 + (n / 200) * 0.003), 4326),
					(n % 6) + 1, now() - n * interval '1 second', now()
				FROM generate_series(1, 20000) n
				""");
		this.jdbc.update("""
				INSERT INTO "Report" (id, incident_id, reporter_id, title, description, location, created_at)
				SELECT gen_random_uuid(), id, CASE WHEN number % 50 = 0 THEN ? ELSE others[number % 20 + 1] END,
					title, 'Descripción', location, created_at
				FROM (SELECT *, substr(title, 6)::integer AS number FROM "Incident") incident,
					(SELECT array_agg(id) AS others FROM "User" WHERE email LIKE 'plan-%') citizens
				""", this.citizenId);
		this.popularIncident = this.jdbc.queryForObject("SELECT id FROM \"Incident\" LIMIT 1", UUID.class);
		this.jdbc.update("""
				INSERT INTO "Report" (id, incident_id, reporter_id, title, description, location, created_at)
				SELECT gen_random_uuid(), id, (SELECT id FROM "User" WHERE email = 'plan-1@urbanpulse.test'), title,
					'Descripción', location, now() + n * interval '1 second'
				FROM "Incident", generate_series(1, 2000) n WHERE id = ?
				""", this.popularIncident);
		this.jdbc.execute("ANALYZE \"Incident\"");
		this.jdbc.execute("ANALYZE \"Report\"");
		IncidentSqlCaptureInspector.clear();
	}

	@Test
	void theReportsOfACitizenUseTheirIndexWithoutSorting() {
		get(this.citizen, "/api/reports/mine?page=10&size=20");

		assertThat(plan(IncidentSqlCaptureInspector.lastOrderedReportSelect(), this.citizenId, 200, 21))
			.contains("idx_report_reporter_created_at_id")
			.doesNotContain("Sort", "Seq Scan on \"Report\"", "Seq Scan on \"Incident\"");
	}

	@Test
	void everyPageOfTheReportsOfAnIncidentUsesTheirIndexWithoutSorting() {
		AuthResponse operator = login(this.client, OPERATOR_EMAIL);
		String uri = "/api/incidents/" + this.popularIncident + "/reports?size=20";
		String firstPage = get(operator, uri);

		assertThat(plan(IncidentSqlCaptureInspector.lastOrderedReportSelect(), this.popularIncident, 21))
			.contains("idx_report_incident_created_at_id").doesNotContain("Sort", "Seq Scan on \"Report\"");

		get(operator, uri + "&cursor=" + JsonPath.read(firstPage, "$.nextCursor"));
		Timestamp createdAt = this.jdbc.queryForObject(
				"SELECT max(created_at) - interval '1500 seconds' FROM \"Report\"", Timestamp.class);
		assertThat(plan(IncidentSqlCaptureInspector.lastOrderedReportSelect(), this.popularIncident, createdAt,
				UUID.randomUUID(), 21))
			.contains("idx_report_incident_created_at_id").doesNotContain("Sort", "Rows Removed by Filter");
	}

	@Test
	void theNearbyIncidentsUseTheOpenLocationIndex() {
		get(this.citizen, "/api/incidents/nearby?latitude=36.72&longitude=-4.42");

		assertThat(plan(IncidentSqlCaptureInspector.lastMapSelect(), this.citizenId, -4.42, 36.72,
				-4.4223, 36.7181, -4.4177, 36.7219, -4.42, 36.72, 200, 10))
			.contains("idx_incident_location_open_gist").doesNotContain("Seq Scan on \"Incident\"");
	}

	/**
	 * With few reports, walking the incidents by date until they fill a page would read the whole table. The plan
	 * is generic, the one PostgreSQL may reuse for every citizen without knowing how many reports each has.
	 */
	@Test
	void theIncidentListOfACitizenWithOneOldReportStartsFromTheirReports() {
		AuthResponse newcomer = newCitizen(this.client);
		this.jdbc.update("""
				INSERT INTO "Report" (id, incident_id, reporter_id, title, description, location, created_at)
				SELECT gen_random_uuid(), id, ?, title, 'Descripción', location, now()
				FROM "Incident" ORDER BY created_at LIMIT 1
				""", newcomer.user().id());

		get(newcomer, "/api/incidents?size=20");

		assertThat(genericPlan(IncidentSqlCaptureInspector.lastOrderedIncidentSelect(), newcomer.user().id(), 21))
			.contains("idx_report_reporter_incident")
			.doesNotContain("idx_incident_created_at_id", "Seq Scan on \"Incident\"");
	}

	/** The incident has 6,000 photos of other citizens, and there are technician photos in every incident. */
	@Test
	void theDetailOfAPopularIncidentReadsOnlyThePhotosThatTheCitizenSees() {
		this.jdbc.update("""
				INSERT INTO "Report" (id, incident_id, reporter_id, title, description, location, created_at)
				SELECT gen_random_uuid(), id, ?, title, 'Descripción', location, now() FROM "Incident" WHERE id = ?
				""", this.citizenId, this.popularIncident);
		this.jdbc.update("""
				INSERT INTO "Attachment" (id, incident_id, report_id, storage_key, file_type, file_size, created_at)
				SELECT gen_random_uuid(), incident_id, id, id || '-' || n, 'image/jpeg', 1, now()
				FROM "Report", generate_series(1, 3) n WHERE incident_id = ?
				""", this.popularIncident);
		this.jdbc.update("""
				INSERT INTO "Attachment" (id, incident_id, storage_key, file_type, file_size, created_at)
				SELECT gen_random_uuid(), id, id::text, 'image/jpeg', 1, now() FROM "Incident"
				""");
		this.jdbc.execute("ANALYZE \"Report\"");
		this.jdbc.execute("ANALYZE \"Attachment\"");

		String detail = get(this.citizen, "/api/incidents/" + this.popularIncident);

		assertThat(JsonPath.<Integer>read(detail, "$.photos.length()")).isGreaterThanOrEqualTo(4);
		assertThat(IncidentSqlCaptureInspector.photoSelects()).isNotEmpty().allSatisfy(sql -> {
			Object[] parameters = sql.contains("reporter_id")
					? new Object[] { this.citizenId, this.popularIncident } : new Object[] { this.popularIncident };
			assertThat(plan(sql, parameters)).containsAnyOf("idx_attachment_report_id_id",
					"idx_attachment_technician_incident_id_id")
				.doesNotContain("Rows Removed by Filter", "Seq Scan");
		});
	}

	@Test
	void whetherACitizenReportedAPopularIncidentDoesNotReadAllItsReports() {
		assertThat(plan("SELECT id FROM \"Report\" WHERE reporter_id = ? AND incident_id = ? LIMIT 1", this.citizenId,
				this.popularIncident))
			.contains("idx_report_reporter_incident").doesNotContain("Rows Removed by Filter");
	}

	private String get(AuthResponse as, String uri) {
		return this.client.get().uri(uri).header("Authorization", bearer(as)).exchange()
			.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	private String genericPlan(String sql, UUID callerId, int limit) {
		return this.jdbc.execute((Statement statement) -> {
			statement.execute("SET plan_cache_mode = force_generic_plan");
			try {
				statement.execute("PREPARE citizen_list (uuid) AS "
						+ sql.replaceFirst("\\?", "\\$1").replaceFirst("\\?", String.valueOf(limit)));
				StringBuilder plan = new StringBuilder();
				try (ResultSet rows = statement.executeQuery(
						"EXPLAIN EXECUTE citizen_list ('%s')".formatted(callerId))) {
					while (rows.next()) {
						plan.append(rows.getString(1)).append('\n');
					}
				}
				return plan.toString();
			}
			finally {
				statement.execute("DEALLOCATE ALL");
				statement.execute("RESET plan_cache_mode");
			}
		});
	}

	private String plan(String sql, Object... parameters) {
		assertThat(sql).as("SQL generated by the endpoint").isNotBlank();
		String plan = String.join("\n", this.jdbc.query("EXPLAIN (ANALYZE, BUFFERS) " + sql,
				(row, number) -> row.getString(1), parameters));
		LOGGER.info("Plan:\n{}", plan);
		return plan;
	}

}
