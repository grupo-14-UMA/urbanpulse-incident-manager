package es.uma.urbanpulse.observability;

import java.time.Duration;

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

	/** One report stored, in a new incident or in one that already existed. */
	public void reportSubmitted(boolean newIncident) {
		afterCommit(() -> registry.counter("reports.submitted", "newIncident", Boolean.toString(newIncident))
			.increment());
	}

	public void incidentStatusChanged(String from, String to) {
		afterCommit(() -> registry.counter("incidents.status.changes", "from", from, "to", to).increment());
	}

	public void incidentsMerged() {
		afterCommit(() -> registry.counter("incidents.merged").increment());
	}

	public void reportSplit() {
		afterCommit(() -> registry.counter("reports.split").increment());
	}

	public void incidentPhotosUploaded(int count) {
		afterCommit(() -> registry.counter("incidents.photos.uploaded").increment(count));
	}

	/** One photo sent to the storage, retries included. The result is "stored" or a reason from a closed list. */
	public void photoUpload(String result, Duration duration) {
		registry.counter("photos.upload", "result", result).increment();
		registry.timer("photos.upload.duration").record(duration);
	}

	/** Result of deleting a photo whose attachment was never saved: "deleted" or "failed". */
	public void photoCleanup(String result) {
		registry.counter("photos.cleanup", "result", result).increment();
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
