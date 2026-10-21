# BUG-01 修复：担保支付重复受理竞态（V96 + 冲突映射 + 真库并发用例）

- 来源：`audit-evidence/20261022-bug-hunt/backend.md` BUG-01（P1）。`PaymentApplicationService.createPaymentInTx`
  的 `findLiveByBiz → insert` 是 check-then-act；`payment_order` 只有 `idempotency_key/out_trade_no` 唯一键，
  V23 只加普通 `biz_type/biz_id` 列 → 同一 bizId 并发两个不同幂等键可各插一张担保支付单并各收一次钱，
  第二笔进担保户但无订单承接。
- 对基：本任务开始时 HEAD `e5afb383`；验证期间其它会话持续推进 HEAD（最新 `c7fd5997`）。工作树另有并行 WIP
  （identity BUG-02、JooqSecondhand*、web 安全等），本任务只改下述文件。
- **未 git commit**；未改 `RefundApplicationService` / `V2PaymentController` / openapi（已验证三者 git 状态干净）。
- 结论：**V96/U96 + 仓储 409 映射 + 命令层 abandon 幂等键 + 3 条真库用例完成**；money 单测 107 绿、仓储定向
  单测 7 绿、`PaymentBizRefIT` 真库 **8/8 绿**（含并发），迁移/契约/接线门禁全绿。

## 1. 修复内容

### 1.1 V96/U96：只约束担保 live 单的生成列唯一键

- `server-v2/feige-bootstrap/src/main/resources/db/migration/V96__payment_escrow_live_unique.sql`
  - 生成列 `live_escrow_biz_key VARCHAR(96)`：
    `CASE WHEN state IN ('CREATED','AUTHORIZED','PAID') AND biz_type IN ('SECONDHAND','ERRAND') AND biz_id IS NOT NULL
     THEN CONCAT(tenant_id, ':', biz_type, ':', HEX(biz_id)) END STORED`
  - `CREATE UNIQUE INDEX uk_payment_escrow_live ON payment_order (live_escrow_biz_key)`
  - 语义：担保业务同一 bizId 在 live（CREATED/AUTHORIZED/PAID）期间只允许一张单；终态
    （CLOSED/FAILED/REFUNDED_*）为 NULL，MySQL 唯一索引不约束 NULL，因此终态后可重新发起；钱包充值
    biz_type/biz_id 为 NULL，完全不受约束（多笔并存语义保持）。
  - 沿用 `V53__refund_inflight_unique.sql` 的既有范式（纯 ALTER、无新表/无新 *_ciphertext 列，schema_catalog
    无需新登记）。
- `.../db/migration/rollback/U96__payment_escrow_live_unique.sql`：`DROP INDEX` + `DROP COLUMN`，可回滚。

### 1.2 仓储：1062 → 稳定 409 + 命令层 abandon 幂等键

- `server-v2/feige-infrastructure/.../db/money/JooqPaymentOrderRepository.java`
  - 新增常量 `ESCROW_LIVE_INDEX = "uk_payment_escrow_live"`（:54）。
  - `insert` 的 duplicate-key 分支（:167）：若冲突来自 V96 索引 →
    `ErrorCode.PAYMENT_STATE_TRANSITION_DENIED`（HTTP 409）"业务订单已有进行中的担保支付单，拒绝重复受理"；
    其余唯一键（idempotency/out_trade_no）保持原 `CONFLICT` 语义。
  - **关键实现细节**：`MoneyValues.duplicateKeyDetail` 为排障会把详情截到 300 字，而 jOOQ 最外层
    `DataAccessException` message 含完整 SQL，真实索引名可能被截掉（首次真库跑就暴露：输家被误映射为
    `CONFLICT`）。因此新增 `mentionsConstraint(Throwable, String)`（:182）遍历**未截断**的完整 cause 链
    判定索引名；`detail` 仅用于错误文案。
