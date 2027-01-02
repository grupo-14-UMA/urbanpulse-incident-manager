package es.uma.urbanpulse.context.weather;

import java.time.Duration;
import java.util.Optional;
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
import tools.jackson.databind.ObjectMapper;

/**
 * Cache-aside over Redis, with one key per cell. Redis is optional: if it fails, the weather is requested.
 * Simultaneous lookups of the same cell share one request.
 */
@Component
class WeatherCache {

	static final String RESILIENCE_INSTANCE = "weatherCache";
	static final Duration TTL = Duration.ofMinutes(30);
	/** For each operation. With Redis down, the timeouts of the client add up when several wait for the connection. */
	static final Duration OPERATION_LIMIT = Duration.ofMillis(500);

	private static final Logger log = LoggerFactory.getLogger(WeatherCache.class);

	private final StringRedisTemplate redis;
	private final ObjectMapper json;
	private final CircuitBreaker circuitBreaker;
	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
	private final Counter hits;
	private final Counter misses;
	private final Counter errors;
	private final ConcurrentMap<String, CompletableFuture<Optional<Weather>>> inProgress = new ConcurrentHashMap<>();

	WeatherCache(StringRedisTemplate redis, ObjectMapper json, CircuitBreakerRegistry circuitBreakers,
			MeterRegistry registry) {
		this.redis = redis;
		this.json = json;
		this.circuitBreaker = circuitBreakers.circuitBreaker(RESILIENCE_INSTANCE);
		this.hits = registry.counter("context.weather.cache", "result", "hit");
		this.misses = registry.counter("context.weather.cache", "result", "miss");
		this.errors = registry.counter("context.weather.cache", "result", "error");
	}

	/** The first connection of a cold JVM takes longer than an event waits. */
	@EventListener(ApplicationReadyEvent.class)
	void connect() {
		this.executor.execute(() -> {
			try {
				this.redis.hasKey("weather");
			}
			catch (RuntimeException exception) {
				failed("connection failed", exception);
			}
		});
	}

	/** An empty result of the request is not stored. */
	Optional<Weather> get(String cell, Supplier<Optional<Weather>> request) {
		CompletableFuture<Optional<Weather>> mine = new CompletableFuture<>();
		CompletableFuture<Optional<Weather>> running = this.inProgress.putIfAbsent(cell, mine);
		if (running != null) {
			return await(running);
		}
		try {
			Optional<Weather> weather = readOrRequest("weather:" + cell, request);
			mine.complete(weather);
			return weather;
		}
		catch (Throwable failure) {
			mine.completeExceptionally(failure);
			throw failure;
		}
		finally {
			this.inProgress.remove(cell, mine);
		}
	}

	private Optional<Weather> readOrRequest(String key, Supplier<Optional<Weather>> request) {
		try {
			String stored = callRedis(() -> this.redis.opsForValue().get(key));
			if (stored != null) {
				Weather weather = this.json.readValue(stored, Weather.class);
				this.hits.increment();
				return Optional.of(weather);
			}
		}
		catch (RuntimeException exception) {
			failed("read failed", exception);
			// Without trying to write: it would add a second wait.
			return request.get();
		}
		this.misses.increment();
		Optional<Weather> requested = request.get();
		requested.ifPresent(weather -> write(key, weather));
		return requested;
	}

	private void write(String key, Weather weather) {
		try {
			String value = this.json.writeValueAsString(weather);
			callRedis(() -> {
				this.redis.opsForValue().set(key, value, TTL);
				return null;
			});
		}
		catch (RuntimeException exception) {
			failed("write failed", exception);
		}
	}

	private String callRedis(Supplier<String> operation) {
		return this.circuitBreaker.executeSupplier(() -> await(CompletableFuture.supplyAsync(operation, this.executor)
			.orTimeout(OPERATION_LIMIT.toMillis(), TimeUnit.MILLISECONDS)));
	}

	private void failed(String reason, RuntimeException exception) {
		this.errors.increment();
		// While the circuit is open nothing is sent to Redis, and the failures that opened it are already logged.
		if (!(exception instanceof CallNotPermittedException)) {
			Throwable cause = exception instanceof CompletionException ? exception.getCause() : exception;
			log.atWarn().setMessage("Weather cache failed")
				.addKeyValue("reason", reason)
				.addKeyValue("errorType", cause.getClass().getSimpleName())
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
