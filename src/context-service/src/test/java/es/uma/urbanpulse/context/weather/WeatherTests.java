package es.uma.urbanpulse.context.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import com.sun.net.httpserver.HttpServer;

import es.uma.urbanpulse.context.IntegrationTest;
import es.uma.urbanpulse.context.LogLines;
import es.uma.urbanpulse.context.incident.ContextStatus;
import es.uma.urbanpulse.context.incident.IncidentContextResponse;
import es.uma.urbanpulse.context.incident.IncidentContextService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;

/** From the event to the stored context, with a real Redis and a simulated OpenWeatherMap. */
@IntegrationTest
@Import(WeatherTests.RedisConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
		"urbanpulse.context.weather.api-key=" + WeatherTests.API_KEY,
		// Same number of attempts as in production, with shorter waits.
		"urbanpulse.context.weather.attempt-timeout=300ms",
		"resilience4j.retry.instances.weather.wait-duration=50ms",
		"resilience4j.circuitbreaker.instances.weather.wait-duration-in-open-state=1s",
		"resilience4j.circuitbreaker.instances.weatherCache.wait-duration-in-open-state=1s" })
class WeatherTests {

	static final String API_KEY = "secret+key/for&tests";

	private static final double LATITUDE = 36.7213;
	private static final double LONGITUDE = -4.4214;
	private static final String RAIN = """
			{"weather":[{"id":500,"main":"Rain","description":"lluvia ligera"}],"main":{"temp":18.4,"humidity":80},
			 "rain":{"1h":0.5},"snow":{"1h":0.25},"dt":1798884000,"cod":200}
			""";
	private static final String CLEAR = """
			{"weather":[{"description":"cielo claro"}],"main":{"temp":21},"dt":1798884000}
			""";

	private record Reply(int status, String body, Duration delay) {

