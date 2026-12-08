ALTER TABLE secondhand_order_meetup_negotiation
    DROP CHECK ck_secondhand_meetup_negotiation_action,
    DROP CHECK ck_secondhand_meetup_negotiation_status,
    DROP CHECK ck_secondhand_meetup_negotiation_intent,
    ADD CONSTRAINT ck_secondhand_meetup_negotiation_action CHECK (
        action IN ('BASELINE', 'PROPOSE', 'ACCEPT', 'REJECT', 'WITHDRAW', 'EXPIRE')),
    ADD CONSTRAINT ck_secondhand_meetup_negotiation_status CHECK (
        status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'WITHDRAWN', 'EXPIRED')),
    ADD CONSTRAINT ck_secondhand_meetup_negotiation_intent CHECK (
        (action IN ('BASELINE', 'PROPOSE') AND intent_ciphertext IS NOT NULL)
        OR (action IN ('ACCEPT', 'REJECT', 'WITHDRAW', 'EXPIRE') AND intent_ciphertext IS NULL));

ALTER TABLE secondhand_order_meetup
    DROP CHECK ck_sh_meetup_order_policy,
    MODIFY COLUMN place_code VARCHAR(32) NULL,
    ADD CONSTRAINT ck_sh_meetup_order_policy CHECK (
        (place_code IS NULL AND policy_version = 0) OR (place_code IS NOT NULL AND policy_version > 0));
