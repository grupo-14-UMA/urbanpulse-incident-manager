package es.uma.urbanpulse.audit.entry;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

public record AuditEntry(UUID id, UUID eventId, String type, UUID incidentId, UUID actorId, String role, Instant occurredAt,
		Instant recordedAt, JsonNode before, JsonNode after) {
}
