package es.uma.urbanpulse.report;

import java.util.UUID;

/** The reports of an incident cannot be grouped the way the operator asks. */
public class GroupingConflictException extends RuntimeException {

	private final UUID incidentId;

	private GroupingConflictException(String message, UUID incidentId) {
		super(message);
		this.incidentId = incidentId;
	}

	static GroupingConflictException sameIncident(UUID incidentId) {
		return new GroupingConflictException("No se puede fusionar una incidencia en ella misma.", incidentId);
	}

	static GroupingConflictException onlyReport(UUID incidentId) {
		return new GroupingConflictException("Es el único reporte de la incidencia y no se puede separar.", incidentId);
	}

	static GroupingConflictException alreadyMoved(UUID incidentId) {
		return new GroupingConflictException("El reporte ya no está en esta incidencia. Recárgala e inténtalo de nuevo.",
				incidentId);
	}

	public UUID getIncidentId() {
		return incidentId;
	}

}
