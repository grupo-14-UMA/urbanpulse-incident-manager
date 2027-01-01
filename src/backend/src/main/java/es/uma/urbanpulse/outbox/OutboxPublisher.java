package es.uma.urbanpulse.outbox;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/**
 * Sends the pending events to RabbitMQ and marks the ones the broker confirms. If the process stops in between, they
 * are sent again with the same id, and the consumers discard the repeated ones.
 */
@Component
class OutboxPublisher {

	static final int BATCH_SIZE = 100;

	private static final Duration CONFIRM_TIMEOUT = Duration.ofSeconds(5);

	private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

	private final OutboxRepository events;
	private final RabbitTemplate rabbit;
	private final OutboxMetrics metrics;
	private final JsonMapper json;

	/** Only the scheduled task uses it, and its runs never overlap. */
	private boolean failing;

	OutboxPublisher(OutboxRepository events, RabbitTemplate rabbit, OutboxMetrics metrics, JsonMapper json) {
		this.events = events;
		this.rabbit = rabbit;
		// Each confirmation already carries its returned event; without a callback the template logs a line for each.
		this.rabbit.setReturnsCallback(returned -> { });
		this.metrics = metrics;
		this.json = json;
	}

	/**
	 * Does not wait between full batches, so that the events of an outage do not delay the new ones. The events that the
	 * broker rejects are skipped until the next cycle, so that they never stop the ones after them.
	 */
	@Scheduled(initialDelayString = "${urbanpulse.outbox.publish-interval}",
			fixedDelayString = "${urbanpulse.outbox.publish-interval}")
	void publishPending() {
		OutboxEvent after = null;
		boolean failed = false;
		List<OutboxEvent> batch = this.events.findPending(after, BATCH_SIZE);
		while (!batch.isEmpty()) {
			Delivery delivery = publish(batch);
			if (delivery != Delivery.CONFIRMED) {
				failed = true;
				after = batch.getLast();
			}
			if (delivery == Delivery.INTERRUPTED || batch.size() < BATCH_SIZE) {
				break;
			}
			batch = this.events.findPending(after, BATCH_SIZE);
		}
		if (!failed) {
			reportRecovery();
		}
	}

	private Delivery publish(List<OutboxEvent> batch) {
		List<CorrelationData> sent = new ArrayList<>(batch.size());
		String failure = null;
		try {
			// A single channel, so that the broker receives them in order.
			this.rabbit.invoke(channel -> {
				for (OutboxEvent event : batch) {
					CorrelationData confirmation = new CorrelationData(event.eventId().toString());
					channel.send(EventExchange.NAME, event.type(), toMessage(event), confirmation);
					sent.add(confirmation);
				}
				return null;
			});
		}
		catch (AmqpException exception) {
			failure = exception.getClass().getSimpleName();
		}
		awaitConfirmations(sent);
		List<CorrelationData> confirmed = sent.stream().filter(OutboxPublisher::isConfirmed).toList();
		if (!confirmed.isEmpty()) {
			this.events.markPublished(confirmed.stream().map(CorrelationData::getId).map(UUID::fromString).toList());
			this.metrics.published(confirmed.size());
			reportUnroutable(confirmed.stream().filter(confirmation -> confirmation.getReturned() != null).count());
		}
		int unconfirmed = batch.size() - confirmed.size();
		if (unconfirmed == 0) {
			return Delivery.CONFIRMED;
		}
		reportFailure(unconfirmed, failure == null ? "not confirmed" : failure);
		long rejected = sent.stream().filter(OutboxPublisher::isRejected).count();
		return rejected == unconfirmed ? Delivery.REJECTED : Delivery.INTERRUPTED;
	}

	private Message toMessage(OutboxEvent event) {
		return MessageBuilder.withBody(this.json.writeValueAsBytes(event))
			.setContentType(MessageProperties.CONTENT_TYPE_JSON)
			.setDeliveryMode(MessageDeliveryMode.PERSISTENT)
			.setMessageId(event.eventId().toString())
			.build();
	}

	private static void awaitConfirmations(List<CorrelationData> sent) {
		try {
			CompletableFuture.allOf(sent.stream().map(CorrelationData::getFuture).toArray(CompletableFuture[]::new))
				.get(CONFIRM_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException | ExecutionException exception) {
			// The events without a confirmation stay pending.
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

	private static boolean isConfirmed(CorrelationData confirmation) {
		CompletableFuture<CorrelationData.Confirm> future = confirmation.getFuture();
		return future.state() == CompletableFuture.State.SUCCESS && future.resultNow().ack();
	}

	/** Spring also completes the confirmations of a closed channel as negative, but only those have a reason. */
	private static boolean isRejected(CorrelationData confirmation) {
		CompletableFuture<CorrelationData.Confirm> future = confirmation.getFuture();
		return future.state() == CompletableFuture.State.SUCCESS && !future.resultNow().ack()
				&& future.resultNow().reason() == null;
	}

	/** The broker confirms an event that no queue receives, and discards it. */
	private void reportUnroutable(long count) {
		if (count > 0) {
			this.metrics.unroutable(count);
			log.atWarn().setMessage("Events without a queue").addKeyValue("count", count).log();
		}
	}

	/** Writes one line when the failures start; the metric counts every attempt. */
	private void reportFailure(int count, String reason) {
		this.metrics.failed(count);
		if (!this.failing) {
			log.atWarn().setMessage("Event publishing failed")
				.addKeyValue("count", count)
				.addKeyValue("reason", reason)
				.log();
		}
		this.failing = true;
	}

	/** A whole cycle without failures ends them; a single batch does not, because others may still be rejected. */
	private void reportRecovery() {
		if (this.failing) {
			log.atInfo().setMessage("Event publishing recovered").log();
		}
		this.failing = false;
	}

	private enum Delivery {

		/** The broker confirmed the whole batch. */
		CONFIRMED,

		/** The broker answered for the whole batch, and rejected some events. */
		REJECTED,

		/** Some events have no answer from the broker, so sending more now is useless. */
		INTERRUPTED

	}

}
