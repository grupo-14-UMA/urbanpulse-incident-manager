-- Entities created by users are identified by a UUIDv7 generated in the application (ADR-0024);
-- the seeded catalogs (Role, Status, Category) keep their integers.
-- There is no production data and integer ids cannot be converted: the rows are discarded.
-- The columns have no default on purpose: PostgreSQL 17 cannot generate version 7.
TRUNCATE "Attachment", "StatusChange", "Incident", "User";

ALTER TABLE "Attachment" DROP CONSTRAINT "fk_attachment_incident";
ALTER TABLE "StatusChange"
    DROP CONSTRAINT "fk_status_change_incident",
    DROP CONSTRAINT "fk_status_change_changed_by";
ALTER TABLE "Incident"
    DROP CONSTRAINT "fk_incident_reporter",
    DROP CONSTRAINT "fk_incident_assignee";

ALTER TABLE "User" ALTER COLUMN "id" DROP IDENTITY;
ALTER TABLE "Incident" ALTER COLUMN "id" DROP IDENTITY;
ALTER TABLE "Attachment" ALTER COLUMN "id" DROP IDENTITY;
ALTER TABLE "StatusChange" ALTER COLUMN "id" DROP IDENTITY;

-- Changing the type rebuilds every index over these columns with the same name and definition.
ALTER TABLE "User"
    ALTER COLUMN "id" TYPE uuid USING NULL;
ALTER TABLE "Incident"
    ALTER COLUMN "id" TYPE uuid USING NULL,
    ALTER COLUMN "reporter_id" TYPE uuid USING NULL,
    ALTER COLUMN "assignee_id" TYPE uuid USING NULL;
ALTER TABLE "Attachment"
    ALTER COLUMN "id" TYPE uuid USING NULL,
    ALTER COLUMN "incident_id" TYPE uuid USING NULL;
ALTER TABLE "StatusChange"
    ALTER COLUMN "id" TYPE uuid USING NULL,
    ALTER COLUMN "incident_id" TYPE uuid USING NULL,
    ALTER COLUMN "changed_by_id" TYPE uuid USING NULL;

ALTER TABLE "Incident"
    ADD CONSTRAINT "fk_incident_reporter"
        FOREIGN KEY ("reporter_id") REFERENCES "User" ("id"),
    ADD CONSTRAINT "fk_incident_assignee"
        FOREIGN KEY ("assignee_id") REFERENCES "User" ("id");
ALTER TABLE "Attachment"
    ADD CONSTRAINT "fk_attachment_incident"
        FOREIGN KEY ("incident_id") REFERENCES "Incident" ("id") ON DELETE CASCADE;
ALTER TABLE "StatusChange"
    ADD CONSTRAINT "fk_status_change_incident"
        FOREIGN KEY ("incident_id") REFERENCES "Incident" ("id"),
    ADD CONSTRAINT "fk_status_change_changed_by"
        FOREIGN KEY ("changed_by_id") REFERENCES "User" ("id");
