package es.uma.urbanpulse.outbox;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Keeps the outbox bounded. */
@Component
class OutboxPurge {

	private static final Logger log = LoggerFactory.getLogger(OutboxPurge.class);

	private final OutboxRepository events;
	private final Duration retention;

	OutboxPurge(OutboxRepository events, @Value("${urbanpulse.outbox.retention}") Duration retention) {
		this.events = events;
		this.retention = retention;
	}

	@Scheduled(initialDelayString = "${urbanpulse.outbox.purge-interval}",
			fixedDelayString = "${urbanpulse.outbox.purge-interval}")
	void deleteExpired() {
		int deleted = this.events.deletePublishedBefore(this.retention);
		if (deleted > 0) {
			log.atInfo().setMessage("Published events purged").addKeyValue("count", deleted).log();
		}
	}

}
