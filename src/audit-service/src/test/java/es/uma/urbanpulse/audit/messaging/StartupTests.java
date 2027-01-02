package es.uma.urbanpulse.audit.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import es.uma.urbanpulse.audit.AuditApplication;
import es.uma.urbanpulse.audit.Containers;

/** The service comes back after so long that the partition of the month is missing and events are waiting. */
@Testcontainers
class StartupTests {

	private static final int WAITING_EVENTS = 500;

	@Container
	static final PostgreSQLContainer postgres = Containers.postgres();

	@Container
	static final GenericContainer<?> rabbit = Containers.rabbit();

	@Test
	void theMissingPartitionIsCreatedBeforeTheWaitingEventsAreConsumed() {
		Map<String, String> properties = Containers.properties(postgres, rabbit);
		JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(),
				postgres.getUsername(), postgres.getPassword()));
		Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
				.placeholders(Map.of("audit-db-user", "audit_service")).load().migrate();
		String partition = "audit_entry_" + YearMonth.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyyMM"));
		jdbc.execute("DROP TABLE public." + partition);
		publishWaitingEvents(properties);

		String[] arguments = properties.entrySet().stream()
				.map(property -> "--" + property.getKey() + "=" + property.getValue()).toArray(String[]::new);
		try (var service = new SpringApplicationBuilder(AuditApplication.class)
				.run(with(arguments, "--server.port=0", "--MANAGEMENT_SERVER_PORT=0"))) {
			await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(count(jdbc, "audit_entry"))
					.isEqualTo(WAITING_EVENTS));
		}

		assertThat(count(jdbc, "audit_entry_default")).isZero();
		assertThat(count(jdbc, partition)).isEqualTo(WAITING_EVENTS);
	}

	private static void publishWaitingEvents(Map<String, String> properties) {
		CachingConnectionFactory connection = new CachingConnectionFactory(properties.get("RABBITMQ_HOST"),
				Integer.parseInt(properties.get("RABBITMQ_PORT")));
		connection.setUsername(properties.get("RABBITMQ_USER"));
		connection.setPassword(properties.get("RABBITMQ_PASSWORD"));
		try {
			Queue queue = new AuditRabbitConfiguration().auditEventsQueue();
			new RabbitAdmin(connection).declareQueue(queue);
			RabbitTemplate template = new RabbitTemplate(connection);
			for (int index = 0; index < WAITING_EVENTS; index++) {
				template.convertAndSend("", queue.getName(), """
						{"eventId":"%s","type":"IncidentAssigned","version":1,"occurredAt":"%s","incidentId":"%s","payload":{}}
						""".formatted(UUID.randomUUID(), Instant.now(), UUID.randomUUID())
						.getBytes(StandardCharsets.UTF_8));
			}
		}
		finally {
			connection.destroy();
		}
	}

	private static String[] with(String[] arguments, String... more) {
		return java.util.stream.Stream.of(arguments, more).flatMap(java.util.stream.Stream::of).toArray(String[]::new);
	}

	private static int count(JdbcTemplate jdbc, String table) {
		return jdbc.queryForObject("SELECT count(*) FROM public." + table, Integer.class);
	}

}
