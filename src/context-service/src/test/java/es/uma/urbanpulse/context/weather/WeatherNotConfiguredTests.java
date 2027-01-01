package es.uma.urbanpulse.context.weather;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class WeatherNotConfiguredTests {

	@Test
	void withoutAKeyItWarnsOnceAndNeverCallsTheProvider(CapturedOutput output) {
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		OpenWeatherMap provider = new OpenWeatherMap("http://localhost:1", " ", Duration.ofSeconds(3),
				RetryRegistry.ofDefaults(), CircuitBreakerRegistry.ofDefaults(), registry, JsonMapper.builder().build());
		// Without a cache: it is not used either.
		WeatherService weather = new WeatherService(provider, null);

		for (double latitude : List.of(36.7, 36.8, 36.9)) {
			assertThat(weather.current(latitude, -4.4)).isEmpty();
		}

		assertThat(output.getAll()).containsOnlyOnce("Weather provider not configured");
		assertThat(registry.find("context.weather.calls").counters()).isEmpty();
	}

	@Test
	void aCellIsAHundredthOfADegree() {
		assertThat(WeatherService.cell(36.7213, -4.4214)).isEqualTo("3672:-442");
		assertThat(WeatherService.cell(36.7249, -4.4151)).isEqualTo("3672:-442");
		assertThat(WeatherService.cell(36.7251, -4.4214)).isEqualTo("3673:-442");
	}

}
