ALTER TABLE reaction_display_adjustment
    ADD CONSTRAINT chk_u219_adjustment_empty CHECK (tenant_id IS NULL) ENFORCED;
ALTER TABLE comment_pin_state
    ADD CONSTRAINT chk_u219_pin_state_empty CHECK (tenant_id IS NULL) ENFORCED;
ALTER TABLE comment_pin_event
    ADD CONSTRAINT chk_u219_pin_event_empty CHECK (event_id IS NULL) ENFORCED;

DROP TABLE IF EXISTS `comment_pin_event`;
DROP TABLE IF EXISTS `comment_pin_state`;
DROP TABLE IF EXISTS `reaction_display_adjustment`;
DELETE FROM schema_catalog WHERE table_name IN
    ('reaction_display_adjustment', 'comment_pin_state', 'comment_pin_event');
