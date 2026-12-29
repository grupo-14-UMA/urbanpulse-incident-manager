package es.uma.urbanpulse.incident;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.cloudinary.Cloudinary;
import com.cloudinary.Configuration;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;

/**
 * Stores the photos in Cloudinary with authenticated delivery (ADR-0026).
 *
 * <p>The SDK only signs. The calls use the JDK client because the SDK's own one repeats 429 and 503 by itself and
 * has no limit for the whole call, which would break the limits on retries and time.
 */
@Component
@ConditionalOnProperty(name = "urbanpulse.storage.provider", havingValue = "cloudinary", matchIfMissing = true)
public class CloudinaryPhotoStorage implements PhotoStorage {

	static final String RESILIENCE_INSTANCE = "photoStorage";
	static final Duration URL_LIFETIME = Duration.ofMinutes(5);

	private static final Logger log = LoggerFactory.getLogger(CloudinaryPhotoStorage.class);
	private static final String DELIVERY_TYPE = "authenticated";
	private static final Duration DELETE_TIMEOUT = Duration.ofSeconds(5);
	/** No retry starts with less time left than this: it covers the longest wait between attempts. */
	private static final Duration MIN_TIME_FOR_RETRY = Duration.ofSeconds(1);

	/** Null without valid credentials. */
	private final Cloudinary cloudinary;
	private final Duration attemptTimeout;
	private final Retry retry;
	private final CircuitBreaker circuitBreaker;
	private final HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	public CloudinaryPhotoStorage(
			@Value("${urbanpulse.storage.cloudinary-url:}") String cloudinaryUrl,
			@Value("${urbanpulse.storage.attempt-timeout}") Duration attemptTimeout,
			RetryRegistry retryRegistry,
			CircuitBreakerRegistry circuitBreakerRegistry) {
		this.cloudinary = connect(cloudinaryUrl);
		this.attemptTimeout = attemptTimeout;
		this.retry = retryRegistry.retry(RESILIENCE_INSTANCE);
		this.circuitBreaker = circuitBreakerRegistry.circuitBreaker(RESILIENCE_INSTANCE);
		if (this.cloudinary == null) {
			log.atWarn().setMessage("Photo storage not configured")
					.addKeyValue("reason", cloudinaryUrl.isBlank() ? "missing CLOUDINARY_URL" : "invalid CLOUDINARY_URL")
					.log();
		}
	}

	@Override
	public void store(String storageKey, byte[] content, String contentType, Duration timeLimit) {
		requireConfigured();
		long deadline = System.nanoTime() + timeLimit.toNanos();
		AtomicBoolean mayBeStored = new AtomicBoolean();
		try {
			this.retry.executeRunnable(() -> {
				Duration timeLeft = Duration.ofNanos(deadline - System.nanoTime());
				if (!timeLeft.isPositive()) {
					throw new PhotoStorageUnavailableException(
							PhotoStorageUnavailableException.TIME_LIMIT, mayBeStored.get());
				}
				Duration timeout = timeLeft.compareTo(this.attemptTimeout) < 0 ? timeLeft : this.attemptTimeout;
				try {
					this.circuitBreaker.executeRunnable(() -> upload(storageKey, content, timeout));
				}
				catch (CloudinaryFailureException.Temporary failure) {
					mayBeStored.set(true);
					if (deadline - System.nanoTime() < MIN_TIME_FOR_RETRY.toNanos()) {
						throw new PhotoStorageUnavailableException(failure.getReason(), true);
					}
					throw failure;
				}
			});
		}
		catch (CallNotPermittedException exception) {
			throw new PhotoStorageUnavailableException(
					PhotoStorageUnavailableException.CIRCUIT_OPEN, mayBeStored.get());
		}
		catch (CloudinaryFailureException failure) {
			throw new PhotoStorageUnavailableException(failure.getReason(), mayBeStored.get());
		}
	}

	@Override
	public URI temporaryUrl(String storageKey, String contentType) {
		requireConfigured();
		try {
			return URI.create(this.cloudinary.privateDownload(storageKey, format(contentType), Map.of(
					"type", DELIVERY_TYPE,
					"expires_at", Instant.now().plus(URL_LIFETIME).getEpochSecond())));
		}
		catch (Exception exception) {
			throw new IllegalStateException("Could not sign the photo URL", exception);
		}
	}

