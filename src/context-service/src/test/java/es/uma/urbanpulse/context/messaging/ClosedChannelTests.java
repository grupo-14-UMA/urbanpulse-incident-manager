package es.uma.urbanpulse.context.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.rabbitmq.client.Channel;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class ClosedChannelTests {

	@Test
	void anEventThatCannotBeAcknowledgedIsLogged(CapturedOutput output) throws IOException {
		Channel channel = mock();
		// What the channel of Spring AMQP throws once it is closed.
		doThrow(new IllegalStateException("Channel closed; cannot ack/nack")).when(channel)
			.basicAck(anyLong(), anyBoolean());
		ReportEventListener listener = new ReportEventListener(null, null, null, new SimpleMeterRegistry(),
				new JsonMapper(), Clock.systemUTC());
		String joined = """
				{"eventId":"0198a000-0000-7000-8000-000000000001","type":"ReportSubmitted","version":1,
				 "occurredAt":"2027-01-02T10:00:00Z","incidentId":"0198a000-0000-7000-8000-000000000002",
				 "payload":{"newIncident":false}}
				""";

		listener.onMessage(MessageBuilder.withBody(joined.getBytes(StandardCharsets.UTF_8)).setDeliveryTag(1L).build(),
				channel);

		assertThat(output.getAll()).contains("Event not acknowledged");
	}

}
