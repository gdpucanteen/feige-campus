# R-14 第二刀：TradeApplicationService 写路径拆分（订单 / 仲裁，行为不变）——2026-10-22

- 任务：task-35（R-14 上帝类拆分第二刀；承接第一刀读模型拆分，HEAD `32de7845`）
- 范围：把 `TradeApplicationService` 的**写路径**拆到同包两个新类：
  - `SecondhandOrderService`：二手订单生命周期写路径；
  - `SecondhandArbitrationService`：仲裁写路径。
  门面 `TradeApplicationService` 保留同名 public 方法做**门面委托**；**事务边界（`unitOfWork.inTransaction`）全部留在门面 public 方法上**；构造器签名、Controller/worker/IT 调用点、public records/错误码/状态机语义零改。
- 本刀只做结构迁移，**不含任何行为修复**；未 git commit。
- 改动文件（仅本任务范围）：
  - `M server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/TradeApplicationService.java`
  - `?? server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandOrderService.java`
  - `?? server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandArbitrationService.java`
  - 证据目录本文件（决策文档另见 `P2-STRUCTURAL-DECISIONS.md` R-14 段）
- 工作树并行说明：本轮期间其他会话在拆 `ErrandApplicationService`（task-36，新增 `ErrandLifecycleService` 等）与 R-15 Pinia 第二刀；本刀未触碰这些文件，`git status` 中它们不属于本任务。

## 1. 抽取清单

### 1.1 `SecondhandOrderService`（订单生命周期写路径 + 私有辅助，762 行）

| 类别 | 迁移内容（原 `TradeApplicationService` 位置） |
|---|---|
| 下单/支付 | `requireCertifiedBuyer`、`placeOrderInTx`、`recordOrphanedPayment`、`consumePaymentSucceededInTx` |
| 履约 | `shipInTx`、`confirmReceiptInTx`、`returnGoodsInTx` |
| 退款 | `requestRefundInTx`（含退款埋点）、`approveRefundInTx`、`confirmRefundInTx` |
| 放款/回执 | `release`（含平台佣金收入腿）、`recordSettlementResultInTx` |
| 取消/关闭/改价 | `cancelInTx`、`closeInTx`、`repriceInTx` |
| 超时处理 | `applyTimeoutInTx`、`closeTimeout`、`cancelTimeout`、`confirmReceiptTimeout`、`approveRefundTimeout` |
| 私有辅助 | `submitRefundOfRegisteredTicket`、`submit`、`load`、`commit`、`publish`、`notify`、`notifyBoth`、`supervisionFor`、`reason`、`requireApproval`、`calculateFees`（两重载）、`freezeFees`、`lockListingOnReservation`、`releaseListingToOnSale`、`markListingSold`、`record Release` |
| 动作常量 | `ACTION_PLACE/RESERVE/PAYMENT/PAYMENT_ORPHAN/SHIP/RETURN/RECEIPT/REFUND_*/RELEASE/SETTLEMENT_RECEIPT/CANCEL/CLOSE/REPRICE` 归本类所有 |

方法体与 HEAD 逐行一致；仅可见性由 `private` 降为**包内**（供门面委托与仲裁服务复用），未改动任何一行逻辑。

### 1.2 `SecondhandArbitrationService`（仲裁写路径，116 行）

| 迁移内容（原位置） | 说明 |
|---|---|
| `fileArbitrationInTx` | 立案整链（仲裁案密文 upsert + CAS + 审计 + 通知） |
| `submitArbitrationEvidenceInTx` | 举证整链 |
| `ruleArbitrationInTx` | 裁决整链 |
| `executeArbitrationInTx` | 执行裁决整链（退款类裁决投递退款命令） |
| `requireCase`（私有） | 仲裁案读取 |
| `ACTION_ARBITRATION_FILE/EVIDENCE/RULE/EXECUTE` | 仲裁动作常量归本类所有 |

共享辅助（`load/commit/notify/notifyBoth/submit/supervisionFor/reason/requireApproval`）复用 `SecondhandOrderService` 的包内方法，不复制实现。本类依赖为 `SecondhandOrderService + OrderNumberGenerator + TimeProvider + CommercePolicy`。

### 1.3 门面保留

