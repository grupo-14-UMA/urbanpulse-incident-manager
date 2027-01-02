package es.uma.urbanpulse.incident;

import java.util.UUID;

/** Payload of the event of each attached photo. Without a report when it is the technician's. */
record PhotoAttached(UUID photoId, UUID reportId) {
}
