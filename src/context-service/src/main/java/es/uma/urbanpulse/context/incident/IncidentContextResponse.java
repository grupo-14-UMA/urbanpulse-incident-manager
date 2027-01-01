package es.uma.urbanpulse.context.incident;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Contexto de una incidencia en el momento en que se registró.")
public record IncidentContextResponse(
		ContextStatus status,
		@Schema(description = "Nulo si no hay datos del tiempo.", nullable = true) Weather weather,
		@Schema(description = "Elementos urbanos cercanos, del más próximo al más lejano: hasta 5 por conjunto.")
		List<NearbyElement> nearby,
		@Schema(description = "Fuentes que hay que citar al mostrar el contexto.",
				example = "[\"Datos abiertos del Ayuntamiento de Málaga (CC BY-SA 4.0)\"]")
		List<String> attribution,
		Instant computedAt) {

	public record Weather(double temperature, double precipitation, String condition, Instant observedAt,
			String source) {
	}

}
