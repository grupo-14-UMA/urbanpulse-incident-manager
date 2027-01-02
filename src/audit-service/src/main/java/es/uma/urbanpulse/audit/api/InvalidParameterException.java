package es.uma.urbanpulse.audit.api;

/** A request parameter that cannot be used. Its message, in Spanish, is the one the client reads. */
public class InvalidParameterException extends RuntimeException {

	private final String parameter;

	public InvalidParameterException(String parameter, String message) {
		super(message);
		this.parameter = parameter;
	}

	public String getParameter() {
		return this.parameter;
	}

}
