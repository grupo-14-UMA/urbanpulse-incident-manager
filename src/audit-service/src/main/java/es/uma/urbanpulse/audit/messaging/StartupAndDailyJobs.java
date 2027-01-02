package es.uma.urbanpulse.audit.messaging;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;

/** What runs on its own: the monthly partitions, and the start of the consumer once they exist. */
@Component
class StartupAndDailyJobs {

	private static final Logger log = LoggerFactory.getLogger(StartupAndDailyJobs.class);

	private final JdbcTemplate jdbc;
	private final MeterRegistry metrics;
	private final RabbitListenerEndpointRegistry listeners;

	StartupAndDailyJobs(JdbcTemplate jdbc, MeterRegistry metrics, RabbitListenerEndpointRegistry listeners) {
		this.jdbc = jdbc;
		this.metrics = metrics;
		this.listeners = listeners;
	}

	/**
	 * An event stored before its partition exists falls in the default one, and then the partition cannot be
	 * created. If a partition fails the consumer starts anyway: no event is lost, and the error is logged.
	 */
	@EventListener(ApplicationReadyEvent.class)
	void createPartitionsAndStartConsuming() {
		createUpcomingPartitions();
		this.listeners.getListenerContainer(AuditEventConsumer.ID).start();
	}

	@Scheduled(cron = "0 15 0 * * *", zone = "UTC")
	void createUpcomingPartitions() {
		LocalDate currentMonth = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
		for (int offset = 0; offset < 4; offset++) {
			LocalDate month = currentMonth.plusMonths(offset);
			try {
				Boolean created = jdbc.queryForObject("SELECT create_audit_partition(?)",
						Boolean.class, Date.valueOf(month));
				if (Boolean.TRUE.equals(created)) {
					metrics.counter("audit.partitions.created").increment();
				}
			}
			catch (RuntimeException exception) {
				metrics.counter("audit.partitions.failed").increment();
				log.atError().setMessage("Could not create audit partition")
						.addKeyValue("month", month).setCause(exception).log();
			}
		}
	}

}
