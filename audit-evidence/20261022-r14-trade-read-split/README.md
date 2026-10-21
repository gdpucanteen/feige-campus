# R-14 第一刀：TradeApplicationService 只读模型拆分（行为不变）——2026-10-22

- 任务：task-33（R-14 上帝类拆分，第一刀）
- 范围：仅抽取 `TradeApplicationService` 的**纯读**方法到同包新类 `SecondhandListingReadService`；
  门面委托、行为/签名不变；**未动**写路径、状态机、事务边界、资金/仲裁逻辑、Controller/worker/IT 调用点、公开 API 模型。
- 未提交 git（工作区另有多会话在途改动；本文件与下述源码改动均在本地工作树）。
- 对基：本次生成时 HEAD = `320b85573860223024b1be64bd4640e156f90939`
  （2026-10-22 03:52:42，并行会话提交；本轮开工时 HEAD 为 `bc8b1141`，期间仅 fast-forward 前进，不含本轮文件）。

## 1. 抽取清单（3 个公开只读方法 + 1 个私有辅助）

| 原位置（TradeApplicationService） | 迁移后（SecondhandListingReadService） | 语义 |
|---|---|---|
| `listMine(ActiveTenant, ListOrders)`（原 L898-903，6 行） | 同名方法 | `GET /secondhand/orders`：按服务端 `ActiveTenant`（租户 + actorId + 角色视角/状态/游标）查询，方法体逐行等价 |
| `findForActor(ActiveTenant, PublicId)`（原 L916-925，10 行） | 同名方法 | `GET /secondhand/orders/{id}`：跨租户 404、同租户非当事人 403、管理员可读；方法体逐行等价 |
| `dueTimeouts(TimeoutKind, ScanQuery)`（原 L832-853，22 行） | 同名方法 | 超时扫描只读游标：按 5 类 TimeoutKind 查候选页并计算 deadline；**不写库、不投递、不起线程** |
| `toTasks(...)`（原 L1202-1209，8 行，private） | 同名 private 方法 | dueTimeouts 的页映射辅助（过滤无 deadline 的行、保留 cursor/hasMore） |

**门面委托**：`TradeApplicationService` 保留上述 3 个 public 方法原签名，方法体改为
`return readService.xxx(...)`；类 Javadoc 增加 R-14 说明。构造器签名不变，
`readService` 在完整构造器末尾内部装配（`new SecondhandListingReadService(orders, policy, time)`），
因此 **11+ 个既有构造点（bootstrap IT / commerce 单测 / CommerceConfiguration）零改动**。
`TradeApplicationService` 的 public records（`ListOrders`/`ScanQuery`/`TimeoutTask`/`TimeoutKind`）保持原位，
新类临时引用之——移动 record 会改变公开类型全限定名，留到下一刀"API 迁移窗口"。

## 2. 规模（LOC）

| 文件 | 前 | 后 | 变化 |
|---|---|---|---|
| `TradeApplicationService.java` | 1219 | **1191** | −28（方法体迁出，新增 3 行门面委托 + 1 个字段/Javadoc） |
| `SecondhandListingReadService.java`（新增） | 0 | **109** | +109（3 方法 + 辅助 + 类/方法 Javadoc） |
| `SecondhandListingReadServiceTest.java`（新增） | 0 | **134** | +134（3 条用例） |

## 3. 测试前后（`mvn -B -ntp -pl feige-commerce -am test`，依赖序 3 个测试模块）

| 模块 | 基线 | 改动后 | 差异 |
|---|---|---|---|
| feige-kernel | 21 / 0 / 0 / 0 | 21 / 0 / 0 / 0 | — |
| feige-contracts | 7 / 0 / 0 / 0 | 7 / 0 / 0 / 0 | — |
| feige-commerce | 326 / 0 / 0 / 0 | **329 / 0 / 0 / 0** | +3（新增只读模型测试） |

- 新增测试类 `SecondhandListingReadServiceTest`：**3 tests / 0 failures / 0 errors / 0 skipped**
  （surefire 报告 `server-v2/feige-commerce/target/surefire-reports/com.feige.v2.commerce.application.SecondhandListingReadServiceTest.txt`）。
  用例：① 列表按角色视角+服务端身份收窄（买家/卖家/跨租户）；② 单单读取三段语义（当事人/管理员/跨租户 404/非当事人 403）；
  ③ 超时扫描纯读（未到期为空、到期只返回游标任务、订单事实不被改写）。
- 既有回归面：`TradeApplicationServiceTransactionBoundaryTest`、`SecondhandStateMachineTest`（28）、
  `SecondhandListingLifecycleTest`（12）等全部继续绿（含门面委托路径）。

## 4. 命令与退出码（日志见本目录）

