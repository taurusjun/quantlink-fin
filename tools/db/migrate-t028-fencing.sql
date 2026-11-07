-- Fencing tokens must never collide with seeded historical values (0/1/2).
-- Existing databases may have created the sequence before START 1000 took
-- effect, so move it forward without moving a future sequence backwards.
SELECT setval('fencing_token_seq',
    GREATEST(999, (SELECT last_value FROM fencing_token_seq)),
    true);
