package es.uma.urbanpulse.context.dataset;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/** Keeps the last known state of each dataset in memory, so that a scrape never queries the database. */
@Component
class DatasetMetrics {

	private record State(Instant refreshedAt, int features) {
	}

	private final Map<String, State> states = new ConcurrentHashMap<>();
	private final MeterRegistry registry;
	private final Clock clock;

	DatasetMetrics(MeterRegistry registry, Clock clock) {
		this.registry = registry;
		this.clock = clock;
	}

	/** A dataset that was never loaded has no age: its gauge is NaN. */
	void loaded(String dataset, Instant refreshedAt, int features) {
		if (this.states.put(dataset, new State(refreshedAt, features)) != null) {
			return;
		}
		Gauge.builder("context.dataset.age.seconds", () -> ageSeconds(dataset))
			.tag("dataset", dataset)
			.register(this.registry);
		Gauge.builder("context.dataset.features", () -> this.states.get(dataset).features())
			.tag("dataset", dataset)
			.register(this.registry);
	}

	void refreshed(String dataset, boolean success) {
		this.registry.counter("context.dataset.refresh", "dataset", dataset, "result", success ? "success" : "failure")
			.increment();
	}

	private double ageSeconds(String dataset) {
		Instant refreshedAt = this.states.get(dataset).refreshedAt();
		return refreshedAt == null ? Double.NaN : Duration.between(refreshedAt, this.clock.instant()).toSeconds();
	}

}
