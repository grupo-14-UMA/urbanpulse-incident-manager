package es.uma.urbanpulse.audit;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class AuditApiExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(AuditApiExceptionHandler.class);

	@ExceptionHandler(IllegalArgumentException.class)
	ResponseEntity<ApiErrorResponse> badRequest(IllegalArgumentException exception) {
		return ResponseEntity.badRequest().body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<ApiErrorResponse> invalidParameter(MethodArgumentTypeMismatchException exception) {
		return ResponseEntity.badRequest().body(new ApiErrorResponse("Un parámetro de auditoría no es válido.", Map.of()));
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ApiErrorResponse> internalError(Exception exception) {
		if (exception instanceof ErrorResponse errorResponse && errorResponse.getStatusCode().is4xxClientError()) {
			HttpStatusCode status = errorResponse.getStatusCode();
			String message = status.value() == 404 ? "El recurso solicitado no existe."
					: status.value() == 405 || status.value() == 415 ? "La solicitud no es válida."
							: "No se pudo completar la solicitud.";
			return ResponseEntity.status(status).body(new ApiErrorResponse(message, Map.of()));
		}
		log.atError().setMessage("Audit API request failed").setCause(exception).log();
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
				.body(new ApiErrorResponse("No se pudo completar la consulta de auditoría.", Map.of()));
	}

	record ApiErrorResponse(String message, Map<String, String> errors) {
	}

}
