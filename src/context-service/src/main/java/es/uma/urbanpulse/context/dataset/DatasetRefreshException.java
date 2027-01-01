package es.uma.urbanpulse.context.dataset;

/** A reload failed. The message is in Spanish because the datasets endpoint shows it. */
class DatasetRefreshException extends RuntimeException {

	DatasetRefreshException(String message) {
		super(message);
	}

	DatasetRefreshException(String message, Throwable cause) {
		super(message, cause);
	}

}
