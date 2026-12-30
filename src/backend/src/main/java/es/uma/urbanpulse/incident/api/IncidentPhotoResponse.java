package es.uma.urbanpulse.incident.api;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Fotografía adjunta a una incidencia.")
public record IncidentPhotoResponse(
		UUID id,
		@Schema(description = "Ruta relativa de la API para descargar la fotografía.", example = "/api/incidents/019b5c3e-7a10-7c42-8f1b-6d2e9f3a21bc/photos/019b5c3f-1d22-7a05-9c3e-4b7f0a9d8e11")
		String url,
		@Schema(description = "Tipo MIME de la fotografía.", example = "image/jpeg")
		String contentType,
		@Schema(description = "Tamaño del archivo en bytes.", example = "184320")
		long sizeBytes,
		@Schema(description = "Si la adjuntó el técnico. Si no, es de un reporte.", example = "false")
		boolean fromTechnician,
		@Schema(
				description = "Fecha de subida en UTC, en ISO-8601 con milisegundos y sufijo Z.",
				type = "string",
				format = "date-time",
				example = "2026-11-07T10:15:30.123Z")
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ss.SSSX", timezone = "UTC")
		Instant createdAt) {
}
