-- PostgreSQL only: saved sales, returns and closings cannot be changed or deleted, and codes are unique in any letters.
-- A later migration that must change these rows has to disable the trigger and enable it again.

-- upper(), because the app's own checks use it too, so they can use these indexes.
DO $$
DECLARE
    same text;
BEGIN
    SELECT string_agg(line, '; ') INTO same FROM (
        SELECT 'SKU ' || string_agg(sku, ' = ' ORDER BY id) AS line FROM products GROUP BY upper(sku) HAVING count(*) > 1
        UNION ALL
        SELECT 'barcode ' || string_agg(barcode, ' = ' ORDER BY id) FROM products GROUP BY upper(barcode) HAVING count(*) > 1
        UNION ALL
        SELECT 'category ' || string_agg(name, ' = ' ORDER BY id) FROM categories GROUP BY upper(name) HAVING count(*) > 1
    ) found;
    IF same IS NOT NULL THEN
        RAISE EXCEPTION 'These differ only in capital letters. Change one of each, then start the app again: %', same;
    END IF;
END;
$$;
CREATE UNIQUE INDEX uq_products_sku_any_case ON products (upper(sku));
CREATE UNIQUE INDEX uq_products_barcode_any_case ON products (upper(barcode));
CREATE UNIQUE INDEX uq_categories_name_any_case ON categories (upper(name));

-- A sale may change in two ways only: it is voided once, and its version goes up when items are returned.
CREATE TRIGGER sales_update_locked
    BEFORE UPDATE ON sales
    FOR EACH ROW
    WHEN (
        to_jsonb(OLD) - '{version,status,voided_at,voided_by_id,void_reason}'::text[]
            IS DISTINCT FROM to_jsonb(NEW) - '{version,status,voided_at,voided_by_id,void_reason}'::text[]
        OR ((OLD.status, OLD.voided_at, OLD.voided_by_id, OLD.void_reason)
                IS DISTINCT FROM (NEW.status, NEW.voided_at, NEW.voided_by_id, NEW.void_reason)
            AND NOT (OLD.status = 'COMPLETED' AND NEW.status = 'VOIDED')))
    EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER sales_locked
    BEFORE DELETE OR TRUNCATE ON sales
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();
CREATE TRIGGER sale_items_locked
    BEFORE UPDATE OR DELETE OR TRUNCATE ON sale_items
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();
CREATE TRIGGER sale_returns_locked
    BEFORE UPDATE OR DELETE OR TRUNCATE ON sale_returns
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();
CREATE TRIGGER sale_return_items_locked
    BEFORE UPDATE OR DELETE OR TRUNCATE ON sale_return_items
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();
CREATE TRIGGER day_closings_locked
    BEFORE UPDATE OR DELETE OR TRUNCATE ON day_closings
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();
