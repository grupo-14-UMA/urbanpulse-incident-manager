package es.uma.urbanpulse.outbox;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.hibernate.id.uuid.UuidVersion7Strategy;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import es.uma.urbanpulse.api.RequestIdFilter;
import es.uma.urbanpulse.auth.TokenSubject;
import tools.jackson.databind.json.JsonMapper;

/** Where the domain records what happened, so that the other services receive it (ADR-0023). */
@Component
public class Outbox {

	private static final int VERSION = 1;

	private final OutboxRepository events;
	private final JsonMapper json;

	Outbox(OutboxRepository events, JsonMapper json) {
		this.events = events;
		this.json = json;
	}

	/**
	 * Stores an event in the transaction of the change it describes: both are saved or neither is. It fails without
	 * an open transaction.
	 * @param type name of the event in the catalogue of DD-001, which is also its routing key
	 * @param incidentId the incident that changes, or null if the event is not about one
	 * @param payload the fields of this type of event, without names, emails or the text of a report
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void recordEvent(String type, UUID incidentId, TokenSubject actor, Object payload) {
		this.events.add(new OutboxEvent(
				UuidVersion7Strategy.INSTANCE.generateUuid(null),
				type,
				VERSION,
				Instant.now().truncatedTo(ChronoUnit.MILLIS),
				incidentId,
				MDC.get(RequestIdFilter.MDC_KEY),
				new OutboxEvent.Actor(actor.userId(), actor.role()),
				this.json.writeValueAsString(payload)));
	}

}
