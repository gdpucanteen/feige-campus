# GAP2-b21 测试基础设施与共享 UI 组件 逐行审查报告（L1）
> 审查范围：apps/admin/src/test/*、apps/admin/src/utils/*、apps/admin/src/stores/app.spec.ts、apps/mini-program/src/custom-tab-bar/index.json、packages/ui/src/*、server-v2/feige-infrastructure/src/test/**（social/search/realtime/ratelimit/rabbit/notify/mediascan/http/event），45 文件 / 约 6,800 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 5；A 5 / B 1 / C 0
- 一句话判断：本切片为测试辅助层与共享 UI 组件，无资损/越权/状态机风险；唯一 P2 是 LanguageSwitcher 刷新后语言偏好不生效，上线前需修。

## 2. 最致命的 3 条（带 file:line）
1. [GAP2-b21-P2-001] packages/ui/src/LanguageSwitcher.vue:121-134 — onMounted 读 localStorage 但未调 changeLocale，刷新后语言切换不生效
2. [GAP2-b21-P3-004] server-v2/.../RecordingDatabase.java:58-68 — probing 判定仅认 select 开头，CTE 查询会被误判为 DML（当前无实际触发）
3. [GAP2-b21-P3-001] apps/admin/src/test/mount-helper.ts:14-58 — allIconNames 数组数百次重复项（测试辅助，无生产影响）

## 3. 逻辑正确性判读
- **状态机/并发/事务**：本切片为测试代码与 UI 组件，不涉及业务状态机。JOOQ 仓储测试通过 RecordingDatabase MockConnection 钉住 CAS 谓词、唯一键 1062 分类、乐观锁冲突、keyset 分页形状，断言精确到绑定值下标。
- **金额账务**：无金额逻辑。
- **租户越权**：JOOQ 测试中 tenant_id 谓词与绑定均有断言（如 JooqReportRepositoryTest:155-157、JooqCommentRepositoryTest:86-88），跨校/跨租户读取被显式拒绝。
- **失败态降级**：Redis 不可达 → OFFLINE_QUEUED（RedisChatFanoutTest:122-130）、ClamAV 不可达 → ScannerUnavailableException fail-closed（ClamAvVirusScanAdapterTest:114-124）、未配置扫描 → fail-closed（UnconfiguredVirusScanAdapterTest:24-30）、限流 Redis 故障 → DB 兜底桶不 fail-open（RedisRateLimitStoreTest:71-84）。
- **契约一致性**：Rabbit 生产/消费往返报文契约测试（RabbitEventPublisherConsumerRoundTripTest）钉住 occurredAt 头名、租户十六进制解码、业务键事件 ID 拒绝。
- **可观测性**：ResilientHttp 接受 AdapterMetrics.noop()，真实指标由注入侧提供。

## 4. 功能完备性缺口
- **LanguageSwitcher 语言偏好持久化生效**：onMounted 读 localStorage 但未初始化 i18n 实例 → 用户刷新页面后看到选中语言但文案不切换。工作量 0.5 人日，上线前必须修（B 类：需 PM 确认是否所有端都依赖此组件做语言切换）。
- 其余无上线阻断缺口。

## 5. findings 明细
详见 GAP2-b21-findings.csv。6 条 findings：1×P2(B)、5×P3(A)。

## 6. 覆盖账本摘要
45 文件全部完整读，无异常项。详见 GAP2-b21-ledger.csv。

## 7. 旧结论复核
本切片为 GAP 补读批次，无旧结论待复核。

## 8. 死代码与半成品清单
- `packages/ui/src/index.ts:12` 注释提及 ConfirmDialog 但无对应导出文件（ConfirmDialog.vue 不存在或未纳入此包）——半成品/文档不一致。
- `apps/admin/src/utils/frontend-helpers.ts:145-153` escapeHtml 函数已导出但全仓 grep 引用情况未在本切片范围验证。

## 9. 本次审不出结论的问题
- RecordingDatabase 的 MockConnection 不能验证真实 MySQL 的唯一索引冲突行为、DATETIME(6) 精度、三值逻辑——这些由 Testcontainers 集成测试负责，本切片无法确认其覆盖度。
- LanguageSwitcher 的 emoji 在 Windows 不渲染是平台已知限制，非代码缺陷。

## 10. 自检（抽 3 条 finding 回读核对行号）
1. **GAP2-b21-P2-001** LanguageSwitcher.vue:121-134 — 回读 onMounted 块：确实只 `current.value = stored`，无 changeLocale 调用。**成立**。
2. **GAP2-b21-P3-004** RecordingDatabase.java:58-68 — 回读 `probing` 变量：确实只匹配 "select"，CTE/WITH 开头未覆盖。**成立**。
3. **GAP2-b21-P3-001** mount-helper.ts:14-58 — 回读 allIconNames 数组：Minus(行26/28)、Phone(行28/29)、Trophy(行21/51) 等确有重复。**成立**。

ledger 与清单文件数比对：清单 45 行，ledger 45 行，一一对应。
