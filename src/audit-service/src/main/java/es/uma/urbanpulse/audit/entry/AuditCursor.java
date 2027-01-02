package es.uma.urbanpulse.audit.entry;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import es.uma.urbanpulse.audit.api.InvalidParameterException;

record AuditCursor(Instant occurredAt, UUID id) {

	String encode() {
		String value = occurredAt + "|" + id;
		return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
	}

	static AuditCursor decode(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			String decoded = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
			String[] parts = decoded.split("\\|", -1);
			if (parts.length != 2) {
				throw new IllegalArgumentException();
			}
			AuditCursor cursor = new AuditCursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
			if (!AuditFilter.isStorable(cursor.occurredAt())) {
				throw new IllegalArgumentException();
			}
			return cursor;
		}
		catch (RuntimeException exception) {
			throw new InvalidParameterException("cursor", "El cursor de auditoría no es válido.");
		}
	}

}
