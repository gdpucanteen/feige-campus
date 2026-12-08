ALTER TABLE agreement_document
    ADD COLUMN edit_revision BIGINT NOT NULL DEFAULT 0
        COMMENT '行编辑修订号；正文和发布状态写入均递增，独立于展示用 version';
