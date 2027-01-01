package es.uma.urbanpulse.audit;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;

@Component
class AuditPartitionScheduler {

	private static final Logger log = LoggerFactory.getLogger(AuditPartitionScheduler.class);

	private final JdbcTemplate jdbc;
	private final MeterRegistry metrics;

	AuditPartitionScheduler(JdbcTemplate jdbc, MeterRegistry metrics) {
		this.jdbc = jdbc;
		this.metrics = metrics;
	}

	@Scheduled(cron = "0 15 0 * * *", zone = "UTC")
	@EventListener(ApplicationReadyEvent.class)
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
