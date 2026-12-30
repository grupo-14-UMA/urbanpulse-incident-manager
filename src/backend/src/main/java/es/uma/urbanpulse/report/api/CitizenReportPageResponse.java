package es.uma.urbanpulse.report.api;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Página de los reportes de un ciudadano, del más reciente al más antiguo.")
public record CitizenReportPageResponse(
		List<ReportResponse> reports,
		int page,
		int size,
		boolean hasMore) {
}
