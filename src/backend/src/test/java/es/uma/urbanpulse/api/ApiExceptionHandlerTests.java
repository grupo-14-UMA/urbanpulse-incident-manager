package es.uma.urbanpulse.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

@ExtendWith(OutputCaptureExtension.class)
class ApiExceptionHandlerTests {

	private final ApiExceptionHandler handler = new ApiExceptionHandler();

	private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/incidents/7");

	@Test
	void anUnexpectedErrorAnswersAGeneric500AndLogsItWithItsStackTrace(CapturedOutput output) {
		ResponseEntity<ApiErrorResponse> response =
				this.handler.handleUnexpected(new IllegalStateException("secret detail"), this.request);

		assertThat(response.getStatusCode().value()).isEqualTo(500);
		assertThat(response.getBody()).isNotNull();
		assertThat(response.getBody().message())
			.isEqualTo("Algo ha fallado en UrbanPulse. Inténtalo de nuevo en unos minutos.");
		assertThat(response.getBody().errors()).isEmpty();
		assertThat(response.getBody().toString()).doesNotContain("secret detail").doesNotContain("IllegalStateException");
		// Plain text or ECS JSON, depending on whether a Spring test configured Logback first: check what both share.
		assertThat(output.getAll())
			.contains("ERROR")
			.contains("Request failed")
			.contains("IllegalStateException")
			.as("the stack trace is printed")
			.contains("ApiExceptionHandlerTests.anUnexpectedErrorAnswersAGeneric500AndLogsItWithItsStackTrace");
	}

	@Test
	void anAccessDeniedFromSpringSecurityStaysA403() {
		ResponseEntity<ApiErrorResponse> response =
				this.handler.handleAccessDenied(new AccessDeniedException("internal"), this.request);

		assertThat(response.getStatusCode().value()).isEqualTo(403);
		assertThat(response.getBody()).isNotNull();
		assertThat(response.getBody().message()).isEqualTo("No tienes permiso para hacer esto.");
	}

	@Test
	void aClientThatDisconnectsIsNotLoggedAsAnError(CapturedOutput output) {
		assertThatNoException().isThrownBy(() ->
				this.handler.handleClientAborted(new AsyncRequestNotUsableException("Broken pipe"), this.request));

		assertThat(output.getAll()).doesNotContain("ERROR").doesNotContain("Request failed");
	}

}
