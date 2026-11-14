# GAPC3 packages-ui / alertbridge / bootstrap-event 逐行审查报告（L1）
> 审查范围：packages/ui/*、docker-v2/alertbridge/*、scripts/v2/fixtures/*、server-v2/feige-bootstrap/event/* 及 pom.xml，45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 4；A 3 / B 0 / C 2
- 一句话判断：本切片以装配层薄壳 worker、Gauge、事件通知适配器为主，整体设计纪律一致（薄壳+CAS+幂等+失败隔离），无阻断上线缺陷；alertbridge 健康探针与 k8s 配置耦合需外部确认。

## 2. 最致命的 3 条（带 file:line）
本切片无 P0/P1 级问题。按严重度排序前 3 条：
1. [GAPC3-P2-001] docker-v2/alertbridge/app.mjs:152-154 — `/health` 与 `/ready` 返回完全相同的 503 逻辑，若 k8s 把 `/health` 当 liveness probe，DingTalk 上游抖动会触发 pod 重启循环。
2. [GAPC3-P3-001] packages/ui/src/index.ts:12,15-19 — 注释列出 ConfirmDialog 组件但未实际导出，文档与代码不一致。
3. [GAPC3-P3-002] packages/ui/src/LoadingButton.vue:56,60 — `.btn-default` CSS 类名同时承担 type="default" 和 size="default" 两种语义，靠 CSS 属性不重叠才碰巧工作。

## 3. 逻辑正确性判读
### 状态机
本切片不含业务状态机，全部为调度/通知/指标薄壳。状态闭合在各自的 domain/application service 里，本层不复制规则。

### 并发/幂等/事务
- CommerceSettlementWorker:187-233 — 先路由回执后标记终态（D-B26-002 修复），崩溃窗口全部可收敛：路由前崩→PENDING 重投；路由后标记前崩→回执幂等吸收；标记被并发抢先→跳过。设计正确。
- CommerceTimeoutDispatcher:215-225 — 失败账读取失败时返回空集（本页全跑），fail-open 方向正确（宁可多试一次不可漏处理资金单据）。
- MoneyJobDispatcher:193-217 — 日切标记只在全部商户排完才推进；单商户失败留标记不动→下一轮补排，去重键吸收重复。正确。
- 各 worker 多副本并发由仓储 CAS/行级删除裁决，落败方 0 行推进不计失败。

### 金额账务
- CommerceSettlementWorker 是资金出口 worker，但金额计算本身在 gateway 和领域服务里。本层只做命令路由和终态标记，不直接操作 Money 对象。无裸 BigDecimal 问题。
- ApprovalReviewNotifier:170-181 — 金额展示用 Money.ofMinor().decimal().toPlainString()，只对 CNY 打 ¥ 符号，其他币种只报数字+币种。口径正确。

### 租户越权
- ContentModerationNotificationHandler:55-58 和 ContentReviewNotificationHandler:54-57 — 均校验 content.tenantId() == envelope.tenantId()，不一致即结单不投递。跨租户事件最后一道闸在位。
- AdminSecurityAlertNotifier:92-111 — 收件人解析按 role + schoolId/platformWide 双重过滤，且去重截断到 MAX_RECIPIENTS=50。正确。

### 失败态与降级
- 所有薄壳 worker 单任务/单批失败降级为 ERROR 日志后继续下一轮，不中断整轮。
- AccountAnonymizationWorker:105-108 — 单账号失败落跳过表（BLOCKED），后续扫描经 NOT EXISTS 不再取回，不阻塞批内其余行。
- EventBacklogGauges/CommerceAnomalyGauges/ContentReviewSlaGauges — 探针失败保留上次快照并 ERROR，不归零也不外抛。告警连续性优先。
- alertbridge app.mjs:174 — 投递失败后 healthFailure=true，/ready 返回 503；成功后重置 false。正确反映上游状态。

### 契约一致性
- EventPayloads.java — 缺字段/形状不对一律抛 VALIDATION_FAILED（死信），不吞不无限重投。fail-closed 正确。
- EventPayloads.requireLong:44-50 — 未校验 value.isNumber()，字符串 "123" 会被 asLong() 静默转成 123，可能掩盖生产者/消费者类型漂移。P3。

### 可观测性
- 本切片包含 7 个 Gauge/Metrics 类（AccountAnonymizationGauges、CommerceAnomalyGauges、ContentReviewSlaGauges、EventBacklogGauges、MicrometerEventBusMetrics、GaugeSnapshot 支撑），指标命名与 label 纪律一致（消失的 key 归零、多 label 组合进身份）。
- 各 worker 关键路径均有 INFO/WARN/ERROR 日志，失败不静默。

## 4. 功能完备性缺口
本切片为装配/基础设施层，不含面向用户的功能。无上线阻塞缺口。
- alertbridge 健康探针语义需确认 k8s 配置（C 类）。

## 5. findings 明细
### GAPC3-P2-001
- 位置：docker-v2/alertbridge/app.mjs:152-154
- 问题：`/health` 与 `/ready` 端点共享同一段逻辑（`config.ready && !healthFailure`），没有区分 liveness 与 readiness。
- 影响：若 k8s 把 `/health` 配为 livenessProbe，DingTalk webhook 短暂不可用会导致 healthFailure=true→503→pod 被杀死重启，而重启并不能恢复上游连通性，形成重启循环。
- 证据：`if (request.method === 'GET' && (request.url === '/health' || request.url === '/ready')) { const ready = config.ready && !healthFailure; ... }`
- 建议：`/health` 应始终返回 200（进程存活即可），`/ready` 才依赖 upstream 健康。
- 处置：C（需确认 k8s-v2/base/deploy.yaml 里 livenessProbe 指向哪个路径）

### GAPC3-P3-001
- 位置：packages/ui/src/index.ts:12,15-19
- 问题：注释第 12 行列出"ConfirmDialog 确认对话框封装"作为组件清单之一，但实际导出（15-19 行）没有 ConfirmDialog。
- 影响：文档与代码不一致，使用者按注释找组件会找不到。
- 证据：注释 `- ConfirmDialog  确认对话框封装` vs 导出列表仅 Skeleton/LoadingButton/EmptyState/ErrorBoundary/LanguageSwitcher
- 建议：要么补导出，要么从注释删掉。
- 处置：A

### GAPC3-P3-002
- 位置：packages/ui/src/LoadingButton.vue:56,60
- 问题：CSS 类 `.btn-default` 被两处使用——第 56 行作为 type="default" 的按钮样式（background/color），第 60 行作为 size="default" 的尺寸样式（padding/font-size）。
- 影响：当前因两处规则设置的 CSS 属性不重叠而碰巧工作，但后续若任一处新增重叠属性（如都设 padding）会产生难以追踪的覆盖问题。
- 证据：`.btn-default { background: #f3f4f6; color: #374151; }` 和 `.btn-default { padding: 8px 16px; font-size: 14px; }`
- 建议：size 默认类改名为 `.btn-size-default` 或在模板里用不同前缀。
- 处置：A

### GAPC3-P3-003
- 位置：server-v2/.../event/ImRetentionDestroyWorker.java:43、ContentIdempotencyPurgeWorker.java:38
- 问题：直接使用 `Instant.now()` 而非注入 TimeProvider，与同目录其他 worker（AccountAnonymizationWorker、LoginAuditRetentionWorker、MoneyConvergenceSweeper 等）注入 TimeProvider 的模式不一致。
- 影响：单测无法冻结时间做确定性断言；未来切换时钟策略（如 NTP 偏移）需改多处。
- 证据：`Instant now = Instant.now();`（ImRetentionDestroyWorker:43）、`idempotency.purgeExpired(Instant.now())`（ContentIdempotencyPurgeWorker:38）
- 建议：注入 TimeProvider 并改用 time.now()。
- 处置：A

### GAPC3-P3-004
- 位置：server-v2/.../event/EventPayloads.java:44-50
- 问题：requireLong 用 value.asLong()，不先检查 value.isNumber()。字符串数字会被静默转换。
- 影响：生产者把 long 字段写成字符串时，消费端不报错就接受，契约漂移无法被死信机制捕获。
- 证据：`return value.asLong();` 无前置 `value.isNumber()` 校验
- 建议：加 `if (!value.isNumber()) throw VALIDATION_FAILED`。
- 处置：C（需确认 MQ 反序列化是否已保证类型）

## 6. 覆盖账本摘要
全部 45 文件完整读至末行，无异常。详见 GAPC3-ledger.csv。

## 7. 旧结论复核
本切片为补缺批次（GAP），不涉及旧结论复核。

## 8. 死代码与半成品清单
- 无。本切片文件均有明确调用路径：@Scheduled 注解由 Spring 调度扫描、事件 handler 由事件总线路由、Gauge 由 MeterRegistry 注册、UI 组件由 index.ts 导出。
- 备注：AdminExportJobDispatcher、AdminPushTaskDispatcher、CommerceSettlementWorker、CommerceTimeoutDispatcher 等类未标注 @Component，推测由配置类 @Bean 装配（本切片未见配置类，未能确认）。

## 9. 本次审不出结论的问题
- alertbridge 在 k8s 里的 livenessProbe/readinessProbe 实际指向哪个路径——需看 k8s-v2/base/deploy.yaml。
- 未标注 @Component 的 dispatchers 是否真的在 Spring 容器里——需看 bootstrap 配置类。
- alertbridge 的 DingTalk webhook secret 是否在生产环境真的配置了——C 类环境验证。

## 10. 自检
- 抽 3 条 finding 回读：
  1. GAPC3-P2-001 → 回读 app.mjs:152-154，原文一致 ✓
  2. GAPC3-P3-001 → 回读 index.ts:12,15-19，注释有 ConfirmDialog 导出列表无 ✓
  3. GAPC3-P3-002 → 回读 LoadingButton.vue:56,60，两处 .btn-default 确认 ✓
- ledger 覆盖清单 45 行 = inventory 45 行 ✓
- 无"读目录当读文件" ✓
