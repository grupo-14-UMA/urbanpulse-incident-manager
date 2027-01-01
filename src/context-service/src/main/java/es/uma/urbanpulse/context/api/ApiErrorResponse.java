package es.uma.urbanpulse.context.api;

import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Error legible devuelto por la API.")
public record ApiErrorResponse(String message, Map<String, String> errors) {

	/** The message of every 403, whether Spring Security or a service denies the action. */
	public static final String FORBIDDEN_MESSAGE = "No tienes permiso para hacer esto.";

}
