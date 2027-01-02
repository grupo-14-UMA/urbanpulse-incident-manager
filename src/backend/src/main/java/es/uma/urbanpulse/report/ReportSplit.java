package es.uma.urbanpulse.report;

import java.util.UUID;

/** Payload of the event of a split. The coordinates give the new incident its context. */
record ReportSplit(UUID reportId, UUID fromIncidentId, UUID newIncidentId, double latitude, double longitude) {
}
