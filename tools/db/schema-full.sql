--
-- PostgreSQL database dump
--


-- Dumped from database version 16.14
-- Dumped by pg_dump version 16.14

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET client_encoding = 'SQL_ASCII';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: public; Type: SCHEMA; Schema: -; Owner: -
--

--
-- Name: audit_hash_chain(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.audit_hash_chain() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    previous TEXT;
BEGIN
    -- Serialize the chain: concurrent writers must not share a prev_hash.
    PERFORM pg_advisory_xact_lock(hashtextextended('audit_log_hash_chain', 0));
    IF NEW.id IS NULL THEN
        NEW.id := nextval(pg_get_serial_sequence('audit_log', 'id'));
    END IF;
    NEW.created_at := COALESCE(NEW.created_at, now());
    SELECT entry_hash INTO previous FROM audit_log ORDER BY id DESC LIMIT 1;
    NEW.prev_hash := COALESCE(previous, '');
    -- convert_to, not ::bytea: the cast reads backslashes as escapes, so a \" or \n inside
    -- payload_json made the insert (and the request writing it) fail.
    NEW.entry_hash := encode(sha256(convert_to(
        COALESCE(NEW.prev_hash, '') || NEW.id::text || '|' ||
        COALESCE(NEW.actor, '') || '|' || COALESCE(NEW.action, '') || '|' ||
        COALESCE(NEW.target, '') || '|' || COALESCE(NEW.payload_json::text, '{}') || '|' ||
        COALESCE(NEW.request_id, '') || '|' || NEW.created_at::text, 'UTF8')), 'hex');
    RETURN NEW;
END;
$$;


--
-- Name: drop_indicator_history_partitions_before(date); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.drop_indicator_history_partitions_before(p_cutoff date) RETURNS integer
    LANGUAGE plpgsql
    AS $_$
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
$_$;


--
-- Name: ensure_indicator_history_partitions(integer); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.ensure_indicator_history_partitions(p_months_ahead integer DEFAULT 2) RETURNS integer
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


--
-- Name: indicator_catalog_ack_guard(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.indicator_catalog_ack_guard() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    v_new_rank SMALLINT;
BEGIN
    v_new_rank := CASE NEW.status
        WHEN 'REJECTED_RETRYABLE' THEN 1
        WHEN 'APPLIED' THEN 2
        WHEN 'READY' THEN 3
        WHEN 'REJECTED_FINAL' THEN 4
    END;

    IF OLD.status = 'REJECTED_FINAL' AND NEW.status <> 'REJECTED_FINAL' THEN
        RAISE EXCEPTION 'REJECTED_FINAL is terminal for request %', OLD.request_id;
    END IF;
    IF v_new_rank < OLD.status_rank THEN
        RAISE EXCEPTION 'ACK status cannot move backwards: % -> %',
            OLD.status, NEW.status;
    END IF;
    IF NEW.engine_id <> OLD.engine_id
       OR NEW.request_id <> OLD.request_id
       OR NEW.target_type <> OLD.target_type
       OR NEW.delta_id IS DISTINCT FROM OLD.delta_id
       OR NEW.snapshot_id IS DISTINCT FROM OLD.snapshot_id
       OR NEW.catalog_epoch <> OLD.catalog_epoch
       OR NEW.catalog_version <> OLD.catalog_version THEN
        RAISE EXCEPTION 'ACK target is immutable for request %', OLD.request_id;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: prevent_audit_mutation(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.prevent_audit_mutation() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only';
END;
$$;


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: account_daily_settlements; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.account_daily_settlements (
    account_id text NOT NULL,
    trading_day integer NOT NULL,
    total_pnl numeric(20,4) DEFAULT 0 NOT NULL,
    margin numeric(20,4) DEFAULT 0 NOT NULL,
    details_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: account_pnl_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.account_pnl_snapshot (
    account_id text NOT NULL,
    trading_day date NOT NULL,
    as_of timestamp with time zone NOT NULL,
    equity numeric(20,6) DEFAULT 0 NOT NULL,
    cash numeric(20,6) DEFAULT 0 NOT NULL,
    deposit numeric(20,6) DEFAULT 0 NOT NULL,
    withdraw numeric(20,6) DEFAULT 0 NOT NULL,
    realized numeric(20,6) DEFAULT 0 NOT NULL,
    unrealized numeric(20,6) DEFAULT 0 NOT NULL,
    fees numeric(20,6) DEFAULT 0 NOT NULL,
    source text DEFAULT 'COUNTER'::text NOT NULL,
    stale boolean DEFAULT false NOT NULL,
    available numeric(20,6),
    margin numeric(20,6),
    pre_close_equity numeric(20,6)
);


--
-- Name: account_risk_limits; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.account_risk_limits (
    account_id text NOT NULL,
    max_open_orders integer DEFAULT 0 NOT NULL,
    max_traded_qty bigint DEFAULT 0 NOT NULL,
    max_gross_position integer DEFAULT 0 NOT NULL,
    max_notional numeric(20,4) DEFAULT 0 NOT NULL,
    max_daily_loss numeric(20,4) DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: account_snapshots; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.account_snapshots (
    id bigint NOT NULL,
    account_id text NOT NULL,
    balance numeric(20,4) NOT NULL,
    available numeric(20,4) NOT NULL,
    margin numeric(20,4) NOT NULL,
    commission numeric(20,4) DEFAULT 0 NOT NULL,
    snapshot_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: account_snapshots_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.account_snapshots_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: account_snapshots_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.account_snapshots_id_seq OWNED BY public.account_snapshots.id;


--
-- Name: accounts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.accounts (
    id text NOT NULL,
    name text NOT NULL,
    broker text DEFAULT 'SIM'::text NOT NULL,
    balance numeric(20,4) DEFAULT 0 NOT NULL,
    available numeric(20,4) DEFAULT 0 NOT NULL,
    margin numeric(20,4) DEFAULT 0 NOT NULL,
    account_type text DEFAULT 'TRADING'::text NOT NULL,
    active boolean DEFAULT true NOT NULL,
    venue_id text,
    investor_id text DEFAULT ''::text NOT NULL,
    broker_id text DEFAULT ''::text NOT NULL,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: aeron_consumer_failures; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.aeron_consumer_failures (
    id bigint NOT NULL,
    consumer text NOT NULL,
    stream_id integer DEFAULT 0 NOT NULL,
    event_type text NOT NULL,
    event_key text NOT NULL,
    payload text DEFAULT ''::text NOT NULL,
    error text DEFAULT ''::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    resolved_at timestamp with time zone
);


--
-- Name: aeron_consumer_failures_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.aeron_consumer_failures_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: aeron_consumer_failures_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.aeron_consumer_failures_id_seq OWNED BY public.aeron_consumer_failures.id;


--
-- Name: aeron_consumer_positions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.aeron_consumer_positions (
    consumer text NOT NULL,
    stream_id integer NOT NULL,
    "position" bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: agent_strategy_bindings; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.agent_strategy_bindings (
    binding_id bigint NOT NULL,
    agent_id text NOT NULL,
    ors_id text NOT NULL,
    strategy_id text NOT NULL,
    strategy_version text DEFAULT 'v0.1.0'::text NOT NULL,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    process_key text DEFAULT ''::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: agent_strategy_bindings_binding_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.agent_strategy_bindings_binding_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: agent_strategy_bindings_binding_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.agent_strategy_bindings_binding_id_seq OWNED BY public.agent_strategy_bindings.binding_id;


--
-- Name: audit_log; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.audit_log (
    id bigint NOT NULL,
    actor text NOT NULL,
    action text NOT NULL,
    target text,
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    request_id text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    prev_hash text,
    entry_hash text
);


--
-- Name: audit_log_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.audit_log_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: audit_log_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.audit_log_id_seq OWNED BY public.audit_log.id;


--
-- Name: book_positions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.book_positions (
    book_id uuid NOT NULL,
    book_type text NOT NULL,
    account_id text NOT NULL,
    counterparty_id text NOT NULL,
    exchange text NOT NULL,
    instrument_id text NOT NULL,
    source text DEFAULT 'LEDGER'::text NOT NULL,
    as_of timestamp with time zone DEFAULT now() NOT NULL,
    stale boolean DEFAULT false NOT NULL,
    long_qty integer DEFAULT 0 NOT NULL,
    short_qty integer DEFAULT 0 NOT NULL,
    today_long integer DEFAULT 0 NOT NULL,
    today_short integer DEFAULT 0 NOT NULL,
    yesterday_long integer DEFAULT 0 NOT NULL,
    yesterday_short integer DEFAULT 0 NOT NULL,
    avg_price numeric(20,6) DEFAULT 0 NOT NULL,
    realized_pnl numeric(20,6) DEFAULT 0 NOT NULL,
    fees numeric(20,6) DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT book_positions_book_type_check CHECK ((book_type = ANY (ARRAY['MANUAL'::text, 'UNASSIGNED'::text])))
);


--
-- Name: books; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.books (
    book_id uuid NOT NULL,
    book_type text NOT NULL,
    account_id text,
    counterparty_id text,
    owner_user_id text,
    display_name text NOT NULL,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT books_book_type_check CHECK ((book_type = ANY (ARRAY['STRATEGY'::text, 'MANUAL'::text, 'UNASSIGNED'::text])))
);


--
-- Name: broker_test_alerts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.broker_test_alerts (
    id bigint NOT NULL,
    account_id text NOT NULL,
    metric text NOT NULL,
    threshold integer NOT NULL,
    window_seconds integer NOT NULL,
    fired_count integer NOT NULL,
    peak_count integer NOT NULL,
    fired_at timestamp with time zone DEFAULT now() NOT NULL,
    resolved_at timestamp with time zone
);


--
-- Name: broker_test_alerts_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.broker_test_alerts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: broker_test_alerts_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.broker_test_alerts_id_seq OWNED BY public.broker_test_alerts.id;


--
-- Name: broker_test_duplicate_orders; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.broker_test_duplicate_orders (
    id bigint NOT NULL,
    account_id text NOT NULL,
    strategy_id text,
    instrument_id text,
    side text,
    price numeric(20,6),
    client_order_id bigint,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: broker_test_duplicate_orders_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.broker_test_duplicate_orders_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: broker_test_duplicate_orders_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.broker_test_duplicate_orders_id_seq OWNED BY public.broker_test_duplicate_orders.id;


--
-- Name: broker_test_rules; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.broker_test_rules (
    metric text NOT NULL,
    threshold integer NOT NULL,
    window_seconds integer NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT broker_test_rules_metric_check CHECK ((metric = ANY (ARRAY['ORDER_COUNT'::text, 'CANCEL_COUNT'::text, 'DUPLICATE_ORDER_COUNT'::text, 'TRADE_COUNT'::text]))),
    CONSTRAINT broker_test_rules_threshold_check CHECK ((threshold > 0)),
    CONSTRAINT broker_test_rules_window_seconds_check CHECK ((window_seconds > 0))
);


--
-- Name: carry_iv_samples; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.carry_iv_samples (
    strategy_id text NOT NULL,
    expiry integer NOT NULL,
    trade_date date NOT NULL,
    product text DEFAULT ''::text NOT NULL,
    atm_vol_sum double precision DEFAULT 0 NOT NULL,
    atm_vol_min double precision DEFAULT 0 NOT NULL,
    atm_vol_max double precision DEFAULT 0 NOT NULL,
    skew_sum double precision DEFAULT 0 NOT NULL,
    sample_count integer DEFAULT 0 NOT NULL,
    last_sample_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: carry_param_drafts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.carry_param_drafts (
    strategy_id text NOT NULL,
    expiry integer NOT NULL,
    draft_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    draft_hash text DEFAULT ''::text NOT NULL,
    updated_by text DEFAULT ''::text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: carry_strategy_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.carry_strategy_state (
    strategy_id text NOT NULL,
    ors_id text,
    version text DEFAULT ''::text NOT NULL,
    state_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: carry_vol_bands; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.carry_vol_bands (
    product text NOT NULL,
    expiry integer NOT NULL,
    as_of date NOT NULL,
    half_width_vol_pt double precision NOT NULL,
    wing_half_width_vol_pt double precision NOT NULL,
    low_vol double precision NOT NULL,
    high_vol double precision NOT NULL,
    sample_days integer NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: change_approvals; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.change_approvals (
    approval_id bigint NOT NULL,
    action text NOT NULL,
    target text NOT NULL,
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    status text DEFAULT 'PENDING'::text NOT NULL,
    requested_by text NOT NULL,
    approved_by text DEFAULT ''::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    approved_at timestamp with time zone,
    CONSTRAINT change_approvals_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'REJECTED'::text, 'EXPIRED'::text])))
);


--
-- Name: change_approvals_approval_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.change_approvals_approval_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: change_approvals_approval_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.change_approvals_approval_id_seq OWNED BY public.change_approvals.approval_id;


--
-- Name: client_order_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.client_order_id_seq
    START WITH 900000000000
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: common_config_defaults; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.common_config_defaults (
    config_key text NOT NULL,
    size integer DEFAULT 1 NOT NULL,
    max_size integer DEFAULT 16 NOT NULL,
    bid_size integer DEFAULT 4 NOT NULL,
    ask_size integer DEFAULT 4 NOT NULL,
    bid_max_size integer DEFAULT 32 NOT NULL,
    ask_max_size integer DEFAULT 32 NOT NULL,
    max_quote_level integer DEFAULT 3 NOT NULL,
    supporting_orders integer DEFAULT 2 NOT NULL,
    max_orders integer DEFAULT 2 NOT NULL,
    max_traded_qty integer DEFAULT 0 NOT NULL,
    cross_value double precision DEFAULT 3 NOT NULL,
    slop_ticks double precision DEFAULT 0.5 NOT NULL,
    max_open_orders integer DEFAULT 2 NOT NULL,
    max_loss double precision DEFAULT 0 NOT NULL,
    upnl_loss double precision DEFAULT 0 NOT NULL,
    stop_loss double precision DEFAULT 0 NOT NULL,
    closeout_before_end_minutes integer DEFAULT 3 NOT NULL,
    aggressive_before_end_minutes integer DEFAULT 1 NOT NULL,
    closeout_time time without time zone,
    aggressive_flat_time time without time zone,
    advanced_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: counterparty_exchange; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.counterparty_exchange (
    counterparty_id text NOT NULL,
    exchange text NOT NULL,
    enabled boolean DEFAULT true NOT NULL
);


--
-- Name: ctp_order_snapshots; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ctp_order_snapshots (
    account_id text NOT NULL,
    client_order_id bigint NOT NULL,
    instrument_id text DEFAULT ''::text NOT NULL,
    exchange_id text DEFAULT ''::text NOT NULL,
    order_sys_id text DEFAULT ''::text NOT NULL,
    status text DEFAULT 'NEW'::text NOT NULL,
    price numeric(20,6) DEFAULT 0 NOT NULL,
    qty integer DEFAULT 0 NOT NULL,
    filled_qty integer DEFAULT 0 NOT NULL,
    remaining_qty integer DEFAULT 0 NOT NULL,
    trading_day date,
    snapshot_at timestamp with time zone NOT NULL
);


--
-- Name: ctp_snapshot_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ctp_snapshot_state (
    account_id text NOT NULL,
    kind text NOT NULL,
    snapshot_at timestamp with time zone NOT NULL
);


--
-- Name: ctp_trade_baseline; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ctp_trade_baseline (
    account_id text NOT NULL,
    trading_day date NOT NULL,
    trade_id text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: ctp_trade_snapshots; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ctp_trade_snapshots (
    account_id text NOT NULL,
    trading_day date NOT NULL,
    trade_id text NOT NULL,
    client_order_id bigint NOT NULL,
    instrument_id text DEFAULT ''::text NOT NULL,
    exchange_id text DEFAULT ''::text NOT NULL,
    side character(1) DEFAULT 'B'::bpchar NOT NULL,
    price numeric(20,6) DEFAULT 0 NOT NULL,
    qty integer DEFAULT 0 NOT NULL,
    snapshot_at timestamp with time zone NOT NULL
);


--
-- Name: deployments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.deployments (
    id bigint NOT NULL,
    strategy_id text NOT NULL,
    version text NOT NULL,
    target text NOT NULL,
    mode text DEFAULT 'SHADOW'::text NOT NULL,
    status text DEFAULT 'PENDING'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: deployments_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.deployments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: deployments_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.deployments_id_seq OWNED BY public.deployments.id;


--
-- Name: fencing_token_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.fencing_token_seq
    START WITH 1000
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: indicator; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator (
    indicator_id text NOT NULL,
    counterparty_id text NOT NULL,
    operator_code text NOT NULL,
    operator_version integer NOT NULL,
    key_schema_version integer DEFAULT 1 NOT NULL,
    inputs_json jsonb NOT NULL,
    params_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    timeframe text NOT NULL,
    display_name text NOT NULL,
    display_key text NOT NULL,
    warmup_ref text,
    enabled boolean DEFAULT true NOT NULL,
    retired_at timestamp with time zone,
    spec_canonical text NOT NULL,
    spec_json jsonb NOT NULL,
    spec_hash text NOT NULL,
    created_by text DEFAULT 'system'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_indicator_id_format CHECK ((indicator_id ~ '^ik1_[0-9a-hjkmnp-tv-z]{26}$'::text)),
    CONSTRAINT indicator_key_schema_version_check CHECK ((key_schema_version > 0)),
    CONSTRAINT indicator_operator_version_check1 CHECK ((operator_version > 0)),
    CONSTRAINT indicator_timeframe_check CHECK ((timeframe = ANY (ARRAY['tick'::text, '1s'::text, '1m'::text, '5m'::text, '1d'::text])))
);


--
-- Name: indicator_archive_gap; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_archive_gap (
    gap_id bigint NOT NULL,
    stream_id integer NOT NULL,
    session_id integer NOT NULL,
    previous_recording_id bigint,
    next_recording_id bigint,
    gap_start_position bigint NOT NULL,
    gap_end_position bigint NOT NULL,
    detected_at timestamp with time zone DEFAULT now() NOT NULL,
    status text DEFAULT 'OPEN'::text NOT NULL,
    reason text DEFAULT ''::text NOT NULL,
    closed_at timestamp with time zone,
    CONSTRAINT ck_indicator_archive_gap_closed CHECK (((status = 'CLOSED'::text) = (closed_at IS NOT NULL))),
    CONSTRAINT ck_indicator_archive_gap_range CHECK ((gap_end_position > gap_start_position)),
    CONSTRAINT indicator_archive_gap_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'CLOSED'::text])))
);


--
-- Name: indicator_archive_gap_gap_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.indicator_archive_gap_gap_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: indicator_archive_gap_gap_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.indicator_archive_gap_gap_id_seq OWNED BY public.indicator_archive_gap.gap_id;


--
-- Name: indicator_archive_ref; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_archive_ref (
    recording_id bigint NOT NULL,
    ref_type text NOT NULL,
    ref_id text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT indicator_archive_ref_ref_type_check CHECK ((ref_type = ANY (ARRAY['WARMUP'::text, 'SNAPSHOT'::text, 'APPLY_CUT'::text, 'MANUAL'::text])))
);


--
-- Name: indicator_archive_segment; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_archive_segment (
    stream_id integer NOT NULL,
    recording_id bigint NOT NULL,
    session_id integer NOT NULL,
    start_position bigint NOT NULL,
    stop_position bigint,
    start_ts timestamp with time zone NOT NULL,
    stop_ts timestamp with time zone,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    previous_recording_id bigint,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_indicator_archive_segment_stop CHECK (((status = 'STOPPED'::text) = ((stop_position IS NOT NULL) AND (stop_ts IS NOT NULL)))),
    CONSTRAINT indicator_archive_segment_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'STOPPED'::text])))
);


--
-- Name: indicator_catalog_ack; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_catalog_ack (
    id bigint NOT NULL,
    engine_id text NOT NULL,
    counterparty_id text NOT NULL,
    request_id text NOT NULL,
    target_type text NOT NULL,
    delta_id bigint,
    snapshot_id text,
    catalog_epoch text NOT NULL,
    catalog_version bigint NOT NULL,
    status text NOT NULL,
    status_rank smallint GENERATED ALWAYS AS (
CASE status
    WHEN 'REJECTED_RETRYABLE'::text THEN 1
    WHEN 'APPLIED'::text THEN 2
    WHEN 'READY'::text THEN 3
    WHEN 'REJECTED_FINAL'::text THEN 4
    ELSE NULL::integer
END) STORED,
    applied_checksum text DEFAULT ''::text NOT NULL,
    operator_set_hash text DEFAULT ''::text NOT NULL,
    error_code text DEFAULT ''::text NOT NULL,
    error_detail text DEFAULT ''::text NOT NULL,
    applied_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_indicator_catalog_ack_rejected_error CHECK (((status !~~ 'REJECTED%'::text) OR (error_code <> ''::text))),
    CONSTRAINT ck_indicator_catalog_ack_target CHECK ((((target_type = 'DELTA'::text) AND (delta_id IS NOT NULL) AND (snapshot_id IS NULL)) OR ((target_type = 'SNAPSHOT'::text) AND (snapshot_id IS NOT NULL) AND (delta_id IS NULL)))),
    CONSTRAINT indicator_catalog_ack_applied_checksum_check CHECK (((applied_checksum = ''::text) OR (applied_checksum ~ '^[0-9a-f]{64}$'::text))),
    CONSTRAINT indicator_catalog_ack_check CHECK (((status ~~ 'REJECTED%'::text) OR (operator_set_hash ~ '^[0-9a-f]{64}$'::text))),
    CONSTRAINT indicator_catalog_ack_status_check CHECK ((status = ANY (ARRAY['APPLIED'::text, 'READY'::text, 'REJECTED_RETRYABLE'::text, 'REJECTED_FINAL'::text]))),
    CONSTRAINT indicator_catalog_ack_target_type_check CHECK ((target_type = ANY (ARRAY['DELTA'::text, 'SNAPSHOT'::text])))
);


--
-- Name: indicator_catalog_ack_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.indicator_catalog_ack_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: indicator_catalog_ack_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.indicator_catalog_ack_id_seq OWNED BY public.indicator_catalog_ack.id;


--
-- Name: indicator_catalog_outbox; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_catalog_outbox (
    id bigint NOT NULL,
    counterparty_id text NOT NULL,
    catalog_epoch text NOT NULL,
    catalog_version bigint NOT NULL,
    event_type text NOT NULL,
    event_count integer DEFAULT 0 NOT NULL,
    checksum text NOT NULL,
    operator_set_hash text NOT NULL,
    payload_json jsonb NOT NULL,
    payload_jcs bytea NOT NULL,
    payload_sha256 text NOT NULL,
    status text DEFAULT 'PENDING'::text NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    next_retry_at timestamp with time zone,
    publish_lease_until timestamp with time zone,
    last_error text DEFAULT ''::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    published_at timestamp with time zone,
    applied_at timestamp with time zone,
    CONSTRAINT ck_indicator_outbox_published_lease CHECK (((status <> 'PUBLISHED'::text) OR (publish_lease_until IS NOT NULL))),
    CONSTRAINT indicator_catalog_outbox_attempts_check CHECK ((attempts >= 0)),
    CONSTRAINT indicator_catalog_outbox_catalog_version_check CHECK ((catalog_version > 0)),
    CONSTRAINT indicator_catalog_outbox_checksum_check CHECK ((checksum ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT indicator_catalog_outbox_event_count_check CHECK ((event_count >= 0)),
    CONSTRAINT indicator_catalog_outbox_event_type_check CHECK ((event_type = ANY (ARRAY['SNAPSHOT'::text, 'DELTA'::text]))),
    CONSTRAINT indicator_catalog_outbox_operator_set_hash_check CHECK ((operator_set_hash ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT indicator_catalog_outbox_payload_sha256_check CHECK ((payload_sha256 ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT indicator_catalog_outbox_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'PUBLISHED'::text, 'APPLIED'::text, 'FAILED'::text])))
);


--
-- Name: indicator_catalog_outbox_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.indicator_catalog_outbox_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: indicator_catalog_outbox_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.indicator_catalog_outbox_id_seq OWNED BY public.indicator_catalog_outbox.id;


--
-- Name: indicator_catalog_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_catalog_state (
    counterparty_id text NOT NULL,
    catalog_epoch text NOT NULL,
    catalog_version bigint DEFAULT 0 NOT NULL,
    checksum text DEFAULT ''::text NOT NULL,
    token_epoch_bumped_for text DEFAULT ''::text NOT NULL,
    restore_generation bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT indicator_catalog_state_catalog_version_check CHECK ((catalog_version >= 0))
);


--
-- Name: indicator_chain_binding; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_chain_binding (
    indicator_id text NOT NULL,
    chain_snapshot_id text NOT NULL,
    catalog_epoch text NOT NULL,
    catalog_version bigint NOT NULL,
    effective_from timestamp with time zone DEFAULT now() NOT NULL,
    effective_to timestamp with time zone
);


--
-- Name: indicator_chain_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_chain_snapshot (
    chain_snapshot_id text NOT NULL,
    counterparty_id text NOT NULL,
    exchange text NOT NULL,
    underlying text NOT NULL,
    as_of timestamp with time zone NOT NULL,
    contracts_json jsonb NOT NULL,
    checksum text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: indicator_engine; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_engine (
    engine_id text NOT NULL,
    counterparty_id text NOT NULL,
    agent_id text NOT NULL,
    hostname text DEFAULT ''::text NOT NULL,
    replay_stream_id integer NOT NULL,
    replay_channel text DEFAULT 'aeron:ipc'::text NOT NULL,
    replay_epoch bigint NOT NULL,
    replay_session_id text DEFAULT ''::text NOT NULL,
    replay_state text DEFAULT 'ALLOCATED'::text NOT NULL,
    replay_allocated_at timestamp with time zone DEFAULT now() NOT NULL,
    replay_released_at timestamp with time zone,
    status text DEFAULT 'STOPPED'::text NOT NULL,
    applied_catalog_epoch text,
    applied_catalog_version bigint DEFAULT 0 NOT NULL,
    applied_checksum text DEFAULT ''::text NOT NULL,
    last_heartbeat timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT indicator_engine_replay_epoch_check CHECK ((replay_epoch > 0)),
    CONSTRAINT indicator_engine_replay_state_check CHECK ((replay_state = ANY (ARRAY['ALLOCATED'::text, 'ACTIVE'::text, 'DRAINING'::text, 'RECLAIMABLE'::text]))),
    CONSTRAINT indicator_engine_replay_stream_id_check CHECK (((replay_stream_id >= 9001) AND (replay_stream_id <= 9999))),
    CONSTRAINT indicator_engine_status_check CHECK ((status = ANY (ARRAY['STARTING'::text, 'ACTIVE'::text, 'STOPPED'::text, 'FAILED'::text])))
);


--
-- Name: indicator_history_partition_audit; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_history_partition_audit (
    id bigint NOT NULL,
    partition_name text NOT NULL,
    row_count bigint NOT NULL,
    min_event_as_of timestamp with time zone,
    max_event_as_of timestamp with time zone,
    cutoff date NOT NULL,
    dropped_by text DEFAULT CURRENT_USER NOT NULL,
    dropped_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: indicator_history_partition_audit_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.indicator_history_partition_audit_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: indicator_history_partition_audit_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.indicator_history_partition_audit_id_seq OWNED BY public.indicator_history_partition_audit.id;


--
-- Name: indicator_latest; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_latest (
    indicator_id text NOT NULL,
    value numeric(20,8),
    status text NOT NULL,
    reason text DEFAULT ''::text NOT NULL,
    source text DEFAULT 'PRODUCER'::text NOT NULL,
    status_rank smallint GENERATED ALWAYS AS (
CASE status
    WHEN 'OK'::text THEN 1
    WHEN 'WARMUP'::text THEN 2
    WHEN 'STALE'::text THEN 3
    WHEN 'NO_DATA'::text THEN 4
    WHEN 'PRODUCER_LOST'::text THEN 5
    WHEN 'STOPPED'::text THEN 6
    ELSE NULL::integer
END) STORED,
    event_as_of timestamp with time zone,
    last_input_as_of timestamp with time zone,
    published_at timestamp with time zone DEFAULT now() NOT NULL,
    time_source text DEFAULT 'LOCAL'::text NOT NULL,
    next_expected_at timestamp with time zone,
    removed_at timestamp with time zone,
    invalidated_at timestamp with time zone,
    seq bigint DEFAULT 0 NOT NULL,
    producer_id text DEFAULT ''::text NOT NULL,
    producer_epoch text DEFAULT ''::text NOT NULL,
    token_epoch bigint DEFAULT 0 NOT NULL,
    fencing_token bigint DEFAULT 0 NOT NULL,
    catalog_epoch text DEFAULT ''::text NOT NULL,
    catalog_version bigint DEFAULT 0 NOT NULL,
    key_schema_version integer DEFAULT 1 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_indicator_latest_source_status CHECK (((source = 'CONTROL'::text) = (status = ANY (ARRAY['PRODUCER_LOST'::text, 'STOPPED'::text])))),
    CONSTRAINT indicator_latest_catalog_version_check CHECK ((catalog_version >= 0)),
    CONSTRAINT indicator_latest_fencing_token_check CHECK ((fencing_token >= 0)),
    CONSTRAINT indicator_latest_seq_check CHECK ((seq >= 0)),
    CONSTRAINT indicator_latest_source_check CHECK ((source = ANY (ARRAY['PRODUCER'::text, 'CONTROL'::text]))),
    CONSTRAINT indicator_latest_status_check CHECK ((status = ANY (ARRAY['OK'::text, 'WARMUP'::text, 'STALE'::text, 'NO_DATA'::text, 'PRODUCER_LOST'::text, 'STOPPED'::text]))),
    CONSTRAINT indicator_latest_time_source_check CHECK ((time_source = ANY (ARRAY['EXCHANGE'::text, 'LOCAL'::text, 'BAR_CLOSE'::text]))),
    CONSTRAINT indicator_latest_token_epoch_check CHECK ((token_epoch >= 0))
);


--
-- Name: indicator_lease; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_lease (
    counterparty_id text NOT NULL,
    lease_id text,
    owner_agent_id text,
    owner_engine_id text,
    producer_epoch text,
    token_epoch bigint DEFAULT 0 NOT NULL,
    fencing_token bigint DEFAULT 0 NOT NULL,
    status text DEFAULT 'EXPIRED'::text NOT NULL,
    expires_at timestamp with time zone DEFAULT now() NOT NULL,
    last_renew_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT indicator_lease_fencing_token_check CHECK ((fencing_token >= 0)),
    CONSTRAINT indicator_lease_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'FENCED'::text, 'EXPIRED'::text]))),
    CONSTRAINT indicator_lease_token_epoch_check CHECK ((token_epoch >= 0))
);


--
-- Name: indicator_lease_token_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.indicator_lease_token_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: indicator_operator; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_operator (
    code text NOT NULL,
    version integer NOT NULL,
    schema_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    schema_hash text NOT NULL,
    code_hash text NOT NULL,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_indicator_operator_code_hash CHECK ((code_hash ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT ck_indicator_operator_schema_hash CHECK ((schema_hash ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT indicator_operator_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'DISABLED'::text]))),
    CONSTRAINT indicator_operator_version_check CHECK ((version > 0))
);


--
-- Name: indicator_token_epoch_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.indicator_token_epoch_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: indicator_value_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_value_history (
    id bigint NOT NULL,
    indicator_id text NOT NULL,
    event_as_of timestamp with time zone NOT NULL,
    published_at timestamp with time zone DEFAULT now() NOT NULL,
    value numeric(20,8),
    status text NOT NULL,
    reason text DEFAULT ''::text NOT NULL,
    source text DEFAULT 'PRODUCER'::text NOT NULL,
    status_rank smallint GENERATED ALWAYS AS (
CASE status
    WHEN 'OK'::text THEN 1
    WHEN 'WARMUP'::text THEN 2
    WHEN 'STALE'::text THEN 3
    WHEN 'NO_DATA'::text THEN 4
    WHEN 'PRODUCER_LOST'::text THEN 5
    WHEN 'STOPPED'::text THEN 6
    ELSE NULL::integer
END) STORED,
    time_source text DEFAULT 'LOCAL'::text NOT NULL,
    seq bigint DEFAULT 0 NOT NULL,
    producer_id text DEFAULT ''::text NOT NULL,
    producer_epoch text DEFAULT ''::text NOT NULL,
    token_epoch bigint DEFAULT 0 NOT NULL,
    fencing_token bigint DEFAULT 0 NOT NULL,
    catalog_epoch text DEFAULT ''::text NOT NULL,
    catalog_version bigint DEFAULT 0 NOT NULL,
    key_schema_version integer DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_indicator_value_history_source_status CHECK (((source = 'CONTROL'::text) = (status = ANY (ARRAY['PRODUCER_LOST'::text, 'STOPPED'::text])))),
    CONSTRAINT indicator_value_history_source_check CHECK ((source = ANY (ARRAY['PRODUCER'::text, 'CONTROL'::text]))),
    CONSTRAINT indicator_value_history_status_check CHECK ((status = ANY (ARRAY['OK'::text, 'WARMUP'::text, 'STALE'::text, 'NO_DATA'::text, 'PRODUCER_LOST'::text, 'STOPPED'::text]))),
    CONSTRAINT indicator_value_history_time_source_check CHECK ((time_source = ANY (ARRAY['EXCHANGE'::text, 'LOCAL'::text, 'BAR_CLOSE'::text])))
)
PARTITION BY RANGE (event_as_of);


--
-- Name: indicator_value_history_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.indicator_value_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: indicator_value_history_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.indicator_value_history_id_seq OWNED BY public.indicator_value_history.id;


--
-- Name: indicator_value_history_default; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_value_history_default (
    id bigint DEFAULT nextval('public.indicator_value_history_id_seq'::regclass) NOT NULL,
    indicator_id text NOT NULL,
    event_as_of timestamp with time zone NOT NULL,
    published_at timestamp with time zone DEFAULT now() NOT NULL,
    value numeric(20,8),
    status text NOT NULL,
    reason text DEFAULT ''::text NOT NULL,
    source text DEFAULT 'PRODUCER'::text NOT NULL,
    status_rank smallint GENERATED ALWAYS AS (
CASE status
    WHEN 'OK'::text THEN 1
    WHEN 'WARMUP'::text THEN 2
    WHEN 'STALE'::text THEN 3
    WHEN 'NO_DATA'::text THEN 4
    WHEN 'PRODUCER_LOST'::text THEN 5
    WHEN 'STOPPED'::text THEN 6
    ELSE NULL::integer
END) STORED,
    time_source text DEFAULT 'LOCAL'::text NOT NULL,
    seq bigint DEFAULT 0 NOT NULL,
    producer_id text DEFAULT ''::text NOT NULL,
    producer_epoch text DEFAULT ''::text NOT NULL,
    token_epoch bigint DEFAULT 0 NOT NULL,
    fencing_token bigint DEFAULT 0 NOT NULL,
    catalog_epoch text DEFAULT ''::text NOT NULL,
    catalog_version bigint DEFAULT 0 NOT NULL,
    key_schema_version integer DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_indicator_value_history_source_status CHECK (((source = 'CONTROL'::text) = (status = ANY (ARRAY['PRODUCER_LOST'::text, 'STOPPED'::text])))),
    CONSTRAINT indicator_value_history_source_check CHECK ((source = ANY (ARRAY['PRODUCER'::text, 'CONTROL'::text]))),
    CONSTRAINT indicator_value_history_status_check CHECK ((status = ANY (ARRAY['OK'::text, 'WARMUP'::text, 'STALE'::text, 'NO_DATA'::text, 'PRODUCER_LOST'::text, 'STOPPED'::text]))),
    CONSTRAINT indicator_value_history_time_source_check CHECK ((time_source = ANY (ARRAY['EXCHANGE'::text, 'LOCAL'::text, 'BAR_CLOSE'::text])))
);


--
-- Name: indicator_value_history_seq; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_value_history_seq (
    indicator_id text NOT NULL,
    producer_epoch text NOT NULL,
    token_epoch bigint NOT NULL,
    seq bigint NOT NULL,
    event_as_of timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT indicator_value_history_seq_seq_check CHECK ((seq > 0))
);


--
-- Name: indicator_warmup_artifact; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.indicator_warmup_artifact (
    indicator_id text NOT NULL,
    operator_version integer NOT NULL,
    artifact_version text NOT NULL,
    artifact_type text NOT NULL,
    key_schema_version integer DEFAULT 1 NOT NULL,
    uri text NOT NULL,
    checksum text NOT NULL,
    signature text DEFAULT ''::text NOT NULL,
    key_id text DEFAULT ''::text NOT NULL,
    lookback_days integer,
    sample_count bigint,
    from_ts timestamp with time zone,
    to_ts timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT indicator_warmup_artifact_artifact_type_check CHECK ((artifact_type = ANY (ARRAY['bars'::text, 'state'::text, 'series'::text, 'ticks'::text])))
);


--
-- Name: instrument_fees; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.instrument_fees (
    account_id text NOT NULL,
    instrument_id text NOT NULL,
    exchange text DEFAULT ''::text NOT NULL,
    fee_money_buy double precision DEFAULT 0 NOT NULL,
    fee_money_sell double precision DEFAULT 0 NOT NULL,
    fee_volume_buy double precision DEFAULT 0 NOT NULL,
    fee_volume_sell double precision DEFAULT 0 NOT NULL,
    fee_money_open double precision DEFAULT 0 NOT NULL,
    fee_money_close double precision DEFAULT 0 NOT NULL,
    fee_money_close_today double precision DEFAULT 0 NOT NULL,
    fee_volume_open double precision DEFAULT 0 NOT NULL,
    fee_volume_close double precision DEFAULT 0 NOT NULL,
    fee_volume_close_today double precision DEFAULT 0 NOT NULL,
    multiplier double precision DEFAULT 1 NOT NULL,
    prev_settle double precision DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: instrument_margins; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.instrument_margins (
    account_id text NOT NULL,
    instrument_id text NOT NULL,
    exchange text DEFAULT ''::text NOT NULL,
    hedge_flag text DEFAULT 'SPECULATION'::text NOT NULL,
    long_margin_ratio_by_money double precision DEFAULT 0 NOT NULL,
    long_margin_ratio_by_volume double precision DEFAULT 0 NOT NULL,
    short_margin_ratio_by_money double precision DEFAULT 0 NOT NULL,
    short_margin_ratio_by_volume double precision DEFAULT 0 NOT NULL,
    is_relative boolean DEFAULT false NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: instrument_settlement_prices; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.instrument_settlement_prices (
    instrument_id text NOT NULL,
    trading_day date NOT NULL,
    price double precision NOT NULL,
    source text DEFAULT 'CTP'::text NOT NULL,
    as_of timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: instrument_trading_sessions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.instrument_trading_sessions (
    instrument_id text NOT NULL,
    session_type text NOT NULL,
    start_time time without time zone NOT NULL,
    end_time time without time zone NOT NULL,
    CONSTRAINT instrument_trading_sessions_session_type_check CHECK ((session_type = ANY (ARRAY['DAY'::text, 'NIGHT'::text])))
);


--
-- Name: instruments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.instruments (
    id text NOT NULL,
    exchange text NOT NULL,
    product text NOT NULL,
    instrument_type text NOT NULL,
    underlying_id text,
    expiry integer,
    strike numeric(20,6),
    call_put character(1),
    multiplier integer DEFAULT 1 NOT NULL,
    tick_size numeric(20,6) NOT NULL,
    lot_size integer DEFAULT 1 NOT NULL,
    active boolean DEFAULT true NOT NULL,
    CONSTRAINT instruments_instrument_type_check CHECK ((instrument_type = ANY (ARRAY['FUTURE'::text, 'OPTION'::text]))),
    CONSTRAINT instruments_tick_size_check CHECK ((tick_size > (0)::numeric)),
    CONSTRAINT instruments_tick_size_positive CHECK ((tick_size > (0)::numeric))
);


--
-- Name: ledger_entries; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ledger_entries (
    id bigint NOT NULL,
    account_id text NOT NULL,
    trade_id text,
    entry_type text NOT NULL,
    direction text NOT NULL,
    ledger_account text NOT NULL,
    amount numeric(20,4) NOT NULL,
    currency text DEFAULT 'CNY'::text NOT NULL,
    description text DEFAULT ''::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ledger_entries_amount_check CHECK ((amount >= (0)::numeric)),
    CONSTRAINT ledger_entries_direction_check CHECK ((direction = ANY (ARRAY['DEBIT'::text, 'CREDIT'::text])))
);


--
-- Name: ledger_entries_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.ledger_entries_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: ledger_entries_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.ledger_entries_id_seq OWNED BY public.ledger_entries.id;


--
-- Name: option_centre_adjustment_events; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.option_centre_adjustment_events (
    id bigint NOT NULL,
    chain_id text NOT NULL,
    revision bigint NOT NULL,
    stage text NOT NULL,
    source text NOT NULL,
    frame_seq bigint,
    frame_time timestamp with time zone,
    detail text,
    at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT option_centre_adjustment_events_stage_check CHECK ((stage = ANY (ARRAY['RECEIVED'::text, 'APPLIED'::text, 'STRATEGY_APPLIED'::text, 'EXPIRED'::text, 'REPLACED'::text, 'SUPERSEDED'::text, 'TIMEOUT'::text, 'REJECTED'::text])))
);


--
-- Name: option_centre_adjustment_events_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.option_centre_adjustment_events_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: option_centre_adjustment_events_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.option_centre_adjustment_events_id_seq OWNED BY public.option_centre_adjustment_events.id;


--
-- Name: option_centre_adjustment_values; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.option_centre_adjustment_values (
    chain_id text NOT NULL,
    revision bigint NOT NULL,
    kind text NOT NULL,
    frame_seq bigint NOT NULL,
    frame_time timestamp with time zone NOT NULL,
    strike double precision NOT NULL,
    forward double precision NOT NULL,
    centre_raw double precision NOT NULL,
    offset_iv double precision NOT NULL,
    centre_adjusted double precision NOT NULL,
    theta_c double precision NOT NULL,
    CONSTRAINT option_centre_adjustment_values_kind_check CHECK ((kind = ANY (ARRAY['FIRST'::text, 'LAST'::text])))
);


--
-- Name: option_centre_adjustments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.option_centre_adjustments (
    id bigint NOT NULL,
    chain_id text NOT NULL,
    revision bigint NOT NULL,
    offsets jsonb NOT NULL,
    batch jsonb,
    expiry_kind text NOT NULL,
    expiry_day date,
    reason text NOT NULL,
    operator text NOT NULL,
    request_id text DEFAULT ''::text NOT NULL,
    base_revision bigint DEFAULT 0 NOT NULL,
    submitted_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT option_centre_adjustments_check CHECK (((expiry_kind = 'DAY_CLOSE'::text) = (expiry_day IS NOT NULL))),
    CONSTRAINT option_centre_adjustments_expiry_kind_check CHECK ((expiry_kind = ANY (ARRAY['DAY_CLOSE'::text, 'PERIOD'::text]))),
    CONSTRAINT option_centre_adjustments_revision_check CHECK ((revision > 0))
);


--
-- Name: option_centre_adjustments_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.option_centre_adjustments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: option_centre_adjustments_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.option_centre_adjustments_id_seq OWNED BY public.option_centre_adjustments.id;


--
-- Name: option_fill_iv; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.option_fill_iv (
    account_id text NOT NULL,
    strategy_id text NOT NULL,
    client_order_id bigint NOT NULL,
    trade_id text NOT NULL,
    iv double precision NOT NULL,
    CONSTRAINT option_fill_iv_iv_check CHECK (((iv > (0)::double precision) AND (iv < 'Infinity'::double precision)))
);


--
-- Name: option_panel_center_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.option_panel_center_state (
    chain_id text NOT NULL,
    algorithm text NOT NULL,
    saved_at timestamp with time zone NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    state jsonb NOT NULL
);


--
-- Name: option_panel_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.option_panel_state (
    chain_id text NOT NULL,
    underlying_id text NOT NULL,
    trading_day integer,
    expiry_date date,
    version bigint DEFAULT 0 NOT NULL,
    published_at timestamp with time zone DEFAULT now() NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    snapshot jsonb NOT NULL,
    contract_count integer DEFAULT 0 NOT NULL
);


--
-- Name: order_id_blocks; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.order_id_blocks (
    singleton boolean DEFAULT true NOT NULL,
    next_base bigint NOT NULL,
    CONSTRAINT order_id_blocks_singleton_check CHECK (singleton)
);


--
-- Name: orders; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.orders (
    id bigint NOT NULL,
    client_order_id bigint NOT NULL,
    account_id text NOT NULL,
    instrument_id text NOT NULL,
    side character(1) NOT NULL,
    offset_flag text DEFAULT 'OPEN'::text NOT NULL,
    price numeric(20,6) DEFAULT 0 NOT NULL,
    qty integer NOT NULL,
    filled_qty integer DEFAULT 0 NOT NULL,
    status text DEFAULT 'NEW'::text NOT NULL,
    source text DEFAULT 'test'::text NOT NULL,
    venue text DEFAULT 'SIM'::text NOT NULL,
    strategy_id text,
    request_id text,
    error_msg text DEFAULT ''::text NOT NULL,
    cancel_attempts integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    venue_id text,
    binding_id bigint,
    agent_id text,
    route_id text,
    fencing_token bigint,
    exchange_order_id text,
    updated_at timestamp with time zone,
    ors_id text,
    order_type text DEFAULT 'LIMIT'::text NOT NULL,
    time_in_force text DEFAULT 'DAY'::text NOT NULL,
    reduce_only boolean DEFAULT false NOT NULL,
    trading_day date DEFAULT CURRENT_DATE NOT NULL,
    last_update_ts bigint DEFAULT 0 NOT NULL,
    last_update_seq bigint DEFAULT 0 NOT NULL,
    book_id uuid NOT NULL,
    counterparty_id text NOT NULL,
    exchange text NOT NULL,
    deployment_id bigint,
    deployment_generation bigint DEFAULT 0 NOT NULL,
    environment text DEFAULT 'SHADOW'::text NOT NULL,
    order_epoch bigint DEFAULT 0 NOT NULL,
    last_update_ors_id text,
    last_update_fencing_token bigint,
    CONSTRAINT orders_side_check CHECK ((side = ANY (ARRAY['B'::bpchar, 'S'::bpchar])))
);


--
-- Name: orders_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.orders_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: orders_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.orders_id_seq OWNED BY public.orders.id;


--
-- Name: ors_instances; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ors_instances (
    ors_id text NOT NULL,
    agent_id text NOT NULL,
    venue_id text NOT NULL,
    account_id text NOT NULL,
    adapter_kind text DEFAULT 'CTP'::text NOT NULL,
    process_key text DEFAULT ''::text NOT NULL,
    status text DEFAULT 'STOPPED'::text NOT NULL,
    pid bigint DEFAULT 0 NOT NULL,
    started_at timestamp with time zone,
    error text DEFAULT ''::text NOT NULL,
    fencing_token bigint DEFAULT 0 NOT NULL,
    order_channel text DEFAULT 'aeron:ipc'::text NOT NULL,
    order_stream integer DEFAULT 0 NOT NULL,
    cancel_channel text DEFAULT 'aeron:ipc'::text NOT NULL,
    cancel_stream integer DEFAULT 0 NOT NULL,
    update_channel text DEFAULT 'aeron:ipc'::text NOT NULL,
    update_stream integer DEFAULT 0 NOT NULL,
    trade_channel text DEFAULT 'aeron:ipc'::text NOT NULL,
    trade_stream integer DEFAULT 0 NOT NULL,
    md_channel text DEFAULT 'aeron:ipc'::text NOT NULL,
    md_stream integer,
    position_channel text DEFAULT 'aeron:ipc'::text NOT NULL,
    position_stream integer DEFAULT 0 NOT NULL,
    session_channel text DEFAULT 'aeron:ipc'::text NOT NULL,
    session_stream integer DEFAULT 0 NOT NULL,
    account_stream integer DEFAULT 2007 NOT NULL,
    order_snapshot_stream integer DEFAULT 2008 NOT NULL,
    trade_snapshot_stream integer DEFAULT 2009 NOT NULL,
    config_hash text DEFAULT ''::text NOT NULL,
    last_heartbeat timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    login_status text DEFAULT 'UNKNOWN'::text NOT NULL,
    login_at timestamp with time zone,
    login_message text DEFAULT ''::text NOT NULL
);


--
-- Name: COLUMN ors_instances.position_channel; Type: COMMENT; Schema: public; Owner: -
--

COMMENT ON COLUMN public.ors_instances.position_channel IS 'Position snapshot Aeron channel; writer must be unique per (channel, stream).';


--
-- Name: COLUMN ors_instances.position_stream; Type: COMMENT; Schema: public; Owner: -
--

COMMENT ON COLUMN public.ors_instances.position_stream IS 'Position snapshot Aeron stream; 0 means not published by this adapter. SimVenue=2014.';


--
-- Name: pair_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.pair_state (
    strategy_id text NOT NULL,
    ors_id text,
    state_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: portfolio_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.portfolio_snapshot (
    as_of timestamp with time zone NOT NULL,
    equity numeric(20,6) DEFAULT 0 NOT NULL,
    available numeric(20,6) DEFAULT 0 NOT NULL,
    margin numeric(20,6) DEFAULT 0 NOT NULL,
    account_count integer DEFAULT 0 NOT NULL,
    snapshot_count integer DEFAULT 0 NOT NULL,
    source text DEFAULT 'PARTIAL'::text NOT NULL,
    accounts_json jsonb DEFAULT '[]'::jsonb NOT NULL
);


--
-- Name: position_assignment; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.position_assignment (
    assignment_id bigint NOT NULL,
    trade_id text NOT NULL,
    from_book_id uuid,
    to_book_id uuid NOT NULL,
    qty integer NOT NULL,
    reason text DEFAULT ''::text NOT NULL,
    approved_by text DEFAULT 'system'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: position_assignment_assignment_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.position_assignment_assignment_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: position_assignment_assignment_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.position_assignment_assignment_id_seq OWNED BY public.position_assignment.assignment_id;


--
-- Name: position_baselines; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.position_baselines (
    baseline_id uuid NOT NULL,
    scope_type text NOT NULL,
    scope_id text NOT NULL,
    instrument_id text NOT NULL,
    snapshot_id uuid NOT NULL,
    as_of timestamp with time zone NOT NULL,
    effective_from timestamp with time zone NOT NULL,
    effective_until timestamp with time zone,
    source text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT position_baselines_scope_type_check CHECK ((scope_type = ANY (ARRAY['ACCOUNT'::text, 'STRATEGY'::text])))
);


--
-- Name: position_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.position_history (
    id bigint NOT NULL,
    account_id text NOT NULL,
    ors_id text,
    snapshot_json jsonb DEFAULT '[]'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: position_history_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.position_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: position_history_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.position_history_id_seq OWNED BY public.position_history.id;


--
-- Name: position_ledger; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.position_ledger (
    account_id text NOT NULL,
    instrument_id text NOT NULL,
    long_qty integer DEFAULT 0 NOT NULL,
    short_qty integer DEFAULT 0 NOT NULL,
    today_long integer DEFAULT 0 NOT NULL,
    today_short integer DEFAULT 0 NOT NULL,
    yesterday_long integer DEFAULT 0 NOT NULL,
    yesterday_short integer DEFAULT 0 NOT NULL,
    avg_price numeric(20,6) DEFAULT 0 NOT NULL,
    long_avg_price numeric(20,6) DEFAULT 0 NOT NULL,
    short_avg_price numeric(20,6) DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: positions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.positions (
    account_id text NOT NULL,
    instrument_id text NOT NULL,
    long_qty integer DEFAULT 0 NOT NULL,
    short_qty integer DEFAULT 0 NOT NULL,
    today_long integer DEFAULT 0 NOT NULL,
    today_short integer DEFAULT 0 NOT NULL,
    yesterday_long integer DEFAULT 0 NOT NULL,
    yesterday_short integer DEFAULT 0 NOT NULL,
    avg_price numeric(20,6) DEFAULT 0 NOT NULL,
    long_avg_price numeric(20,6) DEFAULT 0 NOT NULL,
    short_avg_price numeric(20,6) DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: position_reconciliation; Type: VIEW; Schema: public; Owner: -
--

CREATE VIEW public.position_reconciliation AS
 SELECT COALESCE(p.account_id, l.account_id) AS account_id,
    COALESCE(p.instrument_id, l.instrument_id) AS instrument_id,
    COALESCE(p.long_qty, 0) AS venue_long,
    COALESCE(p.short_qty, 0) AS venue_short,
    COALESCE(l.long_qty, 0) AS ledger_long,
    COALESCE(l.short_qty, 0) AS ledger_short,
    (COALESCE(l.long_qty, 0) - COALESCE(p.long_qty, 0)) AS long_diff,
    (COALESCE(l.short_qty, 0) - COALESCE(p.short_qty, 0)) AS short_diff
   FROM (public.positions p
     FULL JOIN public.position_ledger l ON (((l.account_id = p.account_id) AND (l.instrument_id = p.instrument_id))));


--
-- Name: position_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.position_snapshot (
    snapshot_id uuid NOT NULL,
    run_id uuid NOT NULL,
    scope_type text NOT NULL,
    scope_id text NOT NULL,
    account_id text,
    strategy_version text,
    deployment_id bigint,
    deployment_generation bigint,
    config_hash text,
    source text NOT NULL,
    as_of timestamp with time zone NOT NULL,
    source_observed_at timestamp with time zone,
    captured_at timestamp with time zone DEFAULT now() NOT NULL,
    total_long integer DEFAULT 0 NOT NULL,
    total_short integer DEFAULT 0 NOT NULL,
    status text NOT NULL,
    CONSTRAINT position_snapshot_scope_type_check CHECK ((scope_type = ANY (ARRAY['ACCOUNT'::text, 'STRATEGY'::text, 'MANUAL'::text, 'UNASSIGNED'::text])))
);


--
-- Name: position_snapshot_item; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.position_snapshot_item (
    snapshot_id uuid NOT NULL,
    instrument_id text NOT NULL,
    exchange text DEFAULT ''::text NOT NULL,
    today_long integer DEFAULT 0 NOT NULL,
    today_short integer DEFAULT 0 NOT NULL,
    yesterday_long integer DEFAULT 0 NOT NULL,
    yesterday_short integer DEFAULT 0 NOT NULL,
    long_qty integer DEFAULT 0 NOT NULL,
    short_qty integer DEFAULT 0 NOT NULL,
    avg_price numeric(20,6) DEFAULT 0 NOT NULL
);


--
-- Name: position_snapshot_run; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.position_snapshot_run (
    run_id uuid NOT NULL,
    trading_day date NOT NULL,
    session_type text NOT NULL,
    run_key text NOT NULL,
    status text NOT NULL,
    cutoff_at timestamp with time zone,
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    completed_at timestamp with time zone,
    source text NOT NULL,
    issue_count integer DEFAULT 0 NOT NULL,
    issues_json jsonb DEFAULT '[]'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT position_snapshot_run_session_type_check CHECK ((session_type = ANY (ARRAY['DAY'::text, 'NIGHT'::text])))
);


--
-- Name: reconciliation_runs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.reconciliation_runs (
    id bigint NOT NULL,
    scope_type text NOT NULL,
    scope_id text NOT NULL,
    passed boolean NOT NULL,
    issue_count integer DEFAULT 0 NOT NULL,
    issues_json jsonb DEFAULT '[]'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: reconciliation_runs_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.reconciliation_runs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: reconciliation_runs_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.reconciliation_runs_id_seq OWNED BY public.reconciliation_runs.id;


--
-- Name: reconciliation_status; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.reconciliation_status (
    scope_type text NOT NULL,
    scope_id text NOT NULL,
    passed boolean NOT NULL,
    issue_count integer DEFAULT 0 NOT NULL,
    issues_json jsonb DEFAULT '[]'::jsonb NOT NULL,
    last_success_at timestamp with time zone,
    consecutive_failures integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: runtime_agents; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.runtime_agents (
    agent_id text NOT NULL,
    display_name text NOT NULL,
    hostname text NOT NULL,
    endpoint text DEFAULT ''::text NOT NULL,
    agent_version text DEFAULT '0.1.0'::text NOT NULL,
    capabilities jsonb DEFAULT '{}'::jsonb NOT NULL,
    status text DEFAULT 'REGISTERED'::text NOT NULL,
    boot_id uuid,
    last_heartbeat timestamp with time zone,
    load_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: runtime_instances; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.runtime_instances (
    instance_id text NOT NULL,
    strategy_id text NOT NULL,
    actual_version text NOT NULL,
    version_hash text DEFAULT ''::text NOT NULL,
    status text DEFAULT 'UNKNOWN'::text NOT NULL,
    pid integer,
    last_heartbeat timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    loaded_version text DEFAULT ''::text NOT NULL,
    pending_version text DEFAULT ''::text NOT NULL,
    loaded_config_hash text DEFAULT ''::text NOT NULL,
    hot_swap_at timestamp with time zone
);


--
-- Name: runtime_risk_reports; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.runtime_risk_reports (
    strategy_id text NOT NULL,
    account_id text NOT NULL,
    as_of timestamp with time zone NOT NULL,
    max_open_orders integer DEFAULT 0 NOT NULL,
    used_open_orders integer DEFAULT 0 NOT NULL,
    max_traded_qty bigint DEFAULT 0 NOT NULL,
    used_traded_qty bigint DEFAULT 0 NOT NULL,
    max_gross_position integer DEFAULT 0 NOT NULL,
    used_gross_position integer DEFAULT 0 NOT NULL,
    max_notional numeric(20,4) DEFAULT 0 NOT NULL,
    used_notional numeric(20,4) DEFAULT 0 NOT NULL,
    remaining_open_orders integer DEFAULT 0 NOT NULL,
    remaining_traded_qty bigint DEFAULT 0 NOT NULL,
    remaining_gross_position integer DEFAULT 0 NOT NULL,
    remaining_notional numeric(20,4) DEFAULT 0 NOT NULL,
    utilization double precision,
    source text DEFAULT 'RUNTIME'::text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: scheduled_job_runs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.scheduled_job_runs (
    run_id bigint NOT NULL,
    job_key text NOT NULL,
    trigger_type text NOT NULL,
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    finished_at timestamp with time zone,
    status text DEFAULT 'RUNNING'::text NOT NULL,
    message text DEFAULT ''::text NOT NULL,
    requested_by text DEFAULT ''::text NOT NULL,
    CONSTRAINT scheduled_job_runs_trigger_type_check CHECK ((trigger_type = ANY (ARRAY['SCHEDULE'::text, 'MANUAL'::text, 'RETRY'::text])))
);


--
-- Name: scheduled_job_runs_run_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.scheduled_job_runs_run_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: scheduled_job_runs_run_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.scheduled_job_runs_run_id_seq OWNED BY public.scheduled_job_runs.run_id;


--
-- Name: scheduled_jobs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.scheduled_jobs (
    job_key text NOT NULL,
    name text NOT NULL,
    job_type text NOT NULL,
    schedule text NOT NULL,
    timezone text DEFAULT 'Asia/Shanghai'::text NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    trading_day_only boolean DEFAULT false NOT NULL,
    timeout_seconds integer DEFAULT 60 NOT NULL,
    retry_limit integer DEFAULT 0 NOT NULL,
    payload_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    next_run_at timestamp with time zone,
    last_run_at timestamp with time zone,
    last_status text DEFAULT 'NEVER'::text NOT NULL,
    last_error text DEFAULT ''::text NOT NULL,
    updated_by text DEFAULT ''::text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT scheduled_jobs_job_type_check CHECK ((job_type = ANY (ARRAY['INTERNAL'::text, 'AGENT'::text, 'SYSTEMD_READONLY'::text])))
);


--
-- Name: shadow_orders; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.shadow_orders (
    id bigint NOT NULL,
    strategy_id text NOT NULL,
    instrument_id text NOT NULL,
    side text NOT NULL,
    price numeric(20,6) NOT NULL,
    qty integer NOT NULL,
    signal text NOT NULL,
    status text DEFAULT 'SHADOW_RECORDED'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: shadow_orders_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.shadow_orders_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: shadow_orders_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.shadow_orders_id_seq OWNED BY public.shadow_orders.id;


--
-- Name: strategies; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategies (
    id text NOT NULL,
    name text NOT NULL,
    strategy_type text NOT NULL,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    version text DEFAULT 'v0.1.0'::text NOT NULL,
    config_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    parent_strategy_id text,
    forked_from_version text,
    bound_agent_id text,
    bound_counterparty_id text,
    bound_account_id text,
    bound_ors_id text,
    strategy_status text DEFAULT 'DRAFT'::text NOT NULL,
    deployment_status text DEFAULT 'UNBOUND'::text NOT NULL,
    current_version text
);


--
-- Name: strategy_alerts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_alerts (
    alert_id bigint NOT NULL,
    strategy_id text NOT NULL,
    ors_id text,
    account_id text,
    instrument_id text NOT NULL,
    side text NOT NULL,
    price double precision DEFAULT 0 NOT NULL,
    qty integer DEFAULT 0 NOT NULL,
    reason text DEFAULT ''::text NOT NULL,
    reason_code text DEFAULT ''::text NOT NULL,
    fingerprint text DEFAULT ''::text NOT NULL,
    severity text DEFAULT 'P1'::text NOT NULL,
    occurrence_count integer DEFAULT 1 NOT NULL,
    last_seen timestamp with time zone DEFAULT now() NOT NULL,
    status text DEFAULT 'NEW'::text NOT NULL,
    request_id text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    acked_at timestamp with time zone,
    acked_by text DEFAULT ''::text NOT NULL,
    silenced_until timestamp with time zone,
    silenced_by text DEFAULT ''::text NOT NULL
);


--
-- Name: strategy_alerts_alert_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.strategy_alerts_alert_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: strategy_alerts_alert_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.strategy_alerts_alert_id_seq OWNED BY public.strategy_alerts.alert_id;


--
-- Name: strategy_common_configs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_common_configs (
    strategy_id text NOT NULL,
    size integer DEFAULT 1 NOT NULL,
    max_size integer DEFAULT 16 NOT NULL,
    bid_size integer DEFAULT 4 NOT NULL,
    ask_size integer DEFAULT 4 NOT NULL,
    bid_max_size integer DEFAULT 32 NOT NULL,
    ask_max_size integer DEFAULT 32 NOT NULL,
    max_quote_level integer DEFAULT 3 NOT NULL,
    supporting_orders integer DEFAULT 2 NOT NULL,
    max_orders integer DEFAULT 2 NOT NULL,
    max_traded_qty integer DEFAULT 0 NOT NULL,
    cross_value double precision DEFAULT 3 NOT NULL,
    slop_ticks double precision DEFAULT 0.5 NOT NULL,
    max_open_orders integer DEFAULT 2 NOT NULL,
    max_loss double precision DEFAULT 0 NOT NULL,
    upnl_loss double precision DEFAULT 0 NOT NULL,
    stop_loss double precision DEFAULT 0 NOT NULL,
    closeout_before_end_minutes integer DEFAULT 3 NOT NULL,
    aggressive_before_end_minutes integer DEFAULT 1 NOT NULL,
    closeout_time time without time zone,
    aggressive_flat_time time without time zone,
    advanced_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: strategy_daily_init_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_daily_init_snapshot (
    snapshot_id uuid NOT NULL,
    run_id uuid NOT NULL,
    strategy_id text NOT NULL,
    strategy_version text NOT NULL,
    deployment_id bigint,
    deployment_generation bigint,
    config_hash text,
    trading_day date NOT NULL,
    session_type text NOT NULL,
    avg_px numeric(20,6),
    ytd1 integer,
    today1 integer,
    ytd2 integer,
    px1 numeric(20,6),
    px2 numeric(20,6),
    max_pnl numeric(20,6),
    pnl numeric(20,6),
    strategy_saved_at timestamp with time zone,
    source text NOT NULL,
    as_of timestamp with time zone NOT NULL,
    captured_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: strategy_daily_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_daily_state (
    strategy_id text NOT NULL,
    trade_date date NOT NULL,
    strategy_version text DEFAULT 'v0.1.0'::text NOT NULL,
    deployment_id bigint,
    deployment_generation bigint,
    config_hash text,
    avg_px double precision DEFAULT 0 NOT NULL,
    ytd1 integer DEFAULT 0 NOT NULL,
    today1 integer DEFAULT 0 NOT NULL,
    ytd2 integer DEFAULT 0 NOT NULL,
    px1 double precision DEFAULT 0 NOT NULL,
    px2 double precision DEFAULT 0 NOT NULL,
    max_pnl double precision DEFAULT 0 NOT NULL,
    pnl double precision DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: strategy_deployment_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_deployment_history (
    id bigint NOT NULL,
    deployment_id bigint NOT NULL,
    strategy_version text NOT NULL,
    config_hash text DEFAULT ''::text NOT NULL,
    generation bigint NOT NULL,
    requested_by text DEFAULT 'system'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: strategy_deployment_history_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.strategy_deployment_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: strategy_deployment_history_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.strategy_deployment_history_id_seq OWNED BY public.strategy_deployment_history.id;


--
-- Name: strategy_deployments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_deployments (
    deployment_id bigint NOT NULL,
    strategy_id text NOT NULL,
    strategy_version text NOT NULL,
    config_hash text DEFAULT ''::text NOT NULL,
    target_agent_id text NOT NULL,
    account_id text NOT NULL,
    generation bigint DEFAULT 1 NOT NULL,
    desired_state text DEFAULT 'RUNNING'::text NOT NULL,
    actual_state text DEFAULT 'STOPPED'::text NOT NULL,
    status text DEFAULT 'INACTIVE'::text NOT NULL,
    ack_at timestamp with time zone,
    error text DEFAULT ''::text NOT NULL,
    rollback_of bigint,
    requested_by text DEFAULT 'system'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    target_ors_id text
);


--
-- Name: strategy_deployments_deployment_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.strategy_deployments_deployment_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: strategy_deployments_deployment_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.strategy_deployments_deployment_id_seq OWNED BY public.strategy_deployments.deployment_id;


--
-- Name: strategy_indicator_binding; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_indicator_binding (
    binding_id bigint NOT NULL,
    strategy_id text NOT NULL,
    indicator_id text NOT NULL,
    deployment_id bigint,
    generation bigint DEFAULT 1 NOT NULL,
    created_by text DEFAULT 'system'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT strategy_indicator_binding_generation_check CHECK ((generation > 0))
);


--
-- Name: strategy_indicator_binding_binding_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.strategy_indicator_binding_binding_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: strategy_indicator_binding_binding_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.strategy_indicator_binding_binding_id_seq OWNED BY public.strategy_indicator_binding.binding_id;


--
-- Name: strategy_leg_control_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_leg_control_history (
    id bigint NOT NULL,
    strategy_id text NOT NULL,
    revision bigint NOT NULL,
    instrument_id text NOT NULL,
    before_value jsonb,
    after_value jsonb NOT NULL,
    reason text NOT NULL,
    operator text NOT NULL,
    request_id text DEFAULT ''::text NOT NULL,
    submitted_at timestamp with time zone DEFAULT now() NOT NULL,
    received_at timestamp with time zone,
    applied_at timestamp with time zone,
    rejected_reason text,
    timeout_at timestamp with time zone
);


--
-- Name: strategy_leg_control_history_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.strategy_leg_control_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: strategy_leg_control_history_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.strategy_leg_control_history_id_seq OWNED BY public.strategy_leg_control_history.id;


--
-- Name: strategy_leg_control_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_leg_control_state (
    strategy_id text NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    fetched_revision bigint DEFAULT 0 NOT NULL,
    applied_revision bigint DEFAULT 0 NOT NULL,
    ors_id text,
    chains text[] DEFAULT '{}'::text[] NOT NULL,
    legs jsonb DEFAULT '[]'::jsonb NOT NULL,
    reported_at timestamp with time zone,
    pnl jsonb DEFAULT '[]'::jsonb NOT NULL
);


--
-- Name: strategy_leg_controls; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_leg_controls (
    strategy_id text NOT NULL,
    instrument_id text NOT NULL,
    mode text NOT NULL,
    max_lots integer,
    lot_qty integer,
    theta_mult double precision DEFAULT 1 NOT NULL,
    revision bigint NOT NULL,
    reason text NOT NULL,
    operator text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT strategy_leg_controls_lot_qty_check CHECK ((lot_qty >= 1)),
    CONSTRAINT strategy_leg_controls_max_lots_check CHECK ((max_lots >= 0)),
    CONSTRAINT strategy_leg_controls_mode_check CHECK ((mode = ANY (ARRAY['ACTIVE'::text, 'CLOSE_ONLY'::text, 'HALT'::text, 'FLATTEN'::text]))),
    CONSTRAINT strategy_leg_controls_theta_mult_check CHECK (((theta_mult > (0)::double precision) AND (theta_mult <= (10)::double precision)))
);


--
-- Name: strategy_pair_configs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_pair_configs (
    strategy_id text NOT NULL,
    leg1 text NOT NULL,
    leg2 text NOT NULL,
    price_ratio double precision DEFAULT 1 NOT NULL,
    tick_size double precision DEFAULT 1 NOT NULL,
    alpha double precision DEFAULT 0.0000240672 NOT NULL,
    avg_spread_away double precision DEFAULT 60 NOT NULL,
    entry_spread double precision DEFAULT 0.2 NOT NULL,
    exit_spread double precision DEFAULT 0.1 NOT NULL,
    remove_spread double precision DEFAULT 0.1 NOT NULL,
    max_pair_position integer DEFAULT 1 NOT NULL,
    hedge_timeout_millis bigint DEFAULT 5000 NOT NULL,
    cooldown_millis bigint DEFAULT 3000 NOT NULL,
    advanced_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: strategy_pnl_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_pnl_snapshot (
    strategy_id text NOT NULL,
    as_of timestamp with time zone NOT NULL,
    cash_flow numeric(20,6) DEFAULT 0 NOT NULL,
    market_value numeric(20,6) DEFAULT 0 NOT NULL,
    fees numeric(20,6) DEFAULT 0 NOT NULL,
    pnl numeric(20,6) DEFAULT 0 NOT NULL,
    source text DEFAULT 'STRATEGY_LEDGER'::text NOT NULL,
    positions_json jsonb DEFAULT '[]'::jsonb NOT NULL
);


--
-- Name: strategy_positions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_positions (
    strategy_id text NOT NULL,
    account_id text NOT NULL,
    instrument_id text NOT NULL,
    today_long integer DEFAULT 0 NOT NULL,
    today_short integer DEFAULT 0 NOT NULL,
    yesterday_long integer DEFAULT 0 NOT NULL,
    yesterday_short integer DEFAULT 0 NOT NULL,
    long_qty integer DEFAULT 0 NOT NULL,
    short_qty integer DEFAULT 0 NOT NULL,
    avg_price numeric(20,6) DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    book_id uuid NOT NULL,
    position_epoch bigint DEFAULT 0 NOT NULL,
    counterparty_id text NOT NULL,
    exchange text DEFAULT 'SIM'::text NOT NULL,
    source text DEFAULT 'LEDGER'::text NOT NULL,
    as_of timestamp with time zone DEFAULT now() NOT NULL,
    stale boolean DEFAULT false NOT NULL,
    realized_pnl numeric(20,6) DEFAULT 0 NOT NULL,
    fees numeric(20,6) DEFAULT 0 NOT NULL
);


--
-- Name: strategy_versions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.strategy_versions (
    strategy_id text NOT NULL,
    version text NOT NULL,
    config_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    parent_version text,
    created_by text DEFAULT 'system'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    change_note text DEFAULT ''::text NOT NULL
);


--
-- Name: system_alerts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.system_alerts (
    id bigint NOT NULL,
    name text NOT NULL,
    severity text DEFAULT 'P2'::text NOT NULL,
    status text DEFAULT 'NEW'::text NOT NULL,
    message text DEFAULT ''::text NOT NULL,
    value double precision DEFAULT 0 NOT NULL,
    runbook_url text DEFAULT ''::text NOT NULL,
    first_seen timestamp with time zone DEFAULT now() NOT NULL,
    last_seen timestamp with time zone DEFAULT now() NOT NULL,
    acked_by text DEFAULT ''::text NOT NULL,
    acked_at timestamp with time zone,
    silenced_by text DEFAULT ''::text NOT NULL,
    silenced_until timestamp with time zone,
    resolved_at timestamp with time zone,
    CONSTRAINT system_alerts_status_check CHECK ((status = ANY (ARRAY['NEW'::text, 'ACK'::text, 'SILENCED'::text, 'RESOLVED'::text])))
);


--
-- Name: system_alerts_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.system_alerts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: system_alerts_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.system_alerts_id_seq OWNED BY public.system_alerts.id;


--
-- Name: system_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.system_state (
    key text NOT NULL,
    value text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: trade_dlq; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.trade_dlq (
    dlq_id bigint NOT NULL,
    trade_id text NOT NULL,
    client_order_id bigint,
    account_id text DEFAULT ''::text NOT NULL,
    instrument_id text DEFAULT ''::text NOT NULL,
    side text DEFAULT ''::text NOT NULL,
    price numeric(20,6) DEFAULT 0 NOT NULL,
    qty integer DEFAULT 0 NOT NULL,
    request_id text DEFAULT ''::text NOT NULL,
    reason text DEFAULT ''::text NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    status text DEFAULT 'OPEN'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: trade_dlq_dlq_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.trade_dlq_dlq_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: trade_dlq_dlq_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.trade_dlq_dlq_id_seq OWNED BY public.trade_dlq.dlq_id;


--
-- Name: trades; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.trades (
    trade_id text NOT NULL,
    account_id text DEFAULT 'UNKNOWN'::text NOT NULL,
    trading_day date DEFAULT CURRENT_DATE NOT NULL,
    client_order_id bigint NOT NULL,
    instrument_id text NOT NULL,
    side text NOT NULL,
    price numeric(20,6) NOT NULL,
    qty integer NOT NULL,
    fee numeric(20,6) DEFAULT 0 NOT NULL,
    request_id text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    book_id uuid NOT NULL,
    strategy_id text,
    counterparty_id text NOT NULL,
    exchange text NOT NULL,
    deployment_id bigint,
    deployment_generation bigint DEFAULT 0 NOT NULL,
    environment text DEFAULT 'SHADOW'::text NOT NULL,
    ors_id text,
    fencing_token bigint,
    route_id text,
    order_epoch bigint DEFAULT 0 NOT NULL
);


--
-- Name: trading_session_overrides; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.trading_session_overrides (
    instrument_id text NOT NULL,
    trade_date date NOT NULL,
    session_type text NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    start_time time without time zone,
    end_time time without time zone,
    reason text DEFAULT ''::text NOT NULL,
    updated_by text DEFAULT ''::text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT trading_session_overrides_session_type_check CHECK ((session_type = ANY (ARRAY['DAY'::text, 'NIGHT'::text])))
);


--
-- Name: unassigned_trade; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.unassigned_trade (
    unassigned_id bigint NOT NULL,
    trade_id text NOT NULL,
    client_order_id bigint,
    account_id text NOT NULL,
    counterparty_id text NOT NULL,
    exchange text NOT NULL,
    instrument_id text NOT NULL,
    side text NOT NULL,
    price numeric(20,6) DEFAULT 0 NOT NULL,
    qty integer DEFAULT 0 NOT NULL,
    source text DEFAULT 'EXTERNAL'::text NOT NULL,
    status text DEFAULT 'OPEN'::text NOT NULL,
    assigned_to_book_id uuid,
    assigned_by text,
    assigned_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: unassigned_trade_unassigned_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.unassigned_trade_unassigned_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: unassigned_trade_unassigned_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.unassigned_trade_unassigned_id_seq OWNED BY public.unassigned_trade.unassigned_id;


--
-- Name: user_account_permission; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.user_account_permission (
    user_id bigint NOT NULL,
    account_id text NOT NULL,
    role text NOT NULL,
    granted_by text DEFAULT 'system'::text NOT NULL,
    granted_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone,
    CONSTRAINT user_account_permission_role_check CHECK ((role = ANY (ARRAY['VIEWER'::text, 'TRADER'::text, 'ADMIN'::text])))
);


--
-- Name: users; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.users (
    id bigint NOT NULL,
    username text NOT NULL,
    password_hash text NOT NULL,
    role text DEFAULT 'viewer'::text NOT NULL,
    active boolean DEFAULT true NOT NULL,
    preferred_ors_id text,
    preferred_account_id text,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: users_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.users_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: users_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.users_id_seq OWNED BY public.users.id;


--
-- Name: venue_configs; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.venue_configs (
    id text NOT NULL,
    name text NOT NULL,
    venue_type text NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    front_address text DEFAULT ''::text NOT NULL,
    md_address text DEFAULT ''::text NOT NULL,
    broker_id text DEFAULT ''::text NOT NULL,
    investor_id text DEFAULT ''::text NOT NULL,
    sort_order integer DEFAULT 100 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT venue_configs_venue_type_check CHECK ((venue_type = ANY (ARRAY['SIM'::text, 'CTP'::text, 'REPLAY'::text])))
);


--
-- Name: indicator_value_history_default; Type: TABLE ATTACH; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_value_history ATTACH PARTITION public.indicator_value_history_default DEFAULT;


--
-- Name: account_snapshots id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_snapshots ALTER COLUMN id SET DEFAULT nextval('public.account_snapshots_id_seq'::regclass);


--
-- Name: aeron_consumer_failures id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.aeron_consumer_failures ALTER COLUMN id SET DEFAULT nextval('public.aeron_consumer_failures_id_seq'::regclass);


--
-- Name: agent_strategy_bindings binding_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.agent_strategy_bindings ALTER COLUMN binding_id SET DEFAULT nextval('public.agent_strategy_bindings_binding_id_seq'::regclass);


--
-- Name: audit_log id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log ALTER COLUMN id SET DEFAULT nextval('public.audit_log_id_seq'::regclass);


--
-- Name: broker_test_alerts id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.broker_test_alerts ALTER COLUMN id SET DEFAULT nextval('public.broker_test_alerts_id_seq'::regclass);


--
-- Name: broker_test_duplicate_orders id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.broker_test_duplicate_orders ALTER COLUMN id SET DEFAULT nextval('public.broker_test_duplicate_orders_id_seq'::regclass);


--
-- Name: change_approvals approval_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.change_approvals ALTER COLUMN approval_id SET DEFAULT nextval('public.change_approvals_approval_id_seq'::regclass);


--
-- Name: deployments id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.deployments ALTER COLUMN id SET DEFAULT nextval('public.deployments_id_seq'::regclass);


--
-- Name: indicator_archive_gap gap_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_archive_gap ALTER COLUMN gap_id SET DEFAULT nextval('public.indicator_archive_gap_gap_id_seq'::regclass);


--
-- Name: indicator_catalog_ack id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_catalog_ack ALTER COLUMN id SET DEFAULT nextval('public.indicator_catalog_ack_id_seq'::regclass);


--
-- Name: indicator_catalog_outbox id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_catalog_outbox ALTER COLUMN id SET DEFAULT nextval('public.indicator_catalog_outbox_id_seq'::regclass);


--
-- Name: indicator_history_partition_audit id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_history_partition_audit ALTER COLUMN id SET DEFAULT nextval('public.indicator_history_partition_audit_id_seq'::regclass);


--
-- Name: indicator_value_history id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_value_history ALTER COLUMN id SET DEFAULT nextval('public.indicator_value_history_id_seq'::regclass);


--
-- Name: ledger_entries id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ledger_entries ALTER COLUMN id SET DEFAULT nextval('public.ledger_entries_id_seq'::regclass);


--
-- Name: option_centre_adjustment_events id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustment_events ALTER COLUMN id SET DEFAULT nextval('public.option_centre_adjustment_events_id_seq'::regclass);


--
-- Name: option_centre_adjustments id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustments ALTER COLUMN id SET DEFAULT nextval('public.option_centre_adjustments_id_seq'::regclass);


--
-- Name: orders id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders ALTER COLUMN id SET DEFAULT nextval('public.orders_id_seq'::regclass);


--
-- Name: position_assignment assignment_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_assignment ALTER COLUMN assignment_id SET DEFAULT nextval('public.position_assignment_assignment_id_seq'::regclass);


--
-- Name: position_history id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_history ALTER COLUMN id SET DEFAULT nextval('public.position_history_id_seq'::regclass);


--
-- Name: reconciliation_runs id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reconciliation_runs ALTER COLUMN id SET DEFAULT nextval('public.reconciliation_runs_id_seq'::regclass);


--
-- Name: scheduled_job_runs run_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.scheduled_job_runs ALTER COLUMN run_id SET DEFAULT nextval('public.scheduled_job_runs_run_id_seq'::regclass);


--
-- Name: shadow_orders id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.shadow_orders ALTER COLUMN id SET DEFAULT nextval('public.shadow_orders_id_seq'::regclass);


--
-- Name: strategy_alerts alert_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_alerts ALTER COLUMN alert_id SET DEFAULT nextval('public.strategy_alerts_alert_id_seq'::regclass);


--
-- Name: strategy_deployment_history id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployment_history ALTER COLUMN id SET DEFAULT nextval('public.strategy_deployment_history_id_seq'::regclass);


--
-- Name: strategy_deployments deployment_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployments ALTER COLUMN deployment_id SET DEFAULT nextval('public.strategy_deployments_deployment_id_seq'::regclass);


--
-- Name: strategy_indicator_binding binding_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_indicator_binding ALTER COLUMN binding_id SET DEFAULT nextval('public.strategy_indicator_binding_binding_id_seq'::regclass);


--
-- Name: strategy_leg_control_history id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_leg_control_history ALTER COLUMN id SET DEFAULT nextval('public.strategy_leg_control_history_id_seq'::regclass);


--
-- Name: system_alerts id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.system_alerts ALTER COLUMN id SET DEFAULT nextval('public.system_alerts_id_seq'::regclass);


--
-- Name: trade_dlq dlq_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trade_dlq ALTER COLUMN dlq_id SET DEFAULT nextval('public.trade_dlq_dlq_id_seq'::regclass);


--
-- Name: unassigned_trade unassigned_id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.unassigned_trade ALTER COLUMN unassigned_id SET DEFAULT nextval('public.unassigned_trade_unassigned_id_seq'::regclass);


--
-- Name: users id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users ALTER COLUMN id SET DEFAULT nextval('public.users_id_seq'::regclass);


--
-- Name: account_daily_settlements account_daily_settlements_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_daily_settlements
    ADD CONSTRAINT account_daily_settlements_pkey PRIMARY KEY (account_id, trading_day);


--
-- Name: account_pnl_snapshot account_pnl_snapshot_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_pnl_snapshot
    ADD CONSTRAINT account_pnl_snapshot_pkey PRIMARY KEY (account_id, trading_day, as_of);


--
-- Name: account_risk_limits account_risk_limits_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_risk_limits
    ADD CONSTRAINT account_risk_limits_pkey PRIMARY KEY (account_id);


--
-- Name: account_snapshots account_snapshots_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_snapshots
    ADD CONSTRAINT account_snapshots_pkey PRIMARY KEY (id);


--
-- Name: accounts accounts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.accounts
    ADD CONSTRAINT accounts_pkey PRIMARY KEY (id);


--
-- Name: aeron_consumer_failures aeron_consumer_failures_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.aeron_consumer_failures
    ADD CONSTRAINT aeron_consumer_failures_pkey PRIMARY KEY (id);


--
-- Name: aeron_consumer_positions aeron_consumer_positions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.aeron_consumer_positions
    ADD CONSTRAINT aeron_consumer_positions_pkey PRIMARY KEY (consumer, stream_id);


--
-- Name: agent_strategy_bindings agent_strategy_bindings_agent_id_strategy_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.agent_strategy_bindings
    ADD CONSTRAINT agent_strategy_bindings_agent_id_strategy_id_key UNIQUE (agent_id, strategy_id);


--
-- Name: agent_strategy_bindings agent_strategy_bindings_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.agent_strategy_bindings
    ADD CONSTRAINT agent_strategy_bindings_pkey PRIMARY KEY (binding_id);


--
-- Name: agent_strategy_bindings agent_strategy_bindings_strategy_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.agent_strategy_bindings
    ADD CONSTRAINT agent_strategy_bindings_strategy_id_key UNIQUE (strategy_id);


--
-- Name: audit_log audit_log_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log
    ADD CONSTRAINT audit_log_pkey PRIMARY KEY (id);


--
-- Name: book_positions book_positions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.book_positions
    ADD CONSTRAINT book_positions_pkey PRIMARY KEY (book_id, account_id, exchange, instrument_id);


--
-- Name: books books_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.books
    ADD CONSTRAINT books_pkey PRIMARY KEY (book_id);


--
-- Name: broker_test_alerts broker_test_alerts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.broker_test_alerts
    ADD CONSTRAINT broker_test_alerts_pkey PRIMARY KEY (id);


--
-- Name: broker_test_duplicate_orders broker_test_duplicate_orders_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.broker_test_duplicate_orders
    ADD CONSTRAINT broker_test_duplicate_orders_pkey PRIMARY KEY (id);


--
-- Name: broker_test_rules broker_test_rules_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.broker_test_rules
    ADD CONSTRAINT broker_test_rules_pkey PRIMARY KEY (metric);


--
-- Name: carry_iv_samples carry_iv_samples_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.carry_iv_samples
    ADD CONSTRAINT carry_iv_samples_pkey PRIMARY KEY (strategy_id, expiry, trade_date);


--
-- Name: carry_param_drafts carry_param_drafts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.carry_param_drafts
    ADD CONSTRAINT carry_param_drafts_pkey PRIMARY KEY (strategy_id, expiry);


--
-- Name: carry_strategy_state carry_strategy_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.carry_strategy_state
    ADD CONSTRAINT carry_strategy_state_pkey PRIMARY KEY (strategy_id);


--
-- Name: carry_vol_bands carry_vol_bands_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.carry_vol_bands
    ADD CONSTRAINT carry_vol_bands_pkey PRIMARY KEY (product, expiry);


--
-- Name: change_approvals change_approvals_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.change_approvals
    ADD CONSTRAINT change_approvals_pkey PRIMARY KEY (approval_id);


--
-- Name: common_config_defaults common_config_defaults_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.common_config_defaults
    ADD CONSTRAINT common_config_defaults_pkey PRIMARY KEY (config_key);


--
-- Name: counterparty_exchange counterparty_exchange_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.counterparty_exchange
    ADD CONSTRAINT counterparty_exchange_pkey PRIMARY KEY (counterparty_id, exchange);


--
-- Name: ctp_order_snapshots ctp_order_snapshots_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ctp_order_snapshots
    ADD CONSTRAINT ctp_order_snapshots_pkey PRIMARY KEY (account_id, client_order_id);


--
-- Name: ctp_snapshot_state ctp_snapshot_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ctp_snapshot_state
    ADD CONSTRAINT ctp_snapshot_state_pkey PRIMARY KEY (account_id, kind);


--
-- Name: ctp_trade_baseline ctp_trade_baseline_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ctp_trade_baseline
    ADD CONSTRAINT ctp_trade_baseline_pkey PRIMARY KEY (account_id, trading_day, trade_id);


--
-- Name: ctp_trade_snapshots ctp_trade_snapshots_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ctp_trade_snapshots
    ADD CONSTRAINT ctp_trade_snapshots_pkey PRIMARY KEY (account_id, trading_day, trade_id);


--
-- Name: deployments deployments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.deployments
    ADD CONSTRAINT deployments_pkey PRIMARY KEY (id);


--
-- Name: indicator_archive_gap indicator_archive_gap_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_archive_gap
    ADD CONSTRAINT indicator_archive_gap_pkey PRIMARY KEY (gap_id);


--
-- Name: indicator_archive_ref indicator_archive_ref_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_archive_ref
    ADD CONSTRAINT indicator_archive_ref_pkey PRIMARY KEY (recording_id, ref_type, ref_id);


--
-- Name: indicator_archive_segment indicator_archive_segment_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_archive_segment
    ADD CONSTRAINT indicator_archive_segment_pkey PRIMARY KEY (stream_id, recording_id);


--
-- Name: indicator_catalog_ack indicator_catalog_ack_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_catalog_ack
    ADD CONSTRAINT indicator_catalog_ack_pkey PRIMARY KEY (id);


--
-- Name: indicator_catalog_outbox indicator_catalog_outbox_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_catalog_outbox
    ADD CONSTRAINT indicator_catalog_outbox_pkey PRIMARY KEY (id);


--
-- Name: indicator_catalog_state indicator_catalog_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_catalog_state
    ADD CONSTRAINT indicator_catalog_state_pkey PRIMARY KEY (counterparty_id);


--
-- Name: indicator_chain_binding indicator_chain_binding_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_chain_binding
    ADD CONSTRAINT indicator_chain_binding_pkey PRIMARY KEY (indicator_id, chain_snapshot_id, catalog_epoch, catalog_version);


--
-- Name: indicator_chain_snapshot indicator_chain_snapshot_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_chain_snapshot
    ADD CONSTRAINT indicator_chain_snapshot_pkey PRIMARY KEY (chain_snapshot_id);


--
-- Name: indicator_engine indicator_engine_counterparty_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_engine
    ADD CONSTRAINT indicator_engine_counterparty_id_key UNIQUE (counterparty_id);


--
-- Name: indicator_engine indicator_engine_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_engine
    ADD CONSTRAINT indicator_engine_pkey PRIMARY KEY (engine_id);


--
-- Name: indicator_history_partition_audit indicator_history_partition_audit_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_history_partition_audit
    ADD CONSTRAINT indicator_history_partition_audit_pkey PRIMARY KEY (id);


--
-- Name: indicator_latest indicator_latest_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_latest
    ADD CONSTRAINT indicator_latest_pkey PRIMARY KEY (indicator_id);


--
-- Name: indicator_lease indicator_lease_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_lease
    ADD CONSTRAINT indicator_lease_pkey PRIMARY KEY (counterparty_id);


--
-- Name: indicator_operator indicator_operator_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_operator
    ADD CONSTRAINT indicator_operator_pkey PRIMARY KEY (code, version);


--
-- Name: indicator indicator_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator
    ADD CONSTRAINT indicator_pkey PRIMARY KEY (indicator_id);


--
-- Name: indicator_value_history indicator_value_history_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_value_history
    ADD CONSTRAINT indicator_value_history_pkey PRIMARY KEY (id, event_as_of);


--
-- Name: indicator_value_history_default indicator_value_history_default_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_value_history_default
    ADD CONSTRAINT indicator_value_history_default_pkey PRIMARY KEY (id, event_as_of);


--
-- Name: indicator_value_history_seq indicator_value_history_seq_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_value_history_seq
    ADD CONSTRAINT indicator_value_history_seq_pkey PRIMARY KEY (indicator_id, producer_epoch, token_epoch, seq);


--
-- Name: indicator_warmup_artifact indicator_warmup_artifact_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_warmup_artifact
    ADD CONSTRAINT indicator_warmup_artifact_pkey PRIMARY KEY (indicator_id, operator_version, artifact_type, artifact_version);


--
-- Name: instrument_fees instrument_fees_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_fees
    ADD CONSTRAINT instrument_fees_pkey PRIMARY KEY (account_id, instrument_id);


--
-- Name: instrument_margins instrument_margins_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_margins
    ADD CONSTRAINT instrument_margins_pkey PRIMARY KEY (account_id, instrument_id, hedge_flag);


--
-- Name: instrument_settlement_prices instrument_settlement_prices_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_settlement_prices
    ADD CONSTRAINT instrument_settlement_prices_pkey PRIMARY KEY (instrument_id, trading_day);


--
-- Name: instrument_trading_sessions instrument_trading_sessions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_trading_sessions
    ADD CONSTRAINT instrument_trading_sessions_pkey PRIMARY KEY (instrument_id, session_type);


--
-- Name: instruments instruments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instruments
    ADD CONSTRAINT instruments_pkey PRIMARY KEY (id);


--
-- Name: ledger_entries ledger_entries_account_id_trade_id_entry_type_direction_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ledger_entries
    ADD CONSTRAINT ledger_entries_account_id_trade_id_entry_type_direction_key UNIQUE (account_id, trade_id, entry_type, direction);


--
-- Name: ledger_entries ledger_entries_account_trade_type_direction_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ledger_entries
    ADD CONSTRAINT ledger_entries_account_trade_type_direction_key UNIQUE (account_id, trade_id, entry_type, direction);


--
-- Name: ledger_entries ledger_entries_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ledger_entries
    ADD CONSTRAINT ledger_entries_pkey PRIMARY KEY (id);


--
-- Name: option_centre_adjustment_events option_centre_adjustment_even_chain_id_revision_stage_sourc_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustment_events
    ADD CONSTRAINT option_centre_adjustment_even_chain_id_revision_stage_sourc_key UNIQUE (chain_id, revision, stage, source);


--
-- Name: option_centre_adjustment_events option_centre_adjustment_events_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustment_events
    ADD CONSTRAINT option_centre_adjustment_events_pkey PRIMARY KEY (id);


--
-- Name: option_centre_adjustment_values option_centre_adjustment_values_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustment_values
    ADD CONSTRAINT option_centre_adjustment_values_pkey PRIMARY KEY (chain_id, revision, kind, strike);


--
-- Name: option_centre_adjustments option_centre_adjustments_chain_id_revision_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustments
    ADD CONSTRAINT option_centre_adjustments_chain_id_revision_key UNIQUE (chain_id, revision);


--
-- Name: option_centre_adjustments option_centre_adjustments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustments
    ADD CONSTRAINT option_centre_adjustments_pkey PRIMARY KEY (id);


--
-- Name: option_fill_iv option_fill_iv_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_fill_iv
    ADD CONSTRAINT option_fill_iv_pkey PRIMARY KEY (account_id, strategy_id, client_order_id, trade_id);


--
-- Name: option_panel_center_state option_panel_center_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_panel_center_state
    ADD CONSTRAINT option_panel_center_state_pkey PRIMARY KEY (chain_id);


--
-- Name: option_panel_state option_panel_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_panel_state
    ADD CONSTRAINT option_panel_state_pkey PRIMARY KEY (chain_id);


--
-- Name: order_id_blocks order_id_blocks_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.order_id_blocks
    ADD CONSTRAINT order_id_blocks_pkey PRIMARY KEY (singleton);


--
-- Name: orders orders_client_order_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_client_order_id_key UNIQUE (client_order_id);


--
-- Name: orders orders_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);


--
-- Name: ors_instances ors_instances_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ors_instances
    ADD CONSTRAINT ors_instances_pkey PRIMARY KEY (ors_id);


--
-- Name: pair_state pair_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pair_state
    ADD CONSTRAINT pair_state_pkey PRIMARY KEY (strategy_id);


--
-- Name: portfolio_snapshot portfolio_snapshot_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.portfolio_snapshot
    ADD CONSTRAINT portfolio_snapshot_pkey PRIMARY KEY (as_of);


--
-- Name: position_assignment position_assignment_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_assignment
    ADD CONSTRAINT position_assignment_pkey PRIMARY KEY (assignment_id);


--
-- Name: position_baselines position_baselines_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_baselines
    ADD CONSTRAINT position_baselines_pkey PRIMARY KEY (baseline_id);


--
-- Name: position_history position_history_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_history
    ADD CONSTRAINT position_history_pkey PRIMARY KEY (id);


--
-- Name: position_ledger position_ledger_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_ledger
    ADD CONSTRAINT position_ledger_pkey PRIMARY KEY (account_id, instrument_id);


--
-- Name: position_snapshot_item position_snapshot_item_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_snapshot_item
    ADD CONSTRAINT position_snapshot_item_pkey PRIMARY KEY (snapshot_id, instrument_id, exchange);


--
-- Name: position_snapshot position_snapshot_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_snapshot
    ADD CONSTRAINT position_snapshot_pkey PRIMARY KEY (snapshot_id);


--
-- Name: position_snapshot position_snapshot_run_id_scope_type_scope_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_snapshot
    ADD CONSTRAINT position_snapshot_run_id_scope_type_scope_id_key UNIQUE (run_id, scope_type, scope_id);


--
-- Name: position_snapshot_run position_snapshot_run_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_snapshot_run
    ADD CONSTRAINT position_snapshot_run_pkey PRIMARY KEY (run_id);


--
-- Name: position_snapshot_run position_snapshot_run_trading_day_session_type_run_key_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_snapshot_run
    ADD CONSTRAINT position_snapshot_run_trading_day_session_type_run_key_key UNIQUE (trading_day, session_type, run_key);


--
-- Name: positions positions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.positions
    ADD CONSTRAINT positions_pkey PRIMARY KEY (account_id, instrument_id);


--
-- Name: reconciliation_runs reconciliation_runs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reconciliation_runs
    ADD CONSTRAINT reconciliation_runs_pkey PRIMARY KEY (id);


--
-- Name: reconciliation_status reconciliation_status_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.reconciliation_status
    ADD CONSTRAINT reconciliation_status_pkey PRIMARY KEY (scope_type, scope_id);


--
-- Name: runtime_agents runtime_agents_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.runtime_agents
    ADD CONSTRAINT runtime_agents_pkey PRIMARY KEY (agent_id);


--
-- Name: runtime_instances runtime_instances_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.runtime_instances
    ADD CONSTRAINT runtime_instances_pkey PRIMARY KEY (instance_id);


--
-- Name: runtime_risk_reports runtime_risk_reports_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.runtime_risk_reports
    ADD CONSTRAINT runtime_risk_reports_pkey PRIMARY KEY (strategy_id);


--
-- Name: scheduled_job_runs scheduled_job_runs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.scheduled_job_runs
    ADD CONSTRAINT scheduled_job_runs_pkey PRIMARY KEY (run_id);


--
-- Name: scheduled_jobs scheduled_jobs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.scheduled_jobs
    ADD CONSTRAINT scheduled_jobs_pkey PRIMARY KEY (job_key);


--
-- Name: shadow_orders shadow_orders_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.shadow_orders
    ADD CONSTRAINT shadow_orders_pkey PRIMARY KEY (id);


--
-- Name: strategies strategies_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategies
    ADD CONSTRAINT strategies_pkey PRIMARY KEY (id);


--
-- Name: strategy_alerts strategy_alerts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_alerts
    ADD CONSTRAINT strategy_alerts_pkey PRIMARY KEY (alert_id);


--
-- Name: strategy_common_configs strategy_common_configs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_common_configs
    ADD CONSTRAINT strategy_common_configs_pkey PRIMARY KEY (strategy_id);


--
-- Name: strategy_daily_init_snapshot strategy_daily_init_snapshot_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_daily_init_snapshot
    ADD CONSTRAINT strategy_daily_init_snapshot_pkey PRIMARY KEY (snapshot_id);


--
-- Name: strategy_daily_init_snapshot strategy_daily_init_snapshot_run_id_strategy_id_strategy_ve_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_daily_init_snapshot
    ADD CONSTRAINT strategy_daily_init_snapshot_run_id_strategy_id_strategy_ve_key UNIQUE (run_id, strategy_id, strategy_version, deployment_id);


--
-- Name: strategy_daily_state strategy_daily_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_daily_state
    ADD CONSTRAINT strategy_daily_state_pkey PRIMARY KEY (strategy_id, trade_date);


--
-- Name: strategy_deployment_history strategy_deployment_history_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployment_history
    ADD CONSTRAINT strategy_deployment_history_pkey PRIMARY KEY (id);


--
-- Name: strategy_deployments strategy_deployments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployments
    ADD CONSTRAINT strategy_deployments_pkey PRIMARY KEY (deployment_id);


--
-- Name: strategy_indicator_binding strategy_indicator_binding_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_indicator_binding
    ADD CONSTRAINT strategy_indicator_binding_pkey PRIMARY KEY (binding_id);


--
-- Name: strategy_leg_control_history strategy_leg_control_history_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_leg_control_history
    ADD CONSTRAINT strategy_leg_control_history_pkey PRIMARY KEY (id);


--
-- Name: strategy_leg_control_history strategy_leg_control_history_strategy_id_revision_instrumen_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_leg_control_history
    ADD CONSTRAINT strategy_leg_control_history_strategy_id_revision_instrumen_key UNIQUE (strategy_id, revision, instrument_id);


--
-- Name: strategy_leg_control_state strategy_leg_control_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_leg_control_state
    ADD CONSTRAINT strategy_leg_control_state_pkey PRIMARY KEY (strategy_id);


--
-- Name: strategy_leg_controls strategy_leg_controls_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_leg_controls
    ADD CONSTRAINT strategy_leg_controls_pkey PRIMARY KEY (strategy_id, instrument_id);


--
-- Name: strategy_pair_configs strategy_pair_configs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_pair_configs
    ADD CONSTRAINT strategy_pair_configs_pkey PRIMARY KEY (strategy_id);


--
-- Name: strategy_pnl_snapshot strategy_pnl_snapshot_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_pnl_snapshot
    ADD CONSTRAINT strategy_pnl_snapshot_pkey PRIMARY KEY (strategy_id, as_of);


--
-- Name: strategy_positions strategy_positions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_positions
    ADD CONSTRAINT strategy_positions_pkey PRIMARY KEY (book_id, position_epoch, account_id, exchange, instrument_id);


--
-- Name: strategy_versions strategy_versions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_versions
    ADD CONSTRAINT strategy_versions_pkey PRIMARY KEY (strategy_id, version);


--
-- Name: system_alerts system_alerts_name_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.system_alerts
    ADD CONSTRAINT system_alerts_name_key UNIQUE (name);


--
-- Name: system_alerts system_alerts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.system_alerts
    ADD CONSTRAINT system_alerts_pkey PRIMARY KEY (id);


--
-- Name: system_state system_state_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.system_state
    ADD CONSTRAINT system_state_pkey PRIMARY KEY (key);


--
-- Name: trade_dlq trade_dlq_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trade_dlq
    ADD CONSTRAINT trade_dlq_pkey PRIMARY KEY (dlq_id);


--
-- Name: trade_dlq trade_dlq_trade_id_reason_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trade_dlq
    ADD CONSTRAINT trade_dlq_trade_id_reason_key UNIQUE (trade_id, reason);


--
-- Name: trades trades_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trades
    ADD CONSTRAINT trades_pkey PRIMARY KEY (account_id, trading_day, trade_id);


--
-- Name: trading_session_overrides trading_session_overrides_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trading_session_overrides
    ADD CONSTRAINT trading_session_overrides_pkey PRIMARY KEY (instrument_id, trade_date, session_type);


--
-- Name: unassigned_trade unassigned_trade_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.unassigned_trade
    ADD CONSTRAINT unassigned_trade_pkey PRIMARY KEY (unassigned_id);


--
-- Name: unassigned_trade unassigned_trade_trade_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.unassigned_trade
    ADD CONSTRAINT unassigned_trade_trade_id_key UNIQUE (trade_id);


--
-- Name: indicator_archive_gap uq_indicator_archive_gap; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_archive_gap
    ADD CONSTRAINT uq_indicator_archive_gap UNIQUE (stream_id, session_id, gap_start_position, gap_end_position);


--
-- Name: indicator_catalog_ack uq_indicator_catalog_ack; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_catalog_ack
    ADD CONSTRAINT uq_indicator_catalog_ack UNIQUE (engine_id, request_id);


--
-- Name: indicator uq_indicator_counterparty_display_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator
    ADD CONSTRAINT uq_indicator_counterparty_display_key UNIQUE (counterparty_id, display_key);


--
-- Name: indicator_engine uq_indicator_engine_replay_epoch; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_engine
    ADD CONSTRAINT uq_indicator_engine_replay_epoch UNIQUE (replay_stream_id, replay_epoch);


--
-- Name: indicator uq_indicator_spec_hash; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator
    ADD CONSTRAINT uq_indicator_spec_hash UNIQUE (spec_hash);


--
-- Name: user_account_permission user_account_permission_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_account_permission
    ADD CONSTRAINT user_account_permission_pkey PRIMARY KEY (user_id, account_id);


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);


--
-- Name: users users_username_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_username_key UNIQUE (username);


--
-- Name: venue_configs venue_configs_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.venue_configs
    ADD CONSTRAINT venue_configs_pkey PRIMARY KEY (id);


--
-- Name: idx_account_snapshots_account_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_account_snapshots_account_time ON public.account_snapshots USING btree (account_id, snapshot_at DESC);


--
-- Name: idx_aeron_consumer_failures_open; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_aeron_consumer_failures_open ON public.aeron_consumer_failures USING btree (event_type, event_key) WHERE (resolved_at IS NULL);


--
-- Name: idx_audit_created; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_audit_created ON public.audit_log USING btree (created_at);


--
-- Name: idx_books_strategy_display; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_books_strategy_display ON public.books USING btree (display_name) WHERE (book_type = 'STRATEGY'::text);


--
-- Name: idx_broker_test_duplicates_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_broker_test_duplicates_time ON public.broker_test_duplicate_orders USING btree (account_id, created_at);


--
-- Name: idx_ctp_order_snapshots_account; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ctp_order_snapshots_account ON public.ctp_order_snapshots USING btree (account_id, snapshot_at DESC);


--
-- Name: idx_ctp_trade_snapshots_account; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ctp_trade_snapshots_account ON public.ctp_trade_snapshots USING btree (account_id, trading_day, snapshot_at DESC);


--
-- Name: idx_indicator_archive_gap_open; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_archive_gap_open ON public.indicator_archive_gap USING btree (stream_id, status, detected_at);


--
-- Name: idx_indicator_archive_segment_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_archive_segment_active ON public.indicator_archive_segment USING btree (stream_id, status, start_ts);


--
-- Name: idx_indicator_catalog_ack_counterparty; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_catalog_ack_counterparty ON public.indicator_catalog_ack USING btree (counterparty_id, catalog_version DESC);


--
-- Name: idx_indicator_chain_binding_current; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_chain_binding_current ON public.indicator_chain_binding USING btree (indicator_id, effective_to);


--
-- Name: idx_indicator_chain_snapshot_lookup; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_chain_snapshot_lookup ON public.indicator_chain_snapshot USING btree (counterparty_id, exchange, underlying, as_of DESC);


--
-- Name: idx_indicator_counterparty_enabled; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_counterparty_enabled ON public.indicator USING btree (counterparty_id, enabled);


--
-- Name: idx_indicator_latest_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_latest_status ON public.indicator_latest USING btree (status, updated_at);


--
-- Name: idx_indicator_lease_expiry; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_lease_expiry ON public.indicator_lease USING btree (status, expires_at);


--
-- Name: idx_indicator_operator; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_operator ON public.indicator USING btree (operator_code, operator_version);


--
-- Name: idx_indicator_outbox_pending; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_outbox_pending ON public.indicator_catalog_outbox USING btree (counterparty_id, status, id) WHERE (status = ANY (ARRAY['PENDING'::text, 'FAILED'::text]));


--
-- Name: idx_indicator_value_history_lookup; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_indicator_value_history_lookup ON ONLY public.indicator_value_history USING btree (indicator_id, event_as_of DESC);


--
-- Name: idx_instrument_settlement_prices_day; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_instrument_settlement_prices_day ON public.instrument_settlement_prices USING btree (trading_day);


--
-- Name: idx_ledger_account_created; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ledger_account_created ON public.ledger_entries USING btree (account_id, created_at DESC);


--
-- Name: idx_orders_account; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_orders_account ON public.orders USING btree (account_id, created_at);


--
-- Name: idx_orders_book_strategy; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_orders_book_strategy ON public.orders USING btree (book_id, strategy_id, account_id);


--
-- Name: idx_orders_request_id_unique; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX idx_orders_request_id_unique ON public.orders USING btree (request_id) WHERE ((request_id IS NOT NULL) AND (request_id <> ''::text));


--
-- Name: idx_orders_trading_day; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_orders_trading_day ON public.orders USING btree (account_id, trading_day);


--
-- Name: idx_position_baseline_scope; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_position_baseline_scope ON public.position_baselines USING btree (scope_type, scope_id, instrument_id, effective_from DESC);


--
-- Name: idx_position_ledger_instrument; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_position_ledger_instrument ON public.position_ledger USING btree (instrument_id);


--
-- Name: idx_position_snapshot_run_day; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_position_snapshot_run_day ON public.position_snapshot_run USING btree (trading_day, session_type, created_at DESC);


--
-- Name: idx_position_snapshot_scope; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_position_snapshot_scope ON public.position_snapshot USING btree (scope_type, scope_id, as_of DESC);


--
-- Name: idx_reconciliation_runs_scope; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_reconciliation_runs_scope ON public.reconciliation_runs USING btree (scope_type, scope_id, created_at DESC);


--
-- Name: idx_runtime_risk_reports_account; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_runtime_risk_reports_account ON public.runtime_risk_reports USING btree (account_id, as_of DESC);


--
-- Name: idx_scheduled_job_runs_job; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_scheduled_job_runs_job ON public.scheduled_job_runs USING btree (job_key, started_at DESC);


--
-- Name: idx_session_override_date; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_session_override_date ON public.trading_session_overrides USING btree (trade_date, session_type);


--
-- Name: idx_strategy_alerts_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_strategy_alerts_status ON public.strategy_alerts USING btree (status, created_at DESC);


--
-- Name: idx_strategy_indicator_binding_indicator; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_strategy_indicator_binding_indicator ON public.strategy_indicator_binding USING btree (indicator_id);


--
-- Name: idx_strategy_pnl_snapshot_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_strategy_pnl_snapshot_time ON public.strategy_pnl_snapshot USING btree (strategy_id, as_of DESC);


--
-- Name: idx_strategy_positions_strategy; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_strategy_positions_strategy ON public.strategy_positions USING btree (strategy_id, instrument_id);


--
-- Name: idx_trade_dlq_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trade_dlq_status ON public.trade_dlq USING btree (status, created_at);


--
-- Name: idx_trades_book_strategy; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trades_book_strategy ON public.trades USING btree (book_id, strategy_id, account_id);


--
-- Name: idx_trades_trading_day; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_trades_trading_day ON public.trades USING btree (trading_day);


--
-- Name: idx_upsert_strategy_book; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_upsert_strategy_book ON public.books USING btree (account_id, book_type);


--
-- Name: uq_indicator_value_history_seq; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_indicator_value_history_seq ON ONLY public.indicator_value_history USING btree (indicator_id, producer_epoch, token_epoch, seq, event_as_of) WHERE (seq > 0);


--
-- Name: indicator_value_history_defau_indicator_id_producer_epoch_t_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX indicator_value_history_defau_indicator_id_producer_epoch_t_idx ON public.indicator_value_history_default USING btree (indicator_id, producer_epoch, token_epoch, seq, event_as_of) WHERE (seq > 0);


--
-- Name: indicator_value_history_default_indicator_id_event_as_of_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX indicator_value_history_default_indicator_id_event_as_of_idx ON public.indicator_value_history_default USING btree (indicator_id, event_as_of DESC);


--
-- Name: option_centre_adjustment_events_stage; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX option_centre_adjustment_events_stage ON public.option_centre_adjustment_events USING btree (stage, chain_id, revision);


--
-- Name: option_panel_state_received_at; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX option_panel_state_received_at ON public.option_panel_state USING btree (received_at DESC);


--
-- Name: strategy_leg_control_history_open; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX strategy_leg_control_history_open ON public.strategy_leg_control_history USING btree (submitted_at) WHERE ((applied_at IS NULL) AND (rejected_reason IS NULL) AND (timeout_at IS NULL));


--
-- Name: uq_account_single_ors; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_account_single_ors ON public.ors_instances USING btree (account_id);


--
-- Name: uq_accounts_counterparty_v1; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_accounts_counterparty_v1 ON public.accounts USING btree (venue_id);


--
-- Name: uq_agent_single_ors; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_agent_single_ors ON public.ors_instances USING btree (agent_id);


--
-- Name: uq_books_manual_account; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_books_manual_account ON public.books USING btree (account_id) WHERE (book_type = 'MANUAL'::text);


--
-- Name: uq_books_strategy; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_books_strategy ON public.books USING btree (display_name) WHERE (book_type = 'STRATEGY'::text);


--
-- Name: uq_books_unassigned_account; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_books_unassigned_account ON public.books USING btree (account_id) WHERE (book_type = 'UNASSIGNED'::text);


--
-- Name: uq_broker_test_alerts_open; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_broker_test_alerts_open ON public.broker_test_alerts USING btree (account_id, metric) WHERE (resolved_at IS NULL);


--
-- Name: uq_deployment_per_strategy_account; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_deployment_per_strategy_account ON public.strategy_deployments USING btree (strategy_id, account_id);


--
-- Name: uq_indicator_archive_segment_one_active; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_indicator_archive_segment_one_active ON public.indicator_archive_segment USING btree (stream_id) WHERE (status = 'ACTIVE'::text);


--
-- Name: uq_indicator_chain_binding_current; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_indicator_chain_binding_current ON public.indicator_chain_binding USING btree (indicator_id) WHERE (effective_to IS NULL);


--
-- Name: uq_indicator_engine_replay_session; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_indicator_engine_replay_session ON public.indicator_engine USING btree (replay_session_id) WHERE (replay_session_id <> ''::text);


--
-- Name: uq_indicator_engine_replay_stream_active; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_indicator_engine_replay_stream_active ON public.indicator_engine USING btree (replay_stream_id) WHERE (replay_state <> 'RECLAIMABLE'::text);


--
-- Name: uq_indicator_outbox_version; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_indicator_outbox_version ON public.indicator_catalog_outbox USING btree (counterparty_id, catalog_version);


--
-- Name: uq_strategy_active_deployment; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_strategy_active_deployment ON public.strategy_deployments USING btree (strategy_id) WHERE (status = 'ACTIVE'::text);


--
-- Name: uq_strategy_indicator_binding; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_strategy_indicator_binding ON public.strategy_indicator_binding USING btree (strategy_id, indicator_id, COALESCE(deployment_id, (0)::bigint));


--
-- Name: indicator_value_history_defau_indicator_id_producer_epoch_t_idx; Type: INDEX ATTACH; Schema: public; Owner: -
--

ALTER INDEX public.uq_indicator_value_history_seq ATTACH PARTITION public.indicator_value_history_defau_indicator_id_producer_epoch_t_idx;


--
-- Name: indicator_value_history_default_indicator_id_event_as_of_idx; Type: INDEX ATTACH; Schema: public; Owner: -
--

ALTER INDEX public.idx_indicator_value_history_lookup ATTACH PARTITION public.indicator_value_history_default_indicator_id_event_as_of_idx;


--
-- Name: indicator_value_history_default_pkey; Type: INDEX ATTACH; Schema: public; Owner: -
--

ALTER INDEX public.indicator_value_history_pkey ATTACH PARTITION public.indicator_value_history_default_pkey;


--
-- Name: audit_log trg_audit_append_only; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_audit_append_only BEFORE DELETE OR UPDATE ON public.audit_log FOR EACH ROW EXECUTE FUNCTION public.prevent_audit_mutation();


--
-- Name: audit_log trg_audit_hash_chain; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_audit_hash_chain BEFORE INSERT ON public.audit_log FOR EACH ROW EXECUTE FUNCTION public.audit_hash_chain();


--
-- Name: indicator_catalog_ack trg_indicator_catalog_ack_guard; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_indicator_catalog_ack_guard BEFORE UPDATE ON public.indicator_catalog_ack FOR EACH ROW EXECUTE FUNCTION public.indicator_catalog_ack_guard();


--
-- Name: ledger_entries trg_ledger_append_only; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_ledger_append_only BEFORE DELETE OR UPDATE ON public.ledger_entries FOR EACH ROW EXECUTE FUNCTION public.prevent_audit_mutation();


--
-- Name: account_daily_settlements account_daily_settlements_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_daily_settlements
    ADD CONSTRAINT account_daily_settlements_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: account_pnl_snapshot account_pnl_snapshot_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_pnl_snapshot
    ADD CONSTRAINT account_pnl_snapshot_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: account_risk_limits account_risk_limits_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.account_risk_limits
    ADD CONSTRAINT account_risk_limits_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: accounts accounts_venue_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.accounts
    ADD CONSTRAINT accounts_venue_id_fkey FOREIGN KEY (venue_id) REFERENCES public.venue_configs(id);


--
-- Name: agent_strategy_bindings agent_strategy_bindings_agent_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.agent_strategy_bindings
    ADD CONSTRAINT agent_strategy_bindings_agent_id_fkey FOREIGN KEY (agent_id) REFERENCES public.runtime_agents(agent_id);


--
-- Name: agent_strategy_bindings agent_strategy_bindings_ors_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.agent_strategy_bindings
    ADD CONSTRAINT agent_strategy_bindings_ors_id_fkey FOREIGN KEY (ors_id) REFERENCES public.ors_instances(ors_id);


--
-- Name: agent_strategy_bindings agent_strategy_bindings_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.agent_strategy_bindings
    ADD CONSTRAINT agent_strategy_bindings_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: book_positions book_positions_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.book_positions
    ADD CONSTRAINT book_positions_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: book_positions book_positions_book_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.book_positions
    ADD CONSTRAINT book_positions_book_id_fkey FOREIGN KEY (book_id) REFERENCES public.books(book_id);


--
-- Name: book_positions book_positions_counterparty_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.book_positions
    ADD CONSTRAINT book_positions_counterparty_id_fkey FOREIGN KEY (counterparty_id) REFERENCES public.venue_configs(id);


--
-- Name: book_positions book_positions_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.book_positions
    ADD CONSTRAINT book_positions_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: books books_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.books
    ADD CONSTRAINT books_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: books books_counterparty_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.books
    ADD CONSTRAINT books_counterparty_id_fkey FOREIGN KEY (counterparty_id) REFERENCES public.venue_configs(id);


--
-- Name: carry_iv_samples carry_iv_samples_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.carry_iv_samples
    ADD CONSTRAINT carry_iv_samples_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: carry_param_drafts carry_param_drafts_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.carry_param_drafts
    ADD CONSTRAINT carry_param_drafts_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: carry_strategy_state carry_strategy_state_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.carry_strategy_state
    ADD CONSTRAINT carry_strategy_state_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: counterparty_exchange counterparty_exchange_counterparty_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.counterparty_exchange
    ADD CONSTRAINT counterparty_exchange_counterparty_id_fkey FOREIGN KEY (counterparty_id) REFERENCES public.venue_configs(id);


--
-- Name: indicator fk_indicator_operator; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator
    ADD CONSTRAINT fk_indicator_operator FOREIGN KEY (operator_code, operator_version) REFERENCES public.indicator_operator(code, version) ON DELETE RESTRICT;


--
-- Name: indicator_catalog_ack indicator_catalog_ack_delta_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_catalog_ack
    ADD CONSTRAINT indicator_catalog_ack_delta_id_fkey FOREIGN KEY (delta_id) REFERENCES public.indicator_catalog_outbox(id) ON DELETE RESTRICT;


--
-- Name: indicator_chain_binding indicator_chain_binding_chain_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_chain_binding
    ADD CONSTRAINT indicator_chain_binding_chain_snapshot_id_fkey FOREIGN KEY (chain_snapshot_id) REFERENCES public.indicator_chain_snapshot(chain_snapshot_id) ON DELETE RESTRICT;


--
-- Name: indicator_chain_binding indicator_chain_binding_indicator_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_chain_binding
    ADD CONSTRAINT indicator_chain_binding_indicator_id_fkey FOREIGN KEY (indicator_id) REFERENCES public.indicator(indicator_id) ON DELETE RESTRICT;


--
-- Name: indicator_latest indicator_latest_indicator_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_latest
    ADD CONSTRAINT indicator_latest_indicator_id_fkey FOREIGN KEY (indicator_id) REFERENCES public.indicator(indicator_id) ON DELETE RESTRICT;


--
-- Name: indicator_value_history indicator_value_history_indicator_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE public.indicator_value_history
    ADD CONSTRAINT indicator_value_history_indicator_id_fkey FOREIGN KEY (indicator_id) REFERENCES public.indicator(indicator_id) ON DELETE RESTRICT;


--
-- Name: indicator_warmup_artifact indicator_warmup_artifact_indicator_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.indicator_warmup_artifact
    ADD CONSTRAINT indicator_warmup_artifact_indicator_id_fkey FOREIGN KEY (indicator_id) REFERENCES public.indicator(indicator_id) ON DELETE RESTRICT;


--
-- Name: instrument_fees instrument_fees_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_fees
    ADD CONSTRAINT instrument_fees_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: instrument_fees instrument_fees_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_fees
    ADD CONSTRAINT instrument_fees_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: instrument_margins instrument_margins_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_margins
    ADD CONSTRAINT instrument_margins_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: instrument_margins instrument_margins_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_margins
    ADD CONSTRAINT instrument_margins_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: instrument_trading_sessions instrument_trading_sessions_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.instrument_trading_sessions
    ADD CONSTRAINT instrument_trading_sessions_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: ledger_entries ledger_entries_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ledger_entries
    ADD CONSTRAINT ledger_entries_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: option_centre_adjustment_events option_centre_adjustment_events_chain_id_revision_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustment_events
    ADD CONSTRAINT option_centre_adjustment_events_chain_id_revision_fkey FOREIGN KEY (chain_id, revision) REFERENCES public.option_centre_adjustments(chain_id, revision) ON DELETE CASCADE;


--
-- Name: option_centre_adjustment_values option_centre_adjustment_values_chain_id_revision_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.option_centre_adjustment_values
    ADD CONSTRAINT option_centre_adjustment_values_chain_id_revision_fkey FOREIGN KEY (chain_id, revision) REFERENCES public.option_centre_adjustments(chain_id, revision) ON DELETE CASCADE;


--
-- Name: orders orders_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: orders orders_book_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_book_id_fkey FOREIGN KEY (book_id) REFERENCES public.books(book_id);


--
-- Name: orders orders_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: orders orders_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.orders
    ADD CONSTRAINT orders_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: ors_instances ors_instances_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ors_instances
    ADD CONSTRAINT ors_instances_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: ors_instances ors_instances_agent_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ors_instances
    ADD CONSTRAINT ors_instances_agent_id_fkey FOREIGN KEY (agent_id) REFERENCES public.runtime_agents(agent_id);


--
-- Name: ors_instances ors_instances_venue_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ors_instances
    ADD CONSTRAINT ors_instances_venue_id_fkey FOREIGN KEY (venue_id) REFERENCES public.venue_configs(id);


--
-- Name: pair_state pair_state_ors_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pair_state
    ADD CONSTRAINT pair_state_ors_id_fkey FOREIGN KEY (ors_id) REFERENCES public.ors_instances(ors_id);


--
-- Name: pair_state pair_state_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.pair_state
    ADD CONSTRAINT pair_state_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: position_assignment position_assignment_to_book_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_assignment
    ADD CONSTRAINT position_assignment_to_book_id_fkey FOREIGN KEY (to_book_id) REFERENCES public.books(book_id);


--
-- Name: position_baselines position_baselines_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_baselines
    ADD CONSTRAINT position_baselines_snapshot_id_fkey FOREIGN KEY (snapshot_id) REFERENCES public.position_snapshot(snapshot_id);


--
-- Name: position_snapshot_item position_snapshot_item_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_snapshot_item
    ADD CONSTRAINT position_snapshot_item_snapshot_id_fkey FOREIGN KEY (snapshot_id) REFERENCES public.position_snapshot(snapshot_id);


--
-- Name: position_snapshot position_snapshot_run_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.position_snapshot
    ADD CONSTRAINT position_snapshot_run_id_fkey FOREIGN KEY (run_id) REFERENCES public.position_snapshot_run(run_id);


--
-- Name: positions positions_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.positions
    ADD CONSTRAINT positions_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: positions positions_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.positions
    ADD CONSTRAINT positions_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: runtime_risk_reports runtime_risk_reports_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.runtime_risk_reports
    ADD CONSTRAINT runtime_risk_reports_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id) ON DELETE CASCADE;


--
-- Name: scheduled_job_runs scheduled_job_runs_job_key_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.scheduled_job_runs
    ADD CONSTRAINT scheduled_job_runs_job_key_fkey FOREIGN KEY (job_key) REFERENCES public.scheduled_jobs(job_key) ON DELETE CASCADE;


--
-- Name: strategies strategies_parent_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategies
    ADD CONSTRAINT strategies_parent_strategy_id_fkey FOREIGN KEY (parent_strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_alerts strategy_alerts_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_alerts
    ADD CONSTRAINT strategy_alerts_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: strategy_alerts strategy_alerts_ors_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_alerts
    ADD CONSTRAINT strategy_alerts_ors_id_fkey FOREIGN KEY (ors_id) REFERENCES public.ors_instances(ors_id);


--
-- Name: strategy_alerts strategy_alerts_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_alerts
    ADD CONSTRAINT strategy_alerts_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_common_configs strategy_common_configs_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_common_configs
    ADD CONSTRAINT strategy_common_configs_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_daily_init_snapshot strategy_daily_init_snapshot_run_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_daily_init_snapshot
    ADD CONSTRAINT strategy_daily_init_snapshot_run_id_fkey FOREIGN KEY (run_id) REFERENCES public.position_snapshot_run(run_id);


--
-- Name: strategy_daily_state strategy_daily_state_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_daily_state
    ADD CONSTRAINT strategy_daily_state_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_deployment_history strategy_deployment_history_deployment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployment_history
    ADD CONSTRAINT strategy_deployment_history_deployment_id_fkey FOREIGN KEY (deployment_id) REFERENCES public.strategy_deployments(deployment_id);


--
-- Name: strategy_deployments strategy_deployments_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployments
    ADD CONSTRAINT strategy_deployments_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: strategy_deployments strategy_deployments_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployments
    ADD CONSTRAINT strategy_deployments_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_deployments strategy_deployments_target_agent_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployments
    ADD CONSTRAINT strategy_deployments_target_agent_id_fkey FOREIGN KEY (target_agent_id) REFERENCES public.runtime_agents(agent_id);


--
-- Name: strategy_deployments strategy_deployments_target_ors_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_deployments
    ADD CONSTRAINT strategy_deployments_target_ors_id_fkey FOREIGN KEY (target_ors_id) REFERENCES public.ors_instances(ors_id);


--
-- Name: strategy_indicator_binding strategy_indicator_binding_indicator_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_indicator_binding
    ADD CONSTRAINT strategy_indicator_binding_indicator_id_fkey FOREIGN KEY (indicator_id) REFERENCES public.indicator(indicator_id) ON DELETE RESTRICT;


--
-- Name: strategy_indicator_binding strategy_indicator_binding_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_indicator_binding
    ADD CONSTRAINT strategy_indicator_binding_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id) ON DELETE CASCADE;


--
-- Name: strategy_leg_control_history strategy_leg_control_history_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_leg_control_history
    ADD CONSTRAINT strategy_leg_control_history_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_leg_control_state strategy_leg_control_state_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_leg_control_state
    ADD CONSTRAINT strategy_leg_control_state_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_leg_controls strategy_leg_controls_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_leg_controls
    ADD CONSTRAINT strategy_leg_controls_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_pair_configs strategy_pair_configs_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_pair_configs
    ADD CONSTRAINT strategy_pair_configs_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_pnl_snapshot strategy_pnl_snapshot_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_pnl_snapshot
    ADD CONSTRAINT strategy_pnl_snapshot_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id) ON DELETE CASCADE;


--
-- Name: strategy_positions strategy_positions_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_positions
    ADD CONSTRAINT strategy_positions_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: strategy_positions strategy_positions_book_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_positions
    ADD CONSTRAINT strategy_positions_book_id_fkey FOREIGN KEY (book_id) REFERENCES public.books(book_id);


--
-- Name: strategy_positions strategy_positions_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_positions
    ADD CONSTRAINT strategy_positions_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: strategy_positions strategy_positions_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_positions
    ADD CONSTRAINT strategy_positions_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: strategy_versions strategy_versions_strategy_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.strategy_versions
    ADD CONSTRAINT strategy_versions_strategy_id_fkey FOREIGN KEY (strategy_id) REFERENCES public.strategies(id);


--
-- Name: trades trades_book_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trades
    ADD CONSTRAINT trades_book_id_fkey FOREIGN KEY (book_id) REFERENCES public.books(book_id);


--
-- Name: trading_session_overrides trading_session_overrides_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.trading_session_overrides
    ADD CONSTRAINT trading_session_overrides_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: unassigned_trade unassigned_trade_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.unassigned_trade
    ADD CONSTRAINT unassigned_trade_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: unassigned_trade unassigned_trade_assigned_to_book_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.unassigned_trade
    ADD CONSTRAINT unassigned_trade_assigned_to_book_id_fkey FOREIGN KEY (assigned_to_book_id) REFERENCES public.books(book_id);


--
-- Name: unassigned_trade unassigned_trade_counterparty_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.unassigned_trade
    ADD CONSTRAINT unassigned_trade_counterparty_id_fkey FOREIGN KEY (counterparty_id) REFERENCES public.venue_configs(id);


--
-- Name: unassigned_trade unassigned_trade_instrument_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.unassigned_trade
    ADD CONSTRAINT unassigned_trade_instrument_id_fkey FOREIGN KEY (instrument_id) REFERENCES public.instruments(id);


--
-- Name: user_account_permission user_account_permission_account_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_account_permission
    ADD CONSTRAINT user_account_permission_account_id_fkey FOREIGN KEY (account_id) REFERENCES public.accounts(id);


--
-- Name: user_account_permission user_account_permission_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_account_permission
    ADD CONSTRAINT user_account_permission_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id);


--
-- PostgreSQL database dump complete
--


