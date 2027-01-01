package es.uma.urbanpulse.context.api;

import static es.uma.urbanpulse.context.api.RequestLog.ContextKey.FIELDS;
import static es.uma.urbanpulse.context.api.RequestLog.ContextKey.INCIDENT_ID;
import static es.uma.urbanpulse.context.api.RequestLog.context;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import es.uma.urbanpulse.context.incident.ContextNotFoundException;
import jakarta.servlet.http.HttpServletRequest;

/** Turns every exception into the {@link ApiErrorResponse} contract and logs it once through {@link RequestLog}. */
@RestControllerAdvice
public class ApiExceptionHandler {

	static final String INVALID_REQUEST_MESSAGE = "La solicitud contiene datos no válidos.";
	static final String NOT_FOUND_MESSAGE = "El recurso solicitado no existe.";
	static final String NOT_VALID_MESSAGE = "La solicitud no es válida.";
	static final String UNEXPECTED_MESSAGE = "Algo ha fallado en UrbanPulse. Inténtalo de nuevo en unos minutos.";

	@ExceptionHandler(ContextNotFoundException.class)
	public ResponseEntity<ApiErrorResponse> handleNotFound(ContextNotFoundException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 404, exception, context(INCIDENT_ID, exception.getIncidentId()));
		return ResponseEntity.status(HttpStatus.NOT_FOUND)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ResponseEntity<ApiErrorResponse> handleArgumentTypeMismatch(MethodArgumentTypeMismatchException exception,
			HttpServletRequest request) {
		String parameter = exception.getName();
		RequestLog.rejected(request, 400, exception, context(FIELDS, List.of(parameter)));
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse(INVALID_REQUEST_MESSAGE, Map.of(parameter, "Formato no válido.")));
	}

	/** The client is gone, so there is no one to answer: only a DEBUG line. */
	@ExceptionHandler(AsyncRequestNotUsableException.class)
	public void handleClientAborted(AsyncRequestNotUsableException exception, HttpServletRequest request) {
		RequestLog.aborted(request);
	}

	/** Spring's own 4xx keep their status with a generic message; anything else is an unexpected 500. */
	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception exception, HttpServletRequest request) {
		if (exception instanceof ErrorResponse errorResponse && errorResponse.getStatusCode().is4xxClientError()) {
			HttpStatusCode status = errorResponse.getStatusCode();
			RequestLog.rejected(request, status.value(), exception);
			return ResponseEntity.status(status).body(new ApiErrorResponse(clientErrorMessage(status), Map.of()));
		}
		RequestLog.failed(request, exception);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
				.body(new ApiErrorResponse(UNEXPECTED_MESSAGE, Map.of()));
	}

	private static String clientErrorMessage(HttpStatusCode status) {
		if (status.value() == 404) {
			return NOT_FOUND_MESSAGE;
		}
		if (status.value() == 405 || status.value() == 415) {
			return NOT_VALID_MESSAGE;
		}
		return INVALID_REQUEST_MESSAGE;
	}

}
