package es.uma.urbanpulse.incident;

import java.util.UUID;

/** Payload of the event of an assignment, which follows the one of its status change. */
record IncidentAssigned(UUID technicianId) {
}
