-- The map query only returns open incidents, and closed ones (3 REJECTED, 6 RESOLVED) keep growing:
-- index only the open statuses, so that a dense area does not read closed rows before its limit.
-- The predicate must match IncidentStatus.ACTIVE_IDS_SQL, or the planner stops using the index.
CREATE INDEX "idx_incident_location_open_gist"
    ON "Incident" USING GIST ("location")
    WHERE "status_id" IN (1, 2, 4, 5);

-- Replaced by the partial index: no query filters by location without filtering by open statuses.
DROP INDEX "idx_incident_location_gist";
