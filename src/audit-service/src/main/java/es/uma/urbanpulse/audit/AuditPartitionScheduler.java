package es.uma.urbanpulse.audit;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;

@Component
class AuditPartitionScheduler {

	private final JdbcTemplate jdbc;
	private final MeterRegistry metrics;

	AuditPartitionScheduler(JdbcTemplate jdbc, MeterRegistry metrics) {
		this.jdbc = jdbc;
		this.metrics = metrics;
	}

	@Scheduled(cron = "0 15 0 * * *", zone = "UTC")
	void createUpcomingPartitions() {
		LocalDate currentMonth = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
		for (int offset = 0; offset < 4; offset++) {
			Boolean created = jdbc.queryForObject("SELECT create_audit_partition(?)",
					Boolean.class, Date.valueOf(currentMonth.plusMonths(offset)));
			if (Boolean.TRUE.equals(created)) {
				metrics.counter("audit.partitions.created").increment();
			}
		}
	}

}