- 22 个 public 方法（与 HEAD 快照比对 **51 个 public 签名完全一致，零差异**：含 4 个构造器、`setMetrics`、全部命令方法、读方法、`dueTimeouts`）；
- 全部 public records/enums（下单向导、`TimeoutKind`、`TimeoutTask`、`ScanQuery`、`ListOrders`、payload 等）原样留在门面；
- 入参校验/权限判定（`placeOrder` 校验、`ruleArbitration`/`executeArbitration` 管理员判定、`consumePaymentSucceeded` 的 fundsArrived/terminal 早返回、`releaseEscrow` 的 load-before-tx）原样留在门面；
- **事务边界**：22 个 public 方法中的 `unitOfWork.inTransaction(...)` 调用全部保留在门面；两个新类**不持有 `UnitOfWork`、无 `inTransaction` 调用**（grep 仅 javadoc 提及）。

## 2. 规模（LOC）

| 文件 | 前（HEAD 32de7845） | 后 | 变化 |
|---|---|---|---|
| `TradeApplicationService.java`（门面） | 1191 | **473** | **−718（−60.3%）** |
| `SecondhandOrderService.java`（新增） | 0 | **762** | +762 |
| `SecondhandArbitrationService.java`（新增） | 0 | **116** | +116 |
| 合计（三文件） | 1191 | 1351 | +160（类头/Javadoc/可见性说明；无逻辑新增） |

## 3. 测试前后（`mvn -B -ntp -pl feige-commerce -am test`）

| 模块 | 基线（改动前） | 改动后 | 差异 |
|---|---|---|---|
| feige-kernel | 21 / 0 / 0 / 0 | 21 / 0 / 0 / 0 | — |
| feige-contracts | 7 / 0 / 0 / 0 | 7 / 0 / 0 / 0 | — |
| feige-commerce | **329 / 0 / 0 / 0** | **329 / 0 / 0 / 0** | 0（纯结构迁移，无测试新增/删除） |

- 单一测试类内部覆盖不变：`SecondhandStateMachineTest`（28）、`SecondhandListingLifecycleTest`（12）、
  `TradeApplicationServiceTransactionBoundaryTest` 等继续全绿；`TradeApplicationServiceTransactionBoundaryTest`
  证明"18 个 public 写方法仍在显式工作单元里"（事务边界未迁）。
- 未新增测试：本刀为纯移动重构，按"测试数不变 + 行为快照"口径验收；若后续希望锁死新类边界，
  可在第三刀前补"新类不引用 UnitOfWork"的 ArchUnit 规则。

## 4. 命令与退出码（日志见本目录）

| # | 命令（workdir=`server-v2`） | 退出码 | 耗时 | 日志 |
|---|---|---|---|---|
| 1 | `mvn -B -ntp -pl feige-commerce -am test`（**基线**，改前） | **0** | 15.1s | `baseline-mvn-test.log` |
| 2 | `mvn -B -ntp -pl feige-commerce -am test`（改后） | **0** | 14.6s | `post-mvn-test.log` |
| 3 | `scripts/v2/mvn-lock.ps1 -B -ntp -Pci -pl feige-commerce -am verify -DskipTests` | **0** | 21.6s | `post-mvn-ci-verify.log` |
| 4 | `scripts/v2/mvn-lock.ps1 -B -ntp --offline -pl feige-bootstrap -am test`（ArchUnit：`-Dtest=V2ArchitectureCoverageTest,V2ModuleArchitectureTest` 经 `MAVEN_ARGS`） | **0** | 35.6s | `archunit-test.log` |
| 5 | `node scripts/v2/assert-v2-only.mjs` | **0** | — | `v2-gates.log` |
| 6 | `node scripts/v2/check-contract-sync.mjs` | **0** | — | `v2-gates.log` |
| 7 | `node scripts/v2/check-gate-runtime.mjs --json` | **0** | — | `v2-gates.log` |
| 8 | `scripts/v2/mvn-lock.ps1 -B -ntp -pl feige-commerce -am test`（**并发事故后干净窗口复跑**，锁内独占） | **0** | 12.7s | `post-mvn-test-clean.log` |

- 命令 4 结果：`V2ArchitectureCoverageTest` **7/7** + `V2ModuleArchitectureTest` **9/9**（16/16），
  BUILD SUCCESS；该命令从源码**编译全部 12 个 reactor 模块**（含 feige-web/bootstap），验证门面
  与两个新类在跨模块视角下可编译、ArchUnit 不新增违规。
