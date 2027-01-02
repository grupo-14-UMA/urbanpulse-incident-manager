-- An operator merges an incident into another one: its reports move there and it becomes MERGED (ADR-0025).
INSERT INTO "Status" ("id", "name") VALUES (7, 'MERGED');

-- merged_into_id has no index: no query searches by it.
ALTER TABLE "Incident"
    ADD COLUMN "merged_into_id" uuid,
    ADD CONSTRAINT "fk_incident_merged_into"
        FOREIGN KEY ("merged_into_id") REFERENCES "Incident" ("id"),
    ADD CONSTRAINT "ck_incident_merged_into"
        CHECK (("status_id" = 7) = ("merged_into_id" IS NOT NULL)),
    DROP CONSTRAINT "ck_incident_report_count_positive",
    ADD CONSTRAINT "ck_incident_report_count"
        CHECK ("report_count" > 0 OR ("report_count" = 0 AND "status_id" = 7));

COMMENT ON COLUMN "Incident"."merged_into_id" IS
    'Incident that received its reports in a merge. Null unless it is merged. It does not follow later merges.';
