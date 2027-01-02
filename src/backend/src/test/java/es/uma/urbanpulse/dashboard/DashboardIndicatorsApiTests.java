package es.uma.urbanpulse.dashboard;

import static es.uma.urbanpulse.TestAccounts.ADMINISTRATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.AUDITOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.OPERATOR_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_2_EMAIL;
import static es.uma.urbanpulse.TestAccounts.TECHNICIAN_EMAIL;
import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.login;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.RedisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.dashboard.DashboardIndicators.CategoryCount;
import es.uma.urbanpulse.dashboard.DashboardIndicators.StatusCount;
import es.uma.urbanpulse.incident.IncidentStatus;
import io.micrometer.core.instrument.MeterRegistry;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import({ PostgisContainerConfiguration.class, RedisContainerConfiguration.class })
class DashboardIndicatorsApiTests {

	private static final String URI = "/api/dashboard/indicators";

	@Autowired
	private RestTestClient client;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private MeterRegistry registry;

	private AuthResponse operator;
	private AuthResponse technician;
	private AuthResponse otherTechnician;
	private final Instant now = Instant.now();

	@BeforeEach
	void emptyDatabaseAndCache() {
		this.jdbc.execute("TRUNCATE \"Attachment\", \"StatusChange\", \"Report\", \"Incident\"");
		clearCache();
		this.operator = login(this.client, OPERATOR_EMAIL);
		this.technician = login(this.client, TECHNICIAN_EMAIL);
		this.otherTechnician = login(this.client, TECHNICIAN_2_EMAIL);
	}

	@Test
	void anEmptyDatabaseHasZerosAndNoAverage() {
		DashboardIndicators indicators = indicators(this.operator, "");

		assertThat(indicators.open()).isZero();
		assertThat(indicators.reportedToday()).isZero();
		assertThat(indicators.resolvedInPeriod()).isZero();
		assertThat(indicators.avgResolutionHours()).isNull();
		assertThat(indicators.byStatus()).hasSize(6)
			.allSatisfy(count -> assertThat(count.count()).isZero());
		assertThat(indicators.byCategory()).isEmpty();
		assertThat(indicators.refreshedAt()).isBetween(this.now.minusSeconds(1), Instant.now());
	}

	@Test
	void mergedIncidentsCountNowhere() {
		UUID target = insert(IncidentStatus.VALIDATED, 1, null, null, this.now, null);
		UUID merged = insert(IncidentStatus.REPORTED, 2, null, null, this.now, null);
		this.jdbc.update("UPDATE \"Incident\" SET status_id = 7, merged_into_id = ?, report_count = 0 WHERE id = ?",
				target, merged);

		DashboardIndicators indicators = indicators(this.operator, "");

		assertThat(indicators.open()).isEqualTo(1);
		assertThat(indicators.reportedToday()).isEqualTo(1);
		assertThat(indicators.byStatus()).extracting(StatusCount::status)
			.containsExactly(IncidentStatus.REPORTED, IncidentStatus.VALIDATED, IncidentStatus.REJECTED,
					IncidentStatus.ASSIGNED, IncidentStatus.IN_PROGRESS, IncidentStatus.RESOLVED);
		assertThat(indicators.byCategory()).containsExactly(new CategoryCount(1, "alumbrado", 1));
	}

	@Test
	void rejectedIncidentsCountOnlyByStatusAndByCategory() {
		for (IncidentStatus status : EnumSet.complementOf(EnumSet.of(IncidentStatus.MERGED))) {
			insert(status, 1, null, null, this.now, status == IncidentStatus.RESOLVED ? this.now : null);
		}
		insert(IncidentStatus.REPORTED, null, null, null, this.now, null);

		DashboardIndicators indicators = indicators(this.operator, "");

		assertThat(indicators.open()).isEqualTo(5);
		assertThat(indicators.reportedToday()).isEqualTo(6);
		assertThat(indicators.byStatus()).contains(new StatusCount(IncidentStatus.REPORTED, 2),
				new StatusCount(IncidentStatus.REJECTED, 1), new StatusCount(IncidentStatus.RESOLVED, 1));
		assertThat(indicators.byCategory()).containsExactly(new CategoryCount(1, "alumbrado", 6),
				new CategoryCount(null, null, 1));
	}

	@Test
	void reportedTodayStartsAtMidnightInMadrid() {
		Instant midnight = DashboardService.startOfDay(Instant.now());
		insert(IncidentStatus.REPORTED, 1, null, null, midnight, null);
		insert(IncidentStatus.REPORTED, 1, null, null, midnight.minusMillis(1), null);

		assertThat(indicators(this.operator, "").reportedToday()).isEqualTo(1);
	}

	@Test
	void theDayOfMadridFollowsItsTimeZoneInWinterAndSummer() {
		assertThat(DashboardService.startOfDay(Instant.parse("2026-12-31T23:30:00Z")))
			.isEqualTo("2026-12-31T23:00:00Z");
		assertThat(DashboardService.startOfDay(Instant.parse("2026-07-01T21:59:59Z")))
			.isEqualTo("2026-06-30T22:00:00Z");
	}

