package es.uma.urbanpulse.audit;

import java.time.Instant;
import java.util.UUID;

record AuditFilter(UUID incidentId, UUID actorId, String role, String type, Instant from, Instant to) {
}
