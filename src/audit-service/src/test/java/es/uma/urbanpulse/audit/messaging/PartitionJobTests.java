package es.uma.urbanpulse.audit.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.uma.urbanpulse.audit.Containers;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@Testcontainers
class PartitionJobTests {

	@Container
	static final PostgreSQLContainer postgres = Containers.postgres();

	static JdbcTemplate serviceJdbc;
	static JdbcTemplate migrationJdbc;
	static StartupAndDailyJobs jobs;

	@BeforeAll
	static void migrate() {
		migrationJdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword()));
		Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
				.placeholders(Map.of("audit-db-user", "audit_service")).load().migrate();
		serviceJdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), "audit_service",
				"audit_service_test"));
		jobs = new StartupAndDailyJobs(serviceJdbc, new SimpleMeterRegistry(),
				mock(RabbitListenerEndpointRegistry.class));
	}

	@Test
	void partitionTaskCreatesMissingPartitionWhenInvokedAndContinuesAfterFailure() {
		LocalDate currentMonth = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
		LocalDate failedMonth = currentMonth.plusMonths(1);
		LocalDate missingMonth = currentMonth.plusMonths(2);
		String failedPartition = "audit_entry_" + failedMonth.format(DateTimeFormatter.ofPattern("yyyyMM"));
		String missingPartition = "audit_entry_" + missingMonth.format(DateTimeFormatter.ofPattern("yyyyMM"));
		migrationJdbc.execute("DROP TABLE public." + failedPartition);
		migrationJdbc.execute("DROP TABLE public." + missingPartition);
		serviceJdbc.update("INSERT INTO audit_entry (id, event_id, type, occurred_at) VALUES (?, ?, ?, ?)",
				UUID.randomUUID(), UUID.randomUUID(), "PartitionGap", Timestamp.from(failedMonth.withDayOfMonth(10)
						.atStartOfDay(ZoneOffset.UTC).toInstant()));

		try {
			jobs.createUpcomingPartitions();

			assertThat(serviceJdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class,
					"public." + missingPartition)).isTrue();
			assertThat(serviceJdbc.queryForObject("SELECT count(*) FROM audit_entry_default", Integer.class)).isEqualTo(1);
		}
		finally {
			migrationJdbc.update("DELETE FROM audit_entry_default WHERE type = 'PartitionGap'");
			jobs.createUpcomingPartitions();
		}
	}

}