	@Test
	void withoutDatesTheResolutionFiguresCoverTheLast30Days() {
		insert(IncidentStatus.RESOLVED, 1, null, null, daysAgo(40), daysAgo(40).plus(Duration.ofHours(10)));
		insert(IncidentStatus.RESOLVED, 1, null, null, daysAgo(31), daysAgo(29));
		insert(IncidentStatus.RESOLVED, 1, null, null, daysAgo(2), daysAgo(2).plus(Duration.ofHours(1)));

		DashboardIndicators indicators = indicators(this.operator, "");

		assertThat(indicators.resolvedInPeriod()).isEqualTo(2);
		assertThat(indicators.avgResolutionHours()).isEqualTo(24.5);
	}

	@Test
	void datesFilterByRegistrationExceptTheResolutionFigures() {
		// Reported before the period and resolved in it, and the other way round.
		insert(IncidentStatus.RESOLVED, 1, null, null, daysAgo(100), daysAgo(85));
		insert(IncidentStatus.RESOLVED, 1, null, null, daysAgo(85), daysAgo(50));
		insert(IncidentStatus.VALIDATED, 1, null, null, daysAgo(85), null);

		DashboardIndicators indicators = indicators(this.operator,
				"?createdAfter=" + daysAgo(90) + "&createdBefore=" + daysAgo(80));

		assertThat(indicators.open()).isEqualTo(1);
		assertThat(indicators.byStatus()).contains(new StatusCount(IncidentStatus.RESOLVED, 1));
		assertThat(indicators.resolvedInPeriod()).isEqualTo(1);
		assertThat(indicators.avgResolutionHours()).isEqualTo(15 * 24);
		// One limit alone leaves the other side open.
		assertThat(indicators(this.operator, "?createdBefore=" + daysAgo(80)).resolvedInPeriod()).isEqualTo(1);
		assertThat(indicators(this.operator, "?createdAfter=" + daysAgo(90)).resolvedInPeriod()).isEqualTo(2);
	}

	@Test
	void categoryAndPriorityFilterEveryFigure() {
		insert(IncidentStatus.VALIDATED, 1, "HIGH", null, this.now, null);
		insert(IncidentStatus.VALIDATED, 1, "LOW", null, this.now, null);
		insert(IncidentStatus.RESOLVED, 2, "HIGH", null, this.now, this.now);

		DashboardIndicators byCategory = indicators(this.operator, "?categoryId=1");
		DashboardIndicators byBoth = indicators(this.operator, "?categoryId=1&priority=HIGH");

		assertThat(byCategory.open()).isEqualTo(2);
		assertThat(byCategory.resolvedInPeriod()).isZero();
		assertThat(byCategory.byCategory()).containsExactly(new CategoryCount(1, "alumbrado", 2));
		assertThat(byBoth.open()).isEqualTo(1);
		assertThat(byBoth.reportedToday()).isEqualTo(1);
	}

	@Test
	void aTechnicianGetsOnlyTheirIncidentsAndNeverTheEntryOfAnother() {
		insert(IncidentStatus.ASSIGNED, 1, null, this.technician, this.now, null);
		insert(IncidentStatus.RESOLVED, 1, null, this.technician, this.now, this.now);
		insert(IncidentStatus.ASSIGNED, 1, null, this.otherTechnician, this.now, null);
		insert(IncidentStatus.REPORTED, 1, null, null, this.now, null);

		assertThat(indicators(this.operator, "").open()).isEqualTo(3);
		assertThat(indicators(this.technician, "").open()).isEqualTo(1);
		assertThat(indicators(this.technician, "").resolvedInPeriod()).isEqualTo(1);
		assertThat(indicators(this.otherTechnician, "").open()).isEqualTo(1);
		assertThat(indicators(this.otherTechnician, "").resolvedInPeriod()).isZero();
	}

	@Test
	void theOtherRolesAreForbidden() {
		for (AuthResponse caller : new AuthResponse[] { newCitizen(this.client),
				login(this.client, ADMINISTRATOR_EMAIL), login(this.client, AUDITOR_EMAIL) }) {
			request(caller, "").expectStatus().isForbidden();
		}
		this.client.get().uri(URI).exchange().expectStatus().isUnauthorized();
	}

	@Test
	void invalidFiltersGetTheSameAnswerAsTheIncidentList() {
		for (String query : new String[] { "?categoryId=0", "?categoryId=x", "?priority=NONE", "?createdAfter=today",
				"?createdAfter=2026-02-01T00:00:00Z&createdBefore=2026-01-01T00:00:00Z" }) {
			String ofTheList = this.client.get().uri("/api/incidents" + query)
				.header("Authorization", bearer(this.operator)).exchange()
				.expectStatus().isBadRequest().expectBody(String.class).returnResult().getResponseBody();
			String ofTheIndicators = request(this.operator, query)
				.expectStatus().isBadRequest().expectBody(String.class).returnResult().getResponseBody();
			assertThat(ofTheIndicators).as(query).isEqualTo(ofTheList);
		}
	}

