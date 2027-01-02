package es.uma.urbanpulse.context.weather;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import es.uma.urbanpulse.context.config.ContextProperties;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Requests the current weather of a point (ADR-0009). Never logs the URL, which contains the API key. */
@Component
class OpenWeatherMap {

	static final String RESILIENCE_INSTANCE = "weather";

	private static final String SOURCE = "OpenWeatherMap";

	private static final Logger log = LoggerFactory.getLogger(OpenWeatherMap.class);

	private final HttpClient http = HttpClient.newHttpClient();
	private final String url;
	private final String apiKey;
	private final Duration attemptTimeout;
	private final Retry retry;
	private final CircuitBreaker circuitBreaker;
	private final MeterRegistry registry;
	private final ObjectMapper json;

	OpenWeatherMap(ContextProperties properties,
			@Value("${urbanpulse.context.weather.api-key:}") String apiKey,
			@Value("${urbanpulse.context.weather.attempt-timeout}") Duration attemptTimeout, RetryRegistry retries,
			CircuitBreakerRegistry circuitBreakers, MeterRegistry registry, ObjectMapper json) {
		this.url = properties.weather().url();
		this.apiKey = apiKey.trim();
		this.attemptTimeout = attemptTimeout;
		this.retry = retries.retry(RESILIENCE_INSTANCE);
		this.circuitBreaker = circuitBreakers.circuitBreaker(RESILIENCE_INSTANCE);
		this.registry = registry;
		this.json = json;
		if (!isConfigured()) {
			log.atWarn().setMessage("Weather provider not configured")
				.addKeyValue("reason", "missing OPENWEATHERMAP_API_KEY")
				.log();
		}
	}

	boolean isConfigured() {
		return !this.apiKey.isEmpty();
	}

	/** Blocks until an attempt works or the last one fails, which takes up to about a minute. */
	Optional<Weather> current(double latitude, double longitude) {
		try {
			return Optional.of(this.retry.executeSupplier(
					() -> this.circuitBreaker.executeSupplier(() -> attempt(latitude, longitude))));
		}
		catch (WeatherRequestException | CallNotPermittedException exception) {
			// Each failed call is already logged.
			return Optional.empty();
		}
	}

	private Weather attempt(double latitude, double longitude) {
		try {
			Weather weather = request(latitude, longitude);
			count("success");
			return weather;
		}
		catch (WeatherRequestException failure) {
			count(failure.getReason());
			log.atWarn().setMessage("Weather request failed").addKeyValue("reason", failure.getReason()).log();
			throw failure;
		}
	}

	private Weather request(double latitude, double longitude) {
		HttpResponse<String> response = send(httpRequest(latitude, longitude));
		int status = response.statusCode();
		if (status == 200) {
			return read(response.body());
		}
		if (status >= 400 && status < 500 && status != 408 && status != 429) {
			throw new WeatherRequestException.Permanent("http_" + status);
		}
		throw new WeatherRequestException.Temporary("http_" + status);
	}

	private HttpRequest httpRequest(double latitude, double longitude) {
		try {
			return HttpRequest.newBuilder(URI.create(this.url + "/data/2.5/weather?units=metric&lang=es&lat=" + latitude
					+ "&lon=" + longitude + "&appid=" + URLEncoder.encode(this.apiKey, StandardCharsets.UTF_8)))
				.GET()
				.build();
		}
		catch (IllegalArgumentException exception) {
			// Without the cause: its message contains the URL.
			throw new WeatherRequestException.Permanent("invalid_url");
		}
	}

	private HttpResponse<String> send(HttpRequest request) {
		CompletableFuture<HttpResponse<String>> call = this.http.sendAsync(request,
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		try {
			// The timeout of HttpRequest ends with the headers; this one also covers a body that stalls.
			return call.get(this.attemptTimeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException exception) {
			call.cancel(true);
			throw new WeatherRequestException.Temporary("timeout");
		}
		catch (ExecutionException exception) {
			throw new WeatherRequestException.Temporary("connection");
		}
		catch (InterruptedException exception) {
			call.cancel(true);
			Thread.currentThread().interrupt();
			// Not a failure of the provider, so the event is tried again. Stopping the service does not interrupt this
			// thread: the event stays unacknowledged and the broker delivers it again.
			throw new IllegalStateException("Weather request interrupted", exception);
		}
	}

	private Weather read(String body) {
		JsonNode root;
		try {
			root = this.json.readTree(body);
		}
		catch (JacksonException exception) {
			throw new WeatherRequestException.Temporary("invalid_response");
		}
		JsonNode temperature = root.path("main").path("temp");
		JsonNode condition = root.path("weather").path(0).path("description");
		JsonNode observedAt = root.path("dt");
		if (!temperature.isNumber() || !condition.isString() || !observedAt.isIntegralNumber()) {
			throw new WeatherRequestException.Temporary("invalid_response");
		}
		// The provider leaves out the rain and the snow when there is none.
		double precipitation = root.path("rain").path("1h").asDouble(0) + root.path("snow").path("1h").asDouble(0);
		return new Weather(temperature.asDouble(), precipitation, condition.asString(),
				Instant.ofEpochSecond(observedAt.asLong()), SOURCE);
	}

	private void count(String result) {
		this.registry.counter("context.weather.calls", "result", result).increment();
	}

}
