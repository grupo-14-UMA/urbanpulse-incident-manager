package es.uma.urbanpulse.report.api;

import java.util.UUID;

public class ReportNotFoundException extends RuntimeException {

	public ReportNotFoundException(UUID id) {
		super("No existe un reporte con identificador " + id + ".");
	}

}
