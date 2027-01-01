package es.uma.urbanpulse.context.dataset;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Downloads the GeoJSON documents of the open data portal. */
@Component
class OpenDataPortal {

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration TOTAL_TIMEOUT = Duration.ofSeconds(60);

	private final HttpClient http = HttpClient.newBuilder()
		.connectTimeout(CONNECT_TIMEOUT)
		.followRedirects(HttpClient.Redirect.NORMAL)
		.build();

	private final ObjectMapper json;

	OpenDataPortal(ObjectMapper json) {
		this.json = json;
	}

	/** Returns the document once it is known to be a GeoJSON FeatureCollection. */
	String download(String url) {
		HttpResponse<String> response = get(url);
		if (response.statusCode() != 200) {
			throw new DatasetRefreshException("El portal respondió con el estado " + response.statusCode() + ".");
		}
		JsonNode root;
		try {
			root = this.json.readTree(response.body());
		}
		catch (JacksonException exception) {
			throw new DatasetRefreshException("El portal no devolvió un JSON válido.", exception);
		}
		if (!"FeatureCollection".equals(root.path("type").asString("")) || !root.path("features").isArray()) {
			throw new DatasetRefreshException("El documento no es un FeatureCollection de GeoJSON.");
		}
		return response.body();
	}

	private HttpResponse<String> get(String url) {
		CompletableFuture<HttpResponse<String>> call = this.http.sendAsync(
				HttpRequest.newBuilder(URI.create(url)).GET().build(),
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		try {
			// The timeout of HttpRequest ends with the headers; this one also covers a body that stalls.
			return call.get(TOTAL_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
		}
		catch (TimeoutException exception) {
			call.cancel(true);
			throw new DatasetRefreshException("El portal tardó demasiado en responder.", exception);
		}
		catch (ExecutionException exception) {
			throw new DatasetRefreshException("No se pudo conectar con el portal.", exception.getCause());
		}
		catch (InterruptedException exception) {
			call.cancel(true);
			Thread.currentThread().interrupt();
			throw new DatasetRefreshException("La descarga se interrumpió.", exception);
		}
	}

}
