package es.uma.urbanpulse.context.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import es.uma.urbanpulse.context.dataset.DatasetService;
import es.uma.urbanpulse.context.incident.IncidentContextService;

/** What runs on its own: the reload of the datasets, the purge, and the start of the consumer. */
@Component
class StartupAndNightlyJobs {

	private static final Logger log = LoggerFactory.getLogger(StartupAndNightlyJobs.class);

	private final DatasetService datasets;
	private final IncidentContextService contexts;
	private final RabbitListenerEndpointRegistry listeners;

	StartupAndNightlyJobs(DatasetService datasets, IncidentContextService contexts,
			RabbitListenerEndpointRegistry listeners) {
		this.datasets = datasets;
		this.contexts = contexts;
		this.listeners = listeners;
	}

	/** The API already answers here. The consumer starts even if the portal is down. */
	@EventListener(ApplicationReadyEvent.class)
	void loadDatasetsAndStartConsuming() {
		try {
			this.datasets.refreshDue();
		}
		catch (RuntimeException exception) {
			log.atWarn().setMessage("Initial dataset load failed")
				.addKeyValue("errorType", exception.getClass().getSimpleName())
				.log();
		}
		finally {
			this.listeners.getListenerContainer(ReportEventListener.ID).start();
		}
	}

	@Scheduled(cron = "0 0 4 * * *", zone = DatasetService.ZONE)
	void refreshDatasets() {
		this.datasets.refreshDue();
	}

	@Scheduled(cron = "0 30 4 * * *", zone = DatasetService.ZONE)
	void purgeProcessedEvents() {
		int deleted = this.contexts.purgeProcessedEvents();
		log.atInfo().setMessage("Processed events purged").addKeyValue("count", deleted).log();
	}

}
