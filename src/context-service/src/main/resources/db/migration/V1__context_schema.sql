CREATE EXTENSION IF NOT EXISTS postgis;

-- One configuration row per open dataset: another one with the same format needs no code.
CREATE TABLE dataset (
	id                 smallint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	name               text     NOT NULL UNIQUE,
	url                text     NOT NULL,
	format             text     NOT NULL DEFAULT 'GEOJSON' CHECK (format = 'GEOJSON'),
	source             text     NOT NULL,
	license            text     NOT NULL,
	refresh_every_days integer  NOT NULL CHECK (refresh_every_days > 0),
	-- Property of each feature that holds its name, and optionally the one that holds its type.
	name_property      text     NOT NULL,
	type_property      text,
	default_type       text     NOT NULL,
	refreshed_at       timestamptz,
	feature_count      integer  NOT NULL DEFAULT 0,
	last_error         text,
	last_error_at      timestamptz
);

CREATE TABLE dataset_feature (
	id         bigint   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	dataset_id smallint NOT NULL REFERENCES dataset (id) ON DELETE CASCADE,
	type       text     NOT NULL,
	name       text     NOT NULL,
	geom       geometry(Geometry, 4326) NOT NULL,
	attributes jsonb    NOT NULL,
	-- Projected coordinates published as WGS 84 would load without an error and never be near anything.
	CONSTRAINT dataset_feature_geom_in_range CHECK (
		ST_XMin(geom) >= -180 AND ST_XMax(geom) <= 180 AND ST_YMin(geom) >= -90 AND ST_YMax(geom) <= 90)
);

-- On geography, because the radius is in metres.
CREATE INDEX dataset_feature_geom_idx ON dataset_feature USING gist ((geom::geography));
CREATE INDEX dataset_feature_dataset_idx ON dataset_feature (dataset_id);

CREATE TABLE incident_context (
	incident_id uuid             PRIMARY KEY,
	status      text             NOT NULL CHECK (status IN ('PENDING', 'PARTIAL', 'COMPLETE')),
	latitude    double precision NOT NULL CHECK (latitude BETWEEN -90 AND 90),
	longitude   double precision NOT NULL CHECK (longitude BETWEEN -180 AND 180),
	nearby      jsonb            NOT NULL,
	computed_at timestamptz      NOT NULL
);

CREATE TABLE processed_event (
	event_id     uuid        PRIMARY KEY,
	processed_at timestamptz NOT NULL
);

CREATE INDEX processed_event_processed_at_idx ON processed_event (processed_at);
