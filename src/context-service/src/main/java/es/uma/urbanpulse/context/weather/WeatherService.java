package es.uma.urbanpulse.context.weather;

import java.util.Optional;

import org.springframework.stereotype.Service;

/** The current weather, with at most one successful request per cell and validity period of the cache. */
@Service
public class WeatherService {

	/** A hundredth of a degree: in Málaga, 1.1 km from north to south and 0.9 km from east to west. */
	private static final int CELLS_PER_DEGREE = 100;

	private final OpenWeatherMap provider;
	private final WeatherCache cache;

	WeatherService(OpenWeatherMap provider, WeatherCache cache) {
		this.provider = provider;
		this.cache = cache;
	}

	/** Empty if it cannot be obtained. Blocks while the provider is retried, so call it from a virtual thread. */
	public Optional<Weather> current(double latitude, double longitude) {
		if (!this.provider.isConfigured()) {
			return Optional.empty();
		}
		long row = Math.round(latitude * CELLS_PER_DEGREE);
		long column = Math.round(longitude * CELLS_PER_DEGREE);
		// The provider gets the centre of the cell, not the exact place that the citizen reported.
		return this.cache.get(row + ":" + column, () -> this.provider.current((double) row / CELLS_PER_DEGREE,
				(double) column / CELLS_PER_DEGREE));
	}

}
