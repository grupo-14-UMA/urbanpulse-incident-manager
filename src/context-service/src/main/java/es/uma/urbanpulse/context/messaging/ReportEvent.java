package es.uma.urbanpulse.context.messaging;

import java.time.Instant;
import java.util.UUID;

/** Common envelope of the events (DD-001, section 7.2), with only the fields this service reads. */
record ReportEvent(UUID eventId, String type, int version, Instant occurredAt, UUID incidentId, String requestId,
		Payload payload) {

	static final String REPORT_SUBMITTED = "ReportSubmitted";
	static final String REPORT_SPLIT = "ReportSplit";

	record Payload(Boolean newIncident, UUID newIncidentId, Double latitude, Double longitude) {
	}

	/** Throws if the event is not one that this service understands. */
	void validate() {
		require(this.eventId != null, "eventId");
		require(REPORT_SUBMITTED.equals(this.type) || REPORT_SPLIT.equals(this.type), "type");
		require(this.version == 1, "version");
		require(this.occurredAt != null, "occurredAt");
		require(this.payload != null, "payload");
		require(!REPORT_SUBMITTED.equals(this.type) || this.payload.newIncident() != null, "payload.newIncident");
		if (createsIncident()) {
			require(createdIncidentId() != null, "incidentId");
			require(this.payload.latitude() != null, "payload.latitude");
			require(this.payload.longitude() != null, "payload.longitude");
		}
	}

	/** A citizen who joins an open incident submits a report too, but the incident already has its context. */
	boolean createsIncident() {
		return REPORT_SPLIT.equals(this.type) || Boolean.TRUE.equals(this.payload.newIncident());
	}

	/** The envelope of a split carries the original incident; the new one is in the payload. */
	UUID createdIncidentId() {
		return REPORT_SPLIT.equals(this.type) ? this.payload.newIncidentId() : this.incidentId;
	}

	private static void require(boolean condition, String field) {
		if (!condition) {
			throw new InvalidEventException("Missing or unsupported field: " + field);
		}
	}

}
