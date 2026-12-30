-- Sales that cannot be true are refused by the database too, not only by the app.
-- Portable SQL: works on both H2 and PostgreSQL.
ALTER TABLE sales ADD CONSTRAINT chk_sale_amounts
    CHECK (discount_value >= 0 AND discount_amount >= 0 AND total >= 0 AND total = subtotal - discount_amount);
ALTER TABLE sales ADD CONSTRAINT chk_sale_void
    CHECK ((status = 'COMPLETED' AND voided_at IS NULL AND voided_by_id IS NULL)
        OR (status = 'VOIDED' AND voided_at IS NOT NULL AND voided_by_id IS NOT NULL));
ALTER TABLE sale_items ADD CONSTRAINT chk_item_amounts
    CHECK (unit_price >= 0 AND line_total = unit_price * quantity);
