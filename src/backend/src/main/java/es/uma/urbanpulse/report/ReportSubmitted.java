package es.uma.urbanpulse.report;

import java.util.UUID;

/** Payload of the event of a new report, whether it creates its incident or joins an open one. */
record ReportSubmitted(UUID reportId, boolean newIncident, double latitude, double longitude, Integer categoryId) {
}
