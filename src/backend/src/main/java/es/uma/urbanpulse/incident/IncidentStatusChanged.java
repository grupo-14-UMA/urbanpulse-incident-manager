package es.uma.urbanpulse.incident;

/** Payload of the event of a status change. The note is the reason of a rejection or the note of a resolution. */
record IncidentStatusChanged(IncidentStatus from, IncidentStatus to, String note) {
}
