package es.uma.urbanpulse;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import es.uma.urbanpulse.observability.BusinessMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class BusinessMetricsTests {

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	private final BusinessMetrics metrics = new BusinessMetrics(registry);

	@AfterEach
	void clearTransactionSynchronization() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	@Test
	void incidentCountersAreRecordedOnlyAfterCommitAndUseDomainLabels() {
		TransactionSynchronizationManager.initSynchronization();

		this.metrics.incidentCreated("uncategorized");
		this.metrics.reportSubmitted(true);
		this.metrics.incidentStatusChanged("REPORTED", "VALIDATED");
		this.metrics.incidentPhotosUploaded(2);
		this.metrics.incidentsMerged();
		this.metrics.reportSplit();

		assertThat(this.registry.find("incidents.created.events").counter()).isNull();
		assertThat(TransactionSynchronizationManager.getSynchronizations()).hasSize(6);
		TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

		assertThat(this.registry.get("incidents.created.events")
			.tag("category", "uncategorized").counter().count())
			.isEqualTo(1);
		assertThat(this.registry.get("reports.submitted").tag("newIncident", "true").counter().count()).isEqualTo(1);
		assertThat(this.registry.get("incidents.status.changes")
			.tag("from", "REPORTED").tag("to", "VALIDATED").counter().count()).isEqualTo(1);
		assertThat(this.registry.get("incidents.photos.uploaded").counter().count()).isEqualTo(2);
		assertThat(this.registry.get("incidents.merged").counter().count()).isEqualTo(1);
		assertThat(this.registry.get("reports.split").counter().count()).isEqualTo(1);
		assertThat(this.registry.getMeters()).allSatisfy(meter ->
			assertThat(meter.getId().getTags()).noneMatch(tag -> tag.getKey().matches("id|.*(Id|_id)")));
	}

	@Test
	void failedLoginCounterHasNoUserSpecificLabels() {
		this.metrics.loginFailed();

		assertThat(this.registry.get("auth.login.failures").counter().count()).isEqualTo(1);
		assertThat(this.registry.get("auth.login.failures").counter().getId().getTags()).isEmpty();
	}

}
