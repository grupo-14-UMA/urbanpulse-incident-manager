package es.uma.urbanpulse.incident;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class PhotoDiscarderTests {

	private static final int CAPACITY = PhotoDiscarder.MAX_CONCURRENT + PhotoDiscarder.MAX_QUEUED;

	private final BlockedStorage storage = new BlockedStorage();
	private final PhotoDiscarder discarder = new PhotoDiscarder(this.storage);

	@Test
	void limitsTheDeletionsAtOnceAndWarnsAboutThePhotosThatDoNotFit(CapturedOutput output) throws Exception {
		for (int i = 0; i < CAPACITY; i++) {
			this.discarder.discard(List.of("photo-" + i));
		}
		assertThat(output).doesNotContain("Orphan photo left in storage");
		this.discarder.discard(List.of("one-too-many"));
		assertThat(output).contains("Orphan photo left in storage").contains("one-too-many").contains("queue_full");

		this.storage.open.countDown();
		this.discarder.destroy();

		assertThat(this.storage.deleted).hasSize(CAPACITY).doesNotContain("one-too-many");
		assertThat(this.storage.maxAtOnce).hasValue(PhotoDiscarder.MAX_CONCURRENT);
	}

	@Test
	void warnsAboutEveryPhotoStillPendingWhenTheShutdownWaitEnds(CapturedOutput output) throws Exception {
		for (int i = 0; i < PhotoDiscarder.MAX_CONCURRENT; i++) {
			this.discarder.discard(List.of("running-" + i));
		}
		this.discarder.discard(List.of("queued-1", "queued-2"));

		this.discarder.destroy();

		assertThat(this.storage.deleted).isEmpty();
		assertThat(output).contains("running-0", "running-1", "queued-1", "queued-2");
	}

	/** Holds every deletion until it is opened. */
	private static class BlockedStorage implements PhotoStorage {

		private final CountDownLatch open = new CountDownLatch(1);
		private final Set<String> deleted = ConcurrentHashMap.newKeySet();
		private final AtomicInteger atOnce = new AtomicInteger();
		private final AtomicInteger maxAtOnce = new AtomicInteger();

		@Override
		public void delete(String storageKey) {
			this.maxAtOnce.accumulateAndGet(this.atOnce.incrementAndGet(), Math::max);
			try {
				if (!this.open.await(30, TimeUnit.SECONDS)) {
					throw new IllegalStateException("Never opened");
				}
				this.deleted.add(storageKey);
			}
			catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("Interrupted", exception);
			}
			finally {
				this.atOnce.decrementAndGet();
			}
		}

		@Override
		public void store(String storageKey, byte[] content, String contentType, Duration timeLimit) {
			throw new UnsupportedOperationException();
		}

		@Override
		public URI temporaryUrl(String storageKey, String contentType) {
			throw new UnsupportedOperationException();
		}

	}

}
