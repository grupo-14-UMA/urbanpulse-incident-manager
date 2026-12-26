package es.uma.urbanpulse;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.client.RestTestClient;

import es.uma.urbanpulse.api.RequestIdFilter;

/** With the backend at DEBUG, every request leaves a trace, also the successful reads that INFO leaves out. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "logging.level.es.uma.urbanpulse=DEBUG")
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class RequestTraceApiTests {

	@Autowired
	private RestTestClient client;

	@Test
	void aSuccessfulReadLogsOneCompletedLineAtDebug(CapturedOutput output) {
		String citizen = bearer(TestAccounts.newCitizen(this.client));

		this.client.get()
			.uri("/api/incidents/mine")
			.header("Authorization", citizen)
			.header(RequestIdFilter.HEADER, "trace-mine-1")
			.exchange()
			.expectStatus()
			.isOk();

		assertThat(LogLines.withMessage(output, "Request completed"))
			.filteredOn(line -> "trace-mine-1".equals(line.path("requestId").asString()))
			.singleElement()
			.satisfies(line -> {
				assertThat(LogLines.level(line)).isEqualTo("DEBUG");
				assertThat(line.get("method").asString()).isEqualTo("GET");
				assertThat(line.get("path").asString()).isEqualTo("/api/incidents/mine");
				assertThat(line.get("status").asInt()).isEqualTo(200);
				assertThat(line.has("durationMs")).isFalse();
			});
	}

}
