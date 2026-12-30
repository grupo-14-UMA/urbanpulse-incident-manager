package es.uma.urbanpulse.report.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

import es.uma.urbanpulse.incident.IncidentStatus;
import es.uma.urbanpulse.incident.api.IncidentPhotoResponse;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Reporte de un ciudadano. Nunca indica quién lo envió.")
public record ReportResponse(
		UUID id,
		@Schema(description = "Incidencia a la que pertenece.")
		UUID incidentId,
		@Schema(description = "Estado de la incidencia a la que pertenece.", example = "REPORTED")
		IncidentStatus incidentStatus,
		String title,
		String description,
		double latitude,
		double longitude,
		@Schema(description = "Categoría que propuso el ciudadano.", nullable = true)
		Integer categoryId,
		@Schema(nullable = true)
		String categoryName,
		@Schema(
				description = "Fecha de envío: instante en UTC, en ISO-8601 con milisegundos y sufijo Z.",
				type = "string",
				format = "date-time",
				example = "2026-11-07T10:15:30.123Z")
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSX", timezone = "UTC")
		Instant createdAt,
		@Schema(description = "Incidencia de la que vino el reporte por una fusión. Nula si no ha cambiado de incidencia.",
				nullable = true)
		UUID mergedFromIncidentId,
		@Schema(description = "Fotografías del reporte. La lista de reportes propios no las incluye.")
		List<IncidentPhotoResponse> photos) {

	public ReportResponse {
		photos = photos == null ? List.of() : List.copyOf(photos);
	}
}
