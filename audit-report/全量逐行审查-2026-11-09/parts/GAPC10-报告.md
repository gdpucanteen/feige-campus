# GAPC10 infrastructure 测试批 + AI 平台服务 逐行审查报告（L1）
> 审查范围：`server-v2/feige-infrastructure/src/test/...`（37 个测试/辅助类）+ `server-v2/feige-platform/pom.xml` + `server-v2/feige-platform/src/main/java/com/feige/v2/platform/ai/*`（7 个主代码类），45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0（末尾 7 个 ai 类按清单 start 从 start+1 读到末行，头部由前一批次覆盖），未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 4；A 3 / B 1 / C 1
- 一句话判断：infrastructure 单测层（RecordingDatabase/MockConnection/scripted HTTP）形状与幂等断言扎实，fail-closed 语义普遍钉死；AI 平台账务链路（扣费/找差/回补/恢复）设计严谨，唯一需要上线前确认的是 `usagesOfAccount` 的归属断言是否在交付层兜底。

## 2. 最致命的 3 条（带 file:line）
1. **[GAPC10-P2-001]** `server-v2/feige-platform/src/main/java/com/feige/v2/platform/ai/AiApplicationService.java:928-939` —— `usagesOfAccount(tenant, accountId, ...)` 没有 `accountId.equals(tenant.actorId())` 校验；同文件 `startTurn` 在 112 行有 `conversation.accountId().equals(tenant.actorId())` 守卫，此处明显缺一道。若交付层透传查询参数即 IDOR。
2. **[GAPC10-P3-001]** `AiApplicationService.java:197-204` —— `gateway.open(...)` 成功后立即 `store.usage(usageId).orElseThrow()` 拼 session；若重读抛异常，已打开的 SSE `Turn` 既没 close 也没人持有，连接泄漏且资金未回补。
3. **[GAPC10-P3-002]** `AiApplicationService.java:642-645` —— `refund()` CAS 冲突时递归自调用，无深度上限（结算幂等键兜底不会双扣，但递归本身应收敛）。

## 3. 逻辑正确性判读

### 3.1 状态机
- `AiTurnSession` 状态机：CHARGED → STREAMING → COMPLETED/FAILED；`replayed()` 以 `turn==null` 判定（AiTurnSession.java:115-117）。`completeTurn` 对 failed/replayed/refunded/doneSeen 缺失各分支分别处理，客户端提前断开（无 done 帧）走 `client_aborted_before_done` 回补（AiApplicationService.java:269-273）。
- `AiConversation` 三态 ACTIVE/ARCHIVED/DELETED，`usable()` 只认 ACTIVE（AiConversation.java:58-60）。
- `AiUsageRecord` 状态：pendingCharge/charged/refundPending/refunded；`recoverStale`（AiApplicationService.java:415-477）用版本 CAS 认领，以结算账本为唯一事实源决定补扣费/补回补，未决账本事实记 `pendingLedgerUnknown` 不擅自回补。

### 3.2 并发/幂等/事务
- 扣费幂等键 `chargeBusinessEventId(actor, turnKey) + ":CHARGE"`（725-727）；找差/回补各有稳定 businessEventId（reconciliation/overage/refundBusinessEventId），结算端口按 businessEventId 幂等。
- 所有 usage 写入走 `store.updateUsage(record, version)` CAS，0 行抛 OPTIMISTIC_LOCK_CONFLICT。
- `requireSameClaim`（729-737）在重放时比对 tenant/conversation/wallet/fingerprint，同键不同体抛 CONFLICT。
- settlement DUPLICATE 响应强制 `findByBusinessEventId` 回读账本事实（verifySettlementReceipt 686-705），不让传输层自称幂等成功。

### 3.3 金额账务
- 全程 `Money.ofMinor(long minor, currency)` + `chargedMinor()` long；未出现 BigDecimal/double 参与计算。
- `AiChargePolicy.ceilPerThousand`（64-70）用 `multiplyExact` + `floorDiv(product+999,1000)` 向上取整到分，注释明确"宁可多估一分"。
- 找差 `deltaMinor = priceOf(actual) - estimate`（60-62），正数补扣、负数退回，两把独立幂等键。
- 回补金额 = `pending.chargedMinor()`（652-655），不按 token 重算。

### 3.4 租户与越权
- `startTurn`：requireSameTenant(108) + 会话归属 actorId(112) + 会话 usable(109)。
- RAG 收窄：`conversation.schoolContext() ? granted : granted.narrowedToUnscopedOnly()`，并断言 `effective.noWiderThan(granted)`（544-547），收窄失败直接 ACCESS_DENIED。
- 引用展示时重新跑 `access.decideBatch`（489-510），策略收紧后旧引用不再泄露原文。
- **缺口**：`usagesOfAccount`（928）与 `conversationsOf`（942）缺归属断言，见 P2-001。

### 3.5 失败态与降级
- AI 供应商不可用：全额回补 + 抛 MAINTENANCE_MODE（199-203）。
- 流中断/缺终止帧：failTurn 回补 + error 帧推给客户端（238-247）。
- 测试侧普遍钉住 fail-closed：未配置病毒扫描/对象存储/搜索/媒体访问全抛 `CAPABILITY_NOT_CONFIGURED(10008)`，delete/release 是安全空操作。
- Redis WS 限流器故障 fail-open（有意设计，见 P3-003）。

