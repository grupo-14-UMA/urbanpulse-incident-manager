package es.uma.urbanpulse.outbox;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonRawValue;

import es.uma.urbanpulse.user.Role;

/** An event, with the JSON envelope that every consumer receives (DD-001, section 7.2). */
record OutboxEvent(UUID eventId, String type, int version, Instant occurredAt, UUID incidentId, String requestId,
		Actor actor, @JsonRawValue String payload) {

	record Actor(UUID userId, Role role) {
	}

}
