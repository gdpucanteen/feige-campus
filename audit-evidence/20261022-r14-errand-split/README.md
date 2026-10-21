# 2026-10-22 R-14 第四刀：ErrandApplicationService 五簇拆分（门面委托，行为不变）

任务：Team task-38 —— 把 `ErrandApplicationService`（1624 行 / 38 public / 18 个构造器参数 + 3 volatile setter）
按五簇拆到同包新类，`ErrandApplicationService` 保留门面委托；不改 `@Transactional`/事件/幂等/状态机/
异常码/调用点。执行者 data-config-audit-2；工作树 HEAD `32de7845`（未提交任何 git 变更）。
**约束遵守：未 git commit、未跑 `-Pintegration`（Docker IT）、未改 Trade/secondhand 文件、未混入行为修复。**

## 1. 结构（同包，非子包）

选择 `com.feige.v2.commerce.application` 同包而不是决策文档建议的 `application/errand/` 子包，理由：
① 全部公开 record/enum/常量保留在门面，避免公开 API 迁移（决策文档里单列为"API 迁移窗口"的风险项）；
② 簇需要访问门面的包内私有助手与嵌套类型，同包才能保持**包私有**访问而不新增 public 面/导入面；
③ 事务注解/门面签名/构造器签名与调用点零改（Controller/worker/IT 无需任何改动）。

| 类 | 位置 | 行数 | 内容 |
|---|---|---|---|
| `ErrandApplicationService` | 门面（保留） | **618**（1624 → 618，−62%） | 35 个公开业务方法同名委托 + 3 个 setter + 全部公开 record/enum/常量 + 构造器内装配五簇 |
| `ErrandServiceSupport` | 同包共享基类（非 Spring Bean） | 436 | 18 个构造器依赖 + 3 个 volatile 后置注入 + 跨簇私有编排：`load`/`commit`/`publish`/`notify*`/`supervisionFor`/`submit`/`submitEarning`/`submitRemainingRefund`/`applyRiderDefault`/`replaySettlement`/`retrySettlement`/`replayRefund`/`revalidateRiderBeforeSettlement`/`systemViewer`/`evidenceSummary` 等 |
| `ErrandLifecycleService` | 同包 | 323 | 生命周期：placeOrder / consumePaymentSucceeded / accept / releaseByRider / markPickedUp / markDelivered / acceptOwnOrder（含 *InTx 私有整链） |
| `ErrandCompletionService` | 同包 | 479 | 完成与超时：finishReceiptCodeCompletion / adminComplete / attemptAutoCompletion / autoComplete / settleCompleted / dueTimeouts / applyTimeout / 自动完结阻断判定 / 超时救援 |
| `ErrandDisputeService` | 同包 | 177 | 申诉：openDispute / openPostCompletionDispute / resolveDispute / resolvePostCompletionDispute / markRisk |
| `ErrandSettlementService` | 同包 | 206 | 结算退款：recordSettlementResult / approveRefund / releaseEarning / confirmRefund / cancel / declareRiderDefault（含 *InTx） |
| `ErrandReadModelService` | 同包 | 198 | 读模型：findForParticipant / adminPage / adminUserTimeline / ridersForAdmin / rescueQueue / orderForAdmin / adminDispute / phoneWindow / receiptStatus / userProfile / listMine / openPool |

合计 7 文件 2437 行（原 1624 + 类头/import/委托样板 ≈ +813）。门面构造器签名不变：
`public ErrandApplicationService(<18 参数>)`；原 `@SuppressWarnings("parameter-number")` 保留；
`setCampusZoneService` / `setSlaTaskService` / `setMetrics` 三个 volatile setter 保留在门面（G-1 治理未动）。

## 2. 行为不变证据

### 2.1 成员级静态等价检查（原文件备份 vs 7 个新文件）

`verify-equivalence.py`（本目录，可复跑：`python verify-equivalence.py`，基于 `before/ErrandApplicationService.java`）：
逐成员解析原文件与新文件，对**私有方法/record/常量**比较正文（仅允许 `owner.metrics` / `owner.campusZones` /
`owner.slaTasks` 三处 volatile 读取改写、`private→package-private` 可见性放宽、门面 ctor 重写），
对**公开方法**比较签名逐字一致（必须由门面同名委托）。

**结果：`checked 113 members; problems=0`** → 迁出的方法体/签名/嵌套类型/常量均未变。

### 2.2 测试与门禁（全部 exit 0）

