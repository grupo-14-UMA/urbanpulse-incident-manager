package es.uma.urbanpulse.audit;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

record AuditEvent(UUID eventId, String type, int version, Instant occurredAt, UUID incidentId, String requestId,
		Actor actor, JsonNode payload) {

	record Actor(UUID userId, String role) {
	}

}
