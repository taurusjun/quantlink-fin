-- Paper trading of the vol_reversion strategy on pc117: the strategy, its config,
-- and its deployment on the SimVenue account (docs/runbooks/volrev-paper-pc117.md).
--
-- Usage (psql):
--   psql ... -v chains=ag2702,au2702,al2702 -f tools/db/seed-pc117-volrev-paper.sql
--
-- chains: the futures contracts of the option chains to trade, the nearest month
-- of each product the panel shows. Each needs its instruments rows first:
-- tools/db/seed-option-tick.sql, then every listed option with
-- tools/db/seed-chain-options.sql (the strategy's local risk sends only those).
-- Run it again at a month roll with the new months: the config is replaced, the
-- strategy needs a restart to pick up chains.
--
-- Venue, account, agent and ORS are the SimVenue ones (AGENTS.md):
--   SIMVENUE / SIMVENUE-001 / agent-simvenue-01 / ors-simvenue-001.
-- pc117 runs no runtime agent: SimVenue and the strategy are started by
-- deploy/option-panel-session.ps1 -Paper. The SIM ORS row is marked RUNNING here
-- because the control plane records orders only for an account whose ORS row is
-- RUNNING, and only an agent's heartbeat would set it (SIM rows are exempt from
-- the agent-offline sweep).
--
-- The last statement prints the deployment id: put it in panel.env as
-- QF_VOLREV_DEPLOYMENT_ID.
\set ON_ERROR_STOP on

BEGIN;

INSERT INTO venue_configs (id, name, venue_type, broker_id, investor_id, sort_order)
VALUES ('SIMVENUE', 'SimVenue 模拟柜台', 'SIM', '', '', 10)
ON CONFLICT (id) DO NOTHING;

INSERT INTO runtime_agents (agent_id, display_name, hostname, endpoint, status)
VALUES ('agent-simvenue-01', 'SimVenue Agent', 'pc117', '', 'REGISTERED')
ON CONFLICT (agent_id) DO NOTHING;

INSERT INTO accounts (id, name, broker, balance, available, margin, account_type, venue_id)
VALUES ('SIMVENUE-001', 'SimVenue 模拟账户', 'SIMVENUE', 10000000, 10000000, 0, 'TRADING', 'SIMVENUE')
ON CONFLICT (id) DO NOTHING;

-- the runner refuses every opening order of an account without limits; these leave room for
-- the strategy's own caps (20 option lots in all) and the futures hedges of three chains
INSERT INTO account_risk_limits (account_id, max_open_orders, max_traded_qty, max_gross_position)
VALUES ('SIMVENUE-001', 50, 5000, 500)
ON CONFLICT (account_id) DO NOTHING;

INSERT INTO ors_instances
    (ors_id, agent_id, venue_id, account_id, adapter_kind, process_key, status, fencing_token,
     order_stream, cancel_stream, update_stream, trade_stream, md_stream, position_stream,
     account_stream, order_snapshot_stream, trade_snapshot_stream, config_hash)
VALUES ('ors-simvenue-001', 'agent-simvenue-01', 'SIMVENUE', 'SIMVENUE-001', 'SIM',
        'pc117:sim-venue-paper', 'RUNNING', 0, 3140, 3141, 3142, 3143, 1001, 2014, 2018, 0, 0,
        'pc117:sim-venue-paper')
ON CONFLICT (ors_id) DO UPDATE SET status = 'RUNNING', error = '', updated_at = now();

-- the config: research parameters (docs/architecture/32), WARMING centre allowed while paper trading
CREATE TEMP TABLE volrev_paper_config ON COMMIT DROP AS
SELECT jsonb_build_object('volReversion', jsonb_build_object(
           'chains', (SELECT jsonb_agg(jsonb_build_object('underlying', c, 'mode', 'ACTIVE') ORDER BY ord)
                      FROM unnest(string_to_array(regexp_replace(lower(:'chains'), '\s', '', 'g'), ','))
                           WITH ORDINALITY AS t(c, ord)
                      WHERE c <> ''),
           'minExcess', 0.005, 'rearmFrac', 0.8, 'spreadMult', 1.5, 'exitFrac', 0.0,
           'checkEverySec', 30, 'sampleMs', 1000, 'warmupTicks', 30,
           'minK', 0.8, 'maxK', 1.2, 'minIv', 0.01, 'maxIv', 3.0, 'maxSpreadRel', 0.25,
           'poolPct', 0.10, 'lotQty', 1, 'maxLotsPerContract', 1, 'maxLotsTotal', 20,
           'noOpenDays', 2, 'maxQuoteAgeSec', 300, 'hsNeighborhood', 0.10,
           'hedgeThreshold', 0.8, 'requireWarmCenter', false, 'maxLoss', 0,
           'phaseStartDelaySec', 60)) AS config;

