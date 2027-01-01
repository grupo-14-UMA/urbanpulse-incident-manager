package es.uma.urbanpulse.audit;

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

	@Bean
	TopicExchange urbanPulseEventsExchange() {
		return new TopicExchange("urbanpulse.events", true, false);
	}

	@Bean
	Queue auditEventsQueue() {
		return QueueBuilder.durable("audit.events")
				.withArguments(Map.of("x-dead-letter-exchange", "", "x-dead-letter-routing-key", "audit.events.dlq"))
				.build();
	}

	@Bean
	Queue auditDeadLetterQueue() {
		return QueueBuilder.durable("audit.events.dlq").build();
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
		factory.setAdviceChain(RetryInterceptorBuilder.stateless()
				.maxRetries(4)
				.backOffOptions(500, 2.0, 5_000)
				.recoverer((message, cause) -> {
					consumer.deadLetter(message.getBody(), cause);
					throw new org.springframework.amqp.AmqpRejectAndDontRequeueException(
							"Audit event exhausted 5 attempts", cause);
				})
				.build());
		return factory;
	}

}
