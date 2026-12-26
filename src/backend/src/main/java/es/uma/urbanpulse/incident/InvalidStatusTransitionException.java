package es.uma.urbanpulse.incident;

import java.util.UUID;

/** The action is not allowed from the current status of the incident. */
public class InvalidStatusTransitionException extends RuntimeException {

	private final UUID incidentId;
	private final IncidentStatus currentStatus;

	public InvalidStatusTransitionException(UUID incidentId, IncidentStatus currentStatus) {
		super("La incidencia está «" + currentStatus.getLabel() + "» y no admite esta acción.");
		this.incidentId = incidentId;
		this.currentStatus = currentStatus;
	}

	public UUID getIncidentId() {
		return incidentId;
	}

	public IncidentStatus getCurrentStatus() {
		return currentStatus;
	}

}
