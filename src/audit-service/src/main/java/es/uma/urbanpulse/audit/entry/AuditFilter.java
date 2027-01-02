package es.uma.urbanpulse.audit.entry;

import java.time.Instant;
import java.util.UUID;

import es.uma.urbanpulse.audit.api.InvalidParameterException;

/** What an entry must match. A {@code null} does not filter. */
record AuditFilter(UUID incidentId, UUID actorId, String role, String type, Instant from, Instant to) {

	private static final Instant MIN_INSTANT = Instant.parse("0001-01-01T00:00:00Z");
	private static final Instant MAX_INSTANT = Instant.parse("9999-12-31T23:59:59Z");

	/** Rejects the values that PostgreSQL cannot compare, which would end in a 500. */
	void validate() {
		requireText("role", this.role);
		requireText("type", this.type);
		requireStorable("from", this.from);
		requireStorable("to", this.to);
		if (this.from != null && this.to != null && !this.from.isBefore(this.to)) {
			throw new InvalidParameterException("from", "El inicio del intervalo debe ser anterior al final.");
		}
	}

	static boolean isStorable(Instant instant) {
		return !instant.isBefore(MIN_INSTANT) && !instant.isAfter(MAX_INSTANT);
	}

	private static void requireText(String parameter, String value) {
		if (value != null && value.chars().anyMatch(Character::isISOControl)) {
			throw new InvalidParameterException(parameter, "El filtro contiene caracteres no válidos.");
		}
	}

	private static void requireStorable(String parameter, Instant value) {
		if (value != null && !isStorable(value)) {
			throw new InvalidParameterException(parameter, "La fecha está fuera del rango admitido.");
		}
	}

}