- `server-v2/feige-money/.../application/PaymentApplicationService.java`（:256-266）
  - `orders.insert(order)` 外层 catch `V2Exception`：若错误码为 `PAYMENT_STATE_TRANSITION_DENIED`，先
    `idempotency.abandon(scopedKey)` 再抛——保证同一幂等键重试不会永远 `IDEMPOTENT_REPLAY`（事务回滚本会
    释放 reserve，显式 abandon 是防御层，且满足"拒绝受理必须放弃幂等占有"的既有纪律）。
  - 保留原 `findLiveByBiz` 快路径（可读报错 + 常规并发下不触发唯一键）。

### 1.3 测试

- 仓储单测 `JooqPaymentOrderRepositoryTest` 新增 1 条：
  `insert 撞 V96 担保 live 唯一键：映射为 409 PAYMENT_STATE_TRANSITION_DENIED（不是 500/裸 SQL）`，
  断言 errorCode + detail 含索引名/担保语义。
- 真库 IT `PaymentBizRefIT` 新增 3 条（含并发）：
  1. `escrowLiveUniqueRejectsConcurrentDuplicateInsert`：两线程同时**直插**同 tenant/bizType/bizId 的两张支付单
     → 恰好 1 成功、1 抛 `PAYMENT_STATE_TRANSITION_DENIED`，库中 live 行数=1；
  2. `concurrentCreatePaymentForSameEscrowBizYieldsOneOrder`：两线程各用**不同幂等键**并发
     `createPayment`（同 bizId）→ 恰好 1 受理成功、另 1 为 409 同码，库中 live 行数=1；
  3. `topUpsRemainMultipleWithoutBizRef`：同一钱包两笔充值（无 biz）并存成功（证明 V96 不误伤充值）。
- 用例租户 9706/9707/9708 已加进本类商户路由（否则过不了资金路由校验）。

## 2. 命令与结果（均经 `scripts/v2/mvn-lock.ps1`；日志见本目录）

| # | 命令 | 退出码 | 结果 | 日志 |
|---|---|---|---|---|
| 1 | `mvn -B -ntp -pl feige-money -am test`（**基线**，改前） | 0 | money **107/0/0/0**，7.3s | `baseline-money-test.log` |
| 2 | 同 #1（改后） | 0 | money **107/0/0/0**，BUILD SUCCESS | `post-money-test.log` |
| 3 | `mvn -B -ntp -pl feige-infrastructure test`（`-Dtest=JooqPaymentOrderRepositoryTest`） | 0 | **7/7**（新增映射用例绿），BUILD SUCCESS | `post-infra-repo-unit.log` |
| 4 | `mvn -B -ntp -Pintegration -pl feige-bootstrap -am test`（`-Dtest=PaymentBizRefIT`） | 0 | **8/8**（5 旧 + 3 新，0 failures/errors/skipped），26.0s，BUILD SUCCESS | `post-paymentbizref-it.log` |
| 5 | `node scripts/v2/check-v2-migrations.mjs` | 0 | 迁移门禁绿 | `gates.log` |
| 6 | `node scripts/v2/check-schema-catalog.mjs` | 0 | schema catalog 绿（纯 ALTER 无需登记） | `gates.log` |
| 7 | `node scripts/v2/check-baseline-table.mjs` | 0 | 基线表门禁绿 | `gates.log` |
| 8 | `node scripts/v2/check-contract-sync.mjs` | 0 | 契约门禁绿（未改 openapi/控制器） | `gates.log` |
| 9 | `node scripts/v2/check-gate-runtime.mjs --json` | 0 | 接线对账 `problems: []` | `gates.log` |
| 10 | `node scripts/v2/assert-v2-only.mjs` | 0 | V2-only 门禁绿 | `gates.log` |

