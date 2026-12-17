-- Partial GiST index proposed in #132: only the open statuses of the map query
-- (1 REPORTED, 2 VALIDATED, 4 ASSIGNED, 5 IN_PROGRESS; see V5__incident_lifecycle.sql).
-- Experiment 4 applies it to the restored 1M dump to compare against the current schema.
-- Run it on the branch of #132 instead if the map query has to change to match the predicate.
CREATE INDEX IF NOT EXISTS "idx_incident_location_open_gist"
    ON "Incident" USING GIST ("location")
    WHERE "status_id" IN (1, 2, 4, 5);
ANALYZE "Incident";