	@Override
	public void delete(String storageKey) {
		requireConfigured();
		call("destroy", signedParameters(storageKey), null, DELETE_TIMEOUT);
	}

	private void upload(String storageKey, byte[] content, Duration timeout) {
		Map<String, Object> parameters = new HashMap<>();
		// A retry replaces what an earlier attempt may have stored, so there is never a second copy.
		parameters.put("overwrite", "true");
		parameters.putAll(unsignedParameters(storageKey));
		this.cloudinary.signRequest(parameters, Map.of());
		call("upload", parameters, content, timeout);
	}

	private Map<String, Object> signedParameters(String storageKey) {
		Map<String, Object> parameters = unsignedParameters(storageKey);
		this.cloudinary.signRequest(parameters, Map.of());
		return parameters;
	}

	private static Map<String, Object> unsignedParameters(String storageKey) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("public_id", storageKey);
		parameters.put("type", DELIVERY_TYPE);
		parameters.put("timestamp", String.valueOf(Instant.now().getEpochSecond()));
		return parameters;
	}

	private void call(String action, Map<String, Object> parameters, byte[] file, Duration timeout) {
		String boundary = "urbanpulse-" + UUID.randomUUID();
		HttpRequest request = HttpRequest.newBuilder(URI.create(this.cloudinary.cloudinaryApiUrl(action, Map.of())))
				.header("Content-Type", "multipart/form-data; boundary=" + boundary)
				.POST(HttpRequest.BodyPublishers.ofByteArray(multipart(boundary, parameters, file)))
				.build();
		CompletableFuture<HttpResponse<Void>> response =
				this.httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding());
		int status;
		try {
			status = response.get(timeout.toNanos(), TimeUnit.NANOSECONDS).statusCode();
		}
		catch (TimeoutException exception) {
			// Closes the connection, so that the abandoned call does not go on.
			response.cancel(true);
			throw new CloudinaryFailureException.Temporary("timeout");
		}
		catch (ExecutionException exception) {
			throw new CloudinaryFailureException.Temporary("connection");
		}
		catch (InterruptedException exception) {
			response.cancel(true);
			Thread.currentThread().interrupt();
			throw new PhotoStorageUnavailableException("interrupted", true);
		}
		if (status == 429 || status >= 500) {
			throw new CloudinaryFailureException.Temporary("http_" + status);
		}
		if (status != 200) {
			throw new CloudinaryFailureException.Permanent("http_" + status);
		}
	}

	private static byte[] multipart(String boundary, Map<String, Object> parameters, byte[] file) {
		ByteArrayOutputStream body = new ByteArrayOutputStream(file == null ? 1024 : file.length + 1024);
		parameters.forEach((name, value) -> body.writeBytes(("--" + boundary + "\r\n"
				+ "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
				+ value + "\r\n").getBytes(StandardCharsets.UTF_8)));
		if (file != null) {
			body.writeBytes(("--" + boundary + "\r\n"
					+ "Content-Disposition: form-data; name=\"file\"; filename=\"file\"\r\n"
					+ "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
			body.writeBytes(file);
			body.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
		}
		body.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
		return body.toByteArray();
	}

	private void requireConfigured() {
		if (this.cloudinary == null) {
			throw new PhotoStorageUnavailableException(PhotoStorageUnavailableException.NOT_CONFIGURED, false);
		}
	}

	/** Never logs or throws the URL: it contains the API secret. */
	private static Cloudinary connect(String cloudinaryUrl) {
		if (cloudinaryUrl.isBlank()) {
			return null;
		}
		try {
			Configuration configuration = Configuration.from(cloudinaryUrl.trim());
			if (configuration.cloudName == null || configuration.apiKey == null || configuration.apiSecret == null) {
				return null;
			}
			// The strategies are the SDK's HTTP clients, which are not used.
			configuration.loadStrategies = false;
			return new Cloudinary(configuration.asMap());
		}
		catch (RuntimeException exception) {
			return null;
		}
	}

	private static String format(String contentType) {
		return switch (contentType) {
			case "image/jpeg" -> "jpg";
			case "image/png" -> "png";
			case "image/webp" -> "webp";
			default -> throw new IllegalArgumentException("Unsupported photo type: " + contentType);
		};
	}

}
