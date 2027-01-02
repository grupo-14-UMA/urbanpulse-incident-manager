package es.uma.urbanpulse.audit.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import es.uma.urbanpulse.audit.IntegrationTest;
import es.uma.urbanpulse.audit.TestTokens;
import es.uma.urbanpulse.audit.entry.AuditEvent;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Records the events through the consumer, so that the entries are the real ones; that is why it is in its package. The tests share the database:
 * each uses its own dates, far from those of the other classes.
 */
class AuditIndicatorsApiTests extends IntegrationTest {

	private static final String INDICATORS = "/api/audit/indicators";
	private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

	@Autowired
	MockMvc mvc;

	@Autowired
	AuditEventConsumer consumer;

	@Autowired
	ObjectMapper json;

	@Autowired
	MeterRegistry metrics;

	@Test
	void changesAreCountedPerMadridDayRoleAndType() throws Exception {
		UUID incident = UUID.randomUUID();
		// In winter the day starts in Madrid at 23:00 UTC of the previous one.
		record("PhotoAttached", "2020-01-09T22:59:59Z", incident, "CITIZEN", "{}");
		record("PhotoAttached", "2020-01-09T23:00:00Z", incident, "CITIZEN", "{}");
		record("IncidentAssigned", "2020-01-10T12:00:00Z", incident, "OPERATOR", "{}");
		record("IncidentsMerged", "2020-01-12T22:59:59Z", incident, "OPERATOR", "{}");
		record("IncidentsMerged", "2020-01-12T12:00:00Z", incident, "OPERATOR", "{}");
		record("IncidentAssigned", "2020-01-12T13:00:00Z", incident, null, "{}");
		record("PhotoAttached", "2020-01-12T23:00:00Z", incident, "CITIZEN", "{}");

		JSONAssert.assertEquals("""
				{
				  "from": "2020-01-10",
				  "to": "2020-01-12",
				  "byDay": [
				    { "date": "2020-01-10", "count": 2 },
				    { "date": "2020-01-11", "count": 0 },
				    { "date": "2020-01-12", "count": 3 }
				  ],
				  "byRole": [
				    { "role": "OPERATOR", "count": 3 },
				    { "role": "CITIZEN", "count": 1 },
				    { "count": 1 }
				  ],
				  "byType": [
				    { "type": "IncidentAssigned", "count": 2 },
				    { "type": "IncidentsMerged", "count": 2 },
				    { "type": "PhotoAttached", "count": 1 }
				  ],
				  "merges": 2
				}
				""", indicators("2020-01-10", "2020-01-12"), false);
	}

	@Test
	void theTimeBetweenStatusesIsAveragedWhateverTheOrderOfArrival() throws Exception {
		UUID first = UUID.randomUUID();
		statusChange("2020-03-02T16:00:00Z", first, "VALIDATED", "ASSIGNED");
		statusChange("2020-03-02T12:00:00Z", first, "REPORTED", "VALIDATED");
		submitted("2020-03-02T11:00:00Z", first, false);
		submitted("2020-03-02T10:00:00Z", first, true);

		UUID second = UUID.randomUUID();
		submitted("2020-03-03T10:00:00Z", second, true);
		statusChange("2020-03-03T15:00:00Z", second, "REPORTED", "VALIDATED");

		UUID split = UUID.randomUUID();
		statusChange("2020-03-04T10:00:00Z", split, null, "REPORTED");
		statusChange("2020-03-04T10:30:00Z", split, "REPORTED", "VALIDATED");

		// (2 h + 5 h + 0.5 h) / 3
		JSONAssert.assertEquals("""
				{ "averageTimes": [
				    { "from": "REPORTED", "to": "VALIDATED", "count": 3, "averageHours": 2.5 },
				    { "from": "VALIDATED", "to": "ASSIGNED", "count": 1, "averageHours": 4.0 }
				] }
				""", indicators("2020-03-01", "2020-03-31"), false);
	}

