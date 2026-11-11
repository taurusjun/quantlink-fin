-- Bug 2: forked strategies kept the source strategy's indicator ids in
-- config_json, so the copy displayed indicators produced by another strategy
-- (possibly on another Agent/venue). Point them at the ids that the fork
-- actually cloned for this strategy, and drop ids that have no owned definition.
DO $$
DECLARE
    r record;
BEGIN
    CREATE TEMP TABLE _indicator_remap (
        strategy_id text NOT NULL,
        old_id text NOT NULL,
        new_id text NOT NULL
    ) ON COMMIT DROP;

    INSERT INTO _indicator_remap (strategy_id, old_id, new_id) VALUES
        ('STRAT-PAIR-EDITED-MW9C01BR-FXII8',
         'PAIR-SIMVENUE-MW9C01BR-PAIR_HEDGE_LATENCY',
         'STRAT-PAIR-EDITED-MW9C01BR-FXII8-pair_hedge_latency-1'),
        ('STRAT-PAIR-EDITED-MW9C01BR-FXII8',
         'PAIR-SIMVENUE-MW9C01BR-PAIR_SPREAD',
         'STRAT-PAIR-EDITED-MW9C01BR-FXII8-pair_spread-2'),
        ('STRAT-PAIR-EDITED-MW9C01BR-FXII8',
         'PAIR-SIMVENUE-MW9C01BR-PAIR_ZSCORE',
         'STRAT-PAIR-EDITED-MW9C01BR-FXII8-pair_zscore-3'),
        ('STRAT-SIMNOW-PAIR-VEDO8', 'delta_pf',
         'STRAT-SIMNOW-PAIR-VEDO8-delta-1'),
        ('STRAT-SIMNOW-PAIR-VEDO8', 'fut_ema_au',
         'STRAT-SIMNOW-PAIR-VEDO8-ema-2'),
        ('STRAT-SIMNOW-PAIR-VEDO8', 'iv_atm_au',
         'STRAT-SIMNOW-PAIR-VEDO8-opt_atm_iv-3'),
        ('STRAT-SIMNOW-PAIR2-VFKM4', 'delta_pf',
         'STRAT-SIMNOW-PAIR2-VFKM4-delta-1'),
        ('STRAT-SIMNOW-PAIR2-VFKM4', 'fut_ema_au',
         'STRAT-SIMNOW-PAIR2-VFKM4-ema-2'),
        ('STRAT-SIMNOW-PAIR2-VFKM4', 'iv_atm_au',
         'STRAT-SIMNOW-PAIR2-VFKM4-opt_atm_iv-3');

    FOR r IN SELECT DISTINCT strategy_id FROM _indicator_remap LOOP
        UPDATE strategies s
           SET config_json = jsonb_set(s.config_json, '{indicators}', (
                 SELECT coalesce(jsonb_agg(to_jsonb(x.resolved) ORDER BY x.ord), '[]'::jsonb)
                 FROM (
                     SELECT coalesce(m.new_id, e.ind) AS resolved, e.ord
                     FROM jsonb_array_elements_text(s.config_json->'indicators')
                          WITH ORDINALITY AS e(ind, ord)
                     LEFT JOIN _indicator_remap m
                            ON m.old_id = e.ind AND m.strategy_id = s.id
                 ) x
                 WHERE EXISTS (
                     SELECT 1 FROM indicator_defs d
                     WHERE d.id = x.resolved AND d.strategy_id = s.id
                 )
               ))
         WHERE s.id = r.strategy_id
           AND jsonb_typeof(s.config_json->'indicators') = 'array';

        UPDATE strategy_versions v
           SET config_json = jsonb_set(v.config_json, '{indicators}', (
                 SELECT coalesce(jsonb_agg(to_jsonb(x.resolved) ORDER BY x.ord), '[]'::jsonb)
                 FROM (
                     SELECT coalesce(m.new_id, e.ind) AS resolved, e.ord
                     FROM jsonb_array_elements_text(v.config_json->'indicators')
                          WITH ORDINALITY AS e(ind, ord)
                     LEFT JOIN _indicator_remap m
                            ON m.old_id = e.ind AND m.strategy_id = v.strategy_id
                 ) x
                 WHERE EXISTS (
                     SELECT 1 FROM indicator_defs d
                     WHERE d.id = x.resolved AND d.strategy_id = v.strategy_id
                 )
               ))
         WHERE v.strategy_id = r.strategy_id
           AND jsonb_typeof(v.config_json->'indicators') = 'array';
    END LOOP;
END $$;
