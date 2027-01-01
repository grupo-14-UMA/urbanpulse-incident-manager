CREATE TABLE audit_entry (
    id uuid NOT NULL,
    event_id uuid NOT NULL,
    type varchar(120) NOT NULL,
    incident_id uuid,
    actor_id uuid,
    actor_role varchar(40),
    occurred_at timestamptz NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    before jsonb,
    after jsonb,
    PRIMARY KEY (id, occurred_at),
    CONSTRAINT audit_entry_event_time_unique UNIQUE (event_id, occurred_at)
) PARTITION BY RANGE (occurred_at);

CREATE TABLE audit_entry_default PARTITION OF audit_entry DEFAULT;
CREATE INDEX audit_entry_incident_time_idx ON audit_entry (incident_id, occurred_at);
CREATE INDEX audit_entry_actor_time_idx ON audit_entry (actor_id, occurred_at);
CREATE INDEX audit_entry_role_time_idx ON audit_entry (actor_role, occurred_at);
CREATE INDEX audit_entry_type_time_idx ON audit_entry (type, occurred_at);
CREATE INDEX audit_entry_time_cursor_idx ON audit_entry (occurred_at, id);

CREATE OR REPLACE FUNCTION create_audit_partition(month_start date)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public
SET timezone = 'UTC'
AS $$
DECLARE
    partition_start date := date_trunc('month', month_start)::date;
    partition_end date := (date_trunc('month', month_start) + interval '1 month')::date;
    partition_name text := 'audit_entry_' || to_char(date_trunc('month', month_start), 'YYYYMM');
    partition_exists boolean;
BEGIN
    partition_exists := to_regclass('public.' || partition_name) IS NOT NULL;
    EXECUTE format(
        'CREATE TABLE IF NOT EXISTS public.%I PARTITION OF public.audit_entry FOR VALUES FROM (%L) TO (%L)',
        partition_name, partition_start, partition_end);
    EXECUTE format('GRANT SELECT, INSERT ON public.%I TO %I', partition_name, '${audit-db-user}');
    RETURN NOT partition_exists;
END;
$$;

REVOKE ALL ON FUNCTION create_audit_partition(date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION create_audit_partition(date) TO ${audit-db-user};
GRANT USAGE ON SCHEMA public TO ${audit-db-user};
GRANT SELECT, INSERT ON audit_entry, audit_entry_default TO ${audit-db-user};

DO $$
DECLARE
    month_offset integer;
    this_month date := date_trunc('month', now() AT TIME ZONE 'UTC')::date;
BEGIN
    FOR month_offset IN 0..3 LOOP
        PERFORM create_audit_partition((this_month + make_interval(months => month_offset))::date);
    END LOOP;
END;
$$;
