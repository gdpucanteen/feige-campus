# 肥哥校园 V2 终审缺陷修复执行文档

**文档编号**：PM-EXEC-2026-11-03  
**版本**：v1.2  
**状态**：执行中（2026-11-06 对账）  
**依据**：[PM-FINAL-AUDIT-2026-11-03.md](file:///C:/Users/Admin/Desktop/feige-campus/audit-report/PM-FINAL-AUDIT-2026-11-03.md)  
**执行台账**：[PM-EXEC-PROGRESS-2026-11-03.md](file:///C:/Users/Admin/Desktop/feige-campus/audit-report/PM-EXEC-PROGRESS-2026-11-03.md)  
**适用范围**：`server-v2`、`apps/mini-program`、`apps/admin`、`packages/*`、`scripts/v2`、`docker-v2`、`k8s-v2`  
**目标**：在不动产品边界的前提下，按 P0 → P1 → P2 顺序清除已确认缺陷，补齐运行时证据，把系统从“有条件 NO-GO”推进到“可进入 RC”。

> **执行纪律**：本文件不是愿望清单，是施工图。每张卡必须有“改动点、测试、验收、证据、回滚”。没有证据的卡不能标记完成；没有 PM 决策的卡不能开工。

---

# 0. 一页执行摘要

| 项 | 内容 |
|---|---|
| 起点 | 5 个 P0、14 个 P1、10 个 P2/完善度缺口 |
| 终点 | P0 全清；P1 全修或 PM 书面风险接受；P2 有明确“做/延后/隐藏”结论；Release Gate 证据齐 |
| 最高优先级 | P0-02、P0-03、P0-04、P0-05、P1-01：资金与售后复合状态 |
| 次高优先级 | P0-01、P1-03/04/05：内容合规、审批与 MFA |
| 第三优先级 | P1-02/06/07/08/09/10/11/12/13/14、P2 |
| 关键路径 | P0-02/P0-03 → P0-04 → P1-01/P1-02 → P1-05 → Release Gate |
| 并行泳道 | 内容、跑腿、资金、治理、身份/社交、前端、媒体/产品、发布证据 |
| 禁止事项 | 在 P0 未清前做 UI 打磨/新功能；用“测试通过”代替集成证据；用“配置了”代替真实外部联调；在共享工作树裸 `git stash`/`git add -A` |
| 完成定义 | 代码 + 测试 + 契约/迁移 + 文档 + 证据 + 评审签字，六件套缺一不可 |

---

# 1. 目标、范围与不做什么

## 1.1 目标

1. 修复 5 个 P0：内容定时发布绕过重审、跑腿售后双退、退款在途重投收益、出款双出、跨校红冲。
2. 修复 14 个 P1：强制退款工单、二手退款重投、审批/MFA 覆盖、权限键漂移、DM 请求、注销重注册、通知、媒体删除、自助提现。
3. 对 10 个 P2 做“实现 / 延后并隐藏 / 明确不承诺”的三选一，不允许保留假闭环。
4. 补齐 Docker IT、支付沙箱、双副本 WS、真机 E2E、权限矩阵、恢复演练、容量/性能证据。
5. 形成可签署的 RC 包：代码 SHA、迁移版本、证据目录、风险接受清单。

## 1.2 不做什么

- 不做 V1→V2 数据迁移/双写。
- 不新增食堂/外卖/商城/优惠券/群聊等 products。
- 不为了“功能看起来全”而保留没有消费端的入口。
- 不在 P0 修复期间做无关重构、样式统一、依赖大版本升级。
- 不把“本地单测绿”写成“生产可用”。
- 不修改与本任务无关的其他会话 WIP。

## 1.3 完成定义（DoD）

一张卡只有同时满足以下六项，才能进入 `PM_ACCEPTED`：

1. **代码**：最小修复，符合模块边界；无跨上下文直连。
2. **测试**：单测 + 集成测试（P0/P1 必须）；负例与并发例；无 skipped 疑点。
3. **契约/迁移**：API 变更同步 OpenAPI/生成类型/前后端/契约测试；DB 变更 V* + U* + schema catalog。
4. **文档**：更新相关 runbook/发布说明/风险登记册。
5. **证据**：证据目录含命令、退出码、测试计数、环境、SHA、关键日志/SQL/截图。
6. **评审**：Tech Lead + QA + 对应域 owner；资金/安全项加 Finance/Security 签字。

---

# 2. 当前基线（开工前必须复现）

| 项 | 基线 |
|---|---|
| 契约 | 455 操作 / 374 路径；后端 455 个 Mapping；前端 447 条调用有处理器 |
| 数据 | 140 迁移 / 140 回滚 / 160 表；孤儿表 0 |
| 静态门禁 | 10 个全部 `EXIT=0` |
| 契约测试 | 202/202 |
| 类型检查 | admin/mini `vue-tsc --noEmit` 通过 |
| 后端编译 | `mvn test-compile` 通过 |
| 运行时 | Docker IT、支付沙箱、双副本 WS、真机 E2E **未跑** |
| 发布结论 | P0 未清前 NO-GO |

**开工第一步**：在目标分支复跑基线，记录 SHA 和退出码。若基线本身已红，先修基线或明确“存量红”，不得把存量红混入本次卡。

---

# 3. 执行原则

1. **Stop-the-line**：P0 未清，不进入 P1 的功能开发；P0 修复期间冻结同域非必要改动。
2. **Test-first**：每张 P0/P1 先写能复现旧错误的测试，确认红，再修到绿。测试必须能失败，不能只写 happy path。
3. **一卡一分支一证据目录**：分支名 `fix/pmx-<card>`；证据目录 `audit-evidence/<date>-<card>/`。
4. **No false PASS**：记录 `Tests run/Failures/Errors/Skipped`；Docker 不可用、外部未配置、测试被跳过时，只能记“未验证”。
5. **契约先行**：改 API 先改 OpenAPI，再生成类型，再改前后端，最后跑契约测试。
6. **迁移可回滚**：每个 `V*` 必须有对应 `U*`；迁移号在分支切出时现取，禁止硬编码固定号。
7. **金额只走账本**：任何余额变更只能经 `LedgerApplicationService`，禁止业务侧直接 UPDATE 余额。
8. **状态机唯一入口**：不得在 Controller/前端绕过聚合状态迁移；不得新增“旁路直改状态”。
9. **权限双写一致**：菜单键、拦截器键、目录键、测试四处必须同源；改一处必须全改。
10. **共享工作树纪律**：先 `git status`；只 stage 本卡文件；禁止裸 `git stash`/`git stash pop`；pre-commit 可能自动 add 生成物，提交后按 numstat 对账。
11. **不扩大范围**：发现新缺陷先登记到风险登记册，不顺手修；P0 期间只修 P0 和其直接依赖。
12. **PM 决策门**：D1–D8 未决的卡只能做“技术准备”，不能落业务行为。

---

# 4. 角色与 RACI

| 角色 | 职责 |
|---|---|
| PM | 决策 D1–D8；确认首发范围；接受/拒绝 P1 风险；签 RC |
| Tech Lead | 架构/跨域方案；合并闸门；冲突裁决；Release Gate |
| Content Backend | P0-01、P1-12、内容审核链路 |
| Commerce Backend | P0-02、P0-03、P1-01、P1-02、二手/跑腿状态机 |
| Money Backend | P0-04、P0-05、P1-14、对账/补偿/出款 |
| Governance Backend | P1-03/04/05、权限/审批/MFA/审计 |
| Identity/Social Backend | P1-09、P1-10、P1-11、P1-12 |
| Admin Frontend | 权限矩阵、提现/审批/MFA/通知/媒体 UI |
| Mini Frontend | 通知、提现、订单/售后、真机 |
| QA | 测试设计、并发/负例、E2E、证据验收 |
| DevOps/SRE | Compose/K8s、能力矩阵、备份恢复、告警、证据环境 |
| Security | 审批/MFA/租户隔离/越权/回调验签复核 |
| Finance Ops | 出款/退款/对账/补偿口径与沙箱对账 |

**RACI 简表**

| 工作流 | R | A | C | I |
|---|---|---|---|---|
| 内容/审核 | Content Backend | Tech Lead | PM/QA | Security |
| 跑腿/售后 | Commerce Backend | Tech Lead | Finance/QA | PM |
| 资金/出款 | Money Backend | Tech Lead | Finance/Security | PM |
| 治理/RBAC | Governance Backend | Tech Lead | Security/QA | PM |
| 身份/社交 | Identity/Social Backend | Tech Lead | QA | PM |
| 前端 | Admin/Mini Frontend | Tech Lead | PM/QA | Design |
| 发布证据 | DevOps/SRE | Tech Lead | QA/Security | PM |

---

# 5. 状态机与证据等级

## 5.1 卡状态

`TODO → READY → IN_PROGRESS → CODE_DONE → TEST_PASS → EVIDENCE_ATTACHED → PM_ACCEPTED`

异常状态：`BLOCKED`（写明阻塞人和所需决策）、`DEFERRED`（PM 书面同意）、`REOPENED`（证据不足/回归失败）。

## 5.2 证据等级

| 等级 | 含义 | 适用 |
|---|---|---|
| E0 | 无证据 | 不允许完成 |
| E1 | 单测通过 | 仅内部草稿 |
| E2 | Testcontainers/集成测试通过 | P0/P1 最低要求 |
| E3 | 支付沙箱/双副本 WS/真机/E2E | 外部与端上功能最低要求 |
| E4 | 生产/预发灰度观测 | RC 后验证 |

**P0/P1 不得以 E1 结卡；涉及外部渠道的不得以 E2 结卡。**

---

# 6. 总体排期（相对，按周批次）

| 阶段 | 内容 | 出口条件 |
|---|---|---|
| Phase 0 | 对齐、冻结、复现基线、PM 决策 D1–D8、分支/证据目录 | D1–D8 有结论；基线 SHA 记录 |
| Phase 1 | P0-01～P0-05 | 5 张 P0 全部 E2；资金项加沙箱/并发 |
| Phase 2 | P1-01～P1-14 | 14 张 P1 全修或 PM 风险接受；E2/E3 |
| Phase 3 | P2-01～P2-10 + 外部能力 | 每项“做/延后/隐藏”有结论；无假入口 |
| Phase 4 | RC 证据包 | Release Gate 全绿；签字 |

> 排期不是承诺，按团队规模调整；P0 不建议压缩。P0-02/P0-03/P0-04 必须串行评审资金口径，避免边修边改账。

---

# 7. 工作流与依赖

| 泳道 | 卡 | 依赖 |
|---|---|---|
| WS-A 内容 | P0-01、P1-12 | 无（P1-12 可与 P0-01 并行） |
| WS-B 跑腿/售后 | P0-02、P0-03、P1-01、P1-02 | P1-01 依赖 D2；P1-02 与 P0-03 同域 |
| WS-C 资金/出款 | P0-04、P0-05、P1-14 | P0-04 依赖 D1/D3 的资金口径；P1-14 依赖 D1 |
| WS-D 治理 | P1-03、P1-04、P1-05、P1-06、P1-07、P1-08 | P1-03/04 依赖 D2；P1-05 依赖 D3 |
| WS-E 身份/社交 | P1-09、P1-10、P1-11 | P1-10 依赖 D4 |
| WS-F 媒体/产品 | P1-13、P2-01、P2-02、P2-03、P2-05、P2-06 | P1-13 依赖 D5；P2 依赖 D7 |
| WS-G 前端/体验 | P1-06/07/08/11/12/14、P2-10 | 对应后端卡 |
| WS-H 发布证据 | 无代码卡 | 所有卡 |

**关键路径**：P0-02/P0-03 → P0-04 → P1-01/P1-02 → P1-05 → RC。  
**可并行**：P0-01 与资金线并行；P1-06/07/08 与后端治理并行；P2 在 P1 稳定后启动。

---

# 8. P0 执行卡

## PMX-P0-01 定时发布帖编辑后绕过重审

| 项 | 内容 |
|---|---|
| 严重级别 | P0 |
| Owner | Content Backend |
| 依赖 | 无 |
| 根因 | `Content.editContent` 只在 `PUBLISHED` 时清 review；`UNDER_REVIEW` 的定时帖保留旧 review；`publishIfDue` 只看 review.approved |
| 改动点 | `Content.editContent`、`Content.approve/publishIfDue`、`ContentApplicationService.applyMachineOutcome` |
| 实施 | 1）`requiresReview && status==UNDER_REVIEW && review!=null` 时清空 `review`、`publishAt`、旧 `machineDecision`；重置 `submittedAt/reviewDueAt`。2）编辑后机审 PASS 可重新 `approve` 并按原 `scheduledAt` 重排；RISKY/ERROR 保持无 review、无 publishAt。3）`publishIfDue` 增加防御：review 为空/未批准/`publishAt` 为空一律返回 null。 |
| 测试 | 单测：`ContentScheduledEditReviewTest`（RISKY、PASS、无排期、已发布编辑回归）。集成：`ContentScheduledPublishIT`（编辑后到点不发布；干净内容到点发布）。负例：编辑后 RISKY 仍不得发布。 |
| 验收 | 场景 1：过审定时帖改违规正文 → 状态 UNDER_REVIEW、review null、publishAt null、到点不发布。场景 2：改干净正文 + 机审 PASS → 重新过审并按原时间发布。 |
| 证据 | surefire XML、测试名、关键状态 SQL 快照、调度日志。 |
| 回滚 | 无迁移；回退代码即可。若 PM 要求“编辑一律人工重审”，去掉机审 PASS 自动重新 approve 的分支。 |
| 风险 | 机审 PASS 自动重新排期可能是产品政策；需 PM/内容负责人确认。 |

## PMX-P0-02 跑腿售后期争议可重复裁决，派生两笔退款

| 项 | 内容 |
|---|---|
| 严重级别 | P0 |
| Owner | Commerce Backend |
| 依赖 | 无（与 P0-03 同域，建议同一分支评审） |
| 根因 | `resolvePostCompletionDispute` 只校验 settlementState；`PaymentState.refundable()` 含 REFUND_REQUESTED；每次裁决生成新 ticket 并覆盖 `pendingRefundTicket` |
| 改动点 | `ErrandOrder.resolvePostCompletionDispute`、`ErrandDisputeService.resolvePostCompletionDispute`、管理端售后 UI |
| 实施 | 1）裁决前若 `pendingRefundTicket != null` 抛 `TRADE_STATE_TRANSITION_DENIED`（在途退款未回执）。2）应用服务在生成 ticket 前先做同一守卫，避免白生成 T2。3）管理端订单详情暴露 `pendingRefundTicket`/退款状态，售后按钮据此禁用。4）可选：`openPostCompletionDispute` 提前 409，给用户更清晰文案。 |
| 测试 | 单测：第一次 uphold 生成 T1；第二次 open+resolve → 拒绝；`pendingRefundTicket` 仍为 T1。集成：两次裁决并发只一笔退款命令；T1 回执可正常完成。 |
| 验收 | 同一订单任何时刻最多一条在途退款；第二次裁决返回 409；不产生第二条 settlement command。 |
| 证据 | 状态机单测、并发 IT、`settlement_record` 行数、命令队列行数。 |
| 回滚 | 无迁移；回退代码。若已产生脏数据，需人工对账脚本，不允许自动重复退款。 |
| 风险 | 退款在途时用户可能确有第二笔售后诉求；产品需决定“等回执后再开”还是“允许开单但禁止裁决”。 |

## PMX-P0-03 跑腿退款在途时结算扫描重投骑手收益

| 项 | 内容 |
|---|---|
| 严重级别 | P0 |
| Owner | Commerce Backend |
| 依赖 | P0-02（同一售后状态机） |
| 根因 | `SETTLEMENT_SUBMIT` completed 分支只判 SETTLED；`earningCommand` 不判退款在途 |
| 改动点 | `ErrandCompletionService`、`ErrandOrder.earningCommand` |
| 实施 | 1）completed 分支在 `paymentState == REFUND_REQUESTED` 时返回 empty。2）`earningCommand` 增加防御性 invariant：退款在途不得生成骑手收益命令。3）保持 `attemptAutoCompletion` 的 `refundInFlight` 阻断不变。 |
| 测试 | 单测：completed + settlement FAILED + REFUND_REQUESTED → 不生成 earning command。集成：退款在途时跑 `SETTLEMENT_SUBMIT` 扫描，骑手钱包不变。回归：正常 completed 单仍只放款一次。 |
| 验收 | 退款在途期间骑手收益命令数为 0；退款完成/失败后按业务规则恢复。 |
| 证据 | 扫描前后 `commerce_settlement_command` 与 `ledger_entry` 行数、骑手账户余额快照。 |
| 回滚 | 无迁移；回退代码。 |
| 风险 | 若存在“部分退款后仍应结算剩余”的产品规则，需单独设计，不在本卡夹带。 |

## PMX-P0-04 真实出款双出

| 项 | 内容 |
|---|---|
| 严重级别 | P0 |
| Owner | Money Backend + Finance Ops |
| 依赖 | D1（自助提现是否首发）、D3（资金 MFA） |
| 根因 | `ACCEPTED_ASYNC` 仍 PENDING，可被驳回/超时解冻；同步成功后账本失败直接解冻不冲正 |
| 改动点 | `settlement_record` 迁移（channel_ref/channel_accepted_at）、`WalletApplicationService.completeWithdrawal/rejectWithdrawal/reconcileTimeoutInTx/releaseFailedPayout`、`V2AdminWithdrawalController`、UI、durable job |
| 实施 | 1）受理成功持久化渠道引用与 `channel_accepted_at`。2）`rejectWithdrawal` 仅允许 `PENDING && channel_accepted_at == null`。3）受理后不再“超时即解冻”：保持冻结，置人工核实状态并开 `SETTLEMENT_STUCK` 补偿工单；禁止自动解冻。4）同步成功但账本失败：不自动解冻，开补偿工单。5）渠道确认失败才允许解冻；渠道确认成功则由对账落 SETTLED。6）UI 增加“已受理待对账”，隐藏驳回；补偿工单可追踪。 |
| 测试 | 单测：ACCEPTED_ASYNC 后 reject → 409；超时 → 不解冻；渠道失败 → 解冻；渠道成功 → SETTLED。集成：并发 complete/reject/reconcile；账本失败不解除冻结。E3：微信沙箱真实受理/回调。 |
| 验收 | 渠道已受理/已打款时余额绝不解冻；所有冻结都有唯一出口（渠道失败/人工核实/账本成功）。 |
| 证据 | 沙箱回执、`settlement_record` 状态、`ledger_entry` 分录、账户余额快照、补偿工单。 |
| 回滚 | 迁移 U*；若已产生受理数据，禁止简单回滚到旧逻辑，必须保留冻结与补偿工单。 |
| 风险 | 资金冻结时间变长，客服压力上升；需 Finance Ops 定义人工核对 SLA。 |

## PMX-P0-05 跨校资金红冲

| 项 | 内容 |
|---|---|
| 严重级别 | P0 |
| Owner | Money Backend + Security |
| 依赖 | 无 |
| 根因 | `reverseAsCompensation` 只校验工单 OPEN；不校验原分录租户/工单绑定；红冲后不推进工单 |
| 改动点 | `ReconciliationApplicationService.reverseAsCompensationInTx`、`compensation_case` 迁移（绑定 original_business_event_id）、管理端红冲入参 |
| 实施 | 1）校验 `posting.tenantId == case.tenantId`。2）校验 `originalBusinessEventId` 属于该工单差异（新增绑定列或明细）。3）红冲成功后同事务推进/关闭工单；重复使用同一工单拒绝。4）管理端红冲只从工单详情带出原事件，不允许自由输入。 |
| 测试 | 单测：跨租户拒绝；工单不匹配拒绝；重复红冲拒绝；正常红冲关闭工单。集成：A 校管理员 + B 校事件 → 403/404；同工单二次红冲 → 409。 |
| 验收 | 跨校事件无法红冲；同一工单不能被反复消费；红冲后工单状态可见。 |
| 证据 | 跨租户测试日志、`ledger_entry` 未新增、`compensation_case` 状态。 |
| 回滚 | 迁移 U*；若新增绑定列，回滚前先清理测试数据。 |
| 风险 | 历史工单缺少 original event 绑定；需一次性回填/标记，不能默认放行。 |

---

# 9. P1 执行卡

## PMX-P1-01 强制退款审批号当工单号

| 项 | 内容 |
|---|---|
| Owner | Commerce Backend + Admin Frontend |
| 依赖 | D2（审批范围） |
| 修正 | 强制退款请求增加独立 `refundTicketId`（或从订单 `pendingRefundTicket` 读取）；审批单号只做审批引用；管理端订单详情暴露在途工单。 |
| 测试 | 第一次强制退款成功；失败后重试复用同一 ticket；换审批但同 ticket 可重放；换 ticket 被拒。 |
| 验收 | 审批与退款工单解耦；重试不产生第二笔退款。 |
| 证据 | 单测 + 集成 + 管理端 E2E。 |

## PMX-P1-02 二手退款队列失败无重投

| 项 | 内容 |
|---|---|
| Owner | Commerce Backend + Money Backend |
| 依赖 | P0-03（同域） |
| 修正 | 增加退款失败回执消费者或 `REFUND_SUBMIT` 扫描：已取消/待退款且 `pendingRefundTicket != null` 的订单按同一 ticket 重投；资金侧 REJECTED 行允许条件复位。 |
| 测试 | 队列拒绝/回执丢失后自动重投；不产生第二笔退款；正常退款不受影响。 |
| 验收 | 退款命令失败后订单不会永久卡死；重投幂等。 |
| 证据 | 队列/结算表行数、重投日志、退款最终状态。 |

## PMX-P1-03 审批中心覆盖范围

| 项 | 内容 |
|---|---|
| Owner | Governance Backend |
| 依赖 | D2 |
| 修正 | 二选一，不允许半状态：A）扩展审批中心到全部 20 个 `requiresApproval` 动作；为 12 个跑腿/履约动作和 `BALANCE_ADJUST` 定义可执行的 targetType/action 映射，不能执行的 action 不得假装支持；B）明确只有资金类动作需要审批，删除非资金动作的 `requiresApproval` 标记，改用权限+理由+审计。 |
| 测试 | 20 个动作矩阵：每个动作能建单/被拒绝的路径明确；合法审批单可执行；无 targetType 的动作不能创建。 |
| 验收 | 审批中心能覆盖的 action 与 `requiresApproval=true` 集合一致；不再存在“要求审批但无法建单”的动作。 |
| 证据 | 20 个动作矩阵测试；审批单/审计表 SQL 对账。 |

## PMX-P1-04 审批单统一校验

| 项 | 内容 |
|---|---|
| Owner | Governance Backend |
| 依赖 | P1-03 |
| 修正 | 所有 `requiresApproval=true` 的入口统一走 `ApprovalApplicationService`（或共享 `requireApproved`）；禁止只判 `approvalId != null`。统一校验：存在、属于本租户、APPROVED、动作/目标/金额匹配、未使用、未过期。 |
| 测试 | 随机 UUID 被拒；不存在/未通过/不匹配/已使用/跨租户审批被拒；合法审批单动作/目标/金额匹配；并发执行只有一笔成功。 |
| 验收 | `operation_audit.approval_ref` 都能反查到真实审批单；任意非空 UUID 不再能冒充审批。 |
| 证据 | 12 个跑腿/履约动作 + `BALANCE_ADJUST` 的拒绝/放行矩阵；审批单/审计表 SQL 对账。 |

## PMX-P1-05 强制退款/提现放款 MFA

| 项 | 内容 |
|---|---|
| Owner | Governance Backend + Money Backend + Admin Frontend |
| 依赖 | D3 |
| 修正 | `HighRiskAction` 增加提现放款/驳回；`V2AdminOrderController` 资金动作调用 `requireSecondFactor`；`V2AdminWithdrawalController` 同样；管理端提交 OTP。 |
| 测试 | 未绑 MFA 拒绝；错码锁定；正确码放行；审批+MFA 双闸顺序正确。 |
| 验收 | 未绑 MFA 的管理员无法强制退款/提现放款；审计含 MFA 事实。 |
| 证据 | 单测 + E2E + 审计行。 |

## PMX-P1-06 页面发布权限键漂移

| 项 | 内容 |
|---|---|
| Owner | Governance Backend + Admin Frontend |
| 修正 | 二选一并写死语义：A）`POST /admin/pages` 允许 `miniapp.pages`（发布岗可发布，`miniapp.editor` 管草稿/装修）；B）菜单改用 `miniapp.editor`，`miniapp.pages` 降为只读列表。同步菜单/拦截器/目录/测试。 |
| 测试 | 仅 `miniapp.pages` 角色能发布或看不到菜单；仅 `miniapp.editor` 角色能编辑但不能发布；平台/校级管理员回归。 |
| 验收 | 无“菜单可见但发布 403”；无“有发布权但无入口”。 |

## PMX-P1-07 安全策略页跨权限键

| 项 | 内容 |
|---|---|
| Owner | Governance Backend + Admin Frontend |
| 修正 | IP 白名单段按 `security.ip-whitelist` 独立显隐；或把 `security.ip-whitelist` 作为该页的 alt key。不要把两个键混成一个。 |
| 测试 | 仅 `security.policy` 角色看不到 IP 段；仅 `security.ip-whitelist` 角色不能改策略但能管 IP；平台管理员两者都可用。 |
| 验收 | 页面可见范围与接口权限逐段一致。 |

## PMX-P1-08 积分商城核销 tab 跨键

| 项 | 内容 |
|---|---|
| Owner | Governance Backend + Admin Frontend |
| 修正 | 核销 tab 按 `growth.redemptions` 隐藏；目录配置保留 `growth.rewards`。不要给 rewards-only 角色授予核销权。 |
| 测试 | 仅 `growth.rewards` 角色看不到核销 tab；仅 `growth.redemptions` 角色无目录入口但有核销入口（或菜单拆分）；平台管理员全量。 |
| 验收 | tab 可见性与接口权限一致。 |

## PMX-P1-09 陌生私信发起方自己接受

| 项 | 内容 |
|---|---|
| Owner | Identity/Social Backend |
| 修正 | `Conversation.acceptRequest` 增加 `requireReceiver`；应用服务补方向校验。 |
| 测试 | 发起方 accept → 403/400；接收方 accept → 成功；重复 accept 幂等。 |
| 验收 | 请求态 3 条上限不可被发起方解除。 |

## PMX-P1-10 注销后不能重注册

| 项 | 内容 |
|---|---|
| Owner | Identity Backend |
| 依赖 | D4 |
| 修正 | 若允许重注册：`identifierTaken` 排除 DELETED 账号；旧凭据/微信绑定按墓碑或迁移释放；注册新建账号并审计。若永久禁止：保持现状但改文案/隐私政策，提供人工申诉通道。 |
| 测试 | 注销后同手机号注册；同 openid 登录；旧账号数据保留期；并发注册唯一键。 |
| 验收 | 行为与 D4 一致；无重复账号/串号。 |

## PMX-P1-11 通知类目空页 + hasMore

| 项 | 内容 |
|---|---|
| Owner | Mini Frontend |
| 修正 | 当本页过滤为空且 hasMore=true，保持 `state='success'` 并显示加载更多，或自动拉下一页直到非空/到底；不要进入 empty。 |
| 测试 | 低频类目首屏空 + hasMore；点击加载更多能继续；到底显示 noMore。 |
| 验收 | 用户能翻到该类目后续通知。 |

## PMX-P1-12 举报结果通知没有结论

| 项 | 内容 |
|---|---|
| Owner | Content/Social Backend + Mini Frontend |
| 修正 | 通知负载带 `outcome`（UPHELD/REJECTED）、理由摘要、目标路由；前端 SYSTEM/REPORT 落地页显示结论。 |
| 测试 | 举报成立/驳回各一条通知；文案/路由正确；隐私脱敏。 |
| 验收 | 举报人无需联系客服即可知道结果。 |

## PMX-P1-13 媒体删除链

| 项 | 内容 |
|---|---|
| Owner | Platform Backend + Compliance |
| 依赖 | D5 |
| 修正 | 二选一：A）实现媒体删除/内容级联，调用 `retire()` 并让回收 worker 处理；B）明确“媒体仅逻辑保留/桶生命周期”，更新隐私政策与运营口径，并加监控。 |
| 测试 | 删除帖子/注销后媒体对象状态；7 天回收；引用释放；签名 URL 失效。 |
| 验收 | 代码行为与对外承诺一致；无“删帖不删图”的隐性承诺。 |

## PMX-P1-14 自助提现 capability 与 POST

| 项 | 内容 |
|---|---|
| Owner | Money Backend + Mini Frontend |
| 依赖 | D1 |
| 修正 | 二选一：A）实现 POST 调 `requestWithdrawal`，capability 与真实可用同源；B）首发关闭：capability 恒 false、前端隐藏入口、文案“暂不可用”。 |
| 测试 | capability/POST 一致；关闭时无入口；开启时完整提现/驳回/对账。 |
| 验收 | 不再出现“显示可提现但必 503”。 |

---

# 10. P2 / 完善度执行卡

| ID | 事项 | 处置建议 | 验收 |
|---|---|---|---|
| PMX-P2-01 | 广告位 C 端消费 | D7：实现当前在投读取+曝光，或隐藏后台入口并标记“仅后台” | 后台配置有消费端，或明确不承诺 |
| PMX-P2-02 | 课程课表/课件 | D7：补学生端端点/页面，或从产品范围移除 | 学生端能用或明确没有 |
| PMX-P2-03 | 骑手收益明细 | 补按单明细接口/页面 | 运营可按单查收益 |
| PMX-P2-04 | Feed 权重/个性化 | 补配置键+算法，或把 UI 改名“模式设置” | 不要再展示只读假权重 |
| PMX-P2-05 | 低代码审批/灰度 | 做角色+灰度读路径，或明确 v1 不承诺 | 发布流程与对外承诺一致 |
| PMX-P2-06 | 安全策略阈值 | 补键+UI+告警，或删除隐藏控件 | 页面不出现不可生效控件 |
| PMX-P2-07 | AppID/隐私/域名 | 发布资产清单 | 真机可登录，非 touristappid |
| PMX-P2-08 | tracing/集中日志 | 接入 OTel/Loki 或登记为缺口 | 排障有链路/日志 |
| PMX-P2-09 | 运行时 OpenAPI | 决定是否加 springdoc；否则文档写清 | 联调口径统一 |
| PMX-P2-10 | 通知未读数按类目 | 服务端按 category 返回未读数 | 切换类目数字正确 |

---

# 11. 跨卡工程约束

## 11.1 API 变更

1. 先改 `packages/api-contract/openapi.yaml`。
2. `pnpm api:generate`。
3. 后端 DTO/Controller、前端类型/调用同步。
4. 契约测试 + `node scripts/v2/check-contract-sync.mjs`。
5. 管理端新端点必须登记权限键；列表必须有 bounded/list 语义。

## 11.2 DB 迁移

1. 每个 `V*` 配 `U*`；当前最新 V140，新迁移号在分支切出时现取。
2. 同步 `schema_catalog`、`check-schema-catalog.mjs`、`check-v2-migrations.mjs`。
3. 禁止对生产执行 `clean`；`baseline-on-migrate=false`。
4. 资金表变更必须给回填/对账方案，不默认放行历史数据。

## 11.3 权限

1. 菜单 `menu.ts`、`AdminPermissionInterceptor`、`AdminPermissionCatalog`、权限测试四处同步。
2. 新权限键必须登记目录；自定义角色只允许目录内键。
3. 危险按钮按权限隐藏，不能只靠接口 403。

## 11.4 事件

1. 新事件必须有消费者、幂等键、死信策略、指标。
2. 消费失败必须可观测；不能“投递即成功”。
3. 生产必须 `EVENTS_TRANSPORT=rabbit`。

## 11.5 资金

1. 余额只经账本；禁止直接改余额。
2. 每个资金动作有幂等键、事务边界、并发测试。
3. 网络调用不持行锁；先渠道后账本必须设计失败态。
4. 账实差异只能进补偿工单，禁止静默修余额。

## 11.6 前端

1. 写操作必须 busy 防重复 + 幂等键。
2. loading/empty/error/success/submitting 五态。
3. 失败不得伪装成功；空页有 hasMore 时要有加载更多。
4. 真机验证不能只靠单测。

## 11.7 共享工作树

1. 开工前 `git status`；确认没有别人的未提交改动被卷入。
2. 只 stage 本卡文件；禁止 `git add -A`。
3. 禁止裸 `git stash`/`git stash pop`；如必须，使用唯一 tag 并 `apply` 指定 entry。
4. pre-commit 可能自动 add 生成物；提交后按 `git show --stat` 对账。
5. 迁移号/卡号先扫现网，避免与其他泳道冲突。

---

# 12. 测试与证据计划

## 12.1 测试层级

| 层级 | 用途 | 适用 |
|---|---|---|
| 单测 | 状态机/纯函数/权限匹配 | 所有卡 |
| Testcontainers IT | 真 MySQL/Redis/Rabbit 行为 | P0/P1 资金/状态机 |
| 契约测试 | OpenAPI/生成类型/前后端 | API 变更 |
| E2E | 管理端权限矩阵/支付流程 | P1/P2 |
| 沙箱 | 微信支付/退款/转账 | 资金/提现 |
| 双副本 | WS/Rabbit 跨实例 | DM/通知 |
| 真机 | 小程序构建/支付/隐私/暗色 | 端上 |
| 压测/容量 | p95/慢 SQL/队列积压 | RC 前 |
| 恢复演练 | 备份/恢复/RTO/RPO | RC 前 |

## 12.2 必跑命令

```bash
cd server-v2 && mvn -B -ntp clean test
cd server-v2 && mvn -B -ntp -Pintegration test        # 需要 Docker
cd server-v2 && mvn -B -ntp -Pci verify -DskipTests
pnpm api:generate && pnpm type-check && pnpm test
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-gate-runtime.mjs --json
node scripts/v2/payment-sandbox-harness.mjs
node scripts/v2/recovery-drill.mjs
```

## 12.3 证据目录规范

```text
audit-evidence/<yyyyMMdd>-<card>/
  README.md            # 环境、SHA、命令、结论
  command.log          # 原样输出 + exit code
  surefire/            # 相关 XML
  jacoco/              # 覆盖率（如适用）
  sql/                 # 关键前后快照
  api/                 # 请求/响应脱敏样例
  screenshots/         # UI/真机
  signoff.md           # QA/Security/Finance 签字
```

## 12.4 证据必须回答

- 在哪个 SHA、哪个环境、哪个迁移版本上跑的？
- 跑之前能否复现旧 bug？
- 跑之后哪些测试从红变绿？
- `Tests run/Failures/Errors/Skipped` 各多少？
- 有没有测试被跳过？为什么？
- 资金项的账本/余额/命令队列前后各多少？
- 外部渠道是沙箱还是 mock？mock 不算 E3。

---

# 13. Release Gate 与 Go/No-Go

| 判据 | 通过条件 | 证据 |
|---|---|---|
| P0-01 | 定时帖编辑后不发布 | E2 + 场景录像/日志 |
| P0-02 | 售后只退一笔 | E2 + 并发 |
| P0-03 | 退款在途不重投收益 | E2 + 账本快照 |
| P0-04 | 出款不双出 | E3 沙箱 + 并发 |
| P0-05 | 跨校红冲被拒 | E2 + 安全签 |
| P1 治理 | 审批/MFA/权限矩阵 | E2/E3 + 签字 |
| 外部能力 | staging/prod 能启动 | 启动日志 + 能力矩阵 |
| 真机 | 登录/支付/WS/通知 | 真机截图/录像 |
| 恢复 | 备份恢复 RTO/RPO | 演练报告 |
| 观测 | 告警送达/看板 | Alertmanager 截图 |

**NO-GO 条件（任一）**：

- 任一 P0 未过 E2；
- P0-04 未过沙箱；
- 生产能力矩阵缺项导致启动失败；
- 权限矩阵出现“菜单可见但 403”且无 PM 接受；
- 资金项有 skipped 测试或 mock 冒充沙箱；
- 证据目录缺 SHA/命令/退出码。

---

# 14. 风险与回滚

| 卡 | 主要风险 | 回滚 |
|---|---|---|
| P0-01 | 机审 PASS 自动重排期不符合产品 policy | 回退代码；改为人工重审 |
| P0-02 | 用户第二诉求被阻塞 | 保留 open，裁决前提示等待回执 |
| P0-03 | 部分退款后结算规则 | 不在本卡夹带；单独产品设计 |
| P0-04 | 资金冻结变长、客服压力 | 保留冻结+补偿工单，不做自动解冻；人工核对 SLA |
| P0-05 | 历史工单缺绑定 | 回填/标记，不放行未知 |
| P1-01 | 管理端字段变更 | 兼容旧请求/灰度 |
| P1-10 | 注销重注册数据边界 | 先定 D4，再迁移；不可逆操作先备份 |
| P1-13 | 删除字节不可恢复 | 先逻辑删+保留期，再物理删 |

**通用回滚规则**：

- 代码回滚不撤销已发生的资金事实；资金数据修复必须走补偿/对账，不得直接改余额。
- 迁移回滚前先确认没有依赖新列/新状态的数据；否则先备份并制定数据回退。
- 任何回滚都要留审计和证据。

---

# 15. PM 决策门

| 决策 | 阻塞卡 | 选项 | 默认（无决策时） |
|---|---|---|---|
| D1 自助提现首发 | P1-14、P0-04 | 修通 / 关闭 | 关闭并隐藏入口 |
| D2 审批覆盖 | P1-01/03/04 | 全量 / 仅资金 | 仅资金，但删除非资金假标记 |
| D3 资金 MFA | P1-05、P0-04 | 强制 / 不强制 | 强制 |
| D4 注销重注册 | P1-10 | 允许 / 永久禁止 | 允许保留期后重注册 |
| D5 媒体删除 | P1-13 | 删字节 / 逻辑删 / 桶生命周期 | 明确写进隐私政策并实现一条 |
| D6 首发能力 | Release Gate | 全量 / 子集 | 列子集并配置 required |
| D7 广告/课表/骑手明细 | P2-01/02/03 | 做 / 延后 | 延后并隐藏入口 |
| D8 对外表述 | RC | 现在说 / 修完再说 | 修完再说 |

**决策记录格式**：日期、决策人、选项、理由、影响卡、证据链接。写入 `audit-report/PM-DECISIONS-2026-11-03.md` 或在本文追加。

---

# 16. 验收与签字

| 角色 | 签什么 | 不签的后果 |
|---|---|---|
| PM | D1–D8、P1 风险接受、RC | 无法发布 |
| Tech Lead | 架构/跨域/合并 | 无法合并 |
| QA | 测试证据、E2/E3 | 卡不能完成 |
| Security | 审批/MFA/租户/回调 | 安全项不能关闭 |
| Finance Ops | 出款/退款/对账/补偿口径 | 资金项不能上线 |
| DevOps | 能力矩阵/恢复/告警 | RC 不能签 |

---

# 17. 附录

## A. 卡索引

| 批次 | 卡 |
|---|---|
| P0 | PMX-P0-01～05 |
| P1 | PMX-P1-01～14 |
| P2 | PMX-P2-01～10 |

## B. 关键文件地图

| 卡 | 主要文件 |
|---|---|
| P0-01 | `Content.java`、`ContentApplicationService.java`、`ContentScheduledPublishTest` |
| P0-02/P0-03 | `ErrandOrder.java`、`ErrandDisputeService.java`、`ErrandCompletionService.java`、`PaymentState.java` |
| P0-04 | `WalletApplicationService.java`、`SettlementRecord.java`、`V2AdminWithdrawalController.java`、settlement 迁移 |
| P0-05 | `ReconciliationApplicationService.java`、`LedgerApplicationService.java`、`compensation_case` 迁移 |
| P1-01/P1-02 | `V2AdminOrderController.java`、`TradeApplicationService.java`、`SecondhandOrderService.java`、`CommerceSettlementWorker.java` |
| P1-03/04/05 | `AdminAuditService.java`、`ApprovalApplicationService.java`、`HighRiskAction.java`、`V2AdminErrand*Controller.java` |
| P1-06/07/08 | `menu.ts`、`AdminPermissionInterceptor.java`、`AdminPermissionCatalog.java`、对应 views |
| P1-09 | `Conversation.java`、`DirectMessageApplicationService.java` |
| P1-10 | `JooqCredentialRepository.java`、`IdentityApplicationService.java`、`SessionAuthService.java` |
| P1-11 | `NotificationsPanel.vue` |
| P1-12 | `ReportApplicationService.java`、`Notification.java`、小程序通知页 |
| P1-13 | `MediaApplicationService.java`、`JooqMediaAccessAdapter.java`、`MediaReclaimWorker.java` |
| P1-14 | `V2WithdrawalController.java`、`wallet-withdraw/index.vue` |

## C. 每日站会模板

```text
日期：
昨日完成（卡/证据）：
今日计划（卡）：
阻塞（人/决策/环境）：
风险变化：
需要 PM 决策：
```

## D. 提交/PR 检查清单

- [ ] 只包含本卡文件
- [ ] 单测/集成/契约/类型检查对应证据
- [ ] 无新增 skipped
- [ ] 无直接改余额/绕过状态机
- [ ] 迁移 V/U 配对，schema catalog 已更新
- [ ] 权限键四处一致
- [ ] 失败态/空态/并发有测试
- [ ] 回滚方案已写
- [ ] 证据目录已附

## E. 证据 README 模板

```text
卡号：
提交 SHA：
环境（Docker/沙箱/真机/双副本）：
迁移版本：
复现旧 bug：
修复后结果：
命令与退出码：
Tests run/Failures/Errors/Skipped：
关键 SQL/账本/队列快照：
截图/录像：
QA 签字：
```

---

# 最终执行判据

**完成不是“代码改完”，而是“P0 的旧 bug 在集成环境复现失败、修复后通过；资金项有沙箱与并发证据；权限矩阵无假入口；Release Gate 全绿；PM/QA/Security/Finance/Ops 签字”。**

在此之前，本执行文档保持 `IN_PROGRESS`，不得对外发布“已修复/已完善”。
