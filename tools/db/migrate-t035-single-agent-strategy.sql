-- T035: one strategy may be bound to only one RuntimeAgent.
BEGIN;

DELETE FROM agent_strategy_bindings duplicate
USING agent_strategy_bindings keep
WHERE duplicate.strategy_id = keep.strategy_id
  AND duplicate.binding_id > keep.binding_id;

CREATE UNIQUE INDEX IF NOT EXISTS uq_agent_strategy_bindings_strategy
    ON agent_strategy_bindings(strategy_id);

COMMIT;
