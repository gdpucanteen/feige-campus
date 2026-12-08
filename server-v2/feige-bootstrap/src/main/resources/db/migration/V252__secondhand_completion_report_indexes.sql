ALTER TABLE secondhand_order
    ADD INDEX idx_sh_order_completion_report (tenant_id, completed_at);
ALTER TABLE commerce_command_claim
    ADD INDEX idx_command_claim_payment_report (tenant_id, action, result_id, actor_id);
