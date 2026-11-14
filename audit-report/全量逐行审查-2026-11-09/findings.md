# feige-campus 全量逐行审查 — findings 导读
> **唯一数据源是 `findings.csv`（684 行 / 16 列），本文件只是导读，不承载结论。**
> 基线冻结时点 T = 2026-11-09T06:30:52+08:00。审查期间仓库被并行开发工具改写，T 之后改动未纳入（见 `_tools/基线冻结清单.csv`、`_tools/审计后改动清单.csv`）。

## 分布
| severity | 条数 |
|---|---|
| P0 | 0 |
| P1 | 17 |
| P2 | 222 |
| P3 | 423 |
| P4 | 22 |

| disposition | 条数 |
|---|---|
| A | 336 |
| B | 163 |
| C | 185 |

- 本次并集重建补回（`merged=1`）：**297 条**
- P4 = 信息项，不计入修复排期
- 旧结论复验（42 条）单列在 `7-旧结论复验表.csv`，不进本表

## P1 全清单（17 条）

| id | 处置 | 模块 | file:line | 一句话 |
|---|---|---|---|---|
| `W2-G-P1-001` | B | 会员 | `RefundApplicationService.java:116-120` | 会员费退款无发起路径 |
| `W2-G-P1-002` | A | 会员 | `AdminStateVocabulary.java:229` | 后台订单查询不含 VIP 会员单 |
| `W2-E-P1-001` | B | 跑腿 | `index.vue:759` | 接单为众包抢单广场，与自营/校内兼职口径矛盾 |
| `W2-E-P1-002` | A | 跑腿 | `index.vue:118-121` | 跑腿计价无分项展示 |
| `W2-E-P1-003` | B | 跑腿 | `index.vue:150-154;1610-1614` | 取消费规则无展示无预估 |
| `W1-12-P1-001` | A | 基建 | `V115__drop_user_credit_and_review_positive.sql:28` | V115 DROP TABLE user_credit 不可逆 |
| `W1-13-money` | A | 基建 | `openapi.yaml:18357-18359（T1 记 18309-18311，T2 漂移 +48）` | AdminTimelineItem.fee/price 金额用 decimal number 未走 MoneyMinor |
| `W3-F-P1-001` | A | identity-authz | `JooqForumSettingRepository.java:34+72+85` | SCHOOL_ADMIN 可写 GLOBAL 单行 forum_setting，跨租户关停全平台提现/登录 |
| `W2-I-P1-001` | A | 互动链路 | `ContentOutletService.java:648-655` | 浏览事实 scope 带秒级时间戳导致热度分可被自刷刷高 |
| `W2-I-P1-002` | B | 举报与处置 | `index.vue:1-195` | 被处置方（内容/评论作者）无申诉入口 |
| `W2-P-P1-001` | B | platform | `V6__search_and_read_models.sql:90:cross_tenant_analytics_view 全仓无写入方` | 平台管理员跨校报表只读一张空表；建表后无任何 INSERT/调度任务/触发器/事件消费者写入该表；类注释自称"由对账任务派生"但对账任务不存在 |
| `W2-S-P1-001` | B | admin-announcements | `index.vue:230-278` | 发布全员公告无二次确认 |
| `W2-S-P1-002` | A | admin-withdrawals | `withdrawals.vue:224-237;291-304` | 提现资金操作确认框不展示金额 |
| `W2-S-P1-003` | A | admin-compensation | `compensation-cases.vue:311;325` | 补偿案件资金确认框不展示金额 |
| `W2-T-P1-001` | A | platform | `V2AdminForumSettingsController.java:53-62` | forum_setting 无变更历史不可回滚 |
| `W2-T-P1-002` | B | platform | `ForumSettingRegistry.java:178-201` | 12 个业务开关缺省全开新部署无行即全量开放 |
| `W2-CROSS-P1-003` | A | 跨线-二手与跑腿 | `V170__secondhand_errand_fee_merged_payment.sql:ErrandLifecycleService.java:88-93,155,192;V2SecondhandOrderController.java:231,978-985;SecondhandFeeBreakdown.java:48;V170__secondhand_errand_fee_merged_payment.sql` | 同一笔跑腿费两个来源：收款侧按后台重量档取价并入支付金额，建单侧仍取客户端自填 fee |

## 各模块严重度

