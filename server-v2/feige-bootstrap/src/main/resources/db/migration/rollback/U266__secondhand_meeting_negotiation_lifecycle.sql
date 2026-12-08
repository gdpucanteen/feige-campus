CREATE TEMPORARY TABLE sh_meetup_lifecycle_undo_guard (
    has_evidence TINYINT NOT NULL CHECK (has_evidence = 0)
);
INSERT INTO sh_meetup_lifecycle_undo_guard (has_evidence)
SELECT EXISTS(SELECT 1 FROM secondhand_order_meetup_negotiation WHERE action IN ('WITHDRAW', 'EXPIRE'))
    OR EXISTS(SELECT 1 FROM secondhand_order_meetup WHERE place_code IS NULL OR policy_version = 0);
DROP TEMPORARY TABLE sh_meetup_lifecycle_undo_guard;

ALTER TABLE secondhand_order_meetup_negotiation
    DROP CHECK ck_secondhand_meetup_negotiation_action,
    DROP CHECK ck_secondhand_meetup_negotiation_status,
    DROP CHECK ck_secondhand_meetup_negotiation_intent,
    ADD CONSTRAINT ck_secondhand_meetup_negotiation_action CHECK (
        action IN ('BASELINE', 'PROPOSE', 'ACCEPT', 'REJECT')),
    ADD CONSTRAINT ck_secondhand_meetup_negotiation_status CHECK (
        status IN ('PENDING', 'ACCEPTED', 'REJECTED')),
    ADD CONSTRAINT ck_secondhand_meetup_negotiation_intent CHECK (
        (action IN ('BASELINE', 'PROPOSE') AND intent_ciphertext IS NOT NULL)
        OR (action IN ('ACCEPT', 'REJECT') AND intent_ciphertext IS NULL));

ALTER TABLE secondhand_order_meetup
    DROP CHECK ck_sh_meetup_order_policy,
    MODIFY COLUMN place_code VARCHAR(32) NOT NULL,
    ADD CONSTRAINT ck_sh_meetup_order_policy CHECK (place_code IS NOT NULL AND policy_version > 0);
