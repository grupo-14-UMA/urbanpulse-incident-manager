\set ON_ERROR_STOP on
-- The regular seed has one operator and two technicians. Give each VU a distinct
-- user without changing application authentication or committed seed data.
INSERT INTO "User" ("name", "email", "password_hash", "role_id")
SELECT 'Operador benchmark ' || n,
       'operador.bench.' || lpad(n::text, 2, '0') || '@urbanpulse.test',
       seed.password_hash, 2
FROM generate_series(1, 10) AS n
CROSS JOIN (SELECT "password_hash" AS password_hash FROM "User" WHERE "email" = 'operador@urbanpulse.test') AS seed
ON CONFLICT ("email") DO NOTHING;

INSERT INTO "User" ("name", "email", "password_hash", "role_id")
SELECT 'Técnico benchmark ' || n,
       'tecnico.bench.' || lpad(n::text, 2, '0') || '@urbanpulse.test',
       seed.password_hash, 3
FROM generate_series(1, 10) AS n
CROSS JOIN (SELECT "password_hash" AS password_hash FROM "User" WHERE "email" = 'tecnico1@urbanpulse.test') AS seed
ON CONFLICT ("email") DO NOTHING;

INSERT INTO "User" ("name", "email", "password_hash", "role_id")
SELECT 'Ciudadano benchmark ' || n,
       'ciudadano.bench.' || lpad(n::text, 2, '0') || '@urbanpulse.test',
       seed.password_hash, 1
FROM generate_series(1, 10) AS n
CROSS JOIN (SELECT "password_hash" AS password_hash FROM "User" WHERE "email" = 'ciudadano.sintetico.000001@urbanpulse.test') AS seed
ON CONFLICT ("email") DO NOTHING;
