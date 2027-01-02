package es.uma.urbanpulse.incident.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

import es.uma.urbanpulse.incident.IncidentPriority;
import es.uma.urbanpulse.incident.IncidentStatus;
import es.uma.urbanpulse.user.TechnicianResponse;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Incidencia devuelta por la API.")
public record IncidentResponse(
		UUID id,
		String title,
		@Schema(description = "Descripción del problema. El ciudadano recibe siempre la de su propio reporte.")
		String description,
		double latitude,
		double longitude,
		Integer categoryId,
		String categoryName,
		@Schema(description = "Código del estado. REPORTED se muestra al ciudadano como Registrada.", example = "REPORTED")
		IncidentStatus status,
		@Schema(
				description = "Fecha de registro: instante en UTC, en ISO-8601 con milisegundos y sufijo Z.",
				type = "string",
				format = "date-time",
				example = "2026-11-07T10:15:30.123Z")
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSX", timezone = "UTC")
		Instant createdAt,
		@Schema(description = "Prioridad manual. Nula si no tiene prioridad.", nullable = true)
		IncidentPriority priority,
		@Schema(description = "Justificación de la prioridad vigente.", nullable = true)
		String priorityJustification,
		@Schema(description = "Técnico asignado. Solo lo ven operadores y técnicos: es nulo para ciudadanos y en el mapa.",
				nullable = true)
		TechnicianResponse assignee,
		@Schema(description = "Número de reportes que agrupa la incidencia. Es 0 si está fusionada.", example = "1")
		int reportCount,
		@Schema(description = "Incidencia que recibió sus reportes al fusionarse. Nula si no está fusionada.",
				nullable = true)
		UUID mergedIntoId,
		@Schema(description = "Fotografías incluidas al consultar el detalle. El personal recibe las 3 primeras de los "
				+ "reportes y las del técnico; el ciudadano, las de su reporte y las del técnico.")
		List<IncidentPhotoResponse> photos) {

	public IncidentResponse {
		photos = photos == null ? List.of() : List.copyOf(photos);
	}
}