说明：
- 命令 4 是**定向 IT 跑法**，为避开 R-16 覆盖率闸对"只跑单个 IT 类"的误伤，追加了
  `-Djacoco.skip=true -Dv2.coverage.min.instruction=0`（通过 `MAVEN_ARGS` 传入）。这只影响本目录的定向复跑；
  **完整 `-Pintegration` 泳道仍按 0.55 覆盖率闸运行**，本修复未改闸值。
- 定向 IT 跑法：`-Dtest=PaymentBizRefIT` 经 `MAVEN_ARGS` 传入（PowerShell 5.1 下带点号 `-D` 直接作 CLI 参数会被
  点号拆开，属既有环境坑）。
- **改前 IT 基线未取得**：首次尝试被并行会话 WIP 的 `V2AdminSecurityControllerTest` testCompile 假红阻塞
  （与本次修复无关，随后该会话自行修复）；改后真库用例 8/8 绿。新增的直插并发用例在没有 V96 约束时必然出现
  "两插双成功/无 409"，属静态可判定的红（本次首次改后跑也真实暴露了 409 映射缺口并已修正）。
- 命令 4 的并发用例各自 2 线程 + `CountDownLatch` 对齐起跑；直插用例绕过应用层快路径，直接证明**数据库唯一键**
  裁决；服务级用例证明**端到端**只有一个受理成功、输家是同码 409。

## 3. 剩余风险 / 上线注意

1. **存量重复 live 单会让 V96 迁移失败**（唯一索引创建失败）。上线前须在目标库执行预检：
   ```sql
   SELECT tenant_id, biz_type, HEX(biz_id) AS biz_hex, COUNT(*) AS live_cnt
   FROM payment_order
   WHERE state IN ('CREATED','AUTHORIZED','PAID') AND biz_type IN ('SECONDHAND','ERRAND') AND biz_id IS NOT NULL
   GROUP BY tenant_id, biz_type, biz_id HAVING COUNT(*) > 1;
   ```
   有命中需先人工处置（关单/退款/确认哪笔有效）再执行 V96；本迁移不会自动清理历史重复单（避免在迁移里做资金
   裁决）。建议把该预检写进发布 checklist/staging 演练。
2. **PAID 也在约束内**：已支付单在其退款/关闭前仍阻止同 biz 新支付单——符合"防重复 capture"目标；若未来业务
   需要"已支付后再次支付"（不应存在），需另立状态设计。
3. **历史遗留第二笔 PAID 单**不会被本迁移自动补偿；仍走既有对账/补偿工单通道（`LATE_CALLBACK_AFTER_CLOSE` 类）。
4. **约束名判定**依赖异常消息中出现 `uk_payment_escrow_live`；已用仓储单测（伪造 1062 文案）+ 真库 IT 双证。
   若未来更换数据库/驱动导致消息格式变化，`mentionsConstraint` 需同步维护。
5. **应用层快路径仍保留**：常规顺序请求走可读的 409 文案；数据库唯一键只在并发窗口兜底。
6. 未跑完整 `-Pintegration` 全量 IT（本修复只新增/改资金支付一条路径；完整泳道属发布门禁，另行安排）。

## 4. 改动文件

- `server-v2/feige-bootstrap/src/main/resources/db/migration/V96__payment_escrow_live_unique.sql`（新增）
- `server-v2/feige-bootstrap/src/main/resources/db/migration/rollback/U96__payment_escrow_live_unique.sql`（新增）
- `server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/money/JooqPaymentOrderRepository.java`
- `server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/db/money/JooqPaymentOrderRepositoryTest.java`
- `server-v2/feige-money/src/main/java/com/feige/v2/money/application/PaymentApplicationService.java`
- `server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/money/PaymentBizRefIT.java`
- 本证据目录（README/BUG-01.md + 上述日志）
- 未改：`RefundApplicationService`、`V2PaymentController`、openapi、其它模块。
  （说明：验证期间另一会话的提交扫入带走了本任务的 PaymentApplicationService/仓储单测部分修改；`git status`
  以本文件写作时点为准，最终提交以编排方统一 sweep 为准。）
