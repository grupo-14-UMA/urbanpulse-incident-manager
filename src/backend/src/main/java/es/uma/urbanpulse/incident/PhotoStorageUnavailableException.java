package es.uma.urbanpulse.incident;

/** The photo storage cannot serve the operation now. The reason is a short code, safe to log and to use as a metric tag. */
public class PhotoStorageUnavailableException extends RuntimeException {

	public static final String CIRCUIT_OPEN = "circuit_open";
	public static final String NOT_CONFIGURED = "not_configured";
	public static final String TIME_LIMIT = "time_limit";

	private final String reason;
	private final boolean photoMayBeStored;

	public PhotoStorageUnavailableException(String reason, boolean photoMayBeStored) {
		super("El servicio de fotografías no está disponible. Inténtalo de nuevo en unos minutos.");
		this.reason = reason;
		this.photoMayBeStored = photoMayBeStored;
	}

	public String getReason() {
		return reason;
	}

	/** Whether an attempt failed without a clear answer, so the photo may have been stored anyway. */
	public boolean isPhotoMayBeStored() {
		return photoMayBeStored;
	}

}