	@Test
	void aRepeatedRequestIsAnsweredFromRedisFor60Seconds() {
		double hits = cacheCount("hit");
		double misses = cacheCount("miss");
		long computed = this.registry.get("dashboard.indicators.duration").timer().count();
		DashboardIndicators first = indicators(this.operator, "");
		insert(IncidentStatus.REPORTED, 1, null, null, this.now, null);

		assertThat(indicators(this.operator, "")).isEqualTo(first);
		assertThat(cacheCount("hit") - hits).isEqualTo(1);
		assertThat(cacheCount("miss") - misses).isEqualTo(1);
		assertThat(this.registry.get("dashboard.indicators.duration").timer().count() - computed).isEqualTo(1);
		String key = this.redis.keys("dashboard:indicators:*").iterator().next();
		assertThat(this.redis.getExpire(key)).isBetween(50L, 60L);

		// Another filter has its own entry, and so does the same one when the entry is gone.
		assertThat(indicators(this.operator, "?categoryId=1").open()).isEqualTo(1);
		clearCache();
		assertThat(indicators(this.operator, "").open()).isEqualTo(1);
	}

	@Test
	void anUnreadableEntryIsComputedAgain() {
		indicators(this.operator, "");
		String key = this.redis.keys("dashboard:indicators:*").iterator().next();
		this.redis.opsForValue().set(key, "{not json");

		assertThat(indicators(this.operator, "").open()).isZero();
	}

	@Test
	void resolvingAnIncidentStoresWhen() {
		UUID id = insert(IncidentStatus.IN_PROGRESS, 1, null, this.technician, daysAgo(1), null);
		this.client.post().uri("/api/incidents/" + id + "/resolve")
			.header("Authorization", bearer(this.technician)).body(Map.of("note", "Arreglada."))
			.exchange().expectStatus().isOk();

		DashboardIndicators indicators = indicators(this.technician, "");

		assertThat(indicators.resolvedInPeriod()).isEqualTo(1);
		assertThat(indicators.avgResolutionHours()).isBetween(24.0, 24.1);
	}

	@Test
	void theMigrationFillsTheIncidentsAlreadyResolvedFromTheirHistory() throws Exception {
		UUID resolved = insert(IncidentStatus.RESOLVED, 1, null, null, daysAgo(5), null);
		UUID open = insert(IncidentStatus.VALIDATED, 1, null, null, daysAgo(5), null);
		insertChange(resolved, 5, daysAgo(4));
		insertChange(resolved, 6, daysAgo(3));
		insertChange(open, 2, daysAgo(4));
		String migration = new ClassPathResource("db/migration/V16__incident_resolved_at.sql")
			.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		int start = migration.indexOf("UPDATE \"Incident\"");

		this.jdbc.execute(migration.substring(start, migration.indexOf(';', start)));

		assertThat(resolvedAt(resolved)).isEqualTo(daysAgo(3));
		assertThat(resolvedAt(open)).isNull();
	}

	private Instant resolvedAt(UUID id) {
		return this.jdbc.queryForObject("SELECT resolved_at FROM \"Incident\" WHERE id = ?",
				(row, number) -> row.getTimestamp(1) == null ? null : row.getTimestamp(1).toInstant(), id);
	}

	private void insertChange(UUID incidentId, int status, Instant at) {
		this.jdbc.update("""
				INSERT INTO "StatusChange" (id, incident_id, previous_status_id, new_status_id, changed_at)
				VALUES (gen_random_uuid(), ?, 1, ?, ?)
				""", incidentId, status, at.atOffset(ZoneOffset.UTC));
	}

	private UUID insert(IncidentStatus status, Integer categoryId, String priority, AuthResponse assignee,
			Instant createdAt, Instant resolvedAt) {
		UUID id = UUID.randomUUID();
		this.jdbc.update("""
				INSERT INTO "Incident" (id, title, location, status_id, category_id, priority, assignee_id,
					created_at, updated_at, resolved_at)
				VALUES (?, 'Indicadores', ST_SetSRID(ST_MakePoint(-4.42, 36.72), 4326), ?, ?, ?, ?, ?, now(), ?)
				""", id, status.getId(), categoryId, priority, assignee == null ? null : assignee.user().id(),
				createdAt.atOffset(ZoneOffset.UTC), resolvedAt == null ? null : resolvedAt.atOffset(ZoneOffset.UTC));
		return id;
	}

	private Instant daysAgo(int days) {
		return this.now.minus(Duration.ofDays(days)).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
	}

	private double cacheCount(String result) {
		return this.registry.get("dashboard.indicators.cache").tag("result", result).counter().count();
	}

	private void clearCache() {
		this.redis.delete(this.redis.keys("dashboard:indicators:*"));
	}

	private RestTestClient.ResponseSpec request(AuthResponse caller, String query) {
		return this.client.get().uri(URI + query).header("Authorization", bearer(caller)).exchange();
	}

	private DashboardIndicators indicators(AuthResponse caller, String query) {
		DashboardIndicators indicators = request(caller, query).expectStatus().isOk()
			.expectBody(DashboardIndicators.class).returnResult().getResponseBody();
		assertThat(indicators).isNotNull();
		return indicators;
	}

}
