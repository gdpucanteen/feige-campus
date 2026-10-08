# prelaunch-20261004 证据索引

> **收口报告见 [ASSESSMENT.md](ASSESSMENT.md)**（评估结论、修复台账、未验证清单、Go/No-Go 姿态）。

| 文件 | 内容 |
|---|---|
| phase0-environment.md | 环境盘点（分支/commit/工具链/Docker） |
| phase1-baseline.md | Phase 1 全部门禁结果总表 + 环境教训 |
| defects.md | 缺陷台账：P0×2（已修复）、P1×4（D-B12-001 已修复；余事件域×2 + D-B15-004 窄竞态）、P2×8（D-B15-003 已修复）、构建卫生、并行会话状态登记、未验证清单 |
| commerce-retest-full.log | feige-commerce 独立重跑（154 用例绿） |
| mvn-full-test-retry.log | 全量 reactor 独占跑第一轮（11/12 绿，文件锁插曲） |
| mvn-full-test-final2.log | 全量 reactor：12/12 模块 BUILD SUCCESS（P0 修复后） |
| mvn-full-test-final3.log | **终态全量 reactor：12/12 模块 BUILD SUCCESS（含 D-B26 两项 P1 修复后）** |
| event-fix-test.log | 事件骨干修复验证：platform 777 / web 727 / bootstrap 162 全绿 |
| round2-fix-test.log / round2-targeted-test.log | 交接+提现修复验证日志 |
| mvn-install-refresh.log | install 失败日志（暴露并行改动编译错误，ENV-001 证据） |
| bootstrap-retest.log / bootstrap-recompile.log | bootstrap 补跑受阻证据（35×NoSuchMethodError，已随并行会话收口消失） |
| money-fix-test3.log | 资金修复验证：money+infrastructure 依赖链 775 用例全绿 |
| mvn-integration-test.log | 集成测试：245 用例 238 绿 / 7 红，与 B3 基线逐卡吻合，零新增回归 |
| mvn-full-test-final5.log | **终态全量 reactor（含并行会话表态 actors 特性 + 本轮全部修复）：12/12 模块 BUILD SUCCESS** |
| mvn-integration-test2.log | 集成重跑：事件链路真 broker 全绿（E2E 事件 7/7、死信重放 3/3、Inbox/RETRY/DLX 4/4、publisher confirm 3/3、积压探针 10/10）；7 张并发/性能红卡经查为 ENV-004 环境假红（78 次连接拒绝，与并行会话套件互踩） |
| concurrency-isolated-retest3.log | 安静机器隔离复跑：并发+性能 8/8 全绿（证实假红） |
| u50-rehearsal-retest.log | U50 修复后 V2MigrationRehearsalIT 4/4 绿 |
| pnpm-test-full.log | 前端全量测试（全绿） |
| api-generate.log | api:generate 输出（幂等验证通过） |
| closure-gates.log | 闭门聚合门禁输出 |

## 一句话结论

前端与静态门禁全绿；**终态全量 reactor 12/12 模块 BUILD SUCCESS（含并行会话特性与本轮全部修复的合流）**。本轮八个缺陷修复全部带回归测试锚定并分层验证：资金两 P0 过真库 E2E、事件域 P1 在真 broker 上 27 个用例全绿（E2E 事件链/死信重放/Inbox-RETRY-DLX/publisher confirm）、U50 回滚 BOM 修复后迁移演练首次完整走通 52 条全拆全装、并发/性能负载 IT 隔离复跑 8/8。集成面剩余红卡全部归属并行会话在途特性（二手费快照/论坛通知扇出/读者桶），与 B3 登记一致。

## 本轮代码变更（全部按"测试先行→最小修复"执行）

