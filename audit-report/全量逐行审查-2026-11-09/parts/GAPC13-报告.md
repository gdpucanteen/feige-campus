# GAPC13 平台层尾巴段（port/push/rating/schedule/search）逐行审查报告（L1）
> 审查范围：server-v2/feige-platform 下 45 个文件的 start+1→EOF 尾巴段；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45（均读到 EOF），部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 3；A 3 / B 0 / C 0
- 一句话判断：本批全是 port 接口尾部、record 访问器、测试桩尾部，无资损/越权/状态机风险；3 条 P3 均为文案与测试桩技术债，不阻断上线。

## 2. 最致命的 3 条
本批无 P0/P1。最严重 3 条即全部 findings（均 P3）：
1. [GAPC13-P3-001] RatingApplicationService.java:511 课程评价服务抛"题库只允许在本校范围内读取"，文案复制自题库模块。
2. [GAPC13-P3-002] AdminPushTaskWorker.java:235-257 手写 indexOf+split 解析 scopeJson，注释自述"避免引入 JSON 库"，受控形状下可用但脆弱。
3. [GAPC13-P3-003] ScheduleTest.java:525-528 Fake usedBytesByOwner 不按 tenantId/ownerId 过滤即求和，配额测试无法发现跨租户泄漏。

## 3. 逻辑正确性判读
- 状态机：CourseRating.publish/deleted 版本+1、countsTowardAggregate 只认 PUBLISHED（CourseRating.java:89-100）；IndexBuildRun succeed/fail 终态由 IndexBuildRunTest.java:75-89 真断言；PageTemplateRepository.repointPublished 带 expectedTemplateVersion 乐观锁（PageTemplateRepository.java:69）。闭合。
- 并发/幂等/事务：ScheduleRepository.ReplaceOutcome.replayed(batchKey,alreadyInserted) 显式幂等返回（ScheduleRepository.java:92-94）；SearchBuildRunRepository.running(alias,phase) 防双重建（SearchBuildRunRepository.java:27）；OutboxRepository.purgePublished 只删 PUBLISHED 终态、DEAD/FAILED 保留作死信（OutboxRepository.java:33-39）。符合"至少一次+幂等"约定。
- 金额账务：本批无金额路径。RatingAggregate.averageBasisPoints()（RatingAggregate.java:128-130）用 BigDecimal→long basis points 存 BIGINT，是评分均值非金额，不涉 Money 绕过；HALF_UP 一致。
- 租户越权：ModerationQueueRepository.listOpenByTargetType 带 tenantId（:43-45）；QuestionBankRepository.listStems 不取 answer 列、findWithAnswer 显式授权（:26-30）；QuestionBankItem.withoutAnswer() 抹答案（:45-47）；SearchMirrorStore.PolicyFilteredQuery 紧凑构造器拒绝 null filter，注释"禁止无条件全量读取"（:99-101）。纵深防御到位。requireSameOrPlatform（RatingApplicationService.java:507-513）判定分支本身正确（activeTenantId 为 primitive long，无 NPE 风险，已核 ViewerAccess.java:18）。
- 失败态降级：SearchPort.SearchUnavailableException.degradedOk 显式区分"可降级 MySQL 镜像"与"必须直接失败"（SearchPort.java:61-74）；SearchApplicationService.placeholderOf 对拒绝文档兜底 MASKED_EXCERPT（:282-286）。无"伪装成功"。
- 契约：本批尾部无 DTO 与 openapi 不一致点。
- 可观测：SearchHit.Backend{ELASTICSEARCH,MYSQL_MIRROR} 用于降级比例监控（SearchHit.java:57-60）。

## 4. 功能完备性缺口
无上线前必须补齐项。3 条 P3 工作量合计约 0.5 人日，可排任意迭代。

## 5. findings 明细
详见 GAPC13-findings.csv。三条均已在第 2 节列要点；证据原文见 csv。

## 6. 覆盖账本摘要
45/45 完整读。每个文件实际末行经 PowerShell Get-Content 核准，与清单 start+lines 差 1 行系尾部空行，无漏读。异常项：无。

## 7. 旧结论复核
本批为尾巴补读，未携带旧结论条目，不适用。

## 8. 死代码与半成品清单
本批无新增死代码。NotificationFactGateway 的 markInboxRead/markAllInboxRead 为 default 抛 UnsupportedOperationException（:67-75），属接口演进期可选方法，实现侧按需覆盖，非死代码。

## 9. 本次审不出结论的问题
- AdminPushTaskWorker.parseScopeList 所解析的 targetScopeJson 由管理端写入，真实线上 JSON 是否永远扁平数组未能静态确认（需 C 类：起 staging 跑一次管理端推送保存）。
- ScheduleTest 配额断言是否真打到了跨租户分支，断言本体在前半段（1-521），本轮桩方法读到但未复核断言。

## 10. 自检
- 抽 3 条 finding 回读：
  1. GAPC13-P3-001 回读 RatingApplicationService.java:511 原文 "题库只允许在本校范围内读取" — 成立。
  2. GAPC13-P3-002 回读 AdminPushTaskWorker.java:235-257 indexOf+split 实现 — 成立。
  3. GAPC13-P3-003 回读 ScheduleTest.java:525-528 stream 未过滤 tenantId — 成立。
- ledger 行数 = 清单 45 行；每个文件均 Read 打开，未"读目录当读文件"。
