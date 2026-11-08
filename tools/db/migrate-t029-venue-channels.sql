-- T-029: per-venue Aeron channels
ALTER TABLE ors_instances ADD COLUMN IF NOT EXISTS order_channel TEXT NOT NULL DEFAULT 'aeron:ipc';
ALTER TABLE ors_instances ADD COLUMN IF NOT EXISTS cancel_channel TEXT NOT NULL DEFAULT 'aeron:ipc';
ALTER TABLE ors_instances ADD COLUMN IF NOT EXISTS update_channel TEXT NOT NULL DEFAULT 'aeron:ipc';
ALTER TABLE ors_instances ADD COLUMN IF NOT EXISTS trade_channel TEXT NOT NULL DEFAULT 'aeron:ipc';
ALTER TABLE ors_instances ADD COLUMN IF NOT EXISTS md_channel TEXT NOT NULL DEFAULT 'aeron:ipc';
