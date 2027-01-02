-- The weather when the incident was registered. The unit of precipitation is mm/h.
ALTER TABLE incident_context
	ADD COLUMN temperature         double precision,
	ADD COLUMN precipitation       double precision,
	ADD COLUMN condition           text,
	ADD COLUMN weather_observed_at timestamptz,
	ADD COLUMN weather_source      text,
	ADD CONSTRAINT incident_context_weather_check CHECK (
		num_nonnulls(temperature, precipitation, condition, weather_observed_at, weather_source)
			= CASE WHEN status = 'COMPLETE' THEN 5 ELSE 0 END);
