package es.uma.urbanpulse.audit.entry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Testcontainers(disabledWithoutDocker = true)
class AuditPersistenceTests {

	@Container
	static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine")
			.withDatabaseName("urbanaudit")
			.withUsername("audit_migrator")
			.withPassword("audit_migrator_test")
			.withInitScript("audit-test-init.sql");

	static JdbcTemplate serviceJdbc;
	static JdbcTemplate migrationJdbc;
	static AuditEventRepository repository;

	@BeforeAll
	static void migrate() {
		migrationJdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword()));
		migrationJdbc.execute("CREATE ROLE audit_service_custom LOGIN PASSWORD 'audit_service_custom_test'");
		Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
				.placeholders(Map.of("audit-db-user", "audit_service_custom")).load().migrate();
		DriverManagerDataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), "audit_service_custom",
				"audit_service_custom_test");
		serviceJdbc = new JdbcTemplate(dataSource);
		ObjectMapper objectMapper = new ObjectMapper();
		repository = new AuditEventRepository(serviceJdbc, objectMapper);
	}

	@Test
	void serviceUserCanInsertAndReadButCannotUpdateOrDelete() {
		AuditEvent event = event("IncidentStatusChanged", objectMapper().createObjectNode().put("from", "REPORTED"));
		assertThat(repository.insert(event, null, event.payload())).isTrue();
		assertThat(repository.list(new AuditFilter(event.incidentId(), null, null, null, null, null), null, true, 10))
				.anyMatch(entry -> entry.eventId().equals(event.eventId()));
		assertThatThrownBy(() -> serviceJdbc.update("UPDATE audit_entry SET type = 'changed' WHERE event_id = ?",
				event.eventId())).rootCause().hasMessageContaining("permission denied");
		assertThatThrownBy(() -> serviceJdbc.update("DELETE FROM audit_entry WHERE event_id = ?", event.eventId()))
				.rootCause().hasMessageContaining("permission denied");
	}

	@Test
	void repeatedEventIsIdempotentAndKeepsItsOriginalInstant() {
		AuditEvent event = event("UnknownFutureEvent", objectMapper().createObjectNode().put("newField", "kept"));
		assertThat(repository.insert(event, null, event.payload())).isTrue();
		assertThat(repository.insert(event, null, event.payload())).isFalse();
		AuditEntry stored = repository.list(new AuditFilter(event.incidentId(), null, null, event.type(), null, null), null, true, 10)
				.stream().filter(entry -> entry.eventId().equals(event.eventId())).findFirst().orElseThrow();
		assertThat(stored.occurredAt()).isEqualTo(event.occurredAt());
		assertThat(stored.after().get("newField").asText()).isEqualTo("kept");
	}

	@Test
	void eventIdBreaksTimestampTiesInUuidv7Order() {
		UUID incident = UUID.randomUUID();
		Instant sameInstant = Instant.parse("2027-01-02T10:05:00.123Z");
		UUID earlier = UUID.fromString("018f0000-0000-7000-8000-000000000001");
		UUID later = UUID.fromString("018f0000-0000-7000-8000-000000000002");
		AuditEvent first = new AuditEvent(earlier, "IncidentStatusChanged", 1, sameInstant, incident, null, null,
				objectMapper().createObjectNode().put("to", "VALIDATED"));
		AuditEvent second = new AuditEvent(later, "IncidentAssigned", 1, sameInstant, incident, null, null,
				objectMapper().createObjectNode().put("technicianId", UUID.randomUUID().toString()));
		repository.insert(first, null, first.payload());
		repository.insert(second, null, second.payload());

		assertThat(repository.list(new AuditFilter(incident, null, null, null, null, null), null, true, 10))
				.extracting(AuditEntry::eventId).containsExactly(earlier, later);
		assertThat(repository.list(new AuditFilter(incident, null, null, null, null, null), null, false, 10))
				.extracting(AuditEntry::eventId).containsExactly(later, earlier);
	}

	@Test
	void partitionTaskIsIdempotentWithTheLimitedServiceUser() {
		LocalDate nextMonth = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).plusMonths(5);
		Boolean firstRun = serviceJdbc.queryForObject("SELECT create_audit_partition(?)", Boolean.class,
				Date.valueOf(nextMonth));
		Boolean secondRun = serviceJdbc.queryForObject("SELECT create_audit_partition(?)", Boolean.class,
				Date.valueOf(nextMonth));
		assertThat(firstRun).isTrue();
		assertThat(secondRun).isFalse();
		assertThatThrownBy(() -> serviceJdbc.execute("CREATE TABLE audit_forbidden(id integer)"))
				.rootCause().hasMessageContaining("permission denied");
	}

	@Test
	void migrationCreatesCurrentAndNextThreeMonthlyPartitions() {
		LocalDate currentMonth = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
		for (int offset = 0; offset < 4; offset++) {
			String partitionName = "audit_entry_" + currentMonth.plusMonths(offset).format(java.time.format.DateTimeFormatter.ofPattern("yyyyMM"));
			Boolean exists = serviceJdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class,
					"public." + partitionName);
			assertThat(exists).isTrue();
		}
	}

	private static AuditEvent event(String type, ObjectNode payload) {
		return new AuditEvent(UUID.randomUUID(), type, 1, Instant.parse("2027-01-02T10:05:00.123Z"), UUID.randomUUID(),
				"request-test", new AuditEvent.Actor(UUID.randomUUID(), "OPERATOR"), payload);
	}

	private static ObjectMapper objectMapper() {
		return new ObjectMapper();
	}

}
