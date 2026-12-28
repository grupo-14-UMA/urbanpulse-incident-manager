\set ON_ERROR_STOP on
-- UUIDv7 of this moment plus n milliseconds, so that the ids keep the order of n.
CREATE FUNCTION pg_temp.actor_uuidv7(n integer) RETURNS uuid LANGUAGE sql AS $$
    SELECT (lpad(to_hex(floor(extract(epoch FROM now()) * 1000)::bigint + n), 12, '0')
        || '7' || substr(hash, 1, 3)
        || '8' || substr(hash, 4, 15))::uuid
    FROM (SELECT md5(random()::text) AS hash) AS hashed
$$;

-- The regular seed has one operator and two technicians. Give each VU a distinct
-- user without changing application authentication or committed seed data.
INSERT INTO "User" ("id", "name", "email", "password_hash", "role_id")
SELECT pg_temp.actor_uuidv7(n), 'Operador benchmark ' || n,
       'operador.bench.' || lpad(n::text, 3, '0') || '@urbanpulse.test',
       seed.password_hash, 2
FROM generate_series(1, 200) AS n
CROSS JOIN (SELECT "password_hash" AS password_hash FROM "User" WHERE "email" = 'operador@urbanpulse.test') AS seed
ON CONFLICT ("email") DO NOTHING;

INSERT INTO "User" ("id", "name", "email", "password_hash", "role_id")
SELECT pg_temp.actor_uuidv7(n), 'Técnico benchmark ' || n,
       'tecnico.bench.' || lpad(n::text, 3, '0') || '@urbanpulse.test',
       seed.password_hash, 3
FROM generate_series(1, 200) AS n
CROSS JOIN (SELECT "password_hash" AS password_hash FROM "User" WHERE "email" = 'tecnico1@urbanpulse.test') AS seed
ON CONFLICT ("email") DO NOTHING;

INSERT INTO "User" ("id", "name", "email", "password_hash", "role_id")
SELECT pg_temp.actor_uuidv7(n), 'Ciudadano benchmark ' || n,
       'ciudadano.bench.' || lpad(n::text, 3, '0') || '@urbanpulse.test',
       seed.password_hash, 1
FROM generate_series(1, 200) AS n
CROSS JOIN (SELECT "password_hash" AS password_hash FROM "User" WHERE "email" = 'operador@urbanpulse.test') AS seed
ON CONFLICT ("email") DO NOTHING;
