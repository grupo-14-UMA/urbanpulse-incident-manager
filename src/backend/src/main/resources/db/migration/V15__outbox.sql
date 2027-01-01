-- Events written in the same transaction as the change they describe, until they reach RabbitMQ (ADR-0023).
-- The common fields of the envelope are columns; only the payload, whose shape depends on the type, is jsonb.
-- No foreign keys on purpose: an event is a historical fact and does not depend on other rows.
CREATE TABLE "OutboxEvent" (
    "id" uuid PRIMARY KEY,
    "type" varchar(64) NOT NULL,
    "version" smallint NOT NULL,
    "occurred_at" timestamptz NOT NULL,
    "incident_id" uuid,
    "request_id" varchar(64),
    "actor_id" uuid NOT NULL,
    "actor_role" varchar(32) NOT NULL,
    "payload" jsonb NOT NULL,
    "published_at" timestamptz
);

COMMENT ON COLUMN "OutboxEvent"."published_at" IS
    'When the broker confirmed the event. Null while it is pending.';

-- The publisher reads the oldest pending events in batches.
CREATE INDEX "idx_outbox_event_pending"
    ON "OutboxEvent" ("occurred_at", "id") WHERE "published_at" IS NULL;
-- The purge deletes the events published before a date.
CREATE INDEX "idx_outbox_event_published_at"
    ON "OutboxEvent" ("published_at") WHERE "published_at" IS NOT NULL;
