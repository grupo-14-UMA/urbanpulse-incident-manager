package es.uma.urbanpulse.context.messaging;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ShutdownSignalException;

import es.uma.urbanpulse.context.incident.IncidentContextService;
import es.uma.urbanpulse.context.weather.Weather;
import es.uma.urbanpulse.context.weather.WeatherService;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.ObjectMapper;

/** Computes the context of each new incident. Acknowledges an event only when it is stored or in the dead-letter queue. */
@Component
class ReportEventListener {

	static final String ID = "context-reports";

	static final int MAX_ATTEMPTS = 5;

	/** The provider only gives the current weather: for an older event it would not be the one of the report. */
	static final Duration MAX_WEATHER_DELAY = Duration.ofHours(1);

	private static final String SERVICE = "context";
	private static final long CONFIRM_TIMEOUT_MILLIS = 5_000;

	private static final Logger log = LoggerFactory.getLogger(ReportEventListener.class);

	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
	private final IncidentContextService contexts;
	private final WeatherService weather;
	private final RabbitTemplate rabbit;
	private final MeterRegistry registry;
	private final ObjectMapper json;
	private final Clock clock;

	ReportEventListener(IncidentContextService contexts, WeatherService weather, RabbitTemplate rabbit,
			MeterRegistry registry, ObjectMapper json, Clock clock) {
		this.contexts = contexts;
		this.weather = weather;
		this.rabbit = rabbit;
		this.registry = registry;
		this.json = json;
		this.clock = clock;
	}

	/** Starts after the first load of the datasets (StartupAndNightlyJobs): a context is never recomputed. */
	@RabbitListener(id = ID, queues = MessagingTopology.QUEUE, autoStartup = "false", ackMode = "MANUAL")
	void onMessage(Message message, Channel channel) {
		withLogFields(Map.of(), () -> {
			ReportEvent event;
			try {
				event = this.json.readValue(message.getBody(), ReportEvent.class);
				if (!store(event)) {
					settle(message, channel, true);
					return;
				}
			}
			catch (RuntimeException exception) {
				settle(message, channel, failed(message, exception));
				return;
			}
			// The retries of the weather take many seconds and must not stop the other events. The broker keeps the
			// event until the end, and its prefetch limits how many wait at the same time.
			Map<String, String> logFields = MDC.getCopyOfContextMap();
			this.executor.execute(() -> withLogFields(logFields, () -> {
				boolean done;
				try {
					addWeather(event);
					done = true;
				}
				catch (RuntimeException exception) {
					done = failed(message, exception);
				}
				settle(message, channel, done);
			}));
		});
	}

	/** Returns whether the incident of the event needs its weather. */
	private boolean store(ReportEvent event) {
		putInLogs("requestId", event.requestId());
		putInLogs("eventId", event.eventId());
		putInLogs("incidentId", event.incidentId());
		event.validate();
		if (!event.createsIncident()) {
			consumed(event);
			return false;
		}
		putInLogs("incidentId", event.createdIncidentId());
		if (!this.contexts.register(event.eventId(), event.createdIncidentId(), event.payload().latitude(),
				event.payload().longitude())) {
			duplicated();
			return false;
		}
		return true;
	}

	private void addWeather(ReportEvent event) {
		Optional<Weather> current = currentWeather(event);
		if (!this.contexts.complete(event.createdIncidentId(), current)) {
			duplicated();
			return;
		}
		this.registry.timer("events.lag", "service", SERVICE)
			.record(Duration.between(event.occurredAt(), this.clock.instant()));
		log.atInfo().setMessage("Incident context stored").addKeyValue("hasWeather", current.isPresent()).log();
		consumed(event);
	}

	private Optional<Weather> currentWeather(ReportEvent event) {
		Duration delay = Duration.between(event.occurredAt(), this.clock.instant());
		if (delay.compareTo(MAX_WEATHER_DELAY) > 0) {
			log.atWarn().setMessage("Weather not requested")
				.addKeyValue("reason", "late event")
				.addKeyValue("delaySeconds", delay.toSeconds())
				.log();
			return Optional.empty();
		}
		return this.weather.current(event.payload().latitude(), event.payload().longitude());
	}

	private void consumed(ReportEvent event) {
		this.registry.counter("events.consumed", "type", event.type(), "service", SERVICE).increment();
	}

	private void duplicated() {
		this.registry.counter("events.duplicates", "service", SERVICE).increment();
		log.atDebug().setMessage("Duplicate event ignored").log();
	}

	/** Without an answer, the broker delivers the event again when the channel closes. */
	private static void settle(Message message, Channel channel, boolean done) {
		long tag = message.getMessageProperties().getDeliveryTag();
		try {
			if (done) {
				channel.basicAck(tag, false);
			}
			else {
				// Not requeued: the queue sends it to the retry queue.
				channel.basicNack(tag, false, false);
			}
		}
		// Spring AMQP throws IllegalStateException if the channel is already closed.
		catch (IOException | ShutdownSignalException | IllegalStateException exception) {
			log.atWarn().setMessage("Event not acknowledged")
				.addKeyValue("errorType", exception.getClass().getSimpleName())
				.log();
		}
	}

	/** Returns whether the broker can forget the message. */
	private boolean failed(Message message, RuntimeException exception) {
		int attempt = previousAttempts(message) + 1;
		if (attempt < MAX_ATTEMPTS) {
			count("retried");
			describe(log.atWarn().setMessage("Event processing failed"), attempt, exception).log();
			return false;
		}
		try {
			this.rabbit.invoke(operations -> {
				// A received message loses its delivery mode, and a transient one does not survive a broker restart.
				message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
				operations.send("", MessagingTopology.DEAD_LETTER_QUEUE, message);
				operations.waitForConfirmsOrDie(CONFIRM_TIMEOUT_MILLIS);
				return null;
			});
		}
		catch (RuntimeException publishFailure) {
			// The event is still safe: it goes round the retry queue once more.
			count("retried");
			describe(log.atWarn().setMessage("Event could not be dead-lettered"), attempt, publishFailure).log();
			return false;
		}
		count("dead_lettered");
		describe(log.atError().setMessage("Event dead-lettered"), attempt, exception).setCause(exception).log();
		return true;
	}

	/** The broker counts in x-death how many times each queue rejected the message. */
	private static int previousAttempts(Message message) {
		List<Map<String, ?>> deaths = message.getMessageProperties().getXDeathHeader();
		if (deaths == null) {
			return 0;
		}
		return deaths.stream()
			.filter(death -> MessagingTopology.QUEUE.equals(String.valueOf(death.get("queue")))
					&& "rejected".equals(String.valueOf(death.get("reason"))))
			.mapToInt(death -> ((Number) death.get("count")).intValue())
			.sum();
	}

	private void count(String result) {
		this.registry.counter("events.failed", "service", SERVICE, "result", result).increment();
	}

	private static LoggingEventBuilder describe(LoggingEventBuilder line, int attempt, Exception exception) {
		return line.addKeyValue("attempt", attempt).addKeyValue("errorType", exception.getClass().getSimpleName());
	}

	private static void withLogFields(Map<String, String> fields, Runnable task) {
		MDC.setContextMap(fields);
		try {
			task.run();
		}
		finally {
			MDC.clear();
		}
	}

	private static void putInLogs(String key, Object value) {
		if (value != null) {
			MDC.put(key, value.toString());
		}
	}

}
