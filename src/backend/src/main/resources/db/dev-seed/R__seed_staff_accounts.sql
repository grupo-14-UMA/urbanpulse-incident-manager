-- Development and test staff accounts. This location is only enabled by Docker Compose and the
-- tests, never in a real deployment. The password of every account is
-- "urbanpulse-dev". The ids are fixed UUIDv7 values.
INSERT INTO "User" ("id", "name", "email", "password_hash", "role_id") VALUES
    ('019b0000-0000-7000-8000-000000000001', 'Olga Operadora', 'operador@urbanpulse.test',
        '$2a$10$81bKAfcH6R4F6TNHkF9vJenOf9oSWT5NiW070c5HO/UyMJiI2QpP.', 2),
    ('019b0000-0000-7000-8000-000000000002', 'Lucía Martín', 'tecnico1@urbanpulse.test',
        '$2a$10$81bKAfcH6R4F6TNHkF9vJenOf9oSWT5NiW070c5HO/UyMJiI2QpP.', 3),
    ('019b0000-0000-7000-8000-000000000003', 'Javier Ruiz', 'tecnico2@urbanpulse.test',
        '$2a$10$81bKAfcH6R4F6TNHkF9vJenOf9oSWT5NiW070c5HO/UyMJiI2QpP.', 3),
    ('019b0000-0000-7000-8000-000000000004', 'Adela Administradora', 'administrador@urbanpulse.test',
        '$2a$10$81bKAfcH6R4F6TNHkF9vJenOf9oSWT5NiW070c5HO/UyMJiI2QpP.', 4),
    ('019b0000-0000-7000-8000-000000000005', 'Aurora Auditora', 'auditor@urbanpulse.test',
        '$2a$10$81bKAfcH6R4F6TNHkF9vJenOf9oSWT5NiW070c5HO/UyMJiI2QpP.', 5)
ON CONFLICT ("email") DO NOTHING;

-- Demo citizen used as the reporter for the sample work assigned to the first technician.
INSERT INTO "User" ("id", "name", "email", "password_hash", "role_id") VALUES
    ('019b0000-0000-7000-8000-000000000006', 'Carmen Demo', 'ciudadana.demo@urbanpulse.test',
        '$2a$10$81bKAfcH6R4F6TNHkF9vJenOf9oSWT5NiW070c5HO/UyMJiI2QpP.', 1)
ON CONFLICT ("email") DO NOTHING;

-- Keep profile 1 useful in a fresh development database: one assigned, one in progress and one
-- resolved this month. This repeatable seed is excluded from real deployments.
INSERT INTO "Incident" (
    "id", "title", "description", "category_id", "location", "status_id", "priority",
    "assignee_id", "version", "report_count", "created_at", "updated_at", "resolved_at"
)
SELECT sample."id", sample."title", sample."description", sample."category_id",
       ST_SetSRID(ST_MakePoint(sample."longitude", sample."latitude"), 4326),
       sample."status_id", sample."priority",
       '019b0000-0000-7000-8000-000000000002', sample."version", 1,
       now() - sample."created_days_ago" * interval '1 day',
       CASE WHEN sample."status_id" = 6 THEN now()
            ELSE now() - sample."updated_days_ago" * interval '1 day' END,
       CASE WHEN sample."status_id" = 6 THEN now() END
FROM (VALUES
    ('019b0000-0000-7000-8000-000000000101'::uuid, 'Farola apagada en calle Larios',
        'La luminaria lleva varios días apagada junto al paso de peatones.', 1, -4.4214, 36.7214, 4, 'HIGH', 2, 1, 7, 6),
    ('019b0000-0000-7000-8000-000000000102'::uuid, 'Banco deteriorado en Plaza de la Merced',
        'Una tabla del banco está suelta y puede causar una caída.', 3, -4.4188, 36.7230, 5, 'MEDIUM', 3, 3, 5, 3),
    ('019b0000-0000-7000-8000-000000000103'::uuid, 'Contenedor reparado en calle Carretería',
        'El contenedor tenía la tapa rota; se ha sustituido.', 2, -4.4250, 36.7210, 6, 'LOW', 4, 4, 3, 1)
) AS sample("id", "title", "description", "category_id", "longitude", "latitude", "status_id",
            "priority", "version", "created_days_ago", "updated_days_ago")
ON CONFLICT ("id") DO UPDATE SET
    "title" = EXCLUDED."title",
    "description" = EXCLUDED."description",
    "category_id" = EXCLUDED."category_id",
    "location" = EXCLUDED."location",
    "status_id" = EXCLUDED."status_id",
    "priority" = EXCLUDED."priority",
    "assignee_id" = EXCLUDED."assignee_id",
    "version" = EXCLUDED."version",
    "report_count" = EXCLUDED."report_count",
    "created_at" = EXCLUDED."created_at",
    "updated_at" = EXCLUDED."updated_at",
    "resolved_at" = EXCLUDED."resolved_at";

