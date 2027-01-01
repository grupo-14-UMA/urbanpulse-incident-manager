package es.uma.urbanpulse.dashboard;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.stereotype.Service;

import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.incident.api.IncidentAccessDeniedException;
import es.uma.urbanpulse.user.Role;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

@Service
public class DashboardService {

	private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
	private static final Duration DEFAULT_RESOLUTION_PERIOD = Duration.ofDays(30);

	private final DashboardRepository repository;
	private final IndicatorsCache cache;
	private final Timer duration;

	public DashboardService(DashboardRepository repository, IndicatorsCache cache, MeterRegistry registry) {
		this.repository = repository;
		this.cache = cache;
		this.duration = registry.timer("dashboard.indicators.duration");
	}

	/** The figures of every incident for an operator, and of the assigned ones for a technician. */
	public DashboardIndicators findIndicators(DashboardQueryParameters filters, TokenSubject caller) {
		UUID assigneeId = switch (caller.role()) {
			case OPERATOR -> null;
			case TECHNICIAN -> caller.userId();
			case CITIZEN, ADMINISTRATOR, AUDITOR -> throw new IncidentAccessDeniedException();
		};
		return cache.get(cacheKey(filters, caller),
				() -> duration.record(() -> compute(filters, assigneeId, Instant.now().truncatedTo(ChronoUnit.MILLIS))));
	}

	private DashboardIndicators compute(DashboardQueryParameters filters, UUID assigneeId, Instant now) {
		boolean withoutDates = filters.getCreatedAfter() == null && filters.getCreatedBefore() == null;
		Instant resolvedAfter = withoutDates ? now.minus(DEFAULT_RESOLUTION_PERIOD) : filters.getCreatedAfter();
		return repository.compute(filters, assigneeId, startOfDay(now), resolvedAfter, filters.getCreatedBefore(), now);
	}

	static Instant startOfDay(Instant now) {
		return now.atZone(MADRID).toLocalDate().atStartOfDay(MADRID).toInstant();
	}

	/** Everything that changes the figures. Operators share their entries, and a technician has their own. */
	static String cacheKey(DashboardQueryParameters filters, TokenSubject caller) {
		String scope = caller.role() == Role.TECHNICIAN ? "technician:" + caller.userId() : "operator";
		return "dashboard:indicators:%s:after=%s:before=%s:category=%s:priority=%s".formatted(scope,
				filters.getCreatedAfter(), filters.getCreatedBefore(), filters.getCategoryId(), filters.getPriority());
	}

}
