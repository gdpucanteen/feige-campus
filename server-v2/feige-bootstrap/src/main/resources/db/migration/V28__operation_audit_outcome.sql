-- =====================================================================================
-- V28 operation_audit.outcome：把审计端口早就承诺的"放行 / 拒绝"变成一列事实
--
-- 起因（台账 §47.3 / 证据 [13.3]）：`AuditTrailPort.AuditFact` 从 V2 起就带 `Outcome`
-- （ALLOWED / DENIED），而这张表从来没有对应列——`JooqAuditTrail.insertOperation` 把那个字段
-- 整个丢掉，读代码的人以为记了。实测代价不是"少个字段"：
--   * 主代码 11 处 `audit.deny(...)` 写进去的**拒绝**，与放行行在结构上不可区分，只能 LIKE 中文 reason；
--   * `AdminMfaService` 更狠：`"mfa." + action.name()` 在 :59/:64/:69 三处写拒绝、:73 写通过，
--     `mfa.enrollment.confirm` 同样既写 deny（:102/:107）又写 allow（:114）——
--     **同一个动作码两种事实**。于是"管理员二次因子被拒了几次"这种最该由审计回答的问题答不了，
--     而这正是判断"有人在猜码 / 有账号被拿去做高风险动作"的唯一信号。
--
-- 为什么可空、且绝不回填：这张表是 append-only 的既成事实，V2–V27 之间的历史行里既有放行也有拒绝，
-- 事后没有任何依据把它们分开。回填 'ALLOWED' 或 'DENIED' 都是**伪造审计结论**（红线：不覆盖审计事实）。
-- 因此 NULL 的含义唯一：本列存在之前写入的行，结论不可考。
--
-- 两个写入者各自怎么写（口径写死在这里，别让读代码的人猜）：
--   * 身份/领域侧 `JooqAuditTrail`：写 `AuditFact.outcome().name()`，即 ALLOWED / DENIED 两个值都会出现；
--   * 平台侧 `JooqOperationAuditGateway`：写常量 'ALLOWED'。该写入者的 7 个 `append(new OperationAuditEntry(...))`
--     调用点（AdminQueryService :129/:184/:246、ModerationApplicationService :135/:157、
--     OperationApplicationService :315、AdminAuditService）全在**动作已经生效之后**——
--     门禁拒绝走的是 `AuditTrailPort.deny` 那条路（本写入者拿不到"被拒"这件事）。
--     它不写 NULL，是为了让 NULL 只有一种含义（"本列之前写入的行"）；否则同一个空值要同时表达
--     "不可考"和"这个写入者不区分"，而后者会诱导人去做 `outcome IS NULL` 的统计。
--
-- outcome 描述的是**这次动作被门禁放行还是拒绝**，不是业务结果：认证审核"驳回某学生"是一行 ALLOWED
-- （管理员有权驳回并成功了），不是一行 DENIED。
--
-- 索引：不加。这张表按 (actor_id, occurred_at) / (target_type, target_id, occurred_at) /
-- (tenant_id, occurred_at) 三条既有索引取行，outcome 只是行上的一个谓词；"被拒了多少"是
-- 核查窗口内的计数，不是全站热查询。真出现"只按 outcome 翻页"的用法再补索引，别先放着占写放大。
-- =====================================================================================

ALTER TABLE operation_audit
    ADD COLUMN outcome VARCHAR(16) NULL
        COMMENT 'ALLOWED/DENIED：门禁对本次动作的放行结论；NULL = 本列之前写入的行，结论不可考（不回填）'
        AFTER target_id;
