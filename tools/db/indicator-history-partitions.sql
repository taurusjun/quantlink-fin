-- Indicator history partition maintenance.
--
-- Monthly RANGE partitions on indicator_value_history(event_as_of).
-- Run ensure() before each month and retention drop() after export/audit.
-- The default partition is a safety net only; it must not remain the only
-- partition in production.

BEGIN;

CREATE OR REPLACE FUNCTION ensure_indicator_history_partitions(
    p_months_ahead INTEGER DEFAULT 2
)
RETURNS INTEGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_month DATE;
    v_end DATE;
    v_name TEXT;
    v_created INTEGER := 0;
    i INTEGER;
BEGIN
    PERFORM set_config('TimeZone', 'UTC', true);
    v_month := (now() AT TIME ZONE 'UTC')::date;
    v_month := date_trunc('month', v_month)::date;

    IF p_months_ahead < 0 OR p_months_ahead > 24 THEN
        RAISE EXCEPTION 'p_months_ahead must be between 0 and 24';
    END IF;

    FOR i IN 0..p_months_ahead LOOP
        v_end := (v_month + INTERVAL '1 month')::date;
        v_name := 'indicator_value_history_' || to_char(v_month, 'YYYYMM');

        IF to_regclass('public.' || v_name) IS NULL THEN
            -- PostgreSQL cannot attach a partition when matching rows already
            -- exist in the default partition. Fail with an explicit runbook
            -- instead of silently leaving production data in default.
            IF EXISTS (
                SELECT 1 FROM indicator_value_history_default
                WHERE event_as_of >= v_month AND event_as_of < v_end
                LIMIT 1
            ) THEN
                RAISE EXCEPTION
                    'default partition contains rows for %; migrate them before creating %',
                    v_month, v_name;
            END IF;

            EXECUTE format(
                'CREATE TABLE %I PARTITION OF indicator_value_history FOR VALUES FROM (%L) TO (%L)',
                v_name, v_month, v_end);
            v_created := v_created + 1;
        END IF;

        v_month := v_end;
    END LOOP;

    RETURN v_created;
END;
$$;

CREATE OR REPLACE FUNCTION drop_indicator_history_partitions_before(
    p_cutoff DATE
)
RETURNS INTEGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_rec RECORD;
    v_dropped INTEGER := 0;
    v_count BIGINT;
    v_min TIMESTAMPTZ;
    v_max TIMESTAMPTZ;
BEGIN
    PERFORM set_config('TimeZone', 'UTC', true);

    IF p_cutoff IS NULL THEN
        RAISE EXCEPTION 'p_cutoff is required';
    END IF;
    IF p_cutoff > (now() AT TIME ZONE 'UTC')::date THEN
        RAISE EXCEPTION 'p_cutoff % is after current UTC date; refusing to drop', p_cutoff;
    END IF;
    IF p_cutoff > date_trunc('month', (now() AT TIME ZONE 'UTC')::date)::date THEN
        RAISE EXCEPTION 'p_cutoff % is after current month; refusing to drop', p_cutoff;
    END IF;

    FOR v_rec IN
        SELECT child.relname AS name
        FROM pg_inherits
        JOIN pg_class parent ON parent.oid = pg_inherits.inhparent
        JOIN pg_class child ON child.oid = pg_inherits.inhrelid
        JOIN pg_namespace n ON n.oid = child.relnamespace
        WHERE parent.relname = 'indicator_value_history'
          AND n.nspname = 'public'
          AND child.relname ~ '^indicator_value_history_[0-9]{6}$'
        ORDER BY child.relname
    LOOP
        -- Partition name suffix is YYYYMM. Drop only when the whole month
        -- is before the cutoff; default partition never matches the regex.
        IF to_date(substr(v_rec.name, length('indicator_value_history_') + 1), 'YYYYMM')
               + INTERVAL '1 month' <= p_cutoff THEN
            EXECUTE format('SELECT count(*), min(event_as_of), max(event_as_of) FROM %I',
                v_rec.name) INTO v_count, v_min, v_max;
            INSERT INTO indicator_history_partition_audit(
                partition_name, row_count, min_event_as_of, max_event_as_of, cutoff)
            VALUES (v_rec.name, v_count, v_min, v_max, p_cutoff);
            EXECUTE format('ALTER TABLE indicator_value_history DETACH PARTITION %I',
                v_rec.name);
            EXECUTE format('DROP TABLE %I', v_rec.name);
            v_dropped := v_dropped + 1;
        END IF;
    END LOOP;

    RETURN v_dropped;
END;
$$;

COMMIT;
