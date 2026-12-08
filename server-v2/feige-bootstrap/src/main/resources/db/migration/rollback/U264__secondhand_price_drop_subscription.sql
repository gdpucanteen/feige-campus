CREATE TEMPORARY TABLE sh_price_drop_undo_guard (
    has_subscriptions TINYINT NOT NULL CHECK (has_subscriptions = 0)
);
INSERT INTO sh_price_drop_undo_guard (has_subscriptions)
SELECT EXISTS(SELECT 1 FROM secondhand_price_drop_subscription);
DROP TEMPORARY TABLE sh_price_drop_undo_guard;

DELETE FROM schema_catalog WHERE table_name = 'secondhand_price_drop_subscription';
DROP TABLE IF EXISTS secondhand_price_drop_subscription;
