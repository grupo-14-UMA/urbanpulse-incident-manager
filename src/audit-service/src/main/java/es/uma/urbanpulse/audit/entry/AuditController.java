package es.uma.urbanpulse.audit.entry;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;

@RestController
@RequestMapping("/api/audit")
public class AuditController {

	private final AuditQueryService query;
	private final AuditIndicatorsService indicators;

	AuditController(AuditQueryService query, AuditIndicatorsService indicators) {
		this.query = query;
		this.indicators = indicators;
	}

	@GetMapping("/entries")
	@Operation(summary = "Consulta el registro de auditoría con filtros y cursor.")
	public AuditPage entries(@RequestParam(required = false) UUID incidentId,
			@RequestParam(required = false) UUID actorId,
			@RequestParam(required = false) String role,
			@RequestParam(required = false) String type,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
			@RequestParam(required = false) String cursor, @RequestParam(defaultValue = "50") int size) {
		return query.page(incidentId, actorId, role, type, instant(from), instant(to), cursor, size, false);
	}

	@GetMapping("/incidents/{incidentId}/timeline")
	@Operation(summary = "Consulta la cronología de auditoría de una incidencia.")
	public AuditPage timeline(@PathVariable UUID incidentId, @RequestParam(required = false) String cursor,
			@RequestParam(defaultValue = "50") int size) {
		return query.page(incidentId, null, null, null, null, null, cursor, size, true);
	}

	@GetMapping("/indicators")
	@Operation(summary = "Consulta los indicadores del registro de auditoría.",
			description = "Los días son de Madrid y se incluyen los dos. Sin fechas cubre los últimos 30 días, y el "
					+ "periodo tiene como máximo 90.")
	public AuditIndicators indicators(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return indicators.find(from, to);
	}

	private static Instant instant(OffsetDateTime value) {
		return value == null ? null : value.toInstant();
	}

}
