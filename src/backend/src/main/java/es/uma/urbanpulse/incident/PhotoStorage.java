package es.uma.urbanpulse.incident;

import java.net.URI;
import java.time.Duration;

/** Storage contract for incident photos. Its operations may call an external service: never use it inside a transaction. */
public interface PhotoStorage {

	/**
	 * Stores a photo, retries included, within the time limit. Storing the same key again replaces the photo.
	 * @throws PhotoStorageUnavailableException if the photo could not be stored
	 */
	void store(String storageKey, byte[] content, String contentType, Duration timeLimit);

	/**
	 * Returns a URL that shows the photo for a few minutes, without calling the external service.
	 * @throws PhotoStorageUnavailableException if the storage is not configured
	 */
	URI temporaryUrl(String storageKey, String contentType);

	/** Deletes a photo; does nothing if it does not exist. */
	void delete(String storageKey);

}
