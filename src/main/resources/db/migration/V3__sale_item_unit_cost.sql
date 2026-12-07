-- Cost price frozen at the time of sale, so past profit can be worked out after cost prices change.
-- Rows written before this migration stay NULL: their cost at sale time is unknown.
ALTER TABLE sale_items ADD COLUMN unit_cost NUMERIC(12,2);
ALTER TABLE sale_items ADD CONSTRAINT chk_item_unit_cost CHECK (unit_cost >= 0);
