package es.uma.urbanpulse.report.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import es.uma.urbanpulse.incident.api.InvalidIncidentRequestException;

/** Opaque position in the reports of an incident, ordered by creation instant and id. */
public record ReportCursor(Instant createdAt, UUID id) {

	private static final String SEPARATOR = "|";

	public String encode() {
		return Base64.getUrlEncoder().withoutPadding()
			.encodeToString((this.createdAt + SEPARATOR + this.id).getBytes(StandardCharsets.UTF_8));
	}

	public static ReportCursor decode(String encoded) {
		try {
			String[] fields = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
				.split("\\|", -1);
			if (fields.length != 2) {
				throw new IllegalArgumentException("Invalid report cursor.");
			}
			return new ReportCursor(Instant.parse(fields[0]), UUID.fromString(fields[1]));
		}
		catch (RuntimeException exception) {
			throw new InvalidIncidentRequestException("cursor", "El cursor no es válido.");
		}
	}

}
