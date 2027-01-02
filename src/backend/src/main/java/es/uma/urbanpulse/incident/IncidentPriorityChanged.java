package es.uma.urbanpulse.incident;

/** Payload of the event of a new priority, or of a new justification: then both priorities are the same. */
record IncidentPriorityChanged(IncidentPriority from, IncidentPriority to, String justification) {
}
