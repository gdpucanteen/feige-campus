-- =====================================================================================
-- V120 客户端错误上报（client_error_report）
--
-- 背景：小程序此前只有崩溃遮罩（crash-buffer 内存环），JS 错误 / API 失败 / 渲染异常
-- 没有任何上报渠道，上线后线上问题无法主动发现。本表是 /api/v2/client/errors 的落地事实。
--
-- 设计口径：
--   * TENANT_OWNED：上报必然落在当前登录租户（tenant_id 由服务端身份上下文给，不信任请求体）；
--     user_id 存上报者账号（BINARY(16) = PublicId），user_id_masked 是给后台展示的脱敏形式
--     （只存哈希前缀，不回显原始账号标识）。
--   * 只存不处理：服务端对上报内容不做告警/聚合/通知，写一行即返回 202；
--     管理端 monitoring/errors 只展示截断摘要、标记已处理，不回显完整堆栈。
--   * 安全：error_message / stack_summary 入库前已在交付层截断长度；
--     不进全文搜索、不向任何读路径回显原始堆栈（后台只读 stack_summary 截断列）。
--   * append_only=0：这是可观测队列，管理员要把 OPEN 行标记为 RESOLVED（状态列 + resolved_at），
--     不是不可变资金事实，因此不登记 append_only。
--
-- 限流在交付层完成（每用户每分钟 N 条，超限静默丢弃仍回 202，不向客户端报 429），
-- 不占用本表的唯一键——重复上报是期望行为（同页同错 30s 去重在客户端做）。
-- =====================================================================================
CREATE TABLE client_error_report
(
    id              BINARY(16)      NOT NULL COMMENT '行主键（PublicId，UUIDv7 字节序=时间序）',
    tenant_id       BIGINT          NOT NULL COMMENT '归属租户（服务端身份上下文签发，不信任请求体）',
    user_id         BINARY(16)      NOT NULL COMMENT '上报者账号 PublicId（后台不回显，仅取证关联）',
    user_id_masked  VARCHAR(32)     NOT NULL COMMENT '上报者脱敏标识（哈希前缀，后台列表唯一可见的用户态）',
    page_path       VARCHAR(255)    NOT NULL COMMENT '出错页面路径（小程序路由）',
    error_type      VARCHAR(32)     NOT NULL COMMENT '错误类型（JS_ERROR / API_FAILURE / RENDER_ERROR / UNHANDLED_REJECTION）',
    error_message   VARCHAR(1000)   NOT NULL COMMENT '错误信息（交付层截断到 1000 码点）',
    stack_summary   VARCHAR(2000)   NULL COMMENT '堆栈摘要（前若干帧，交付层截断；后台只读此列，不回显全量堆栈）',
    network_status  VARCHAR(32)     NULL COMMENT '上报时网络态（wifi / unknown / none 等）',
    client_time     BIGINT          NOT NULL COMMENT '客户端报错时刻（epoch ms）',
    status          VARCHAR(16)     NOT NULL DEFAULT 'OPEN' COMMENT '处理态（OPEN / RESOLVED）',
    resolved_at     DATETIME(6)     NULL COMMENT '标记已处理时刻',
    created_at      DATETIME(6)     NOT NULL COMMENT '服务端入库时刻',
    PRIMARY KEY (id),
    KEY idx_client_error_tenant_status (tenant_id, status),
    KEY idx_client_error_created (created_at),
    CONSTRAINT ck_client_error_report_type CHECK (error_type IN
        ('JS_ERROR', 'API_FAILURE', 'RENDER_ERROR', 'UNHANDLED_REJECTION')),
    CONSTRAINT ck_client_error_report_status CHECK (status IN ('OPEN', 'RESOLVED'))
) ENGINE = InnoDB COMMENT '客户端错误上报（TENANT_OWNED；只存不处理，后台仅展示截断摘要）';

-- schema_catalog 登记：TENANT_OWNED 表，tenant_id 为租户列；append_only=0（管理员要改处理态）；
-- 无 *_ciphertext 列（user_id_masked 是哈希前缀，不是密文）；owner_team=platform（可观测/平台运维）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('client_error_report', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'platform', 'V120__client_error_report.sql');
