package es.uma.urbanpulse.outbox;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The exchange of every event. Each consumer declares its own queue and declares this exchange too, with the same
 * arguments: RabbitMQ rejects a second declaration that is different.
 */
@Configuration(proxyBeanMethods = false)
class EventExchange {

	static final String NAME = "urbanpulse.events";

	/** Declared every time the backend connects to the broker, which does not have to be running at start-up. */
	@Bean
	TopicExchange eventsExchange() {
		return new TopicExchange(NAME);
	}

}
