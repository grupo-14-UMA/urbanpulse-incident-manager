package es.uma.urbanpulse.incident;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import es.uma.urbanpulse.observability.BusinessMetrics;

/** Deletes from the storage the photos whose attachment was never saved, one at a time, until it succeeds. */
@Component
class UnconfirmedPhotoCleaner {

	/** With 5 seconds at most for each photo, a batch ends before its photos are due again (2 minutes). */
	static final int BATCH_SIZE = 20;

	private static final Logger log = LoggerFactory.getLogger(UnconfirmedPhotoCleaner.class);

	private final UnconfirmedPhotoRepository unconfirmedPhotos;
	private final PhotoStorage photoStorage;
	private final BusinessMetrics businessMetrics;

	UnconfirmedPhotoCleaner(UnconfirmedPhotoRepository unconfirmedPhotos, PhotoStorage photoStorage,
			BusinessMetrics businessMetrics) {
		this.unconfirmedPhotos = unconfirmedPhotos;
		this.photoStorage = photoStorage;
		this.businessMetrics = businessMetrics;
	}

	@Scheduled(initialDelayString = "${urbanpulse.storage.cleanup-interval}",
			fixedDelayString = "${urbanpulse.storage.cleanup-interval}")
	void deleteDue() {
		List<String> storageKeys = this.unconfirmedPhotos.claimDue(BATCH_SIZE);
		int deleted = 0;
		for (String storageKey : storageKeys) {
			if (delete(storageKey)) {
				deleted++;
			}
		}
		if (deleted > 0) {
			log.atInfo().setMessage("Unconfirmed photos deleted").addKeyValue("count", deleted).log();
		}
	}

	/** Deleting a photo that is not in the storage also succeeds, so repeating it is safe. */
	private boolean delete(String storageKey) {
		try {
			this.photoStorage.delete(storageKey);
		}
		catch (RuntimeException exception) {
			this.businessMetrics.photoCleanup("failed");
			log.atWarn().setMessage("Unconfirmed photo not deleted")
					.addKeyValue("storageKey", storageKey)
					.addKeyValue("errorType", exception.getClass().getSimpleName())
					.log();
			return false;
		}
		this.unconfirmedPhotos.remove(List.of(storageKey));
		this.businessMetrics.photoCleanup("deleted");
		return true;
	}

}
