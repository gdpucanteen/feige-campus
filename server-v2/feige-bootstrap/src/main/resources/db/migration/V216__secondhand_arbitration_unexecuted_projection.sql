ALTER TABLE secondhand_order_arbitration
    ADD COLUMN has_unexecuted_case BOOLEAN NULL COMMENT 'FILED 或 RULED；旧行和未修复投影保持 NULL 以阻止消息销毁';
