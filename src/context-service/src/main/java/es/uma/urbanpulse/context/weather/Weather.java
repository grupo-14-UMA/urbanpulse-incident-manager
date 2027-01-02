package es.uma.urbanpulse.context.weather;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Tiempo que hacía en la zona cuando se registró la incidencia.")
public record Weather(
		@Schema(description = "Grados Celsius.", example = "18.4") double temperature,
		@Schema(description = "Lluvia y nieve, en mm/h.", example = "0.6") double precipitation,
		@Schema(example = "lluvia ligera") String condition,
		Instant observedAt,
		@Schema(example = "OpenWeatherMap") String source) {

	/** The wording that the provider requires. */
	public static final String ATTRIBUTION = "Weather data provided by OpenWeather (ODbL)";

}
