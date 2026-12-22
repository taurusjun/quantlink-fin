-- T-069 audit_log hash trigger: accept quotes, newlines and backslashes in payload_json.
-- Shadow DB migration. Safe to re-run. Review before production.
--
-- The trigger cast the hashed text with ::bytea, which reads backslashes as escape sequences.
-- JSON writes a quote as \" and a newline as \n, so any audited request whose text held one
-- (a centre adjustment's or a leg control's reason) failed with "invalid input syntax for type
-- bytea" and answered 500. convert_to hashes the text as it is. The hash of a payload without
-- backslashes is unchanged.

BEGIN;

CREATE OR REPLACE FUNCTION audit_hash_chain()
RETURNS trigger AS $audit_hash$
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
$audit_hash$ LANGUAGE plpgsql;

COMMIT;
