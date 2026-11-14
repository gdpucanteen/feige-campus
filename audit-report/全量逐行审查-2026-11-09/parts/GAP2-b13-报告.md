# GAP2-b13 测试与导航配置批次 逐行审查报告（L1）
> 审查范围：`server-v2/**/src/test/**` + `apps/admin|mini-program/src/v2/**`，37 文件（其中 35 个测试、1 个 mini-program 生产源 `nav-config.ts`、1 个测试台架 `V2CommerceEndpointHarness`）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 37 文件，完整读 35，部分读 2（PaymentCallbackWiringTest、WithdrawalPayoutReconcileTest 按清单 start=80 只读 81→末行，1-80 行不在本切片），未读 0。
- 发现：P0 0 / P1 0 / P2 0 / P3 1；A 1 / B 0 / C 0。
- 一句话判断：本批次几乎全是测试代码，质量显著高于一般项目——真库竖切、事务边界探针、并发竞态、负控（空列表不空转、CRLF/LF 分母一致、被拒不落审计行）齐备；唯一瑕疵是 DLQ 重放用例残留两行调试 stdout。**测试本身不构成上线阻断**；生产源码仅 `nav-config.ts` 一个文件，防御性解析与回退链路完整，未见缺陷。

## 2. 最致命的 3 条
本批次无 P0/P1。仅 1 条 P3：
1. [GAP2-P3-001] `server-v2/.../events/DeadLetterReplayIT.java:204-207` 人工授权重放前残留 `System.out.println("[DIAG] ...")`，向 CI 日志吐噪声，无断言价值。

## 3. 逻辑正确性判读
- **状态机**：二手商品（ON_SALE/REVIEWING/LOCKED/REMOVED/SOLD）、跑腿单、审批、登录锁定的迁移矩阵均有用例钉住合法/非法迁移（如 LOCKED 不可被编辑解锁回 ON_SALE、SOLD 不可复活、REMOVED 可回 ON_SALE 但 CAS 版本对齐）。
- **并发/幂等/事务**：注册并发同登录名恰好一胜、锁定并发失败只出 401 不外泄乐观锁、支付回调同 notificationId 重放返 DUPLICATE 不重复入账、审核决策恰好一次（重复 409）、提现对账同键任务只排一张、通知提醒压真唯一键 `uk_notification_dedupe`。多个 IT 用"提交前抛异常装饰器"逼出真回滚，证明三步写同事务。
- **金额账务**：全部走 `Money`(long minor + currency)，未发现裸 BigDecimal/double 参与断言；分/元换算点在测试正文用 `¥1000` 对应 `100_000 minor` 的方式显式钉住（ApprovalReviewNotifierTest），非人民币不臆造 ¥ 符号。
- **租户越权**：管理端断言"换 token 才能换租户"，跨校 403 TENANT_MISMATCH、学生 token 403、匿名 401、失效令牌 AUTH_TOKEN_REVOKED；被拒动作不落 `operation_audit` 行（审计不被污染）。
- **失败态/降级**：`nav-config.ts` 服务端拉取失败静默回落本地默认、单条媒体换签失败按同 key 回退内置图标、storage 读写 Taro/localStorage 双兜底；审批提醒无收件人时一发都不发、逐收件人扇出隔离（一个写失败不带走其余）。
- **契约一致性**：V2AdminRequiredCellPresenceE2EIT 从 openapi.yaml 派生 required 分母（不手抄格名），并证明 LF/CRLF 两版读出相同清单；未登记状态值当场 500 不静默下发英文原文。
- **可观测性**：支付回调按 received/signatureFailure/tenantMismatch 分桶计数；提现 STUCK 落 `WITHDRAWAL_RECONCILE_TIMEOUT` 审计 + 补偿工单。
- **测试质量**：无 `@Disabled`、无 `assumeTrue/False` 跳过、无 `printStackTrace` 吞异常；MockMvc 用 RecordingAudit 真收审计而不是 mock 掉被测服务；IT 用真 MySQL testcontainers。

## 4. 功能完备性缺口
本切片为测试与导航配置，不直接承担"能否上线做生意"的功能缺口。观察到的测试覆盖方向（充值链、账务原子性、DLQ 重放、提现对账、审批提醒、管理端 RBAC/账号动作/认证审核/积分商城）已覆盖资金与权限主路径。**未能确认**：本切片未执行任何测试（只读静态），绿灯/红灯、skipped 数、真 Docker 中间件连通性均未验证。

## 5. findings 明细
- **GAP2-P3-001 / A** — `DeadLetterReplayIT.java:204-207`：残留 `System.out.println("[DIAG] row=...")` 与 `[DIAG] deadLetterId=...`。影响：CI 日志噪声，无功能后果。建议：删除两行，诊断事实并入 `assertThat(...).as(...)` 失败消息。证据：见 findings.csv。

## 6. 覆盖账本摘要
37 行 ledger 全部落账；2 行"部分读"均为清单指定 start=80（PaymentCallbackWiringTest、WithdrawalPayoutReconcileTest），按要求只读 81→末行。其余 35 行完整读至 EOF。

## 7. 旧结论复核
本切片未引用 `audit-findings/` 旧条目；b12 在 `EventDeliveryIT.java:280-285` 已报同类 `[DIAG]` println，本批在 `DeadLetterReplayIT.java:204-207` 复现同类问题——旧结论"调试 stdout 残留"成立且需在 DLQ/事件类 IT 里批量清查。

## 8. 死代码与半成品清单
无。本批文件均为测试或被引用的共享配置（`nav-config.ts` 被 custom-tab-bar 与 H5 外壳共用）。

## 9. 本次审不出结论的问题
- 全部测试是否真绿、有无 skipped、testcontainers 在本机 Docker daemon 下能否起来——未跑。
- `nav-config.ts` 的端上渲染（weapp custom-tab-bar 实际换签、storage 跨版本迁移）需真机/真小程序环境确认。
- 提现 STUCK/补偿工单的人工处置闭环需真运营环境。

## 10. 自检
- 抽 3 条回读：① GAP2-P3-001 行号 204-207 已用 Read 复核，原文 `System.out.println("[DIAG] row=" + jdbc.queryForMap(...))` 与 `[DIAG] deadLetterId=` 一致，成立；② ledger 第 35 行 PaymentCallbackWiringTest read_to_line=347 与 Read 工具 `[End of file.]` 位置一致；③ ledger 第 28 行 nav-config.ts read_to_line=340 与 Read 工具 EOF 一致。
- ledger 37 行 = inventory 37 文件，逐行比对无遗漏。
- 无"读目录当读文件"：每个文件均用 Read 打开过正文。
