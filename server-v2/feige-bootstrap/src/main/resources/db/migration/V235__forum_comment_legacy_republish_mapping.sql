ALTER TABLE content_comment
    ADD COLUMN legacy_source_comment_id BINARY(16) NULL
        COMMENT '已实名重发的历史匿名论坛评论来源；仅目标实名评论行填写',
    ADD UNIQUE KEY uk_content_comment_legacy_source (legacy_source_comment_id);
