package es.uma.urbanpulse.context.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param radiusMeters how far from the incident an urban element is still nearby
 * @param retryDelay how long a failed event waits in the retry queue
 */
@ConfigurationProperties("urbanpulse.context")
public record ContextProperties(int radiusMeters, Duration retryDelay) {

	public ContextProperties {
		if (radiusMeters <= 0) {
			throw new IllegalArgumentException("CONTEXT_RADIUS_METERS must be positive");
		}
		if (retryDelay == null || !retryDelay.isPositive()) {
			throw new IllegalArgumentException("CONTEXT_RETRY_DELAY must be positive");
		}
	}

}
