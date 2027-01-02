package es.uma.urbanpulse.context.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import es.uma.urbanpulse.context.config.ContextProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class OpenWeatherMapTests {

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "https://api.openweathermap.org ", "api.openweathermap.org", "ftp://host", "https://",
			"https://host?appid=x" })
	void theServiceDoesNotStartWithAnInvalidUrl(String url) {
		assertThatIllegalArgumentException().isThrownBy(() -> new ContextProperties.Weather(url))
			.withMessage("OPENWEATHERMAP_URL must be an http or https URL");
	}

	@Test
	void aUrlThatCannotBeBuiltDoesNotShowTheKey(CapturedOutput output) {
		ContextProperties.Weather weather = mock();
		when(weather.url()).thenReturn("https://host ");
		ContextProperties properties = mock();
		when(properties.weather()).thenReturn(weather);
		OpenWeatherMap provider = new OpenWeatherMap(properties, "secret-key", Duration.ofSeconds(1),
				RetryRegistry.of(RetryConfig.custom().maxAttempts(1).build()), CircuitBreakerRegistry.ofDefaults(),
				new SimpleMeterRegistry(), new JsonMapper());

		assertThat(provider.current(36.72, -4.42)).isEmpty();

		assertThat(output.getAll()).contains("Weather request failed").doesNotContain("secret-key", "appid");
	}

}
