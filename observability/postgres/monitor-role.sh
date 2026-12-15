psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  --set=monitor_user="$POSTGRES_MONITOR_USER" \
  --set=monitor_password="$POSTGRES_MONITOR_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L IN ROLE pg_monitor', :'monitor_user', :'monitor_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'monitor_user')\gexec
SQL