INSERT INTO "Report" ("id", "incident_id", "reporter_id", "title", "description", "location", "category_id", "created_at")
SELECT sample."report_id", sample."incident_id", '019b0000-0000-7000-8000-000000000006',
       incident."title", incident."description", incident."location", incident."category_id", incident."created_at"
FROM (VALUES
    ('019b0000-0000-7000-8000-000000000201'::uuid, '019b0000-0000-7000-8000-000000000101'::uuid),
    ('019b0000-0000-7000-8000-000000000202'::uuid, '019b0000-0000-7000-8000-000000000102'::uuid),
    ('019b0000-0000-7000-8000-000000000203'::uuid, '019b0000-0000-7000-8000-000000000103'::uuid)
) AS sample("report_id", "incident_id")
JOIN "Incident" incident ON incident."id" = sample."incident_id"
ON CONFLICT ("id") DO NOTHING;

INSERT INTO "StatusChange" ("id", "incident_id", "previous_status_id", "new_status_id", "changed_by_id", "changed_at", "note")
SELECT sample."change_id", sample."incident_id", sample."previous_status_id", sample."new_status_id", sample."changed_by_id",
       now() - sample."days_ago" * interval '1 day', sample."note"
FROM (VALUES
    ('019b0000-0000-7000-8000-000000000301'::uuid, '019b0000-0000-7000-8000-000000000101'::uuid, NULL::integer, 1, '019b0000-0000-7000-8000-000000000006'::uuid, 7, NULL::varchar),
    ('019b0000-0000-7000-8000-000000000302'::uuid, '019b0000-0000-7000-8000-000000000101'::uuid, 1, 2, '019b0000-0000-7000-8000-000000000001'::uuid, 6.5, NULL::varchar),
    ('019b0000-0000-7000-8000-000000000303'::uuid, '019b0000-0000-7000-8000-000000000101'::uuid, 2, 4, '019b0000-0000-7000-8000-000000000001'::uuid, 6, NULL::varchar),
    ('019b0000-0000-7000-8000-000000000304'::uuid, '019b0000-0000-7000-8000-000000000102'::uuid, NULL, 1, '019b0000-0000-7000-8000-000000000006'::uuid, 5, NULL),
    ('019b0000-0000-7000-8000-000000000305'::uuid, '019b0000-0000-7000-8000-000000000102'::uuid, 1, 2, '019b0000-0000-7000-8000-000000000001'::uuid, 4.5, NULL),
    ('019b0000-0000-7000-8000-000000000306'::uuid, '019b0000-0000-7000-8000-000000000102'::uuid, 2, 4, '019b0000-0000-7000-8000-000000000001'::uuid, 4, NULL),
    ('019b0000-0000-7000-8000-000000000307'::uuid, '019b0000-0000-7000-8000-000000000102'::uuid, 4, 5, '019b0000-0000-7000-8000-000000000002'::uuid, 3, NULL),
    ('019b0000-0000-7000-8000-000000000308'::uuid, '019b0000-0000-7000-8000-000000000103'::uuid, NULL, 1, '019b0000-0000-7000-8000-000000000006'::uuid, 3, NULL),
    ('019b0000-0000-7000-8000-000000000309'::uuid, '019b0000-0000-7000-8000-000000000103'::uuid, 1, 2, '019b0000-0000-7000-8000-000000000001'::uuid, 2.5, NULL),
    ('019b0000-0000-7000-8000-000000000310'::uuid, '019b0000-0000-7000-8000-000000000103'::uuid, 2, 4, '019b0000-0000-7000-8000-000000000001'::uuid, 2, NULL),
    ('019b0000-0000-7000-8000-000000000311'::uuid, '019b0000-0000-7000-8000-000000000103'::uuid, 4, 5, '019b0000-0000-7000-8000-000000000002'::uuid, 1.5, NULL),
    ('019b0000-0000-7000-8000-000000000312'::uuid, '019b0000-0000-7000-8000-000000000103'::uuid, 5, 6, '019b0000-0000-7000-8000-000000000002'::uuid, 0, 'Se sustituyó la tapa del contenedor.')
) AS sample("change_id", "incident_id", "previous_status_id", "new_status_id", "changed_by_id", "days_ago", "note")
ON CONFLICT ("id") DO UPDATE SET
    "incident_id" = EXCLUDED."incident_id",
    "previous_status_id" = EXCLUDED."previous_status_id",
    "new_status_id" = EXCLUDED."new_status_id",
    "changed_by_id" = EXCLUDED."changed_by_id",
    "changed_at" = EXCLUDED."changed_at",
    "note" = EXCLUDED."note";
