-- T-060 read-only diagnostics. Run after migrate-t060-venue-identity.sql.
\echo '== ORS inventory =='
SELECT ors_id, venue_id, account_id, adapter_kind, status,
       md_channel, md_stream,
       order_channel, order_stream,
       cancel_channel, cancel_stream,
       update_channel, update_stream,
       trade_channel, trade_stream,
       position_channel, position_stream,
       account_stream, order_snapshot_stream, trade_snapshot_stream
FROM ors_instances
ORDER BY ors_id;

\echo '== venue/account mismatches (must be 0 rows) =='
SELECT o.ors_id, o.venue_id AS ors_venue, a.venue_id AS account_venue
FROM ors_instances o
JOIN accounts a ON a.id = o.account_id
WHERE o.venue_id <> a.venue_id;

\echo '== execution writer conflicts (must be 0 rows) =='
SELECT 'order' AS role, order_channel AS channel, order_stream AS stream, count(*) AS writers
FROM ors_instances WHERE status IN ('RUNNING', 'STARTING')
GROUP BY 1,2,3 HAVING count(*) > 1
UNION ALL
SELECT 'cancel', cancel_channel, cancel_stream, count(*)
FROM ors_instances WHERE status IN ('RUNNING', 'STARTING')
GROUP BY 1,2,3 HAVING count(*) > 1
UNION ALL
SELECT 'update', update_channel, update_stream, count(*)
FROM ors_instances WHERE status IN ('RUNNING', 'STARTING')
GROUP BY 1,2,3 HAVING count(*) > 1
UNION ALL
SELECT 'trade', trade_channel, trade_stream, count(*)
FROM ors_instances WHERE status IN ('RUNNING', 'STARTING')
GROUP BY 1,2,3 HAVING count(*) > 1;

\echo '== md writer conflicts (must be 0 rows) =='
SELECT md_channel, md_stream, count(*) AS writers
FROM ors_instances WHERE status IN ('RUNNING', 'STARTING') AND md_stream IS NOT NULL
GROUP BY 1,2 HAVING count(*) > 1;

\echo '== running ORS without position feed (review; SimVenue must be 2014) =='
SELECT ors_id, adapter_kind, position_stream
FROM ors_instances WHERE status IN ('RUNNING', 'STARTING') AND position_stream = 0;

\echo '== position writer conflicts (must be 0 rows after split) =='
SELECT position_channel, position_stream, count(*) AS writers
FROM ors_instances
WHERE status IN ('RUNNING', 'STARTING') AND position_stream > 0
GROUP BY 1,2 HAVING count(*) > 1;
