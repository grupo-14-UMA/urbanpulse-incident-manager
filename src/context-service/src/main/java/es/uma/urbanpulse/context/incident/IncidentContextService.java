package es.uma.urbanpulse.context.incident;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import es.uma.urbanpulse.context.config.ContextProperties;

@Service
public class IncidentContextService {

	/** Longer than any redelivery. After it, the primary key of the context still stops a duplicate. */
	private static final Duration PROCESSED_EVENT_RETENTION = Duration.ofDays(7);

	private final IncidentContextRepository contexts;
	private final ContextProperties properties;
	private final Clock clock;

	IncidentContextService(IncidentContextRepository contexts, ContextProperties properties, Clock clock) {
		this.contexts = contexts;
		this.properties = properties;
		this.clock = clock;
	}

	/** Stores the context of a new incident. Returns false, and changes nothing, for a duplicate. */
	@Transactional
	public boolean register(UUID eventId, UUID incidentId, double latitude, double longitude) {
		return this.contexts.markProcessed(eventId, this.clock.instant())
				&& this.contexts.insertSnapshot(incidentId, latitude, longitude, this.properties.radiusMeters(),
						this.clock.instant());
	}

	@Transactional(readOnly = true)
	public IncidentContextResponse find(UUID incidentId) {
		return this.contexts.find(incidentId).orElseThrow(() -> new ContextNotFoundException(incidentId));
	}

	public int purgeProcessedEvents() {
		return this.contexts.deleteProcessedBefore(this.clock.instant().minus(PROCESSED_EVENT_RETENTION));
	}

}
