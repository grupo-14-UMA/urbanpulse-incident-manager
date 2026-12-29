-- A citizen sends a Report and an Incident groups the reports of the same problem (ADR-0025).
-- There is no production data and the stored incidents have no reports: they are discarded, and the users stay.
-- The periodic task of UnconfirmedPhoto deletes their photos from the storage.
INSERT INTO "UnconfirmedPhoto" ("storage_key", "delete_after")
SELECT "storage_key", now() FROM "Attachment"
ON CONFLICT ("storage_key") DO NOTHING;

TRUNCATE "Attachment", "StatusChange", "Incident";

CREATE TABLE "Report" (
    "id" uuid PRIMARY KEY,
    "incident_id" uuid NOT NULL,
    "reporter_id" uuid NOT NULL,
    "title" varchar(255) NOT NULL,
    "description" varchar(1000) NOT NULL,
    "location" geometry(Point, 4326) NOT NULL,
    "category_id" integer,
    "merged_from_incident_id" uuid,
    "created_at" timestamptz NOT NULL,
    CONSTRAINT "fk_report_incident"
        FOREIGN KEY ("incident_id") REFERENCES "Incident" ("id"),
    CONSTRAINT "fk_report_reporter"
        FOREIGN KEY ("reporter_id") REFERENCES "User" ("id"),
    CONSTRAINT "fk_report_category"
        FOREIGN KEY ("category_id") REFERENCES "Category" ("id"),
    CONSTRAINT "fk_report_merged_from_incident"
        FOREIGN KEY ("merged_from_incident_id") REFERENCES "Incident" ("id")
);

COMMENT ON COLUMN "Report"."merged_from_incident_id" IS
    'Incident the report was in before a merge. Null if it never moved.';

-- The reports of an incident, oldest first.
CREATE INDEX "idx_report_incident_created_at_id"
    ON "Report" ("incident_id", "created_at", "id");
-- The reports of a citizen, newest first.
CREATE INDEX "idx_report_reporter_created_at_id"
    ON "Report" ("reporter_id", "created_at" DESC, "id" DESC);
-- Whether a citizen has a report in an incident, which decides what they can read. It is not unique:
-- a merge can leave two reports of the same citizen in one incident.
CREATE INDEX "idx_report_reporter_incident"
    ON "Report" ("reporter_id", "incident_id");

-- The authors are in the reports. This also drops idx_incident_reporter_created_at_id.
ALTER TABLE "Incident"
    DROP COLUMN "reporter_id",
    ALTER COLUMN "description" TYPE varchar(1000),
    ADD COLUMN "report_count" integer NOT NULL DEFAULT 1,
    ADD CONSTRAINT "ck_incident_report_count_positive" CHECK ("report_count" > 0);

COMMENT ON COLUMN "Incident"."report_count" IS
    'Number of rows of Report in the incident. Changed only with the incident row locked.';

ALTER TABLE "Attachment"
    ADD COLUMN "report_id" uuid,
    ADD CONSTRAINT "fk_attachment_report"
        FOREIGN KEY ("report_id") REFERENCES "Report" ("id");

COMMENT ON COLUMN "Attachment"."report_id" IS
    'Report the citizen attached the photo to. Null for the photos of the technician.';

CREATE INDEX "idx_attachment_report_id_id"
    ON "Attachment" ("report_id", "id");
-- The photos of the technician, without reading the ones of every report of the incident.
CREATE INDEX "idx_attachment_technician_incident_id_id"
    ON "Attachment" ("incident_id", "id") WHERE "report_id" IS NULL;
