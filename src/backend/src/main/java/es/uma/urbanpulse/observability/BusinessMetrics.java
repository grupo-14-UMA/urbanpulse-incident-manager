package es.uma.urbanpulse.observability;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.micrometer.core.instrument.MeterRegistry;

/** Business counters with bounded labels and commit-aware updates. */
@Component
public class BusinessMetrics {

	private final MeterRegistry registry;

	public BusinessMetrics(MeterRegistry registry) {
		this.registry = registry;
	}

	public void incidentCreated(String category) {
		// Prometheus reserves a trailing "created" suffix, so keep a distinct family name.
		afterCommit(() -> registry.counter("incidents.created.events", "category", category).increment());
	}

	public void incidentStatusChanged(String from, String to) {
		afterCommit(() -> registry.counter("incidents.status.changes", "from", from, "to", to).increment());
	}

	public void incidentPhotosUploaded(int count) {
		afterCommit(() -> registry.counter("incidents.photos.uploaded").increment(count));
	}

	public void loginFailed() {
		registry.counter("auth.login.failures").increment();
	}

	private static void afterCommit(Runnable action) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			action.run();
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				action.run();
			}
		});
	}

}
