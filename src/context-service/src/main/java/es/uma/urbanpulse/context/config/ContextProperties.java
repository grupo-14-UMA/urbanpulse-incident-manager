package es.uma.urbanpulse.context.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param radiusMeters how far from the incident an urban element is still nearby
 * @param retryDelay how long a failed event waits in the retry queue
 * @param weather the provider of the weather
 */
@ConfigurationProperties("urbanpulse.context")
public record ContextProperties(int radiusMeters, Duration retryDelay, Weather weather) {

	public ContextProperties {
		if (radiusMeters <= 0) {
			throw new IllegalArgumentException("CONTEXT_RADIUS_METERS must be positive");
		}
		if (retryDelay == null || !retryDelay.isPositive()) {
			throw new IllegalArgumentException("CONTEXT_RETRY_DELAY must be positive");
		}
		if (weather == null) {
			throw new IllegalArgumentException("urbanpulse.context.weather is required");
		}
	}

	/** @param url without the path, the parameters or the API key */
	public record Weather(String url) {

		public Weather {
			if (!isHttpUrl(url)) {
				throw new IllegalArgumentException("OPENWEATHERMAP_URL must be an http or https URL");
			}
		}

		private static boolean isHttpUrl(String url) {
			if (url == null) {
				return false;
			}
			try {
				URI uri = new URI(url);
				return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
						&& uri.getHost() != null && uri.getQuery() == null && uri.getFragment() == null;
			}
			catch (URISyntaxException exception) {
				return false;
			}
		}

	}

}