| # | 命令（workdir=`server-v2`） | 退出码 | 耗时 | 日志 |
|---|---|---|---|---|
| 1 | `mvn -B -ntp -pl feige-commerce -am test`（**基线**，改前） | **0** | 13.1s | `baseline-mvn-test.log` |
| 2 | `mvn -B -ntp -pl feige-commerce -am test`（改后） | **0** | 13.0s | `post-mvn-test.log` |
| 3 | `mvn -B -ntp -Pci -pl feige-commerce -am verify -DskipTests` | **0** | 21.5s | `post-mvn-ci-verify.log` |
| 4 | `mvn -B -ntp -o -pl feige-bootstrap -am test -Dtest=V2ArchitectureCoverageTest,V2ModuleArchitectureTest`（ArchUnit） | **0** | 48.5s | `archunit-test.log` |
| 5 | `node scripts/v2/assert-v2-only.mjs` | **0** | — | `v2-gates.log` |
| 6 | `node scripts/v2/check-contract-sync.mjs` | **0** | — | `v2-gates.log` |
| 7 | `node scripts/v2/check-gate-runtime.mjs --json` | **0** | — | `v2-gates.log` |

- 命令 4 结果：`V2ArchitectureCoverageTest` **7/7**、`V2ModuleArchitectureTest` **9/9**（16/16 绿）；
  该命令同时从源码编译 12 个 reactor 模块（含本次改动），BUILD SUCCESS。
- 命令 3 结果：`-Pci` 的 spotbugs check 在 kernel/contracts/commerce 全部通过，BUILD SUCCESS。
- 门禁读数：`assert-v2-only` files_scanned=2197 / hits=0 / exempted=23；`check-contract-sync`
  契约 313 操作 / 253 路径（前端 93 文件 / 335 调用点 / 绑定 289 路由），EXIT=0；
  `check-gate-runtime` `problems: []`，EXIT=0。

> 注：本目录 `*.log` 被仓库 `.gitignore` 的 `*.log` 规则忽略（本地证据，不随 git 走）；本 README 是
> 面向提交/审计的摘要。若要把日志入库，需改名（如 `.txt`）或按证据目录既有惯例处理。

## 5. 过程问题与处置（透明记录）

- 第一次"改后"测试编译失败（`SecondhandListingReadServiceTest.java` 第 8-23 行报
  "需要 class/interface/enum/record"）：根因是用 PowerShell `Set-Content -Encoding utf8` 修测试文件时
  写入了 **UTF-8 BOM**，javac 拒绝；重写为无 BOM 的 UTF-8 后同一命令 EXIT=0。该失败中间态未留日志
  （被成功运行覆盖），此处如实登记。
- 并行会话在本轮期间提交了 `320b8557`（R-13 收尾），并同时在改 `apps/mini-program`、`packages/i18n`
  等区域；本刀未触碰这些文件，`git status` 中它们属于其他会话。

## 6. 边界与残余风险

- **行为不变**：只读方法体逐行搬迁，无逻辑改写；门面签名/返回类型/异常语义不变；写路径与事务边界未动。
  证据 = 基线/改后全量单测同数绿（仅 commerce +3 新用例）+ 既有状态机/事务边界测试 + 12 模块编译 + ArchUnit。
- **未跑 `-Pintegration` 真库 IT**：本刀无写路径改动，风险低；但按 `P2-STRUCTURAL-DECISIONS` 验收门 2，
  发布前需补一次与本快照同源的集成泳道证据（61 IT/284 例基线见 `audit-evidence/20261020-r06-r16-integration/`）。
- **临时耦合**：新类引用门面嵌套 record（`ListOrders`/`ScanQuery`/`TimeoutTask`/`TimeoutKind`）；
  以及 `readService` 为门面构造器内装配而非 Spring Bean（避免改 11+ 构造点）。二者都在下一刀
  （record/API 迁移窗口 / Controller 层迁移）处理，已写入决策文档。
- **未提交 git**：本刀改动全部在本地工作树（`TradeApplicationService.java` M + 2 个新文件 + 本目录 +
  决策文档 M），按任务约束不 commit。

## 7. 下一刀建议

1. `SecondhandOrderService`：`placeOrder` / `consumePaymentSucceeded` / `ship` / `confirmReceipt` /
   `returnGoods` / `reprice` / `cancel` / `close` 等写路径（继续门面委托、逐个方法迁移 + 回归）。
2. `SecondhandArbitrationService`：`fileArbitration` / `submitArbitrationEvidence` / `ruleArbitration` /
   `executeArbitration`（资金状态机耦合最重，建议放最后并配仲裁 IT 定向复跑）。
3. 与 Controller 层迁移同步：把 `SecondhandListingReadService` 提为 Spring Bean（门面构造器去依赖），
   再统一迁 `ListOrders` 等 record（单独窗口，避免 API 破坏性变更）。