| 模块 | P0 | P1 | P2 | P3 | P4 |
|---|---|---|---|---|---|
| 2261 | 0 | 0 | 1 | 0 | 0 |
| 4432;4479 | 0 | 0 | 0 | 1 | 0 |
| FOR UPDATE | 0 | 0 | 0 | 1 | 0 |
| a11y-表单默认提交 | 0 | 0 | 1 | 0 | 0 |
| a11y-非按钮元素当按钮 | 0 | 0 | 1 | 0 | 0 |
| add/subtract/multiply/negate 全部用 Math.addExact/subtractExact/multiplyExact/negateExact 溢出即抛；split 余数归首份保证 sum=原值；record 不可变；equals/hashCode 自动按 (minor | 0 | 0 | 0 | 0 | 1 |
| admin | 0 | 0 | 1 | 4 | 0 |
| admin-announcements | 0 | 1 | 0 | 1 | 0 |
| admin-compensation | 0 | 1 | 0 | 0 | 0 |
| admin-content-review | 0 | 0 | 0 | 1 | 0 |
| admin-nav-config | 0 | 0 | 0 | 1 | 0 |
| admin-page-editor | 0 | 0 | 1 | 0 | 0 |
| admin-risk-appeals | 0 | 0 | 0 | 1 | 0 |
| admin-stores | 0 | 0 | 0 | 1 | 0 |
| admin-sys+shell | 0 | 0 | 0 | 4 | 0 |
| admin-ui | 0 | 0 | 1 | 0 | 0 |
| admin-utils | 0 | 0 | 0 | 2 | 0 |
| admin-withdrawals | 0 | 1 | 0 | 0 | 0 |
| bootstrap | 0 | 0 | 1 | 0 | 0 |
| code-review-report | 0 | 0 | 1 | 0 | 0 |
| commerce | 0 | 0 | 2 | 3 | 0 |
| commerce-test | 0 | 0 | 0 | 1 | 0 |
| config | 0 | 0 | 2 | 3 | 0 |
| config-default | 0 | 0 | 0 | 1 | 0 |
| content | 0 | 0 | 0 | 1 | 0 |
| contract-mini | 0 | 0 | 1 | 0 | 0 |
| coverage-gap | 0 | 0 | 2 | 0 | 0 |
| db | 0 | 0 | 0 | 1 | 0 |
| dead-code | 0 | 0 | 0 | 2 | 0 |
| deploy | 0 | 0 | 0 | 2 | 0 |
| deriveBalance 对 LIABILITY/REVENUE 账户也以 next<0 判 chainBroken；与 LedgerPosting 的非负守卫一致，无 bug，仅记录口径。 | 0 | 0 | 0 | 1 | 0 |
| docker-v2 | 0 | 0 | 0 | 5 | 0 |
| errand-modify | 0 | 0 | 1 | 0 | 0 |
| errand-order-form | 0 | 0 | 4 | 0 | 0 |
| error | 0 | 0 | 0 | 1 | 0 |
| event | 0 | 0 | 1 | 0 | 0 |
| events | 0 | 0 | 0 | 1 | 0 |
| execution-status | 0 | 0 | 0 | 1 | 0 |
| feige-infrastructure | 0 | 0 | 0 | 1 | 0 |
| feige-money 内不计算手续费/折扣比例（无 BigDecimal、无 multiply(BigDecimal)）；会员折扣作用于跑腿计价、二手平台佣金=价格*费率的舍入策略全部在调用方（commerce/errand 上下文，出本切片）。Money 仅提供 multiply(long) 与 split(int)，无按比例乘除方法；调用方必须在构造 Money 前自行 HALF_UP 到分。需 L2 在 commerce/errand 切片核对舍入口径。 | 0 | 0 | 0 | 1 | 0 |
| feige-platform | 0 | 0 | 0 | 1 | 0 |
| flyway-migration | 0 | 0 | 1 | 0 | 0 |
| formatting | 0 | 0 | 0 | 0 | 1 |
| forum-2026-09-06 | 0 | 0 | 0 | 1 | 0 |
| gates | 0 | 0 | 0 | 4 | 0 |
| handoff-2026-09-19 | 0 | 0 | 0 | 1 | 0 |
| i18n | 0 | 0 | 12 | 29 | 0 |
| i18n-admin | 0 | 0 | 1 | 2 | 0 |
| i18n-module-mismatch | 0 | 0 | 1 | 0 | 0 |
| i18n-untranslated | 0 | 0 | 1 | 0 | 0 |
| identity | 0 | 0 | 1 | 1 | 0 |
| identity-authz | 0 | 1 | 0 | 0 | 0 |
| identity-config | 0 | 0 | 1 | 0 | 0 |
| infra | 0 | 0 | 2 | 1 | 0 |
| infrastructure-read | 0 | 0 | 1 | 0 | 0 |
| locales | 0 | 0 | 0 | 6 | 0 |
| login | 0 | 0 | 1 | 0 | 0 |
| lowcode-action | 0 | 0 | 0 | 0 | 1 |
| lowcode-render | 0 | 0 | 5 | 2 | 1 |
| membership | 0 | 0 | 0 | 1 | 0 |
| migration | 0 | 0 | 0 | 2 | 0 |
| mini-api | 0 | 0 | 0 | 1 | 0 |
| mini-dm-list | 0 | 0 | 0 | 1 | 0 |
| mini-infra | 0 | 0 | 0 | 2 | 0 |
| mini-notifications-panel | 0 | 0 | 0 | 1 | 0 |
| mini-offers | 0 | 0 | 1 | 1 | 0 |
| mini-program | 0 | 0 | 2 | 18 | 0 |
| mini-subscribe-manage | 0 | 0 | 0 | 1 | 0 |
| mini-tasks | 0 | 0 | 1 | 0 | 0 |
| mini-trade | 0 | 0 | 3 | 8 | 0 |
| misc | 0 | 0 | 0 | 1 | 0 |
| missing-tenant-predicate | 0 | 0 | 1 | 1 | 0 |
| money-config | 0 | 0 | 0 | 1 | 0 |
| money-format | 0 | 0 | 0 | 1 | 0 |
| money-test-support | 0 | 0 | 0 | 2 | 0 |
| notification-dedup | 0 | 0 | 1 | 0 | 0 |
| observability | 0 | 0 | 0 | 1 | 0 |
| observation | 0 | 0 | 0 | 1 | 0 |
| operations | 0 | 0 | 2 | 5 | 0 |
| p3-roadmap | 0 | 0 | 1 | 0 | 0 |
| packages | 0 | 0 | 8 | 17 | 0 |
| page-editor-v3 | 0 | 0 | 2 | 3 | 0 |
| performance | 0 | 0 | 0 | 1 | 0 |
| platform | 0 | 3 | 2 | 6 | 0 |
| platform-forum | 0 | 0 | 1 | 0 | 0 |
| realtime | 0 | 0 | 0 | 1 | 0 |
| repo | 0 | 0 | 2 | 0 | 0 |
| resource-leak | 0 | 0 | 0 | 1 | 0 |
| rest | 0 | 0 | 0 | 5 | 0 |
| scripts | 0 | 0 | 0 | 2 | 0 |
| scripts/v2 | 0 | 0 | 1 | 1 | 0 |
| secondhand-v2 | 0 | 0 | 1 | 0 | 0 |
| security | 0 | 0 | 2 | 0 | 0 |
| security-hardening | 0 | 0 | 0 | 1 | 0 |
| server-v2 | 0 | 0 | 15 | 60 | 0 |
| server-v2/java | 0 | 0 | 9 | 9 | 0 |
| services | 0 | 0 | 0 | 1 | 1 |
| shared | 0 | 0 | 1 | 1 | 0 |
| stray-comment | 0 | 0 | 0 | 1 | 0 |
| subscribe-manage | 0 | 0 | 0 | 1 | 0 |
| tasks | 0 | 0 | 1 | 1 | 0 |
| test-admin | 0 | 0 | 0 | 2 | 0 |
| test-gap | 0 | 0 | 1 | 0 | 0 |
| test-inconsistency | 0 | 0 | 0 | 1 | 0 |
| test-integration | 0 | 0 | 0 | 1 | 0 |
| test-quality | 0 | 0 | 0 | 1 | 0 |
| time-precision-inconsistency | 0 | 0 | 0 | 1 | 0 |
| topics | 0 | 0 | 0 | 1 | 0 |
| translation-drift | 0 | 0 | 1 | 0 | 0 |
| unused-parameter | 0 | 0 | 0 | 1 | 0 |
| user-profile | 0 | 0 | 0 | 1 | 0 |
| v1-hygiene | 0 | 0 | 0 | 2 | 0 |
| v1-residual | 0 | 0 | 0 | 1 | 0 |
| web-admin | 0 | 0 | 0 | 1 | 0 |
| 一致性 | 0 | 0 | 0 | 1 | 0 |
| 与 openapi.yaml:16185 枚举值逐字一致。 | 0 | 0 | 0 | 0 | 1 |
| 中文残留 | 0 | 0 | 1 | 0 | 0 |
| 举报与处置 | 0 | 1 | 2 | 0 | 0 |
| 事件传输 | 0 | 0 | 1 | 0 | 0 |
| 二手 | 0 | 0 | 8 | 17 | 0 |
| 互动链路 | 0 | 1 | 1 | 1 | 0 |
| 会员 | 0 | 2 | 4 | 3 | 0 |
| 低代码价格组件无币种 | 0 | 0 | 0 | 0 | 1 |
| 低代码越权 | 0 | 0 | 0 | 1 | 0 |
| 低代码输入 | 0 | 0 | 0 | 1 | 0 |
| 冗余代码 | 0 | 0 | 0 | 1 | 0 |
| 分页参数未复用共享参数 | 0 | 0 | 0 | 1 | 0 |
| 双式平衡在 build 阶段拒绝；同币种/同租户/非负/冻结拒付均在构造期校验；红冲保留原分录。账本不变量唯一执行者。 | 0 | 0 | 0 | 0 | 1 |
| 发帖链路 | 0 | 0 | 0 | 2 | 0 |
| 可观测性 | 0 | 0 | 0 | 2 | 0 |
| 后台-角色 | 0 | 0 | 1 | 0 | 0 |
| 启动安全 | 0 | 0 | 1 | 0 | 0 |
| 基建 | 0 | 2 | 12 | 18 | 0 |
| 失败态 | 0 | 0 | 2 | 0 | 0 |
| 契约测试不打真实端点 | 0 | 0 | 0 | 1 | 0 |
| 安全 | 0 | 0 | 0 | 0 | 1 |
| 安全门禁 | 0 | 0 | 0 | 1 | 0 |
| 审核 SLA | 0 | 0 | 1 | 0 | 0 |
| 幂等 | 0 | 0 | 1 | 0 | 0 |
| 平台备付金复用 LedgerAccountType.USER_WALLET 但 nature=ASSET、ownerId=null；用户钱包同 type 但 nature=LIABILITY、ownerId!=null。靠 (tenantId | 0 | 0 | 0 | 0 | 1 |
| 并发更新 | 0 | 0 | 2 | 0 | 0 |
| 异常态 | 0 | 0 | 0 | 1 | 0 |
| 异常态不可恢复 | 0 | 0 | 0 | 1 | 0 |
| 所有金额计算均经 Money（long minor）；BigDecimal 仅在 Money.ofDecimal/decimal 边界出现，符合 AGENTS.md 金额核心约定。 | 0 | 0 | 0 | 0 | 1 |
| 推荐/热榜 | 0 | 0 | 2 | 0 | 0 |
| 数据安全 | 0 | 0 | 0 | 1 | 0 |
| 文案损坏 | 0 | 0 | 0 | 1 | 0 |
| 文档与实现不符 | 0 | 0 | 0 | 1 | 0 |
| 未分类 | 0 | 0 | 4 | 22 | 8 |
| 未译英文 | 0 | 0 | 0 | 1 | 0 |
| 权限与可见性 | 0 | 0 | 0 | 2 | 0 |
| 枚举语义不一致 | 0 | 0 | 1 | 0 | 0 |
| 枚举键缺失 | 0 | 0 | 1 | 0 | 0 |
| 横切 | 0 | 0 | 36 | 51 | 0 |
| 死代码 | 0 | 0 | 0 | 2 | 0 |
| 死信 | 0 | 0 | 1 | 0 | 0 |
| 法律文案占位 | 0 | 0 | 0 | 1 | 0 |
| 测试后门 | 0 | 0 | 0 | 0 | 1 |
| 测试覆盖 | 0 | 0 | 0 | 1 | 0 |
| 状态词重叠 | 0 | 0 | 0 | 1 | 0 |
| 生成物注释行数过期 | 0 | 0 | 0 | 0 | 1 |
| 病句 | 0 | 0 | 1 | 0 | 0 |
| 硬编码中文 | 0 | 0 | 1 | 0 | 0 |
| 空值 | 0 | 0 | 1 | 0 | 0 |
| 管理端防护 | 0 | 0 | 0 | 1 | 0 |
| 结构差异 | 0 | 0 | 0 | 1 | 0 |
| 缓存过期未强制 | 0 | 0 | 1 | 0 | 0 |
| 覆盖缺口 | 0 | 0 | 1 | 0 | 0 |
| 论坛 | 0 | 0 | 8 | 9 | 0 |
| 语义坍缩 | 0 | 0 | 2 | 0 | 0 |
| 越权-缺少租户过滤 | 0 | 0 | 5 | 0 | 0 |
| 跑腿 | 0 | 3 | 9 | 9 | 0 |
| 跨线-二手与跑腿 | 0 | 1 | 2 | 1 | 0 |
| 运行约束 | 0 | 0 | 0 | 0 | 1 |
| 金额精度 | 0 | 0 | 2 | 0 | 0 |
| 键名异常 | 0 | 0 | 0 | 1 | 0 |
| 键名质量 | 0 | 0 | 0 | 1 | 0 |

## 怎么用
1. 派活/排期只看 `findings.csv`，或直接开 `index.html`（可按严重度/处置/模块/来源切片/并入状态过滤）。
2. 要核「上次说修了到底修没修」看 `7-旧结论复验表.csv`。
3. 要核「这条现在还在不在」先比对 `_tools/基线冻结清单.csv` 的 sha256，文件已变则需复验。
