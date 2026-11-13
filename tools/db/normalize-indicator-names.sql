-- Counterparty is already part of the catalog scope; display names should not repeat it.
UPDATE indicator
SET display_name = operator_code
    || COALESCE(NULLIF(params_json->>'period', ''), '')
    || ' ' || COALESCE(NULLIF(spec_json->>'instrumentId', ''), '')
WHERE operator_code = 'EMA';
