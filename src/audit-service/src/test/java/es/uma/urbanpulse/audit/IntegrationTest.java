package es.uma.urbanpulse.audit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole service against one PostgreSQL and one RabbitMQ that every subclass shares. */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class IntegrationTest {

	private static final PostgreSQLContainer POSTGRES = Containers.postgres();
	private static final GenericContainer<?> RABBIT = Containers.rabbit();

	static {
		POSTGRES.start();
		RABBIT.start();
	}

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		Containers.properties(POSTGRES, RABBIT).forEach((name, value) -> registry.add(name, () -> value));
	}

}
