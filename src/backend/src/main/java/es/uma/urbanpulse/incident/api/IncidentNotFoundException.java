package es.uma.urbanpulse.incident.api;

import java.util.UUID;

public class IncidentNotFoundException extends RuntimeException {

	public IncidentNotFoundException(UUID id) {
		super("No existe una incidencia con identificador " + id + ".");
	}
}
