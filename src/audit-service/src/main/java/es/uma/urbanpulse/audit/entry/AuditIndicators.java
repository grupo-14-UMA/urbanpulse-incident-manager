package es.uma.urbanpulse.audit.entry;

import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Indicadores del registro de auditoría.")
public record AuditIndicators(
		@Schema(description = "Primer día del periodo, en Madrid.") LocalDate from,
		@Schema(description = "Último día del periodo, incluido.") LocalDate to,
		@Schema(description = "Cambios de cada día de Madrid, también los días sin ninguno.") List<DayCount> byDay,
		@Schema(description = "Cambios de cada rol, de más a menos.") List<RoleCount> byRole,
		@Schema(description = "Cambios de cada tipo, de más a menos.") List<TypeCount> byType,
		@Schema(description = "Fusiones de incidencias.") long merges,
		@Schema(description = "Tiempo medio de cada cambio de estado, desde que la incidencia entró en el anterior. "
				+ "Solo cuenta si los dos ocurrieron en el periodo.") List<AverageTime> averageTimes) {

	public record DayCount(LocalDate date, long count) {
	}

	@Schema(description = "Sin rol en los cambios que no hizo un usuario.")
	public record RoleCount(@Schema(nullable = true) String role, long count) {
	}

	public record TypeCount(String type, long count) {
	}

	@Schema(description = "Con cuántos cambios se calculó la media, en horas.")
	public record AverageTime(String from, String to, long count, double averageHours) {
	}

}