### 3.6 契约一致性
- AI 事件 ID 用 `UUID.nameUUIDFromBytes` 确定性派生（stableEventId 382-385），信封字段与 `DomainEventEnvelope.of` 对齐。
- `AiTurnCommand` 构造器对 maxTokens/ragLimit 做钳制（808/811），validate() 再做白名单长度校验。

### 3.7 可观测性
- `metrics.aiUsageCharged("CHARGED"/"REFUNDED")`（190/465/664）。
- 失败原因落到 `AiUsageRecord.failureReason`，事件体带 reason。

### 3.8 测试质量
- 37 个测试文件使用 RecordingDatabase（jOOQ MockConnection）断言 SQL 形状与绑定值，不接真库——这是有意分层（注释 RecordingDatabase.java:22-30 明确），唯一真库语义由 IT 负责。
- 没有 `@Disabled`/assumption 跳过；每个用例都有具体断言。
- Rabbit round-trip 测试（RabbitEventPublisherConsumerRoundTripTest）专门钉死"生产侧头名 = 消费侧 decode 认的头名"，防编译期不报错的两侧漂移。

## 4. 功能完备性缺口
| 缺口 | 位置 | 工作量 | 上线前必须 |
|---|---|---|---|
| usagesOfAccount/conversationsOf 归属断言 | AiApplicationService.java:928/942 | 0.5 人日 | 是（交付层核对后补一行断言） |
| gateway.open 后 usage 重读的 try/finally | AiApplicationService.java:197-205 | 0.2 人日 | 否（DB 抖动极小概率） |
| refund 递归深度收敛 | AiApplicationService.java:642-645 | 0.2 人日 | 否 |
| contextTarget 绑定的 RAG 收窄通道 | AiConversation.java:19-20 注释 | 待 PM 排期 | 否（当前 fail-closed 拒绝） |

## 5. findings 明细
（与 findings.csv 一一对应；详见 csv。）
- GAPC10-P2-001：AiApplicationService.java:928-939，usagesOfAccount 缺 accountId==actorId 校验。B（需 PM/交付层确认是否允许跨账号查询）。
- GAPC10-P3-001：AiApplicationService.java:192-205，gateway.open 成功后重读抛异常 Turn 未关。A。
- GAPC10-P3-002：AiApplicationService.java:641-646，refund CAS 冲突递归无深度。A。
- GAPC10-P3-003：RedisChatFanoutTest.java:186-207，WS 连接限流 Redis 故障 fail-open（有意）。C（入 runbook）。
- GAPC10-P3-004：JooqImRetentionPortTest.java:40-50，测试手工 substring 解析 SET/WHERE。A（测试整洁度）。

## 6. 覆盖账本摘要
- 45/45 文件完整读到末行。末尾 7 个 ai 主代码类清单列实际是「start|总行数」互换（如 AiApplicationService 清单 72|874 = 前批读到 72、本批读 73-末行），已按此执行，未漏行。
- 无异常遗漏项。

## 7. 旧结论复核
本切片无旧报告条目直接对应（infrastructure 测试与 AI 服务为新代码），未做旧结论比对。

## 8. 死代码与半成品清单
- `AiConversation.contextTargetType/Id`（AiConversation.java:32-33）：列已存在但收窄通道未实现，open() 工厂硬置 null（52-56），属"存事实但不启用"，交付层 fail-closed 拒绝非 NONE 绑定。非死代码，是有意的半成品占位。
- 其余无未引用类/方法。

## 9. 本次审不出结论的问题
- usagesOfAccount 的实际调用方（HTTP 交付层）是否恒传 tenant.actorId()——需读 `apps/admin`/`apps/mini-program` 对应 controller 与 `feige-bootstrap` 的 AI 端点才能定。
- AI 供应商真实网关（OpenAI 兼容/SSE 断线行为）未接，turn.poll 与 usage() 的端到端正确性靠真环境验证。
- RecordingDatabase 测试的 SQL 形状断言不能替代真库唯一约束/三值逻辑/DATETIME(6) 精度，这些由 IT 覆盖（本切片未审 IT）。

## 10. 自检
- 抽 3 条 finding 回读核对行号：
  1. GAPC10-P2-001 AiApplicationService.java:935 —— 已回读，确为 `store.usagesOfAccount(accountId, ...)` 调用行，其上无 accountId 比较。成立。
  2. GAPC10-P3-001 AiApplicationService.java:204 —— 已回读，确为 `return new AiTurnSession(store.usage(usageId).orElseThrow(), turn, ...)`，try/finally 缺失。成立。
  3. GAPC10-P3-003 RedisChatFanoutTest.java:206 —— 已回读，确为 `assertThat(limited.tryAcquire(recipient)).as("fail-open...").isTrue()`。成立。
- ledger 与清单文件数比对：清单 45 行，ledger 45 行，一一对应。
- 无"读目录当读文件"：每个文件都用 Read 工具打开过。