		Reply(int status, String body) {
			this(status, body, Duration.ZERO);
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RedisConfiguration {

		@Bean
		@ServiceConnection(name = "redis")
		GenericContainer<?> redisContainer() {
			return new GenericContainer<>(DockerImageName.parse("redis:8.12.2-alpine")).withExposedPorts(6379);
		}

	}

	private static final List<String> queries = new CopyOnWriteArrayList<>();
	private static final HttpServer provider = startProvider();
	private static volatile Function<String, Reply> replies;

	@Autowired
	private RabbitTemplate rabbit;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private IncidentContextService contexts;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private GenericContainer<?> redisContainer;

	@Autowired
	private CircuitBreakerRegistry circuitBreakers;

	@Autowired
	private MeterRegistry registry;

	@LocalManagementPort
	private int managementPort;

	@DynamicPropertySource
	static void providerUrl(DynamicPropertyRegistry properties) {
		properties.add("urbanpulse.context.weather.url", () -> "http://localhost:" + provider.getAddress().getPort());
	}

	@BeforeEach
	void clean() {
		replies = query -> new Reply(200, RAIN);
		queries.clear();
		this.redis.delete(this.redis.keys("weather:*"));
		this.circuitBreakers.getAllCircuitBreakers().forEach(circuitBreaker -> circuitBreaker.reset());
	}

	@AfterAll
	static void stopProvider() {
		provider.stop(0);
	}

	@Test
	void aNewIncidentGetsTheCurrentWeather() {
		IncidentContextResponse context = awaitEnd(publish(LATITUDE, LONGITUDE));

		assertThat(context.status()).isEqualTo(ContextStatus.COMPLETE);
		assertThat(context.weather()).isEqualTo(
				new Weather(18.4, 0.75, "lluvia ligera", Instant.ofEpochSecond(1798884000), "OpenWeatherMap"));
		assertThat(queries).singleElement().asString()
			.contains("lat=36.72&", "lon=-4.42&", "units=metric", "lang=es", "appid=secret%2Bkey%2Ffor%26tests");
	}

	@Test
	void withoutRainThePrecipitationIsZero() {
		replies = query -> new Reply(200, CLEAR);

		assertThat(awaitEnd(publish(LATITUDE, LONGITUDE)).weather().precipitation()).isZero();
	}

	@Test
	void theIncidentsOfACellShareOneCallDuringThirtyMinutes() {
		double hits = cache("hit");
		double misses = cache("miss");
		// At the same time, while the first call is still waiting.
		replies = query -> new Reply(200, RAIN, Duration.ofMillis(200));
		UUID first = publish(LATITUDE, LONGITUDE);
		UUID second = publish(LATITUDE + 0.002, LONGITUDE - 0.002);
		assertThat(awaitEnd(first).status()).isEqualTo(ContextStatus.COMPLETE);
		assertThat(awaitEnd(second).status()).isEqualTo(ContextStatus.COMPLETE);
		// And later, from Redis.
		IncidentContextResponse later = awaitEnd(publish(LATITUDE, LONGITUDE));

		assertThat(later.weather()).isEqualTo(this.contexts.find(first).weather());
		assertThat(queries).hasSize(1);
		assertThat(cache("miss")).isEqualTo(misses + 1);
		assertThat(cache("hit")).isGreaterThanOrEqualTo(hits + 1);
		assertThat(this.redis.keys("weather:*")).singleElement()
			.satisfies(key -> assertThat(this.redis.getExpire(key)).isBetween(1700L, 1800L));

		awaitEnd(publish(LATITUDE + 0.02, LONGITUDE));
		assertThat(queries).hasSize(2);
	}

	@Test
	void afterFiveFailedAttemptsTheContextStaysPartialAndTheOthersDoNotWait(CapturedOutput output) {
		this.jdbc.sql("""
				INSERT INTO dataset_feature (dataset_id, type, name, geom, attributes)
				VALUES (1, 'Tipo', 'Cerca', ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326), '{}')
				""").param("longitude", LONGITUDE).param("latitude", LATITUDE).update();
		// With calls that worked before, as in production, the circuit does not open before the fifth failure.
		var circuitBreaker = this.circuitBreakers.circuitBreaker(OpenWeatherMap.RESILIENCE_INSTANCE);
		for (int call = 0; call < 10; call++) {
			circuitBreaker.onSuccess(0, TimeUnit.MILLISECONDS);
		}
		// Slower than the timeout: each attempt takes 300 ms.
		replies = query -> query.contains("lat=36.72&") ? new Reply(200, RAIN, Duration.ofMillis(600))
				: new Reply(200, RAIN);
		try {
			UUID failing = publish(LATITUDE, LONGITUDE);
			UUID healthy = publish(LATITUDE + 0.1, LONGITUDE);

			assertThat(awaitEnd(healthy).status()).isEqualTo(ContextStatus.COMPLETE);
			assertThat(this.contexts.find(failing)).satisfies(context -> {
				assertThat(context.status()).isEqualTo(ContextStatus.PENDING);
				assertThat(context.nearby()).hasSize(1);
			});

			assertThat(awaitEnd(failing)).satisfies(context -> {
				assertThat(context.status()).isEqualTo(ContextStatus.PARTIAL);
				assertThat(context.weather()).isNull();
				assertThat(context.nearby()).hasSize(1);
			});
			assertThat(queries).filteredOn(query -> query.contains("lat=36.72&")).hasSize(5);
			assertThat(LogLines.withMessage(output, "Weather request failed")).hasSize(5).allSatisfy(line -> {
				assertThat(LogLines.level(line)).isEqualTo("WARN");
				assertThat(line.path("reason").asString()).isEqualTo("timeout");
				assertThat(line.path("incidentId").asString()).isEqualTo(failing.toString());
			});
		}
		finally {
			this.jdbc.sql("DELETE FROM dataset_feature").update();
		}
	}

	@Test
	void aTemporaryFailureRecoversWithTheRetries() {
		double failures = calls("http_503");
		replies = query -> queries.size() < 3 ? new Reply(503, "") : new Reply(200, RAIN);

		assertThat(awaitEnd(publish(LATITUDE, LONGITUDE)).status()).isEqualTo(ContextStatus.COMPLETE);
		assertThat(queries).hasSize(3);
		assertThat(calls("http_503")).isEqualTo(failures + 2);
	}

	@Test
	void anInvalidKeyIsNotRetriedAndNoLogShowsTheKey(CapturedOutput output) {
		replies = query -> new Reply(401, "{\"cod\":401,\"message\":\"Invalid API key\"}");

		assertThat(awaitEnd(publish(LATITUDE, LONGITUDE)).status()).isEqualTo(ContextStatus.PARTIAL);
		assertThat(queries).hasSize(1);
		assertThat(LogLines.withMessage(output, "Weather request failed")).singleElement()
			.satisfies(line -> assertThat(line.path("reason").asString()).isEqualTo("http_401"));
		assertThat(output.getAll()).doesNotContain(API_KEY, "secret%2Bkey", "appid");
	}

	@Test
	void anInvalidKeyDoesNotOpenTheCircuit() {
		replies = query -> new Reply(401, "");

		for (int incident = 0; incident < 6; incident++) {
			assertThat(awaitEnd(publish(LATITUDE, LONGITUDE)).status()).isEqualTo(ContextStatus.PARTIAL);
		}

		assertThat(queries).hasSize(6);
		assertThat(this.circuitBreakers.circuitBreaker(OpenWeatherMap.RESILIENCE_INSTANCE).getState())
			.isEqualTo(State.CLOSED);
	}

	@Test
	void aLateEventDoesNotGetTheWeatherOfNow(CapturedOutput output) {
		UUID late = UUID.randomUUID();
		UUID recent = UUID.randomUUID();

		publish(UUID.randomUUID(), late, LATITUDE, LONGITUDE, Instant.now().minus(Duration.ofMinutes(61)));
		assertThat(awaitEnd(late)).satisfies(context -> {
			assertThat(context.status()).isEqualTo(ContextStatus.PARTIAL);
			assertThat(context.weather()).isNull();
		});
		assertThat(queries).isEmpty();
		assertThat(LogLines.withMessage(output, "Weather not requested")).singleElement()
			.satisfies(line -> assertThat(line.path("reason").asString()).isEqualTo("late event"));

		publish(UUID.randomUUID(), recent, LATITUDE, LONGITUDE, Instant.now().minus(Duration.ofMinutes(55)));
		assertThat(awaitEnd(recent).status()).isEqualTo(ContextStatus.COMPLETE);
	}

	@Test
	void anUnexpectedDocumentCountsAsAFailure() {
		replies = query -> queries.size() == 1 ? new Reply(200, "<html>")
				: queries.size() == 2 ? new Reply(200, "{\"main\":{}}") : new Reply(200, RAIN);

		assertThat(awaitEnd(publish(LATITUDE, LONGITUDE)).status()).isEqualTo(ContextStatus.COMPLETE);
		assertThat(queries).hasSize(3);
	}

	@Test
	void theCircuitOpensAfterRepeatedFailuresAndClosesByItself() {
		replies = query -> new Reply(500, "");
		awaitEnd(publish(LATITUDE, LONGITUDE));
		assertThat(this.circuitBreakers.circuitBreaker(OpenWeatherMap.RESILIENCE_INSTANCE).getState())
			.isEqualTo(State.OPEN);
		assertThat(queries).hasSize(5);

		replies = query -> new Reply(200, RAIN);
		// While it is open nothing is called; the retries outlast it only in production.
		assertThat(awaitEnd(publish(LATITUDE + 0.1, LONGITUDE)).status()).isIn(ContextStatus.PARTIAL,
				ContextStatus.COMPLETE);

		await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
			this.redis.delete(this.redis.keys("weather:*"));
			assertThat(awaitEnd(publish(LATITUDE, LONGITUDE)).status()).isEqualTo(ContextStatus.COMPLETE);
			assertThat(this.circuitBreakers.circuitBreaker(OpenWeatherMap.RESILIENCE_INSTANCE).getState())
				.isEqualTo(State.CLOSED);
		});
	}

