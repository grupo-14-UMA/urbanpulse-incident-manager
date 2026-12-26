package es.uma.urbanpulse.incident.api;

import java.util.UUID;

public class IncidentPhotoNotFoundException extends RuntimeException {

	public IncidentPhotoNotFoundException(UUID incidentId, UUID photoId) {
		super("No existe una fotografía con identificador " + photoId + " en la incidencia " + incidentId + ".");
	}

}
