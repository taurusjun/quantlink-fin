-- A: the version row is the single source of truth for what a deployment runs.
-- Older rows were written as partial patches; make every row a full snapshot by
-- merging the strategy's base config underneath it (version wins on conflicts).
UPDATE strategy_versions v
SET config_json = s.config_json || v.config_json
FROM strategies s
WHERE s.id = v.strategy_id;

-- Reconcile current_version for strategies that never got one.
UPDATE strategies s
SET current_version = latest.version
FROM (
    SELECT DISTINCT ON (strategy_id) strategy_id, version
    FROM strategy_versions
    ORDER BY strategy_id, created_at DESC
) latest
WHERE latest.strategy_id = s.id
  AND (s.current_version IS NULL OR s.current_version = '');