	@Test
	void withRedisDownTheWeatherIsRequestedDirectlyAndTheServiceIsHealthy(CapturedOutput output) {
		double errors = cache("error");
		var docker = this.redisContainer.getDockerClient();
		docker.pauseContainerCmd(this.redisContainer.getContainerId()).exec();
		try {
			assertThat(awaitEnd(publish(LATITUDE, LONGITUDE)).status()).isEqualTo(ContextStatus.COMPLETE);
			assertThat(awaitEnd(publish(LATITUDE, LONGITUDE)).status()).isEqualTo(ContextStatus.COMPLETE);
			RestTestClient.bindToServer().baseUrl("http://localhost:" + this.managementPort).build()
				.get().uri("/actuator/health").exchange().expectStatus().isOk();
		}
		finally {
			docker.unpauseContainerCmd(this.redisContainer.getContainerId()).exec();
		}
		assertThat(queries).hasSize(2);
		assertThat(cache("error")).isEqualTo(errors + 2);
		assertThat(LogLines.withMessage(output, "Weather cache failed")).hasSize(2).allSatisfy(line -> {
			assertThat(LogLines.level(line)).isEqualTo("WARN");
			assertThat(line.path("reason").asString()).isEqualTo("read failed");
		});
		// The client recovers its connection.
		await().atMost(Duration.ofSeconds(15)).ignoreExceptions().until(() -> this.redis.hasKey("weather") != null);
	}

