package es.uma.urbanpulse.incident;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Deletes from the storage the photos of the uploads that failed, apart from the request: the caller already waited
 * for the upload. The threads and the queue are bounded, so that many failures together do not pile up calls.
 *
 * <p>Every photo that it cannot delete leaves a warning with its key.
 */
@Component
class PhotoDiscarder implements DisposableBean {

	static final int MAX_CONCURRENT = 2;
	static final int MAX_QUEUED = 100;

	private static final Logger log = LoggerFactory.getLogger(PhotoDiscarder.class);
	/** Shorter than the 10 seconds that Docker waits before killing the container. */
	private static final Duration SHUTDOWN_WAIT = Duration.ofSeconds(5);

	private final PhotoStorage photoStorage;
	private final ThreadPoolExecutor executor = new ThreadPoolExecutor(MAX_CONCURRENT, MAX_CONCURRENT,
			30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(MAX_QUEUED),
			Thread.ofPlatform().name("photo-discard-", 0).factory());

	PhotoDiscarder(PhotoStorage photoStorage) {
		this.photoStorage = photoStorage;
		this.executor.allowCoreThreadTimeOut(true);
	}

	void discard(List<String> storageKeys) {
		if (storageKeys.isEmpty()) {
			return;
		}
		Task task = new Task(List.copyOf(storageKeys), MDC.getCopyOfContextMap());
		try {
			this.executor.execute(task);
		}
		catch (RejectedExecutionException exception) {
			task.abandon("queue_full");
		}
	}

	/** Lets the pending deletions finish, for a limited time. */
	@Override
	public void destroy() throws InterruptedException {
		this.executor.shutdown();
		if (!this.executor.awaitTermination(SHUTDOWN_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
			this.executor.shutdownNow().forEach(task -> ((Task) task).abandon("shutdown"));
			// The interrupted deletions still have to log their warning.
			this.executor.awaitTermination(1, TimeUnit.SECONDS);
		}
	}

	private static void warnOrphan(String storageKey, String reason) {
		log.atWarn().setMessage("Orphan photo left in storage")
				.addKeyValue("storageKey", storageKey)
				.addKeyValue("reason", reason)
				.log();
	}

	private final class Task implements Runnable {

		private final List<String> storageKeys;
		private final Map<String, String> requestContext;

		private Task(List<String> storageKeys, Map<String, String> requestContext) {
			this.storageKeys = storageKeys;
			this.requestContext = requestContext == null ? Map.of() : requestContext;
		}

		@Override
		public void run() {
			withRequestContext(() -> {
				for (String storageKey : this.storageKeys) {
					try {
						PhotoDiscarder.this.photoStorage.delete(storageKey);
					}
					catch (RuntimeException exception) {
						warnOrphan(storageKey, exception.getClass().getSimpleName());
					}
				}
			});
		}

		private void abandon(String reason) {
			withRequestContext(() -> this.storageKeys.forEach(storageKey -> warnOrphan(storageKey, reason)));
		}

		private void withRequestContext(Runnable action) {
			Map<String, String> previous = MDC.getCopyOfContextMap();
			MDC.setContextMap(this.requestContext);
			try {
				action.run();
			}
			finally {
				if (previous == null) {
					MDC.clear();
				}
				else {
					MDC.setContextMap(previous);
				}
			}
		}

	}

}