- 命令 3 结果：`-Pci` spotbugs check 在 kernel/contracts/commerce 全部通过，BUILD SUCCESS。
- 命令 8 结果（04:22:33 完成）：kernel 21 / contracts 7 / commerce **329** 全 0 failures/0 errors/0 skipped，
  BUILD SUCCESS——在确认无其他 Maven 进程、`mvn-lock` 锁内独占的干净窗口取得，作为命令 2 的复认。
- 门禁读数：`assert-v2-only`/`check-contract-sync`/`check-gate-runtime` 均 EXIT=0（详见日志）。
- 命令 3/4/8 均经 `scripts/v2/mvn-lock.ps1`（R-22 互斥）；命令 1/2 为自有的单模块跑，时间在
  并发会话 04:12 基线之前（事故窗口之外）。

## 5. 并发窗口与证据完整性说明（必须与证据一起读）

- **事故经过（已闭环）**：本刀验证期间另一会话（backend-web，task-37）在同一工作树跑
  `mvn -pl feige-web -am test`；其 04:12 左右一次基线出现 `feige-web testCompile` 假红
  （commerce 包"不存在"），判定为并发 Maven 在共享 `target/` 上互删导致，该会话已作废重跑。
  本目录命令 2 的日志时间早于该事故窗口（04:09-04:10，BUILD SUCCESS、329 全绿）。
- **干净窗口复认（本目录命令 8）**：04:22:33 在 `mvn-lock` 锁内、确认无其他 Maven 进程后重跑
  `mvn -B -ntp -pl feige-commerce -am test` → EXIT=0，kernel 21 / contracts 7 / commerce **329**
  全 0 failures/0 errors/0 skipped（`post-mvn-test-clean.log`）。命令 3/4 也均经 `mvn-lock`。
- **独立旁证（backend-web 干净窗口，覆盖当前 commerce 状态）**：
  - 交叉验证前提：本刀 commerce 源文件 mtime ≤ **04:09:47**（`TradeApplicationService` 04:09:47，
    两个新类 04:09:24/04:09:30），早于下述两次运行；
  - `audit-evidence/20261022-r14-admin-errand-controller-split/logs/baseline-test.log`
    （04:14:08 完成，EXIT=0）：`Tests run: 329, Failures: 0, Errors: 0, Skipped: 0`，BUILD SUCCESS；
  - 同目录 `post-split-test.log`（04:16:10 完成，EXIT=0）：commerce 仍 329/0/0/0，BUILD SUCCESS；
  - 该会话 `-Pci verify -DskipTests`（04:17:22，EXIT=0）亦把 10 模块 CI 插件跑绿。
  这与本目录命令 8 互相独立，构成"并发事故后干净窗口的全 reactor 旁证"。
- `-Pintegration` 真库 IT 未在本刀重跑（本刀无写路径/事务语义改动；按 `P2-STRUCTURAL-DECISIONS`
  验收门 2，发布前仍需一次与最终快照同源的集成泳道证据）。

## 6. 边界与残余风险

- **行为不变证据**：方法体逐行迁移（无逻辑改写）；public 签名与 HEAD 比对 51=51 零差异；
  `unitOfWork.inTransaction` 调用全在门面；commerce 单测数前后均 329 且全绿；全 reactor 编译 + ArchUnit 绿。
- **临时耦合**：新类与门面共用嵌套 record（`PlaceSecondhandOrder`/`TimeoutTask`/`ScanQuery` 等）与
  包内辅助方法可见性——record 全限定名迁移属破坏性 API 变更，留待"API 迁移窗口"；本轮刻意不做。
- **组装方式**：新类为包内非 Spring Bean，由门面构造器内装配；避免代理语义变化与 11+ 既有构造点改动。
- **未验证**：`-Pintegration` IT（真库）；生产装配上下文启动（bootstrap IT 未跑）；但 ArchUnit 命令
  已编译全部 12 模块（含 bootstrap 测试源码）。

## 7. 下一刀建议（按决策文档 R-14 验收门）

1. `ErrandApplicationService`（1624 行，五簇）——注意 task-36 会话已在拆（`ErrandLifecycleService` 等），
   合并窗口需协调，避免同文件并发编辑；
2. `IdentityApplicationService`（1175 行，认证/会话/管理操作三簇，事务边界更敏感）；
3. `V2AdminErrandController`（1276 行）——task-37 会话进行中，待其完成后接 Controller 子域拆分；
4. 上述每刀完成后单批跑"模块测试 + 相关 IT + ArchUnit + V2 门禁"，并单独可回滚。
