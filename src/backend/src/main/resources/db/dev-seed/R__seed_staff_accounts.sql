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
