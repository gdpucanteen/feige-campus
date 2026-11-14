# GAPC11 补缺批次（feige-platform 尾巴段）逐行审查报告（L1）
> 审查范围：`server-v2/feige-platform/src/main/java/com/feige/v2/platform/{ai,event,jobs,lowcode,media,moderation,notification,operation}` 45 文件 / 约 922 行尾巴段；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读（补缺段）45，部分读 0，未读 0；无 no-gap（所有 start < 实际行数）
- 发现：P0 0 / P1 0 / P2 0 / P3 2；A 2 / B 0 / C 0
- 一句话判断：本批全部是领域对象/记录/工具类的尾巴段（builder、状态迁移、CSV 转义、位运算、记录构造），状态机守卫、版本号 bump、防御性拷贝、URL 白名单整体到位，无阻断上线问题。

## 2. 最致命的 3 条
本批无 P0/P1/P2。两条 P3 均为纵深防御/状态对称性的整洁度问题，不影响上线：
1. [GAPC11-P3-001] `LowcodeSchemaPrecheck.java:723-731` scanDangerous 子串黑名单可被空白/实体编码绕过
2. [GAPC11-P3-002] `CallbackInboxRecord.java:160-165` markManual 无 requirePending 守卫

## 3. 逻辑正确性判读
- **状态机**：Activity.cancelled 仅 OPEN/FULL→CANCELLED、settled 要求 now>=endsAt 且拒 CANCELLED/DRAFT；ActivitySignup.checkedIn 幂等且仅 SIGNED_UP 可签到；DeadLetterEntry.abandon 拒绝资金/交易事件、revertReplay 仅 REPLAYING；DurableJob.resume 仅 BLOCKED/FAILED 且必填 operatorId；InboxEvent.retry 仅 FAILED。整体闭合。
- **并发/幂等/事务**：领域对象状态迁移普遍 bump version（CallbackInboxRecord/DeadLetterEntry/MediaObject/Activity/Announcement）；OutboxEvent.requireLease 同时校验 PUBLISHING 状态与 leaseOwner；NotificationOutcome 紧凑构造对四个通道列表做 List.copyOf 防御性拷贝。
- **金额账务**：本批无金额计算代码。
- **租户越权**：ActivitySignupApplicationService.requireVisibleActivity 跨租户 404 不泄露存在性；AdminAuditService/AdminQueryService 均要求 isAdmin。
- **失败态降级**：NotificationOutcome.businessSafe 对渠道失败不向业务侧抛；InboxConsumerTemplate.deadLetter 把消费失败落 DLQ；DurableJobRunner.NeedsHumanIntervention 显式 BLOCKED 告警。
- **契约一致性**：本批为内部领域类，不涉及 OpenAPI 契约。
- **可观测性**：OutboxPublisher.Outcome.healthy=dead==0 供监控面板；EventBusMetrics 提供 no-op 默认实现。

## 4. 功能完备性缺口
无上线前必须补齐项。两条 P3 均为整洁度/纵深防御加固，工作量 < 0.5 人日。

## 5. findings 明细
- **GAPC11-P3-001**（A）`LowcodeSchemaPrecheck.java:723-731`：scanDangerous 对 JSON 文本节点 toLowerCase 后 contains 四个子串。大小写混排已兜住，但空白分隔（`java\tscript:`）、HTML 实体（`javascript&#58;`）未覆盖，也未扫 `on*=` 内联事件属性。影响低：lowcode schema 由管理端撰写且 allowedExternalUrl 已锁死 feige.com 域。建议改为白名单或用真正解析器。
- **GAPC11-P3-002**（A）`CallbackInboxRecord.java:160-165`：markApplied 调用 requirePending()，markManual 直接置 MANUAL 不校验前置状态。markDuplicate 不守卫是幂等设计；markManual 若被应用服务在 APPLIED 后误调会静默回退。未读调用点，未能确认可达性。建议补 requirePending 或显式状态集合。

## 6. 覆盖账本摘要
45 文件全部在 `GAPC11-ledger.csv` 登记，status=部分读（补缺段 start+1→末行），read_to_line=实际末行。异常项：无。

## 7. 旧结论复核
本批为补缺段，不涉及旧结论复核。

## 8. 死代码与半成品清单
本批无死代码。所有读到的方法均有注释说明用途（如 OutboxEvent.restoreFrom 标注"仓储重装配专用，业务代码不得调用"、InboxEvent 注释说明 Redis TTL 后重放的幂等依据）。

## 9. 本次审不出结论的问题
- GAPC11-P3-002 的可达性需回读 `CallbackInboxRecord` 的应用服务调用点（不在本批清单内）。
- 低code schema 渲染端是否对文本节点做额外转义未在本批范围内。

## 10. 自检
- 抽 GAPC11-P3-001 回读 `LowcodeSchemaPrecheck.java:723-731`：原文 `if (value.contains("javascript:") || value.contains("vbscript:") || value.contains("data:text/html") || value.contains("<script")) issues.add("Schema 包含危险内容");` 行号成立。
- 抽 GAPC11-P3-002 回读 `CallbackInboxRecord.java:160-165`：markManual 方法体确实无 requirePending，而 markApplied(144-150) 有 requirePending，不对称成立。
- 抽 OutboxEvent.requireLease(198-203)：`if (state != OutboxState.PUBLISHING || !Objects.equals(leaseOwner, workerId))` 行号成立。
- ledger 45 行 vs 清单 45 行：一致。
