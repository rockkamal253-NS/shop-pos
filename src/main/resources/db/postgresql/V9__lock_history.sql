-- PostgreSQL only: the database refuses to change or delete the audit log and the stock history.
-- A later migration that must change these rows has to disable the trigger and enable it again.

CREATE FUNCTION refuse_history_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% on % refused: history cannot be changed', TG_OP, TG_TABLE_NAME;
END;
$$;

CREATE TRIGGER stock_movements_locked
    BEFORE UPDATE OR DELETE OR TRUNCATE ON stock_movements
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER audit_log_locked
    BEFORE UPDATE OR TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION refuse_history_change();

-- The nightly cleanup (AuditPurgeJob) may delete login rows after 90 days and cart rows after 365 days.
-- One day less here, because occurred_at is in shop time and the database may use another time zone.
CREATE TRIGGER audit_log_delete_locked
    BEFORE DELETE ON audit_log
    FOR EACH ROW
    WHEN (NOT (
        (OLD.action IN ('LOGIN_SUCCESS', 'LOGIN_FAILED', 'LOGIN_LIMIT_REACHED')
            AND OLD.occurred_at < (now() AT TIME ZONE 'UTC') - INTERVAL '89 days')
        OR (OLD.action IN ('CART_ITEM_REMOVED', 'CART_CLEARED', 'CART_ABANDONED')
            AND OLD.occurred_at < (now() AT TIME ZONE 'UTC') - INTERVAL '364 days')))
    EXECUTE FUNCTION refuse_history_change();
