-- When each incident was resolved, for the indicators of the dashboard.
ALTER TABLE "Incident" ADD COLUMN "resolved_at" timestamptz;

COMMENT ON COLUMN "Incident"."resolved_at" IS
    'When the incident was resolved. Null in any other status.';

-- 6 is RESOLVED, a terminal status: each resolved incident has one change to it.
UPDATE "Incident" incident
SET "resolved_at" = change."changed_at"
FROM "StatusChange" change
WHERE change."incident_id" = incident."id" AND change."new_status_id" = 6 AND incident."status_id" = 6;

-- The same indexes as before plus the columns that the indicators aggregate, so that they do not read the table.
DROP INDEX "idx_incident_created_at_id";
CREATE INDEX "idx_incident_created_at_id"
    ON "Incident" ("created_at" DESC, "id" DESC)
    INCLUDE ("status_id", "category_id", "priority");
DROP INDEX "idx_incident_assignee_created_at_id";
CREATE INDEX "idx_incident_assignee_created_at_id"
    ON "Incident" ("assignee_id", "created_at" DESC, "id" DESC)
    INCLUDE ("status_id", "category_id", "priority");

-- The incidents resolved in a period, of everyone or of a technician.
CREATE INDEX "idx_incident_resolved_at"
    ON "Incident" ("resolved_at")
    INCLUDE ("created_at", "category_id", "priority")
    WHERE "resolved_at" IS NOT NULL;
CREATE INDEX "idx_incident_assignee_resolved_at"
    ON "Incident" ("assignee_id", "resolved_at")
    INCLUDE ("created_at", "category_id", "priority")
    WHERE "resolved_at" IS NOT NULL;
