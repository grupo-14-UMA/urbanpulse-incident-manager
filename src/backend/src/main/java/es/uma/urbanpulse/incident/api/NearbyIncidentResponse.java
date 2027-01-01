package es.uma.urbanpulse.incident.api;

import java.util.UUID;

import es.uma.urbanpulse.incident.IncidentStatus;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Incidencia abierta a la que un ciudadano puede sumarse, sin datos de los reportes de otros.")
public record NearbyIncidentResponse(
		UUID id,
		String title,
		@Schema(nullable = true)
		Integer categoryId,
		@Schema(nullable = true)
		String categoryName,
		IncidentStatus status,
		@Schema(description = "Número de reportes que agrupa.", example = "3")
		int reportCount,
		@Schema(description = "Latitud redondeada a 4 decimales.", example = "36.7196")
		double latitude,
		@Schema(description = "Longitud redondeada a 4 decimales.", example = "-4.4216")
		double longitude,
		@Schema(description = "Indica si el ciudadano ya tiene un reporte en ella.")
		boolean reportedByMe,
		@Schema(description = "Identificador del reporte propio, solo presente si reportedByMe es true.", nullable = true)
		UUID ownReportId) {
}
