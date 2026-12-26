package es.uma.urbanpulse.incident.api;

import es.uma.urbanpulse.api.ApiErrorResponse;

/** The caller has the right role but the incident is not theirs. */
public class IncidentAccessDeniedException extends RuntimeException {

	public IncidentAccessDeniedException() {
		super(ApiErrorResponse.FORBIDDEN_MESSAGE);
	}

}
