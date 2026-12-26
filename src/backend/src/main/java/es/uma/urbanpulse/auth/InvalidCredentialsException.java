package es.uma.urbanpulse.auth;

/**
 * Wrong email or wrong password: the message does not say which one. The masked email and the reason
 * are only for the log; they never reach the response.
 */
public class InvalidCredentialsException extends RuntimeException {

	private final String maskedEmail;
	private final String reason;

	public InvalidCredentialsException(String maskedEmail, String reason) {
		super("El email o la contraseña no son correctos.");
		this.maskedEmail = maskedEmail;
		this.reason = reason;
	}

	public String getMaskedEmail() {
		return this.maskedEmail;
	}

	public String getReason() {
		return this.reason;
	}

}
