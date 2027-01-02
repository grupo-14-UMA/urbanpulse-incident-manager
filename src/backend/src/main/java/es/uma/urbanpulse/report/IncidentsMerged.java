package es.uma.urbanpulse.report;

import java.util.List;
import java.util.UUID;

/** Payload of the event of a merge. It keeps which reports moved, which a later merge or split overwrites. */
record IncidentsMerged(UUID sourceIncidentId, UUID targetIncidentId, List<UUID> movedReportIds) {
}