| 变更 | 文件 | 验证 |
|---|---|---|
| D-B15-001 嵌套重试纪律 | feige-kernel/tx/UnitOfWork.java（新增 inTransaction() 端口）；feige-infrastructure JooqUnitOfWork、MoneyLockContentionGuard（覆写+可重试集合）；feige-money LedgerApplicationService.post() | LedgerNestedRetryTest 2 用例 + 依赖链 775 用例 + 全量 reactor + 集成 |
| D-B15-002 退款在途闸门 | feige-money RefundApplicationService.initiateRefundInTx | RefundAdmissionTest 新用例 + ConcurrentRefundTest 期望值更新 + 真库退款 E2E 绿 |
| D-B12-001 交接资质复核 | feige-commerce ErrandHandoffService（注入 RiderEligibilityPort + confirm 复核）；feige-bootstrap V2CommerceConfiguration（装配） | ErrandHandoffServiceTest.confirmRejectsIneligibleTargetRider + commerce 155 用例 + bootstrap 主代码编译 |
| D-B15-003 提现越态断言 | feige-money WalletApplicationService.rejectWithdrawalInTx | commerce+money 定向测试绿 |
| D-B26-001 毒报文死信化 | feige-platform InboxConsumerTemplate（deadLetterUnprocessed）+ InboxEventDispatcher（委托）；feige-infrastructure RabbitEventConsumer（PayloadUnsealFailure 类型化）；feige-bootstrap V2EventConsumerConfiguration（两类死信分支） | InboxIdempotencyTest 新用例 + platform 777 / web 727 / bootstrap 162 全绿 |
| D-B26-002 结算回执自愈 | feige-bootstrap CommerceSettlementWorker（先路由回执后标记，重放吸收） | CommerceSettlementWorkerTest 新用例×2 + bootstrap 全绿 |
| D-B26-005 类别化重试预算 | feige-platform OutboxEvent.markFailed（DEAD 判定改用 policy.maxAttempts） | OutboxCrashRecoveryTest.retryThenDeadLetter 更新 + platform 777 绿 |
| D-B26-006 租约接管计数 | feige-platform DurableJob.claim（RUNNING 接管增计 attempts） | platform 777 绿 |
| D-B11-002 信用分有界重算 | feige-commerce SecondhandCreditApplicationService.apply（3 次 CAS 重读重算） | commerce 定向绿 |
| MIG-001 U50 回滚 BOM | rollback/U50__secondhand_fee_snapshots.sql（剥离 UTF-8 BOM，内容零改动） | V2MigrationRehearsalIT 定向重跑 4/4 绿——回滚演练首次完整走通 52 条全拆全装；check-v2-migrations PASS |
| D-B26-004 WS 写失败补发 | feige-infrastructure InMemoryRealtimeDelivery（SessionSink→boolean、drain 失败拆除+登记、close 冲刷、onUndelivered 回调）；feige-social DirectMessageApplicationService（recordUndeliveredFromDelivery）；feige-bootstrap V2SocialConfiguration（ObjectProvider 接线） | InMemoryRealtimeDeliveryTest 9/9 + DirectMessagePolicyTest 7/7 + 夹具版本戳修复；四模块链绿 |
| D-B15-004 退款在途唯一（V53） | V53+U53 迁移（生成列 inflight_key + uk_refund_inflight 唯一索引）；JooqRefundOrderRepository 1062 翻译分支 | 三门禁 PASS + V2MigrationRehearsalIT 4/4（真库装拆装）+ JooqRefundOrderRepositoryTest 4/4 |
| D-B11-001 取消 TOCTOU | **未修，降级 P3**：闭合需 expected-state 从端点透传的 API 形状决策（服务层"已支付取消带退款"是超时调度/管理端的合法内部流程，approvalRef 判据不成立） | — |
| 回归测试 | LedgerNestedRetryTest（新）、ErrandHandoffServiceTest（+1）、RefundAdmissionTest（+1）、ConcurrentRefundTest（期望值更新）、InboxIdempotencyTest（+1）、CommerceSettlementWorkerTest（+2）、OutboxCrashRecoveryTest（更新） | — |

第二轮验证时的环境注记（ENV-002/003）：feige-platform 测试编译一度被并行会话新建的 NotificationMutePreferenceTest 编译错误阻断（已由其自行收口）；07:18 起并行会话在编辑 V2ReactionController（表态 actors 分页，import 在途）再次阻断全量 reactor 与集成重跑——**并行收口后必须重跑 `mvn clean test` → `-Pintegration test`（验证事件监听器改动对真 broker 的 EventDeliveryIT）→ assert-surefire-ran**。

静态审查另报事件骨干 P1×2（毒报文、结算回执）与 P2×7，未修（事件域文件与并行会话装配同包，待其收口后处理），见 defects.md。人工面（staging 人工走查/真机矩阵/微信提审/PM 62 项评审/UI 走查）全部未验证。
