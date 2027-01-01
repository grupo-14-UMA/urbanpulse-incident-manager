package es.uma.urbanpulse.dashboard;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cache-aside over Redis. Redis is optional: if it fails, the figures are computed.
 *
 * <p>Simultaneous requests for the same key share one lookup and one computation. Spring Cache does not do it:
 * the {@code sync} of its Redis cache computes once per request, or locks the whole cache.</p>
 */
@Component
class IndicatorsCache {

	static final Duration TTL = Duration.ofSeconds(60);
	/**
	 * For each of the two operations. The timeouts of the client are not enough: with Redis down, its requests open the
	 * connection one after another and their waits add up.
	 */
	static final Duration OPERATION_LIMIT = Duration.ofMillis(200);

	private static final Logger log = LoggerFactory.getLogger(IndicatorsCache.class);

	private final StringRedisTemplate redis;
	private final JsonMapper json;
	private final CircuitBreaker circuitBreaker;
	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
	private final Counter hits;
	private final Counter misses;
	private final Counter errors;
	private final ConcurrentMap<String, CompletableFuture<DashboardIndicators>> inProgress = new ConcurrentHashMap<>();

	IndicatorsCache(StringRedisTemplate redis, JsonMapper json, CircuitBreakerRegistry circuitBreakers,
			MeterRegistry registry) {
		this.redis = redis;
		this.json = json;
		this.circuitBreaker = circuitBreakers.circuitBreaker("dashboardCache");
		this.hits = registry.counter("dashboard.indicators.cache", "result", "hit");
		this.misses = registry.counter("dashboard.indicators.cache", "result", "miss");
		this.errors = registry.counter("dashboard.indicators.cache", "result", "error");
	}

	/** The first connection of a cold JVM takes longer than a request waits. */
	@EventListener(ApplicationReadyEvent.class)
	void connect() {
		executor.execute(() -> {
			try {
				redis.hasKey("dashboard:indicators");
			}
			catch (RuntimeException exception) {
				failed("connection failed", exception);
			}
		});
	}

	DashboardIndicators get(String key, Supplier<DashboardIndicators> computation) {
		CompletableFuture<DashboardIndicators> mine = new CompletableFuture<>();
		CompletableFuture<DashboardIndicators> running = inProgress.putIfAbsent(key, mine);
		if (running != null) {
			return await(running);
		}
		try {
			DashboardIndicators indicators = readOrCompute(key, computation);
			mine.complete(indicators);
			return indicators;
		}
		catch (Throwable failure) {
			mine.completeExceptionally(failure);
			throw failure;
		}
		finally {
			inProgress.remove(key, mine);
		}
	}

	private DashboardIndicators readOrCompute(String key, Supplier<DashboardIndicators> computation) {
		String stored;
		try {
			stored = callRedis(() -> redis.opsForValue().get(key));
			if (stored != null) {
				DashboardIndicators indicators = json.readValue(stored, DashboardIndicators.class);
				hits.increment();
				return indicators;
			}
		}
		catch (RuntimeException exception) {
			failed("read failed", exception);
			// Without trying to write: it would add a second wait.
			return computation.get();
		}
		misses.increment();
		DashboardIndicators indicators = computation.get();
		try {
			String value = json.writeValueAsString(indicators);
			callRedis(() -> {
				redis.opsForValue().set(key, value, TTL);
				return null;
			});
		}
		catch (RuntimeException exception) {
			failed("write failed", exception);
		}
		return indicators;
	}

	private String callRedis(Supplier<String> operation) {
		return circuitBreaker.executeSupplier(() -> await(CompletableFuture.supplyAsync(operation, executor)
				.orTimeout(OPERATION_LIMIT.toMillis(), TimeUnit.MILLISECONDS)));
	}

	private void failed(String reason, RuntimeException exception) {
		errors.increment();
		// While the circuit is open nothing is sent to Redis, and the failures that opened it are already logged.
		if (!(exception instanceof CallNotPermittedException)) {
			log.atWarn().setMessage("Dashboard cache failed")
					.addKeyValue("reason", reason)
					.addKeyValue("errorType", (exception instanceof CompletionException ? exception.getCause() : exception)
							.getClass().getSimpleName())
					.log();
		}
	}

	private static <T> T await(CompletableFuture<T> running) {
		try {
			return running.join();
		}
		catch (CompletionException exception) {
			if (exception.getCause() instanceof RuntimeException cause) {
				throw cause;
			}
			throw exception;
		}
	}

}
