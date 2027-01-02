package es.uma.urbanpulse.context.weather;

/** A call to the provider failed. It never carries the URL, which contains the API key. */
abstract class WeatherRequestException extends RuntimeException {

	private final String reason;

	private WeatherRequestException(String reason) {
		super(reason);
		this.reason = reason;
	}

	/** Also the value of the {@code result} tag of the metric, so it has few different values. */
	String getReason() {
		return this.reason;
	}

	/** Another attempt may work. */
	static class Temporary extends WeatherRequestException {

		Temporary(String reason) {
			super(reason);
		}

	}

	/** Another attempt would fail too, for example because the API key is not valid. */
	static class Permanent extends WeatherRequestException {

		Permanent(String reason) {
			super(reason);
		}

	}

}
