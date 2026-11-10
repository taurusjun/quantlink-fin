-- Order fencing/generation/epoch fields used by control-plane validation.
ALTER TABLE orders ADD COLUMN IF NOT EXISTS deployment_id BIGINT;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS deployment_generation BIGINT NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS order_epoch BIGINT NOT NULL DEFAULT 0;
