package es.uma.urbanpulse.context.messaging;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import es.uma.urbanpulse.context.config.ContextProperties;

/**
 * Queues of this service (ADR-0023). A rejected event waits in the retry queue, which has no consumer:
 * when its time expires, the broker returns it to the main queue.
 */
@Configuration(proxyBeanMethods = false)
class MessagingTopology {

	static final String EXCHANGE = "urbanpulse.events";
	static final String QUEUE = "context.reports";
	static final String RETRY_QUEUE = "context.reports.retry";
	static final String DEAD_LETTER_QUEUE = "context.reports.dlq";

	private static final String DEFAULT_EXCHANGE = "";

	@Bean
	Declarables contextTopology(ContextProperties properties) {
		TopicExchange exchange = new TopicExchange(EXCHANGE);
		Queue queue = QueueBuilder.durable(QUEUE)
			.deadLetterExchange(DEFAULT_EXCHANGE)
			.deadLetterRoutingKey(RETRY_QUEUE)
			.build();
		Queue retry = QueueBuilder.durable(RETRY_QUEUE)
			.ttl(Math.toIntExact(properties.retryDelay().toMillis()))
			.deadLetterExchange(DEFAULT_EXCHANGE)
			.deadLetterRoutingKey(QUEUE)
			.build();
		return new Declarables(exchange, queue, retry, QueueBuilder.durable(DEAD_LETTER_QUEUE).build(),
				BindingBuilder.bind(queue).to(exchange).with(ReportEvent.REPORT_SUBMITTED),
				BindingBuilder.bind(queue).to(exchange).with(ReportEvent.REPORT_SPLIT));
	}

}