	@Test
	void anInterruptedEventEndsItsContextWhenItIsDeliveredAgain() {
		UUID eventId = UUID.randomUUID();
		UUID incidentId = UUID.randomUUID();
		// The service stopped after storing the nearby elements, without acknowledging the event.
		this.contexts.register(eventId, incidentId, LATITUDE, LONGITUDE);
		assertThat(this.contexts.find(incidentId).status()).isEqualTo(ContextStatus.PENDING);

		publish(eventId, incidentId, LATITUDE, LONGITUDE);

		assertThat(awaitEnd(incidentId).status()).isEqualTo(ContextStatus.COMPLETE);
	}

	private UUID publish(double latitude, double longitude) {
		UUID incidentId = UUID.randomUUID();
		publish(UUID.randomUUID(), incidentId, latitude, longitude);
		return incidentId;
	}

	private void publish(UUID eventId, UUID incidentId, double latitude, double longitude) {
		publish(eventId, incidentId, latitude, longitude, Instant.now());
	}

	private void publish(UUID eventId, UUID incidentId, double latitude, double longitude, Instant occurredAt) {
		String body = """
				{"eventId":"%s","type":"ReportSubmitted","version":1,"occurredAt":"%s","incidentId":"%s","requestId":"weather-1",
				 "payload":{"newIncident":true,"latitude":%s,"longitude":%s}}
				""".formatted(eventId, occurredAt, incidentId, latitude, longitude);
		this.rabbit.send("urbanpulse.events", "ReportSubmitted",
				MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8)).setContentType("application/json").build());
	}

	private IncidentContextResponse awaitEnd(UUID incidentId) {
		await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20)).until(() -> this.jdbc
			.sql("SELECT count(*) FROM incident_context WHERE incident_id = :id AND status <> 'PENDING'")
			.param("id", incidentId).query(Integer.class).single() == 1);
		return this.contexts.find(incidentId);
	}

	private double cache(String result) {
		return this.registry.get("context.weather.cache").tag("result", result).counter().count();
	}

	private double calls(String result) {
		var counter = this.registry.find("context.weather.calls").tag("result", result).counter();
		return counter == null ? 0 : counter.count();
	}

	private static HttpServer startProvider() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
			server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
			server.createContext("/data/2.5/weather", exchange -> {
				String query = exchange.getRequestURI().getRawQuery();
				queries.add(query);
				Reply reply = replies.apply(query);
				try {
					Thread.sleep(reply.delay());
				}
				catch (InterruptedException exception) {
					Thread.currentThread().interrupt();
				}
				byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
				exchange.getResponseBody().write(body);
				exchange.close();
			});
			server.start();
			return server;
		}
		catch (IOException exception) {
			throw new IllegalStateException(exception);
		}
	}

}
