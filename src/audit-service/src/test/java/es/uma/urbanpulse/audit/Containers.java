package es.uma.urbanpulse.audit;

import java.util.Map;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** The real database engine and broker, with the images of Docker Compose. */
public final class Containers {

	private static final String RABBIT_USER = "urbanpulse_test";

	private Containers() {
	}

	public static PostgreSQLContainer postgres() {
		return new PostgreSQLContainer("postgres:17-alpine")
				.withDatabaseName("urbanaudit")
				.withUsername("audit_migrator")
				.withPassword("audit_migrator_test")
				.withInitScript("audit-test-init.sql");
	}

	public static GenericContainer<?> rabbit() {
		return new GenericContainer<>(DockerImageName.parse("rabbitmq:4.4.2-management"))
				.withExposedPorts(5672)
				.withEnv("RABBITMQ_DEFAULT_USER", RABBIT_USER)
				.withEnv("RABBITMQ_DEFAULT_PASS", RABBIT_USER);
	}

	public static Map<String, String> properties(PostgreSQLContainer postgres, GenericContainer<?> rabbit) {
		return Map.ofEntries(
				Map.entry("AUDIT_DB_HOST", postgres.getHost()),
				Map.entry("AUDIT_DB_PORT", String.valueOf(postgres.getFirstMappedPort())),
				Map.entry("AUDIT_DB_USER", "audit_service"),
				Map.entry("AUDIT_DB_PASSWORD", "audit_service_test"),
				Map.entry("AUDIT_MIGRATION_USER", postgres.getUsername()),
				Map.entry("AUDIT_MIGRATION_PASSWORD", postgres.getPassword()),
				Map.entry("RABBITMQ_HOST", rabbit.getHost()),
				Map.entry("RABBITMQ_PORT", String.valueOf(rabbit.getMappedPort(5672))),
				Map.entry("RABBITMQ_USER", RABBIT_USER),
				Map.entry("RABBITMQ_PASSWORD", RABBIT_USER));
	}

}
