package es.uma.urbanpulse.audit.entry;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.springframework.stereotype.Service;

import es.uma.urbanpulse.audit.api.InvalidParameterException;
import es.uma.urbanpulse.audit.entry.AuditIndicators.DayCount;
import es.uma.urbanpulse.audit.entry.AuditIndicators.RoleCount;
import es.uma.urbanpulse.audit.entry.AuditIndicators.TypeCount;
import es.uma.urbanpulse.audit.entry.AuditIndicatorsRepository.ChangeCount;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

@Service
class AuditIndicatorsService {

	private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

	private static final int DEFAULT_DAYS = 30;
	private static final int MAX_DAYS = 90;

	private final AuditIndicatorsRepository repository;
	private final Timer duration;

	AuditIndicatorsService(AuditIndicatorsRepository repository, MeterRegistry metrics) {
		this.repository = repository;
		this.duration = metrics.timer("audit.indicators.duration");
	}

	/** Both days are included. Without the last one the period ends today, and without the first it has 30 days. */
	AuditIndicators find(LocalDate from, LocalDate to) {
		requireStorable("from", from);
		requireStorable("to", to);
		LocalDate last = to == null ? LocalDate.now(MADRID) : to;
		LocalDate first = from == null ? last.minusDays(DEFAULT_DAYS - 1) : from;
		if (first.isAfter(last)) {
			throw new InvalidParameterException("from", "El primer día no puede ser posterior al último.");
		}
		if (ChronoUnit.DAYS.between(first, last) >= MAX_DAYS) {
			throw new InvalidParameterException("from", "El periodo no puede superar los 90 días.");
		}
		return duration.record(() -> compute(first, last));
	}

	private AuditIndicators compute(LocalDate from, LocalDate to) {
		Instant start = startOf(from);
		Instant end = startOf(to.plusDays(1));
		List<ChangeCount> changes = repository.countChanges(start, end);
		Map<LocalDate, Long> byDay = sumBy(changes, ChangeCount::day);
		Map<String, Long> byType = sumBy(changes, ChangeCount::type);
		return new AuditIndicators(from, to,
				from.datesUntil(to.plusDays(1)).map(day -> new DayCount(day, byDay.getOrDefault(day, 0L))).toList(),
				sumBy(changes, ChangeCount::role).entrySet().stream()
						.map(role -> new RoleCount(role.getKey(), role.getValue()))
						.sorted(Comparator.comparingLong(RoleCount::count).reversed()
								.thenComparing(RoleCount::role, Comparator.nullsLast(Comparator.naturalOrder())))
						.toList(),
				byType.entrySet().stream()
						.map(type -> new TypeCount(type.getKey(), type.getValue()))
						.sorted(Comparator.comparingLong(TypeCount::count).reversed().thenComparing(TypeCount::type))
						.toList(),
				byType.getOrDefault("IncidentsMerged", 0L),
				repository.averageTimes(start, end));
	}

	private static void requireStorable(String parameter, LocalDate day) {
		if (day != null && !AuditFilter.isStorable(day.atStartOfDay(ZoneOffset.UTC).toInstant())) {
			throw new InvalidParameterException(parameter, "La fecha está fuera del rango admitido.");
		}
	}

	private static Instant startOf(LocalDate day) {
		return day.atStartOfDay(MADRID).toInstant();
	}

	/** Accepts null keys, unlike {@code Collectors.groupingBy}. */
	private static <K> Map<K, Long> sumBy(List<ChangeCount> changes, Function<ChangeCount, K> key) {
		Map<K, Long> totals = new HashMap<>();
		changes.forEach(change -> totals.merge(key.apply(change), change.count(), Long::sum));
		return totals;
	}

}
