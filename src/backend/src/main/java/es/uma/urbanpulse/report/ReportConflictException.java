package es.uma.urbanpulse.report;

import java.util.UUID;

/** The report clashes with one that already exists. */
public class ReportConflictException extends RuntimeException {

	private final UUID incidentId;

	private ReportConflictException(String message, UUID incidentId) {
		super(message);
		this.incidentId = incidentId;
	}

	static ReportConflictException alreadyReported(UUID incidentId) {
		return new ReportConflictException("Ya has enviado un reporte de esta incidencia.", incidentId);
	}

	static ReportConflictException idTaken() {
		return new ReportConflictException("Ya existe un reporte con ese identificador.", null);
	}

	/** Null when the clash is with the id of a report of another citizen. */
	public UUID getIncidentId() {
		return incidentId;
	}

}
