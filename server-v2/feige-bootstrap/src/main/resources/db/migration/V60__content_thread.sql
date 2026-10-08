-- V60: 串文（Threads 式 thread storm）v1——同作者对自己已发布 POST 的线性追帖。
--
-- 模型：thread_root_id 指向串的根帖（根帖自身为 NULL；追加帖一律指向根——对"串中帖"追加时
-- 由写路径归一化到根，保证链永远一层扁平）。任何一环详情可见整条串（按 id 升序 = UUIDv7 时间序）。
-- 追加帖与普通 POST 同审核口径（UNDER_REVIEW → 过审才可见）；转发/投票/失物招领不可入串（写路径闸）。
--
-- 数据：新列可空，存量行为 NULL = 不属于任何串，无需回填。

ALTER TABLE content
    ADD COLUMN thread_root_id BINARY(16) NULL
        COMMENT '串根帖 ID（UUIDv7）；NULL = 根帖或非串内容',
    ADD KEY idx_content_thread_root (tenant_id, thread_root_id);