DO $$
DECLARE
    bad text;
BEGIN
    IF (SELECT config #> '{volReversion,chains}' FROM volrev_paper_config) IS NULL THEN
        RAISE EXCEPTION 'chains is empty: -v chains=ag2702,au2702,al2702';
    END IF;
    SELECT string_agg(c ->> 'underlying', ', ') INTO bad
    FROM volrev_paper_config, jsonb_array_elements(config #> '{volReversion,chains}') AS c
    WHERE NOT EXISTS (SELECT 1 FROM instruments i
                      WHERE i.id = c ->> 'underlying' AND i.instrument_type = 'FUTURE' AND i.multiplier > 0)
       OR NOT EXISTS (SELECT 1 FROM instruments i
                      WHERE lower(i.underlying_id) = c ->> 'underlying' AND i.instrument_type = 'OPTION'
                        AND i.tick_size > 0);
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'no futures row or no option tick for %: run tools/db/seed-option-tick.sql first', bad;
    END IF;
END $$;

INSERT INTO strategies (id, name, strategy_type, status, version, config_json,
                        bound_agent_id, bound_counterparty_id, bound_account_id, bound_ors_id,
                        deployment_status, current_version)
SELECT 'VOLREV-PC117', '波动率曲面回归 · pc117 模拟', 'vol_reversion', 'ACTIVE', 'paper-v1', config,
       'agent-simvenue-01', 'SIMVENUE', 'SIMVENUE-001', 'ors-simvenue-001', 'BOUND', 'paper-v1'
FROM volrev_paper_config
ON CONFLICT (id) DO UPDATE SET config_json = EXCLUDED.config_json;

INSERT INTO strategy_versions (strategy_id, version, config_json, created_by, change_note)
SELECT 'VOLREV-PC117', 'paper-v1', config, 'seed-pc117-volrev-paper', 'pc117 paper trading'
FROM volrev_paper_config
ON CONFLICT (strategy_id, version) DO UPDATE SET config_json = EXCLUDED.config_json;

-- the control plane books each strategy order to the strategy's book; without one it cannot
-- record the order and its fills stay unassigned
INSERT INTO books (book_id, book_type, account_id, counterparty_id, display_name)
VALUES (md5('VOLREV-PC117')::uuid, 'STRATEGY', 'SIMVENUE-001', 'SIMVENUE', 'VOLREV-PC117')
ON CONFLICT DO NOTHING;

INSERT INTO agent_strategy_bindings (agent_id, ors_id, strategy_id, strategy_version, status, process_key)
VALUES ('agent-simvenue-01', 'ors-simvenue-001', 'VOLREV-PC117', 'paper-v1', 'ACTIVE', 'pc117:volrev-paper')
ON CONFLICT (strategy_id) DO NOTHING;

INSERT INTO strategy_deployments (strategy_id, strategy_version, target_agent_id, account_id, target_ors_id,
                                  desired_state, actual_state, status, requested_by)
SELECT 'VOLREV-PC117', 'paper-v1', 'agent-simvenue-01', 'SIMVENUE-001', 'ors-simvenue-001',
       'RUNNING', 'STOPPED', 'ACTIVE', 'seed-pc117-volrev-paper'
WHERE NOT EXISTS (SELECT 1 FROM strategy_deployments
                  WHERE strategy_id = 'VOLREV-PC117' AND target_ors_id = 'ors-simvenue-001');

COMMIT;

SELECT d.deployment_id AS "QF_VOLREV_DEPLOYMENT_ID", d.status,
       v.config_json #> '{volReversion,chains}' AS chains
FROM strategy_deployments d
JOIN strategy_versions v ON v.strategy_id = d.strategy_id AND v.version = d.strategy_version
WHERE d.strategy_id = 'VOLREV-PC117' AND d.target_ors_id = 'ors-simvenue-001'
ORDER BY d.deployment_id DESC LIMIT 1;
