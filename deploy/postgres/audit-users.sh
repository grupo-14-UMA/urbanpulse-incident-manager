#!/bin/sh
set -eu

psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  --set=service_user="$AUDIT_DB_USER" \
  --set=service_password="$AUDIT_DB_PASSWORD" \
  --set=database_name="$POSTGRES_DB" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'service_user', :'service_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'service_user')
\gexec
GRANT CONNECT ON DATABASE :"database_name" TO :"service_user";
GRANT USAGE ON SCHEMA public TO :"service_user";
SQL
