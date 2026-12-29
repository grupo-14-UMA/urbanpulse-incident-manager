package es.uma.urbanpulse.incident;

/** One failed call to Cloudinary. Only the temporary ones are retried and counted by the circuit breaker. */
class CloudinaryFailureException extends RuntimeException {

	private final String reason;

	CloudinaryFailureException(String reason) {
		super("Cloudinary call failed: " + reason);
		this.reason = reason;
	}

	String getReason() {
		return reason;
	}

	/** Network error, timeout, 429 or 5xx. */
	static class Temporary extends CloudinaryFailureException {

		Temporary(String reason) {
			super(reason);
		}

	}

	/** Any other answer: repeating the call would not change it. */
	static class Permanent extends CloudinaryFailureException {

		Permanent(String reason) {
			super(reason);
		}

	}

}
