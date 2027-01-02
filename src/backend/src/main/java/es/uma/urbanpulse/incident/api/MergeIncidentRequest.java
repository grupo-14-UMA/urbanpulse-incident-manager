package es.uma.urbanpulse.incident.api;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Incidencia que se fusiona en otra.")
public record MergeIncidentRequest(
		@NotNull(message = "Indica la incidencia que quieres fusionar.")
		@Schema(description = "Incidencia cuyos reportes pasan a la de la ruta. Queda fusionada.")
		UUID sourceIncidentId) {
}
