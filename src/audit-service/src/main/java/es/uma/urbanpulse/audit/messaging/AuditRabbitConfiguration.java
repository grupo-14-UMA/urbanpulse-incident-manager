package es.uma.urbanpulse.audit.messaging;

import java.util.Map;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.amqp.support.converter.SimpleMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class AuditRabbitConfiguration {

	static final String QUEUE = "audit.events";
	static final String DEAD_LETTER_QUEUE = "audit.events.dlq";

	@Bean
	TopicExchange urbanPulseEventsExchange() {
		return new TopicExchange("urbanpulse.events", true, false);
	}

	@Bean
	Queue auditEventsQueue() {
		return QueueBuilder.durable(QUEUE)
				.withArguments(Map.of("x-dead-letter-exchange", "", "x-dead-letter-routing-key", DEAD_LETTER_QUEUE))
				.build();
	}

	@Bean
	Queue auditDeadLetterQueue() {
		return QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
	}

	@Bean
	Binding auditEventsBinding(Queue auditEventsQueue, TopicExchange urbanPulseEventsExchange) {
		return BindingBuilder.bind(auditEventsQueue).to(urbanPulseEventsExchange).with("#");
	}

	@Bean
	RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
		return new RabbitAdmin(connectionFactory);
	}

	@Bean
	MessageConverter auditMessageConverter() {
		return new SimpleMessageConverter();
	}

	@Bean
	SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(ConnectionFactory connectionFactory,
			MessageConverter auditMessageConverter, AuditEventConsumer consumer) {
		SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
		factory.setConnectionFactory(connectionFactory);
		factory.setMessageConverter(auditMessageConverter);
		factory.setDefaultRequeueRejected(false);
		// A broker that is down or still empty at startup must not stop the service.
		factory.setMissingQueuesFatal(false);
		factory.setAdviceChain(RetryInterceptorBuilder.stateless()
				.maxRetries(AuditEventConsumer.MAX_ATTEMPTS - 1)
				.backOffOptions(500, 2.0, 5_000)
				.recoverer((message, cause) -> {
					consumer.deadLetter(message, cause);
					throw new org.springframework.amqp.AmqpRejectAndDontRequeueException(
							"Audit event exhausted its attempts", cause);
				})
				.build());
		return factory;
	}

}
