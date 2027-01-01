package es.uma.urbanpulse.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.json.JsonMapper;

/** The cache against a Redis that accepts connections and never answers, the slowest way to fail. */
@ExtendWith(OutputCaptureExtension.class)
class IndicatorsCacheTests {

	private static final Duration LONGEST_WAIT = Duration.ofMillis(500);

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
	private final DashboardIndicators figures =
			new DashboardIndicators(1, 1, 0, null, List.of(), List.of(), Instant.now());
	private ServerSocket silentServer;

	@BeforeEach
	void startSilentServer() throws IOException {
		this.silentServer = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
	}

	@AfterEach
	void stop() throws IOException {
		this.executor.close();
		this.silentServer.close();
	}

	@Test
	void withoutAnAnswerFromRedisEveryRequestIsComputedAfterAtMost500Milliseconds(CapturedOutput output) {
		withSilentRedis(cache -> {
			List<Callable<Duration>> requests = new ArrayList<>();
			for (int i = 0; i < 10; i++) {
				String key = "key-" + i;
				requests.add(() -> {
					Instant start = Instant.now();
					assertThat(cache.get(key, () -> this.figures)).isEqualTo(this.figures);
					return Duration.between(start, Instant.now());
				});
			}
			for (Future<Duration> wait : this.executor.invokeAll(requests)) {
				assertThat(wait.get()).isLessThan(LONGEST_WAIT);
			}
			// The circuit is open: the next ones do not wait at all.
			assertThat(requests.getFirst().call()).isLessThan(Duration.ofMillis(50));
			assertThat(this.registry.get("dashboard.indicators.cache").tag("result", "error").counter().count())
				.isEqualTo(11);
			assertThat(output).contains("WARN").contains("Dashboard cache failed");
		});
	}

	@Test
	void simultaneousRequestsForTheSameKeyComputeOnce() {
		withSilentRedis(cache -> {
			AtomicInteger computations = new AtomicInteger();
			CountDownLatch finish = new CountDownLatch(1);
			List<Future<DashboardIndicators>> requests = new ArrayList<>();
			for (int i = 0; i < 10; i++) {
				requests.add(this.executor.submit(() -> cache.get("same", () -> {
					computations.incrementAndGet();
					awaitUninterruptibly(finish);
					return this.figures;
				})));
			}
			Thread.sleep(600);
			finish.countDown();

			for (Future<DashboardIndicators> request : requests) {
				assertThat(request.get()).isEqualTo(this.figures);
			}
			assertThat(computations).hasValue(1);
		});
	}

	@Test
	void aFailedComputationReachesTheCallerAndIsNotKept() {
		withSilentRedis(cache -> {
			assertThatThrownBy(() -> cache.get("key", () -> {
				throw new IllegalStateException("database down");
			})).isInstanceOf(IllegalStateException.class);

			assertThat(cache.get("key", () -> this.figures)).isEqualTo(this.figures);
		});
	}

	/** With the Redis timeouts and the circuit of application.yaml. */
	private void withSilentRedis(CacheTest test) {
		new ApplicationContextRunner()
			.withInitializer(new ConfigDataApplicationContextInitializer())
			.withPropertyValues("spring.data.redis.host=127.0.0.1",
					"spring.data.redis.port=" + this.silentServer.getLocalPort())
			.withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class))
			.run(context -> {
				var properties = context.getEnvironment();
				String circuit = "resilience4j.circuitbreaker.instances.dashboardCache.";
				CircuitBreakerConfig config = CircuitBreakerConfig.custom()
					.slidingWindowSize(properties.getRequiredProperty(circuit + "sliding-window-size", Integer.class))
					.minimumNumberOfCalls(
							properties.getRequiredProperty(circuit + "minimum-number-of-calls", Integer.class))
					.build();
				test.run(new IndicatorsCache(context.getBean(StringRedisTemplate.class), JsonMapper.builder().build(),
						CircuitBreakerRegistry.of(config), this.registry));
			});
	}

	private static void awaitUninterruptibly(CountDownLatch latch) {
		try {
			latch.await();
		}
		catch (InterruptedException exception) {
			throw new IllegalStateException(exception);
		}
	}

	@FunctionalInterface
	private interface CacheTest {

		void run(IndicatorsCache cache) throws Exception;

	}

}
