package es.uma.urbanpulse.outbox;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

@Component
class OutboxMetrics {

	private final OutboxRepository events;
	private final AtomicLong pending;
	private final Counter published;
	private final Counter failures;
	private final Counter unroutable;

	OutboxMetrics(OutboxRepository events, MeterRegistry registry) {
		this.events = events;
		this.pending = registry.gauge("outbox.pending", new AtomicLong());
		this.published = registry.counter("outbox.published");
		this.failures = registry.counter("outbox.publish.failures");
		this.unroutable = registry.counter("outbox.unroutable");
	}

	/** Counted apart from the scrape, which must answer even if the database does not. */
	@Scheduled(initialDelayString = "${urbanpulse.outbox.pending-count-interval}",
			fixedDelayString = "${urbanpulse.outbox.pending-count-interval}")
	void countPending() {
		this.pending.set(this.events.countPending());
	}

	void published(long count) {
		this.published.increment(count);
	}

	/** Attempts, not events: one that fails twice counts twice. */
	void failed(long count) {
		this.failures.increment(count);
	}

	void unroutable(long count) {
		this.unroutable.increment(count);
	}

}
