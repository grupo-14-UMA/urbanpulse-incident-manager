package es.uma.urbanpulse.audit.entry;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** An event of the system, as it travels in {@code urbanpulse.events}. */
public record AuditEvent(UUID eventId, String type, int version, Instant occurredAt, UUID incidentId, String requestId,
		Actor actor, JsonNode payload) {

	public record Actor(UUID userId, String role) {
	}

	/** Without these an entry cannot be stored. An unknown type is fine. */
	public void validate() {
		if (this.eventId == null || this.type == null || this.occurredAt == null) {
			throw new IllegalArgumentException("An event needs eventId, type and occurredAt");
		}
	}

}
