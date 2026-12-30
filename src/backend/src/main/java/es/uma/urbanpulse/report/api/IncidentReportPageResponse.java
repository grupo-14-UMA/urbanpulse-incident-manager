package es.uma.urbanpulse.report.api;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Página de los reportes de una incidencia, del más antiguo al más reciente.")
public record IncidentReportPageResponse(
		List<ReportResponse> reports,
		int size,
		boolean hasMore,
		@Schema(description = "Cursor de la página siguiente. Nulo en la última.", nullable = true)
		String nextCursor) {
}