| 命令 | 结果 | 日志 |
|---|---|---|
| baseline `mvn -B -ntp -pl feige-commerce -am test` | **EXIT=0**，`Tests run: 329, Failures: 0, Errors: 0, Skipped: 0`（13.6s） | `baseline-mvn-test.log` |
| 拆分后 `mvn -B -ntp -pl feige-commerce -am test` | **EXIT=0**，`329 / 0 / 0 / 0` | `after-mvn-test.log` |
| 最终复跑 `mvn -B -ntp -pl feige-commerce -am test` | **EXIT=0**，`329 / 0 / 0 / 0` | `final-mvn-test.log` |
| `mvn -B -ntp -Pci -pl feige-commerce -am verify -DskipTests` | **EXIT=0**；SpotBugs `Error size is 0` / `No errors/warnings found` | `after-mvn-pci-verify.log` |
| 全 reactor `mvn -B -ntp test-compile -DskipTests` | **EXIT=0**（web/bootstrap/IT 全部编译 → 调用点零改） | `after-mvn-test-compile-all.log` |
| ArchUnit `mvn -pl feige-bootstrap -am test -Dtest=V2ArchitectureCoverageTest,V2ModuleArchitectureTest` | **EXIT=0**，7/7 + 9/9 | `archunit-targeted.log` |
| `node scripts/v2/assert-v2-only.mjs` | **EXIT=0** | `gate-assert-v2-only.log` |
| `node scripts/v2/check-contract-sync.mjs` | **EXIT=0**（A 侧无断链，backend=OK shape=OK） | `gate-check-contract-sync.log` |
| `node scripts/v2/check-gate-runtime.mjs --json` | **EXIT=0**（invokedCount=33） | `gate-check-gate-runtime.json` |

## 3. LOC 前后

| 文件 | 前 | 后 |
|---|---|---|
| `ErrandApplicationService.java` | 1624 | 618（−1006，−62%） |
| `ErrandServiceSupport.java`（新） | — | 436 |
| `ErrandLifecycleService.java`（新） | — | 323 |
| `ErrandCompletionService.java`（新） | — | 479 |
| `ErrandDisputeService.java`（新） | — | 177 |
| `ErrandSettlementService.java`（新） | — | 206 |
| `ErrandReadModelService.java`（新） | — | 198 |
| 合计 | 1624 | 2437 |

公开面核对：原 38 public = **35 公开业务方法（门面同名委托）+ 3 setter**；record/enum/常量全部原样保留。
`git diff --stat`：门面 `194 insertions(+), 1200 deletions(-)`（`git-diff-stat.txt`）。

## 4. 边界与剩余风险（如实登记）

1. **未按五簇逐簇各跑一次模块测试**：本轮由机械生成器一次性切分五簇，随后 commerce 全量测试 ×3 与
   成员级等价检查替代逐簇批次；如需逐簇证据，需在无并发窗口逐簇重放（每簇约 13s）。
2. `-Pintegration` 真库/Docker IT 未重跑（本刀无写路径/事务语义改动）；按决策文档验收门 2，
   发布前需补与拆分后代码同快照的集成泳道证据。
3. 3 个 volatile setter 仍在门面（任务约束"若必须保留则保留"）；簇非 Spring Bean、调用方仍走门面，
   后续迁移调用点后再提 Bean（不改 public API）。
4. 未把 `@Transactional` 等注解搬去簇：原实现的事务边界是 `unitOfWork.inTransaction(...)` 的**调用位置**，
   这些调用随方法体逐字迁入簇、由门面方法进入，边界未变（等价检查覆盖正文一致性）；Spring 代理
   语义无变化（簇不是 Bean）。
5. 并发窗口：验证期间另一会话在**同包**修改 `TradeApplicationService` 并新增
   `SecondhandOrderService`/`SecondhandArbitrationService`，本任务未触碰这些文件（`git-status-application-dir.txt`）；
   若该会话后续也创建同名 `Errand*Service` 类需合并窗口协调（当前 `Errand*` 文件 mtime 04:10:59 后无他人改写）。
6. 未 git commit（工作树保留改动供合并）。

## 5. 证据文件

| 文件 | 内容 |
|---|---|
| `baseline-mvn-test.log` / `after-mvn-test.log` / `final-mvn-test.log` | 测试日志（329/0/0/0） |
| `after-mvn-pci-verify.log` | `-Pci verify -DskipTests`（SpotBugs 0） |
| `after-mvn-test-compile-all.log` | 全 reactor test-compile（调用点零改） |
| `archunit-targeted.log` | ArchUnit 7/7 + 9/9 |
| `gate-*.log` / `gate-check-gate-runtime.json` | V2 门禁三连 |
| `verify-equivalence.py` + `before/ErrandApplicationService.java` | 成员级等价检查脚本与原始快照（可复跑） |
| `loc-before.txt` / `loc-after.txt` | 行数对比 |
| `git-status-application-dir.txt` / `git-diff-stat.txt` | 工作树范围与门面 diff 统计 |

关联决策登记：`audit-evidence/20261020-remediation-ledger/P2-STRUCTURAL-DECISIONS.md`
新增「R-14 第四刀进度（2026-10-22：ErrandApplicationService 五簇拆分，未提交 git）」。
