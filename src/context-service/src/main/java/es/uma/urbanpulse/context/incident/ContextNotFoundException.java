package es.uma.urbanpulse.context.incident;

import java.util.UUID;

/** The incident does not exist, or its event has not been processed yet: this service cannot tell them apart. */
public class ContextNotFoundException extends RuntimeException {

	private final UUID incidentId;

	ContextNotFoundException(UUID incidentId) {
		super("Todavía no hay contexto para esta incidencia.");
		this.incidentId = incidentId;
	}

	public UUID getIncidentId() {
		return this.incidentId;
	}

}
