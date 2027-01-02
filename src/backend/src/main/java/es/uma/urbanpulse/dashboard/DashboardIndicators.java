package es.uma.urbanpulse.dashboard;

import java.time.Instant;
import java.util.List;

import es.uma.urbanpulse.incident.IncidentStatus;
import io.swagger.v3.oas.annotations.media.Schema;

/** The figures of the operations dashboard. Also the value stored in the cache, as JSON. */
@Schema(description = "Indicadores del dashboard operativo.")
public record DashboardIndicators(
		@Schema(description = "Incidencias registradas, validadas, asignadas o en curso.") long open,
		@Schema(description = "Registradas desde la medianoche de Madrid, sin las rechazadas.") long reportedToday,
		@Schema(description = "Resueltas en el periodo; sin fechas, en los últimos 30 días.") long resolvedInPeriod,
		@Schema(description = "Horas de media entre el registro y la resolución de las resueltas en el periodo. "
				+ "Nulo si no hay ninguna.", nullable = true) Double avgResolutionHours,
		@Schema(description = "Incidencias en cada estado, también los que no tienen ninguna. Sin las fusionadas.")
		List<StatusCount> byStatus,
		@Schema(description = "Categorías con incidencias, de más a menos.") List<CategoryCount> byCategory,
		@Schema(description = "Cuándo se calcularon las cifras.") Instant refreshedAt) {

	public record StatusCount(IncidentStatus status, long count) {
	}

	@Schema(description = "El identificador y el nombre son nulos en las incidencias sin categoría.")
	public record CategoryCount(
			@Schema(nullable = true) Integer categoryId,
			@Schema(nullable = true) String categoryName,
			long count) {
	}

}
