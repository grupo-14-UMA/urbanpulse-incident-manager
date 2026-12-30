package es.uma.urbanpulse.incident;

import static es.uma.urbanpulse.TestAccounts.OPERATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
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
import es.uma.urbanpulse.incident.api.IncidentMapResponse;
import es.uma.urbanpulse.incident.api.IncidentResponse;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
		"spring.jpa.properties.hibernate.session_factory.statement_inspector="
				+ "es.uma.urbanpulse.incident.IncidentSqlCaptureInspector" })
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class IncidentMapQueryTests {

	private static final String MAP_BOUNDS =
			"/api/incidents/map?west=-4.45&south=36.68&east=-4.38&north=36.77";
	private static final String OPEN_LOCATION_INDEX = "idx_incident_location_open_gist";
	private static final int REPORTED_STATUS_ID = 1;
	private static final int VALIDATED_STATUS_ID = 2;
	private static final int REJECTED_STATUS_ID = 3;

	@Autowired
	private RestTestClient client;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private TransactionTemplate transaction;

	private String authorization;

	@BeforeEach
	void clearIncidents() {
		jdbcTemplate.execute("TRUNCATE \"Attachment\", \"StatusChange\", \"Report\", \"Incident\"");
		AuthResponse operator = login(this.client, OPERATOR_EMAIL);
		this.authorization = bearer(operator);
	}

	@Test
	void returnsOnlyVisibleOpenIncidents() {
		insertIncident("visible", -4.42, 36.72, REPORTED_STATUS_ID);
		insertIncident("outside", -4.50, 36.72, REPORTED_STATUS_ID);
		insertIncident("validated", -4.42, 36.72, VALIDATED_STATUS_ID);
		insertIncident("rejected", -4.42, 36.72, REJECTED_STATUS_ID);

		IncidentMapResponse response = loadMapResponse();

		assertThat(response.incidents())
				.extracting(IncidentResponse::title)
				.containsExactlyInAnyOrder("visible", "validated");
		assertThat(response.truncated()).isFalse();
	}

	@Test
	void requiresBoundsOnTheDedicatedMapEndpoint() {
		client.get()
				.uri("/api/incidents/map")
				.header("Authorization", this.authorization)
				.exchange()
				.expectStatus()
				.isBadRequest();
	}

	@Test
	void rejectsInvertedOutOfRangeAndMalformedBounds() {
		for (String invalidQuery : List.of(
				"/api/incidents/map?west=-4.38&south=36.68&east=-4.45&north=36.77",
				"/api/incidents/map?west=-4.45&south=36.77&east=-4.38&north=36.68",
				"/api/incidents/map?west=-181&south=36.68&east=-4.38&north=36.77",
				"/api/incidents/map?west=-4.45&south=36.68&east=-4.38&north=95",
				"/api/incidents/map?west=invalid&south=36.68&east=-4.38&north=36.77")) {
			String body = client.get()
					.uri(invalidQuery)
					.header("Authorization", this.authorization)
					.exchange()
					.expectStatus()
					.isBadRequest()
					.expectBody(String.class)
					.returnResult()
					.getResponseBody();

			assertThat(body).doesNotContain("java.lang", "Failed to convert");
		}
	}

	@Test
	void capsResultsAndSignalsThatTheMapShouldZoomIn() {
		insertReportedIncidents(501);

		IncidentMapResponse response = loadMapResponse();

		assertThat(response.incidents()).hasSize(500);
		assertThat(response.truncated()).isTrue();
	}

	@Test
	void doesNotMarkAFullButUntruncatedResultAsTruncated() {
		insertReportedIncidents(500);

		IncidentMapResponse response = loadMapResponse();

		assertThat(response.incidents()).hasSize(500);
		assertThat(response.truncated()).isFalse();
	}

	@Test
	void filtersMapResultsByCategoryAndIncludesUncategorizedWhenRequested() {
		Integer categoryId = jdbcTemplate.queryForObject(
				"SELECT id FROM \"Category\" ORDER BY id LIMIT 1", Integer.class);
		jdbcTemplate.update(
				"INSERT INTO \"Incident\" (id, title, location, status_id, category_id) "
						+ "VALUES (gen_random_uuid(), 'categorized', ST_SetSRID(ST_MakePoint(-4.42, 36.72), 4326), 1, ?), "
						+ "(gen_random_uuid(), 'uncategorized', ST_SetSRID(ST_MakePoint(-4.42, 36.72), 4326), 1, NULL)",
				categoryId);

		assertThat(loadMapResponse("&categoryId=" + categoryId).incidents())
				.extracting(IncidentResponse::title).containsExactly("categorized");
		assertThat(loadMapResponse("&uncategorized=true").incidents())
				.extracting(IncidentResponse::title).containsExactly("uncategorized");
	}

	@Test
	void technicianMapOnlyReturnsOpenIncidentsAssignedToThatTechnician() {
		UUID technicianId = userId(TECHNICIAN_EMAIL);
		UUID otherTechnicianId = userId("tecnico2@urbanpulse.test");
		jdbcTemplate.update(
				"INSERT INTO \"Incident\" (id, title, location, status_id, assignee_id) "
						+ "VALUES (gen_random_uuid(), 'asignada', ST_SetSRID(ST_MakePoint(-4.42, 36.72), 4326), 4, ?), "
						+ "(gen_random_uuid(), 'asignada a otro', ST_SetSRID(ST_MakePoint(-4.42, 36.72), 4326), 4, ?), "
						+ "(gen_random_uuid(), 'sin asignar', ST_SetSRID(ST_MakePoint(-4.42, 36.72), 4326), 1, NULL)",
				technicianId, otherTechnicianId);

		IncidentMapResponse response = client.get()
				.uri(MAP_BOUNDS)
				.header("Authorization", bearer(login(client, TECHNICIAN_EMAIL)))
				.exchange()
				.expectStatus()
				.isOk()
				.expectBody(IncidentMapResponse.class)
				.returnResult()
				.getResponseBody();

		assertThat(response.incidents()).extracting(IncidentResponse::title).containsExactly("asignada");
	}

	@Test
	void activeStatusLiteralsMatchTheOpenStatusesAndTheIndexPredicate() {
		List<Integer> literals = Arrays.stream(IncidentStatus.ACTIVE_IDS_SQL.split(", ")).map(Integer::valueOf).toList();
		String indexDefinition = jdbcTemplate.queryForObject(
				"SELECT indexdef FROM pg_indexes WHERE indexname = '" + OPEN_LOCATION_INDEX + "'", String.class);

		assertThat(literals).containsExactlyElementsOf(
				IncidentStatus.ACTIVE.stream().map(IncidentStatus::getId).toList());
		assertThat(indexDefinition).contains("ARRAY[" + IncidentStatus.ACTIVE_IDS_SQL + "]");
	}

	/** After a few executions the driver's prepared statements may run with a generic plan. */
	@Test
	void everyRoleUsesTheOpenLocationIndexWithAGenericPlan() {
		AuthResponse citizen = newCitizen(client);
		AuthResponse technician = login(client, TECHNICIAN_EMAIL);
		insertSpatialGrid(20_000, citizen.user().id(), technician.user().id());
		jdbcTemplate.execute("ANALYZE \"Incident\"");
		jdbcTemplate.execute("ANALYZE \"Report\"");

		assertThat(genericMapPlan(this.authorization, null)).contains(OPEN_LOCATION_INDEX);
		assertThat(genericMapPlan(bearer(citizen), citizen.user().id())).contains(OPEN_LOCATION_INDEX);
		assertThat(genericMapPlan(bearer(technician), technician.user().id())).contains(OPEN_LOCATION_INDEX);
	}

	/** Explains the SQL that the endpoint sends, forcing the plan that knows no parameter values. */
	private String genericMapPlan(String callerAuthorization, UUID callerId) {
		IncidentSqlCaptureInspector.clear();
		client.get().uri(MAP_BOUNDS).header("Authorization", callerAuthorization).exchange().expectStatus().isOk();
		String sql = IncidentSqlCaptureInspector.lastMapSelect();
		assertThat(sql).as("SQL generated by the map endpoint").isNotBlank();
		AtomicInteger position = new AtomicInteger();
		String numbered = Pattern.compile("\\?").matcher(sql)
				.replaceAll(match -> "\\$" + position.incrementAndGet());
		String callerType = callerId == null ? "" : "uuid, ";
		String callerValue = callerId == null ? "" : "'" + callerId + "', ";
		// The citizen's query also starts with the caller, to select the description of their report.
		boolean startsWithCaller = sql.contains("own.\"description\"");
		String firstType = startsWithCaller ? callerType : "";
		String firstValue = startsWithCaller ? callerValue : "";

		return transaction.execute(status -> {
			jdbcTemplate.execute("SET LOCAL plan_cache_mode = force_generic_plan");
			jdbcTemplate.execute("PREPARE map_plan (" + firstType + "float8, float8, float8, float8, " + callerType
					+ "int, int, int, int, boolean, varchar, varchar, "
					+ "timestamptz, timestamptz, timestamptz, timestamptz, int) AS " + numbered);
			try {
				return String.join("\n", jdbcTemplate.query(
						"EXPLAIN (ANALYZE, BUFFERS) EXECUTE map_plan (" + firstValue + "-4.422, 36.720, -4.420, 36.722, " + callerValue
								+ "NULL, NULL, NULL, NULL, false, NULL, NULL, NULL, NULL, NULL, NULL, 501)",
						(rs, rowNumber) -> rs.getString(1)));
			}
			finally {
				jdbcTemplate.execute("DEALLOCATE map_plan");
			}
		});
	}

	private IncidentMapResponse loadMapResponse() {
		return loadMapResponse("");
	}

	private IncidentMapResponse loadMapResponse(String extraQuery) {
		return client.get()
				.uri(MAP_BOUNDS + extraQuery)
				.header("Authorization", this.authorization)
				.exchange()
				.expectStatus()
				.isOk()
				.expectBody(IncidentMapResponse.class)
				.returnResult()
				.getResponseBody();
	}

	private void insertIncident(String title, double longitude, double latitude, int statusId) {
		jdbcTemplate.update(
				"INSERT INTO \"Incident\" (id, title, location, status_id) "
						+ "VALUES (gen_random_uuid(), ?, ST_SetSRID(ST_MakePoint(?, ?), 4326), ?)",
				title, longitude, latitude, statusId);
	}

	private UUID userId(String email) {
		return jdbcTemplate.queryForObject("SELECT id FROM \"User\" WHERE email = ?", UUID.class, email);
	}

	private void insertReportedIncidents(int count) {
		jdbcTemplate.update(
				"INSERT INTO \"Incident\" (id, title, location, status_id) "
						+ "SELECT gen_random_uuid(), 'reported-' || sample.id, "
						+ "ST_SetSRID(ST_MakePoint(-4.42, 36.72), 4326), 1 "
						+ "FROM generate_series(1, ?) AS sample(id)",
				count);
	}

	/** Every status in the same proportion, half of the incidents with a report of the citizen and half assigned. */
	private void insertSpatialGrid(int count, UUID reporterId, UUID assigneeId) {
		jdbcTemplate.update(
				"INSERT INTO \"Incident\" (id, title, location, status_id, assignee_id) "
						+ "SELECT gen_random_uuid(), 'grid-' || sample.id, "
						+ "ST_SetSRID(ST_MakePoint(-4.55 + (sample.id % 200) * 0.0015, "
						+ "36.60 + (sample.id / 200) * 0.003), 4326), (sample.id % 6) + 1, "
						+ "CASE WHEN sample.id % 2 = 1 THEN ?::uuid END "
						+ "FROM generate_series(1, ?) AS sample(id)",
				assigneeId, count);
		jdbcTemplate.update(
				"INSERT INTO \"Report\" (id, incident_id, reporter_id, title, description, location, created_at) "
						+ "SELECT gen_random_uuid(), id, ?, title, 'Descripción', location, created_at "
						+ "FROM \"Incident\" WHERE title LIKE 'grid-%' AND assignee_id IS NULL",
				reporterId);
	}
}
