-- All historical attempts for one business order, including closed and failed attempts.
CREATE INDEX idx_payment_tenant_biz_history ON payment_order (tenant_id, biz_type, biz_id, id);
