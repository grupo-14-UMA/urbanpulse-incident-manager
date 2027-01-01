package es.uma.urbanpulse.context.dataset;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

@Service
public class DatasetService {

	/** The reloads run at night in Málaga. */
	public static final String ZONE = "Europe/Madrid";

	private static final Logger log = LoggerFactory.getLogger(DatasetService.class);

	private final DatasetRepository datasets;
	private final OpenDataPortal portal;
	private final DatasetMetrics metrics;
	private final Clock clock;

	DatasetService(DatasetRepository datasets, OpenDataPortal portal, DatasetMetrics metrics, Clock clock) {
		this.datasets = datasets;
		this.portal = portal;
		this.metrics = metrics;
		this.clock = clock;
	}

	public List<DatasetResponse> list() {
		return this.datasets.findAllWithStatus();
	}

	/**
	 * Reloads the datasets whose copy is older than their frequency. One that fails keeps its copy and
	 * stays due, so the next night tries again.
	 */
	public void refreshDue() {
		this.datasets.findAll()
			.forEach(dataset -> this.metrics.loaded(dataset.name(), dataset.refreshedAt(), dataset.featureCount()));
		LocalDate today = LocalDate.now(this.clock.withZone(ZoneId.of(ZONE)));
		this.datasets.findDue(today, ZONE).forEach(this::refresh);
	}

	private void refresh(Dataset dataset) {
		try {
			String document = this.portal.download(dataset.url());
			Instant now = this.clock.instant();
			int count = this.datasets.replaceFeatures(dataset.id(), document, now);
			this.metrics.loaded(dataset.name(), now, count);
			this.metrics.refreshed(dataset.name(), true);
			log.atInfo().setMessage("Dataset refreshed")
				.addKeyValue("dataset", dataset.name())
				.addKeyValue("features", count)
				.log();
		}
		catch (DatasetRefreshException exception) {
			failed(dataset, exception.getMessage(), exception);
		}
		catch (DataAccessException exception) {
			failed(dataset, "Los datos del conjunto no son válidos o no se pudieron guardar.", exception);
		}
		catch (IllegalArgumentException exception) {
			failed(dataset, "La URL del conjunto no es válida.", exception);
		}
	}

	private void failed(Dataset dataset, String error, Exception exception) {
		this.metrics.refreshed(dataset.name(), false);
		Throwable cause = exception.getCause() == null ? exception : exception.getCause();
		log.atWarn().setMessage("Dataset refresh failed")
			.addKeyValue("dataset", dataset.name())
			.addKeyValue("reason", error)
			.addKeyValue("errorType", cause.getClass().getSimpleName())
			.log();
		this.datasets.recordError(dataset.id(), error, this.clock.instant());
	}

}
