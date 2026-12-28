package es.uma.urbanpulse.incident.api;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Datos para asignar una incidencia a un técnico.")
public record AssignIncidentRequest(
		@NotNull(message = "Elige un técnico.")
		@Schema(description = "Identificador del técnico.", example = "019b0000-0000-7000-8000-000000000002")
		UUID technicianId) {
}
