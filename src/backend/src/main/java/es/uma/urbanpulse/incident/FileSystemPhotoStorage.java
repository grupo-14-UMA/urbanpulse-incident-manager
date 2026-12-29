package es.uma.urbanpulse.incident;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Keeps the photos on the local disk, for the tests and the load tests, which must not call Cloudinary. */
@Component
@ConditionalOnProperty(name = "urbanpulse.storage.provider", havingValue = "local")
public class FileSystemPhotoStorage implements PhotoStorage {

	private final Path rootDirectory;

	public FileSystemPhotoStorage(@Value("${urbanpulse.storage.photos-dir:./data/photos}") Path rootDirectory) {
		this.rootDirectory = rootDirectory.toAbsolutePath().normalize();
	}

	@Override
	public void store(String storageKey, byte[] content, String contentType, Duration timeLimit) {
		Path target = resolvePath(storageKey);
		try {
			Files.createDirectories(target.getParent());
			Files.write(target, content, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
					StandardOpenOption.WRITE);
		}
		catch (IOException exception) {
			throw new UncheckedIOException("Could not store incident photo at " + storageKey, exception);
		}
	}

	/** The photos are not served: the URL only identifies them. */
	@Override
	public URI temporaryUrl(String storageKey, String contentType) {
		return URI.create("https://photos.invalid/" + storageKey);
	}

	@Override
	public void delete(String storageKey) {
		Path target = resolvePath(storageKey);
		try {
			Files.deleteIfExists(target);
		}
		catch (IOException exception) {
			throw new UncheckedIOException("Could not delete incident photo at " + storageKey, exception);
		}
	}

	private Path resolvePath(String storageKey) {
		if (storageKey == null || storageKey.isBlank()) {
			throw new IllegalArgumentException("Storage key must not be blank");
		}
		Path resolved = this.rootDirectory.resolve(storageKey).normalize();
		if (!resolved.startsWith(this.rootDirectory)) {
			throw new IllegalArgumentException("Storage key escapes root directory: " + storageKey);
		}
		return resolved;
	}

}
