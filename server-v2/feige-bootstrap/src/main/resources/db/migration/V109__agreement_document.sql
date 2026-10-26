-- =====================================================================================
-- V109 协议/政策文档（agreement_document）
--
-- 设计口径：
--   * 平台级单行多档表（GLOBAL）：所有学校共享同一份用户协议/隐私政策/骑手服务协议/
--     会员协议；doc_key 作主键，不挂 tenant_id。
--   * status 三态机：DRAFT（草稿，仅管理端可见）→ PUBLISHED（已发布，C 端公开读）
--     → OFFLINE（已下线，C 端 404）。DRAFT 与 PUBLISHED 之间允许反复发布修订；
--     OFFLINE 后如需再次上线，走 PUBLISH 动作（直接回 PUBLISHED）。
--   * content 是富文本 HTML（LONGTEXT）：前端协议页直接 v-html 渲染，管理端所见即所得。
--     不做白名单过滤——管理端本身就是平台运营角色，C 端只回 PUBLISHED 的行。
--   * version 是对外展示的文案版本号（如 v1.0 / v0.1），不是乐观锁；每次更新由管理员
--     显式指定，便于用户在登录弹窗里看到"协议已更新至 vN.N"。
--   * updated_by 记管理员账号（actorId 字符串），配合 operation_audit 双轨追溯。
--
-- 种子：初始化 USER_AGREEMENT / PRIVACY_POLICY / RIDER_AGREEMENT 三份 DRAFT 占位
-- 文档（v0.1），正文统一标注"（本协议为通用模板，待正式审定后发布）"。
-- MEMBERSHIP_AGREEMENT 暂不播种——会员体系二期接入时再由管理端新建。
-- =====================================================================================

CREATE TABLE agreement_document (
    doc_key     VARCHAR(64)  NOT NULL,
    title       VARCHAR(128) NOT NULL,
    content     LONGTEXT     NOT NULL,
    version     VARCHAR(32)  NOT NULL,
    status      VARCHAR(16)  NOT NULL,
    updated_by  VARCHAR(64)  NULL,
    updated_at  DATETIME(6)  NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (doc_key),
    CONSTRAINT ck_agreement_document_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'OFFLINE'))
) ENGINE = InnoDB COMMENT '平台级协议/政策文档（GLOBAL；doc_key 主键，status 三态机）';

-- schema_catalog 登记：GLOBAL 表，无租户列、无用户归属列、不追加写（行级 update），
-- content 含富文本但不含 PII（模板占位，正式上线时由法务审定）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('agreement_document', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, '平台级协议模板，所有学校共享，无学校归属', 'platform', 'V109__agreement_document.sql');

-- -------------------------------------------------------------------------------------
-- 种子数据：三份 DRAFT 占位文档。created_at / updated_at 取迁移时刻 UTC。
-- 正文为通用模板 HTML，统一在开头标注"（本协议为通用模板，待正式审定后发布）"。
-- -------------------------------------------------------------------------------------

INSERT INTO agreement_document (doc_key, title, content, version, status, updated_by, updated_at, created_at) VALUES
('USER_AGREEMENT', '肥哥校园用户服务协议',
'<section><p><em>（本协议为通用模板，待正式审定后发布）</em></p><h1>肥哥校园用户服务协议</h1><h2>第一章 总则</h2><p>欢迎使用肥哥校园（以下简称"本平台"）提供的校园综合服务。本协议是您与本平台之间就使用本平台各项服务所订立的契约。您在注册、登录或使用本平台服务前，应当认真阅读并充分理解本协议全部内容，特别是以加粗形式提示您注意的条款。</p><h2>第二章 服务内容</h2><p>本平台为在校学生提供校园论坛、二手闲置、跑腿代办、课程评价、消息通知等综合服务。具体服务内容以本平台实际提供的功能为准，本平台有权根据运营需要对服务内容进行调整。</p><h2>第三章 用户权利义务</h2><p>您承诺在使用本平台服务时遵守国家法律法规、学校规章制度以及公序良俗，不得发布违法违规内容，不得侵害他人合法权益。您应当对自行发布的内容独立承担法律责任。</p><h2>第四章 免责声明</h2><p>本平台不对因不可抗力、网络故障、第三方原因等非本平台过错导致的服务中断或数据损失承担责任。本平台内用户发布的内容仅代表发布者个人观点，不代表本平台立场。</p><h2>第五章 协议变更与终止</h2><p>本平台有权根据法律法规变化及运营需要修订本协议，修订后的协议一经公布即生效。若您不同意修订内容，应当停止使用本平台服务。</p></section>',
'v0.1', 'DRAFT', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('PRIVACY_POLICY', '肥哥校园隐私政策',
'<section><p><em>（本协议为通用模板，待正式审定后发布）</em></p><h1>肥哥校园隐私政策</h1><h2>第一章 总则</h2><p>本平台非常重视用户的个人信息与隐私保护。本政策说明我们如何收集、使用、存储、共享与保护您的个人信息。您在使用本平台服务前，应当认真阅读并充分理解本政策全部内容。</p><h2>第二章 我们收集的信息</h2><p>为提供校园综合服务，我们会收集您主动提供的账号信息（手机号、学号、学校）、发布内容、交易记录，以及您使用服务过程中产生的设备信息、日志信息。我们仅收集实现产品功能所必需的最少信息。</p><h2>第三章 信息的使用与共享</h2><p>我们仅在实现产品功能、履行法定义务、保障账号安全所必需的范围内使用您的个人信息。未经您授权同意，我们不会向任何第三方共享您的个人信息，但法律法规另有规定的除外。</p><h2>第四章 您的权利</h2><p>您有权访问、更正、删除您的个人信息，有权注销账号，有权撤回授权同意。我们为您提供相应的操作入口或响应渠道。</p><h2>第五章 信息的存储与保护</h2><p>我们采用业界通行的安全技术与管理措施保护您的个人信息，包括传输加密、字段级加密、访问控制与审计。如发生信息安全事件，我们将依法及时告知并向监管部门报告。</p></section>',
'v0.1', 'DRAFT', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('RIDER_AGREEMENT', '肥哥校园骑手服务协议',
'<section><p><em>（本协议为通用模板，待正式审定后发布）</em></p><h1>肥哥校园骑手服务协议</h1><h2>第一章 总则</h2><p>本协议是您（以"骑手"身份注册并接单的在校学生）与本平台之间就跑腿代办服务所订立的契约。您在注册成为骑手、接单或提供配送服务前，应当认真阅读并充分理解本协议全部内容。</p><h2>第二章 服务内容</h2><p>骑手在本平台接取发布者发布的跑腿订单，按约定时间与地点完成取餐、取件、配送等代办任务。骑手与发布者之间为民事代办关系，本平台仅提供信息撮合与结算通道。</p><h2>第三章 骑手权利义务</h2><p>骑手承诺已完成在校学生身份认证，具备接单所需的时间与通行条件。骑手应当按订单要求及时、安全地完成配送，不得私自取消订单、索要额外费用或泄露发布者隐私。</p><h2>第四章 费用与结算</h2><p>骑手收入按订单公示的配送费与平台规则结算，提现按本平台公示的结算周期与费率执行。因骑手违约（超时、遗失、拒收等）产生的扣款，按本平台规则执行。</p><h2>第五章 免责声明</h2><p>因不可抗力、发布者原因或校园通行限制导致的配送延误，骑手不承担违约责任，但应及时通过本平台反馈并留存证据。</p></section>',
'v0.1', 'DRAFT', 'system', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
