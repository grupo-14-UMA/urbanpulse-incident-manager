-- Photos sent to the external storage whose Attachment is not saved yet (ADR-0026).
-- Saving the Attachment removes the row in the same transaction; a periodic task deletes from the storage
-- the photos of the rows that stay.
CREATE TABLE "UnconfirmedPhoto" (
    "storage_key" varchar(255) PRIMARY KEY,
    "attempts" integer NOT NULL DEFAULT 0,
    "delete_after" timestamptz NOT NULL
);

-- Supports the periodic task, which reads the oldest due rows in batches.
CREATE INDEX "idx_unconfirmed_photo_delete_after"
    ON "UnconfirmedPhoto" ("delete_after");