	@Test
	void aStatusWithoutItsPreviousOneInThePeriodDoesNotCount() throws Exception {
		UUID startedBefore = UUID.randomUUID();
		submitted("2020-04-30T10:00:00Z", startedBefore, true);
		statusChange("2020-05-01T10:00:00Z", startedBefore, "REPORTED", "VALIDATED");

		// Its change to ASSIGNED is missing, as when the event is in the dead-letter queue.
		UUID incomplete = UUID.randomUUID();
		statusChange("2020-05-02T10:00:00Z", incomplete, "REPORTED", "VALIDATED");
		statusChange("2020-05-02T20:00:00Z", incomplete, "ASSIGNED", "IN_PROGRESS");

		JSONAssert.assertEquals("{ \"averageTimes\": [] }", indicators("2020-05-01", "2020-05-31"), false);
	}

	@Test
	void withoutDatesItCoversTheLastThirtyDays() throws Exception {
		LocalDate before = LocalDate.now(MADRID);
		JsonNode indicators = json.readTree(perform(get(INDICATORS)).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString());

		LocalDate today = LocalDate.parse(indicators.path("to").asString());
		assertThat(today).isBetween(before, LocalDate.now(MADRID));
		assertThat(indicators.path("from").asString()).isEqualTo(today.minusDays(29).toString());
		assertThat(indicators.path("byDay")).hasSize(30);
	}

	@Test
	void thePeriodHasAtMostNinetyDays() throws Exception {
		// From 1 January to 30 March of a leap year, both included, there are 90.
		assertThat(json.readTree(indicators("2016-01-01", "2016-03-30")).path("byDay")).hasSize(90);
		assertRejected("2016-01-01", "2016-03-31", "from");
	}

	@ParameterizedTest
	@CsvSource({ "2016-01-02,2016-01-01,from", "2016-13-01,2016-01-01,from", "2016-01-01,yesterday,to",
			",+999999999-12-31,to", "-999999999-01-01,-999999999-01-01,from" })
	void aPeriodThatCannotBeUsedAnswers400AndNamesTheParameter(String from, String to, String parameter)
			throws Exception {
		assertRejected(from, to, parameter);
	}

	@Test
	void theDurationOfEachQueryIsMeasured() throws Exception {
		long before = metrics.timer("audit.indicators.duration").count();

		indicators("2016-01-01", "2016-01-01");

		assertThat(metrics.timer("audit.indicators.duration").count()).isEqualTo(before + 1);
	}

	private void assertRejected(String from, String to, String parameter) throws Exception {
		MockHttpServletRequestBuilder request = get(INDICATORS).queryParam("to", to);
		perform(from == null ? request : request.queryParam("from", from))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors." + parameter).isNotEmpty());
	}

	private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.header("Authorization", TestTokens.bearer("AUDITOR")));
	}

	private void submitted(String occurredAt, UUID incident, boolean newIncident) {
		record("ReportSubmitted", occurredAt, incident, "CITIZEN", """
				{ "reportId": "%s", "newIncident": %s, "latitude": 36.7196, "longitude": -4.4216, "categoryId": 1 }
				""".formatted(UUID.randomUUID(), newIncident));
	}

	private void statusChange(String occurredAt, UUID incident, String from, String to) {
		record("IncidentStatusChanged", occurredAt, incident, "OPERATOR", """
				{ "from": %s, "to": "%s", "note": null }
				""".formatted(from == null ? null : '"' + from + '"', to));
	}

	private String indicators(String from, String to) throws Exception {
		return perform(get(INDICATORS).queryParam("from", from).queryParam("to", to))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
	}

	private void record(String type, String occurredAt, UUID incident, String role, String payload) {
		consumer.process(new AuditEvent(UUID.randomUUID(), type, 1, Instant.parse(occurredAt), incident, "request-indicators",
				role == null ? null : new AuditEvent.Actor(UUID.randomUUID(), role), json.readTree(payload)));
	}

}
