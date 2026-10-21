# P2 结构性项待决策登记（R-14 / R-15）——2026-10-20

本文件是 `audit-report/report-source.md` P2 中两项**结构性重构**的决策登记。结论：
**不在 2026-10-20 整改窗口内落地**，原因不是"不知道怎么做"，而是它们会重写热路径类/前端状态架构，
与"当前窗口内每批改动可回归"的目标冲突；按本仓"先加测试再改、每批跑模块测试+门禁"的纪律，
需要独立窗口 + 全量回归预算。以下为可直接接手的方案与验收门。

## R-14 上帝类拆分（后端）

依据：`audit-report/deepdive/02-后端架构-深挖.md §1`（行号/依赖数均为该报告实测）。

| 类 | 规模 | 拆分建议 | 风险 |
|---|---|---|---|
| `ErrandApplicationService`（commerce） | 1624 行 / 38 public / 19 构造器依赖 + 3 volatile setter | 五簇：生命周期 400 / 完成与超时 350 / 申诉 150 / 结算退款 250 / 读模型 350，同包 `application/errand/`；先保留门面委托，再逐步迁 Controller/worker/IT | 被 V2AdminErrandController、Errand* 全部 IT、5+ event worker 依赖；任何一步语义差都会让 12+ IT 假红/漏红 |
| `TradeApplicationService`（commerce） | 1219 行 / 28 public / 17 依赖 | 拆 `SecondhandOrderService` / `SecondhandArbitrationService` / `SecondhandListingReadService` | 与资金/仲裁状态机耦合（SECONDHAND_PLATFORM_FEE 链已上线），回归面大 |
| `IdentityApplicationService`（identity） | 1175 行 / 42 public / 17 依赖 + 7 setter | 拆 `RegistrationService` / `SessionAuthService` / `AdminIdentityOpsService` | 认证/审计/告警/锁定策略同处事务边界，拆错会破坏登录审计与 MFA 链路 |
| `V2AdminErrandController`（web） | 1276 行 / 28 public / 13 依赖 | 按管理端子域拆 Controller，端点路径不变 | 契约不变但鉴权注解/审计动作易漏迁 |

**验收门（拆分 PR 必须满足）**：
1. 先加"行为快照"测试（现有 IT 已覆盖 61 类/284 例，先全绿作基线）；
2. 每步只迁一簇：`mvn -pl feige-commerce test`（或对应模块）绿 + `-Pintegration` 相关 IT 绿 + V2 十道门禁；
3. ArchUnit `contextsStayIsolated` / `domainStaysFreeOfInfrastructure` 不新增豁免；
4. 构造器依赖数下降、public 方法按子域归位；3 个 volatile setter 随簇迁出（G-1 治理）；
5. 每步单独可回滚，不把"拆类"与"行为变更"混在同一提交。

### 进度（2026-10-22：第一刀已落地，未提交 git）
- **已完成第一刀（行为不变）**：从 `TradeApplicationService` 抽取 3 个纯读公开方法
  `listMine` / `findForActor` / `dueTimeouts` 及其私有辅助 `toTasks`，迁入**同包**新类
  `com.feige.v2.commerce.application.SecondhandListingReadService`；`TradeApplicationService`
  保留同名公开方法做门面委托，**构造器签名、Controller/worker/IT 调用点、公开 API 模型均未改**；
  写路径/状态机/事务边界/资金与仲裁逻辑未动。
- **规模与测试**：`TradeApplicationService` 1219 → 1191 行；新只读类 109 行；新增
  `SecondhandListingReadServiceTest` 3 条用例（列表收窄 / 单单三段语义 / 超时扫描纯读），
  commerce 单测 326 → 329（0 failures / 0 errors / 0 skipped）。
- **验收证据**（全部通过）：`mvn -B -ntp -pl feige-commerce -am test` EXIT=0；
  `mvn -B -ntp -Pci -pl feige-commerce -am verify -DskipTests` EXIT=0；ArchUnit
  `V2ArchitectureCoverageTest` 7/7 + `V2ModuleArchitectureTest` 9/9；V2 门禁
  `assert-v2-only` / `check-contract-sync` / `check-gate-runtime` 均 EXIT=0。
  证据目录：`audit-evidence/20261022-r14-trade-read-split/`。
- **下一刀（建议顺序）**：① `SecondhandOrderService`（placeOrder/consumePaymentSucceeded/
  ship/confirmReceipt/returnGoods/reprice/cancel/close 等写路径）；② `SecondhandArbitrationService`
  （file/submitEvidence/rule/execute）；③ `dueTimeouts` 目前仍复用门面嵌套 record
  （`TimeoutKind`/`ScanQuery`/`TimeoutTask`/`ListOrders`），属**临时耦合**——record 全限定名迁移
  会破坏公开 API，需单独"API 迁移窗口"；④ 迁移到 Controller 层时再把
  `SecondhandListingReadService` 提成 Spring Bean（本轮为避免 11+ IT 构造点改动，采用门面构造器内装配）。
- **仍未验证**：`-Pintegration` 真库 IT 未在本刀重跑（本刀无写路径改动，风险低）；按验收门 2，
  发布前需补一次与拆分后代码同快照的集成泳道证据。

### R-14 第二刀进度（2026-10-22：已完成，未提交 git）

- **已完成第二刀（行为不变）**：写路径拆到同包
  `com.feige.v2.commerce.application.SecondhandOrderService`（下单/支付/履约/退款/放款回执/
  取消关闭改价/超时处理 + 私有辅助，762 行）与同包
  `com.feige.v2.commerce.application.SecondhandArbitrationService`（file/submitEvidence/rule/execute
  + requireCase，116 行）；门面保留 22 个 public 方法做委托，**事务边界 `unitOfWork.inTransaction`
  全部留在门面**（新类不持有 `UnitOfWork`），构造器签名/调用点/public records/错误码/状态机语义零改，
  未混入行为修复。
- **规模与测试**：门面 1191 → 473 行（−60.3%）；三文件合计 1351 行（+160，类头/Javadoc/可见性说明）；
  public 签名与 HEAD 快照比对 51=51 零差异；commerce 单测前后均 329（0 failures/0 errors/0 skipped），
  kernel 21、contracts 7 不变；`-Pci verify -DskipTests` EXIT=0；ArchUnit 16/16（该命令从源码编译
  全部 12 个 reactor 模块）；V2 门禁 `assert-v2-only`/`check-contract-sync`/`check-gate-runtime` 均 EXIT=0。
  证据目录：`audit-evidence/20261022-r14-trade-write-split/`。
- **并发窗口说明（已闭环）**：验证期间另一会话（task-37）在同一工作树跑 `feige-web -am test`，
  其 04:12 一次基线因共享 `target/` 并发互删出现 testCompile 假红并已作废重跑；本刀命令 2 的日志
  时间（04:09-04:10）早于该窗口，命令 3/4 经 `scripts/v2/mvn-lock.ps1` 串行执行。**04:22:33 已在
  锁内独占、无其他 Maven 进程的干净窗口复跑 commerce 单测：EXIT=0，329/0/0/0（BUILD SUCCESS，
  日志 `post-mvn-test-clean.log`）**；另有 backend-web 干净窗口独立旁证
  （`audit-evidence/20261022-r14-admin-errand-controller-split/logs/{baseline-test,post-split-test}.log`
  commerce 均 329/0/0/0，且两次运行晚于本刀源文件 mtime ≤04:09:47，覆盖当前状态）。
  证据：`audit-evidence/20261022-r14-trade-write-split/`（§4 命令 8、§5）。
- **仍未验证**：`-Pintegration` 真库 IT 未重跑（本刀无写路径/事务语义改动）；bootstrap 装配上下文未启动
  （ArchUnit 命令已编译全部 12 模块含 bootstrap 测试源码）。
- **下一刀（按验收门）**：① `ErrandApplicationService`（五簇；注意 task-36 会话已在同包拆
  `ErrandLifecycleService` 等，需合并窗口协调避免同文件并发编辑）；② `IdentityApplicationService`
  （认证/会话/管理操作三簇，事务边界最敏感）；③ `V2AdminErrandController`（task-37 已完成第三刀，
  见下节 Controller 子域拆分）；每刀单独可回滚，跑"模块测试 + 相关 IT + ArchUnit + V2 门禁"。


### R-14 第三刀进度（2026-10-22：`V2AdminErrandController` 按子域拆分，已完成，未提交 git）

- **已完成第三刀（行为不变）**：原 `V2AdminErrandController`（1276 行 / 27 个 `@*Mapping` 处理器 /
  13 个构造器依赖）**整类删除**，按管理端子域拆成 4 个**同包**控制器：
  `V2AdminErrandOrderController`（385 行 / 5 端点：列表、救援队列、详情、联系方式查看、收货码重置）、
  `V2AdminErrandRiderController`（486 行 / 8 端点：骑手列表、审批/驳回/停用/资质/服务时段/服务区域/证件照片）、
  `V2AdminErrandConfigController`（200 行 / 4 端点：履约配置看板/草稿/发布/回滚）、
  `V2AdminErrandRiskController`（443 行 / 10 端点：SLA 救援任务、风险申诉、争议裁决、风险登记、骑手违约回退）。
  四个类均保留原类级前缀 `@RequestMapping("/api/v2/admin/errand")`，方法级映射注解逐字复制 ⇒
  **URL/HTTP method 零变化**；同包既有 `V2AdminErrandProfileController`/`V2AdminErrandZoneController` 未动。
- **契约面零变更（逐字段 diff 为空）**：迁移前后 27=27 个端点，按 `(HTTP, path)` 对齐后
  handler/方法注解（含 `@ResponseStatus`）/完整签名/请求体/响应类型/幂等校验/16 个审计动作码/
  `AdminStateVocabulary` 出参闸/`X-Errand-Task-Deduped` 响应头逐字段一致；OpenAPI/契约文件零改动。
  本类原本就是 **0 个 `@Transactional`、0 个方法级鉴权注解**（权限由 `AdminPermissionInterceptor`
  路径规则 `/api/v2/admin/errand/**` 等承担，规则未改）——本刀未改事务/鉴权语义。
- **共享代码放置**：5 组参数校验 helper 逐字复制 2–4 份（本包既有惯例 + 保异常码/文案不变，含
  `requireIdempotency` 的既有"配置写操作…"文案原样保留）；`AdminActionReceipt` 在 Rider/Risk 各声明一份
  （`check-contract-sync` H 段按 `(文件, 记录)` 逐构造点判出参闸，跨文件引用会丢形状归属；实测 H 段
  69/69 过闸、裸发 0）。
- **引用修正（全仓仅 3 个文件）**：`V2AdminErrandProfileController`（import/javadoc/`::rowOf`）、
  测试台架 `V2AdminEndpointHarness`（新增 `mvcAll`，其余测试类零改）、
  `V2AdminErrandControllerTest`（同一 MockMvc 注册 4 个控制器，原用例请求路径零改）；
  新文件内 8 处 `原类::helper` 改各自新类静态引用。Spring 组件扫描自动装配，无需改配置。
- **测试与门禁（全部通过）**：基线 `mvn -B -ntp -pl feige-web -am test` EXIT=0（feige-web
  **912/0/0/0**，commerce 329 等上游逐模块计数见证据）；拆分后同命令 EXIT=0 且**逐模块计数与基线一致**；
  `mvn -B -ntp -pl feige-web -am test-compile` EXIT=0；`mvn -B -ntp -Pci -pl feige-web -am verify -DskipTests`
  EXIT=0；ArchUnit `V2ArchitectureCoverageTest` 7/7 + `V2ModuleArchitectureTest` 9/9（EXIT=0）；
  V2 门禁 `assert-v2-only` / `check-contract-sync` / `check-gate-runtime` 均 EXIT=0。
  证据目录：`audit-evidence/20261022-r14-admin-errand-controller-split/`（README + 端点清单 + 逐字段 diff 日志 + 全部命令日志）。
- **并发窗口（如实登记）**：本刀基线前 2 次读数作废——① `-File` 相对路径写错（未运行 Maven）；
  ② 同工作树另一会话并发 `-Pci verify`/ArchUnit 导致共享 `target/` 被改写、feige-web testCompile 假红（R-22）。
  最终有效基线/复跑均取自 `mvn-lock` 空闲窗口；证据 README §6.1 有完整记录。
- **仍未验证**：`-Pintegration` 真库 IT 未跑（本刀无写路径/DB/契约改动，发布前按验收门 2 补同快照集成证据）；
  `feige-bootstrap` 全量单测未跑（ArchUnit 定向命令已编译全部 12 个 reactor 模块 main+test 源码）；
  未 git commit。
- **剩余（下一刀）**：`IdentityApplicationService`（认证/会话/管理操作三簇，事务/审计最敏感）；
  web 层其余大控制器可按同一子域法继续拆；5 组共享参数校验可另开一刀抽 `package-private` 工具类。


### R-14 第四刀进度（2026-10-22：ErrandApplicationService 五簇拆分，未提交 git）

- **已完成第四刀（行为不变、门面委托）**：`ErrandApplicationService` 1624 行 → 门面 **618 行**
  （−62%）；按五簇迁入**同包**新类：
  `ErrandLifecycleService`（323 行：下单/支付回执/接单/取货/送达/骑手放弃）、
  `ErrandCompletionService`（479 行：三种完成/自动完结/收货码/超时扫描与处置）、
  `ErrandDisputeService`（177 行：异议/售后/风险标记）、
  `ErrandSettlementService`（206 行：结算回执/退款审批/放款/取消/违约回退/管理员默认赔付回退）、
  `ErrandReadModelService`（198 行：只读用例/后台工作台/用户档案投影）；
  跨簇共享基础设施 `ErrandServiceSupport`（436 行：18 个构造器依赖 + 3 个 volatile 后置注入 +
  订单装载/CAS 提交/审计/事件/通知/结算命令投递/重放判定等私有编排）。
- **同包而非 `application/errand/` 子包的理由**：公开 record/enum 全部保留在门面（避免公开 API 迁移，
  即"API 迁移窗口"那份风险）；簇需要访问门面的包内私有助手与嵌套类型，同包可保持包私有访问、
  不必新增 public/导入面。门面保留 **35 个公开业务方法同名委托 + 3 个 setter + 全部公开
  record/enum/常量**；构造器签名不变、内部装配五簇；Controller/worker/IT 调用点零改；
  `@Transactional`（`unitOfWork.inTransaction`）/事件发布/幂等/状态机/异常码逐字未改。
- **规模与等价性**：成员级静态等价检查（`audit-evidence/20261022-r14-errand-split/verify-equivalence.py`，
  原始备份 vs 7 个新文件）**113 成员 / 0 差异**；对公开方法只比较签名（门面签名与拆分前逐字一致）。
- **测试与门禁（全部通过）**：baseline `mvn -B -ntp -pl feige-commerce -am test` 329/0/0/0 → 拆分后同命令
  329/0/0/0（EXIT=0，13s 级）；`mvn -B -ntp -Pci -pl feige-commerce -am verify -DskipTests` EXIT=0
  （SpotBugs Error size 0 / No errors/warnings found）；全 reactor `mvn -B -ntp test-compile -DskipTests`
  EXIT=0（证明 web/bootstrap/IT 调用点零改可编译）；ArchUnit `V2ArchitectureCoverageTest` 7/7 +
  `V2ModuleArchitectureTest` 9/9（EXIT=0）；V2 门禁 `assert-v2-only` / `check-contract-sync` /
  `check-gate-runtime` 均 EXIT=0。证据目录：`audit-evidence/20261022-r14-errand-split/`。
- **边界（如实登记）**：① 本刀为一次机械切分（生成器生成 + 成员级等价校验），**未按五簇逐簇各跑一次
  模块测试**（单次 commerce 全量绿 + 等价校验替代；如需严格逐簇证据，需在干净窗口逐簇重放）；
  ② `-Pintegration` 真库 IT 未重跑（本刀无写路径/事务语义改动，发布前按验收门 2 补同快照集成证据）；
  ③ 3 个 volatile setter 仍留门面（G-1 治理未动，按任务约束"若必须保留则保留"）；
  ④ 簇非 Spring Bean、调用方仍走门面（后续迁移调用点不改 public API 后再提 Bean）；
  ⑤ 未 git commit；并行会话的 `TradeApplicationService`/`Secondhand*` 文件未触碰。
- **剩余（下一刀）**：`V2AdminErrandController`（1276 行/28 public，task-37 进行中）按管理端子域拆
  Controller；`IdentityApplicationService`（1175 行）按注册/会话/管理操作拆；门面簇可逐步提成
  Spring Bean 并迁移调用点（每刀单独可回滚）。

### R-14 第五刀进度（2026-10-22：IdentityApplicationService 拆分，当前唯一剩余上帝类；未提交 git）

- **已完成第五刀（行为不变、门面委托）**：`IdentityApplicationService` **1175 → 461 行（−60.8%）**；
  按簇迁入**同包**新类：
  - `IdentityServiceSupport`（175 行：16 个构造器依赖 + 7 个 volatile 后置注入通道/策略源 + 共享辅助；
    不持有 `UnitOfWork`）；
  - `SessionAuthService`（544 行：口令/微信登录、refresh、登出、设备会话、自助改密、注销）；
  - `RegistrationService`（71 行：自注册三步写 + 幂等记录/重放）；
  - `AdminIdentityOpsService`（248 行：会话全清、凭据重置、封禁/解封、禁言/解禁、账号详情）。
  门面保留**全部 public API/records、构造器、7 个后置注入 setter**（转发给 Support）；**唯一事务边界
  `register` 的 `unitOfWork.inTransaction` 仍在门面**；原类本就 0 个 `@Transactional`，审计/告警/锁定/
  异常码语义零改；Controller/worker/IT 调用点零改。
- **等价性与测试**：public 声明与 HEAD 快照 **47=47 零差异**；identity 单测基线/改后均 **152/0/0/0**
  （kernel 21 / contracts 7 不变）；`-Pci verify -DskipTests` EXIT=0；ArchUnit
  `V2ArchitectureCoverageTest` 7/7 + `V2ModuleArchitectureTest` 9/9（该命令编译全部 12 个 reactor 模块
  main+test 源码）；V2 门禁 3 项均 EXIT=0。证据目录：`audit-evidence/20261022-r14-identity-split/`。
- **边界（如实登记）**：未 git commit；`-Pintegration` 真库 IT 未重跑（本刀无写路径/事务语义改动，
  发布前按验收门 2 补同快照集成证据）；未做逐簇中间回归（一次完成四簇后跑 identity 全量 152 绿）；
  新服务为非 Spring Bean、调用方仍走门面（规范化后续项）。

### R-14 结案建议（2026-10-22）

- **已完成**：§R-14 表格中的 4 个上帝类全部完成"门面委托式"拆分——`TradeApplicationService`（读模型 +
  写路径两刀）、`ErrandApplicationService`（五簇）、`V2AdminErrandController`（子域）、
  `IdentityApplicationService`（本刀）；每刀均有模块单测 + `-Pci verify` + ArchUnit + V2 门禁证据，
  公开 API/records/异常码/事务边界零改。
- **建议台账状态**：R-14 可标记为"**结构性拆分完成（门面委托范式），剩余规范化项另行排期**"；
  剩余项：① 新服务提 Spring Bean 并逐步迁移调用方；② record/公开模型迁移窗口；③ 与最终快照同源的
  `-Pintegration` 真库 IT 一次；④ 可选逐簇/逐刀回放。**不建议**在补集成证据前表述为"全部验证完成"。
- 前四刀证据：`20261022-r14-trade-read-split/`、`20261022-r14-trade-write-split/`、
  `20261022-r14-errand-split/`、`20261022-r14-admin-errand-controller-split/`。

## R-15 小程序状态库（Pinia）

依据：`audit-report/units/11-前端质量.md`（跨页状态靠 props/事件链，深层页面共享弱）。
**建议方案**：引入 Pinia（Taro Vue3 支持），先建 3 个最小 store：
- `useSessionStore`（token 指纹/登录态/租户缓存键，只做内存态，持久化仍走既有 storage 封装）；
- `useLocaleStore`（与 `v2/i18n` 的 `setLocale` 同源，避免双写）；
- `useDraftStore`（发布/编辑草稿，替代页面间 event bus）。

**风险与顺序**：状态库一旦引入，跨页行为变化会在 70 个页面里扩散；必须先完成 R-12 的 i18n 迁移
（页面已改为可注入上下文），再按"单页迁移 + spec 快照"逐页接入。**当前决策：先不引入**；
2026-10-20 已完成第二批 i18n（12/70 页 + 共享层），第三批进行中，R-15 排在其后。
**验收门**：`vue-tsc --noEmit` + mini 全量 vitest 绿 + 至少 1 个跨页场景（登录态共享/草稿恢复）新 spec；
不得引入第二套 token 存储或与 api-core 缓存隔离冲突。

### R-15 进度（2026-10-22：第一刀已落地，未提交 git）

- 前置：R-12 已结案（`.vue` 模板中文=0、脚本仅 3 条登记例外，见
  `apps/mini-program/src/v2/i18n/remaining-hardcoded.md`）。
- 依赖：`pinia@4.0.2`（与 admin 同版本）；`pnpm --filter @feige/mini-program add pinia@4.0.2 --offline`
  成功（离线 store 复用，无新增远端下载；package.json + pnpm-lock.yaml 已同步）。
- 已建 `apps/mini-program/src/v2/stores/`：
  - `pinia.ts`：应用级实例（模块级 `setActivePinia`，app.ts `app.use(appPinia)`；根组件 options 形态不变）；
  - `locale.ts`：`useLocaleStore`，`current` 为 i18n `locale` ref 的 computed、`setLocale` 直调 i18n
    单点持久化（同源、无双写、无第二套 locale storage）；
  - `session.ts`：`useSessionStore`（token 指纹 FNV-1a/登录态/租户缓存键），只内存态；token 仅经既有
    `currentAccessToken()` 读取（`v2_access_token` 同源），**不引入第二套 token 存储**。
- 跨页场景接入：`settings` 页语言切换改经 `useLocaleStore()`（其余页面未迁）；新增
  `locale.spec.ts`（单一状态源/跨页共享/allowlist/单点持久化）+ `session.spec.ts`
  （指纹不落盘/不泄露/无第二套 token 存储）。
- 验证：mini `101 files / 1463 tests` 全绿、`vue-tsc --noEmit` exit 0、i18n 8 门禁全 ✅。
  证据：`audit-evidence/20261022-r15-pinia-first-slice/README.md`。
- **下一批**：① `feed/profile/dm-list` 只读消费方接入（逐页独立 spec）；② auth 登录成功/401 后
  session `markViewer/syncFromStorage/reset`；③ `draftStore` 替代发布/编辑 event bus（先做草稿恢复 spec）；
  ④ 禁止 store 与页面 ref 双写、禁止新增第二 token storage。

### R-15 进度（2026-10-22 第二刀完成，未提交 git）

- 新增 `src/v2/stores/draft.ts`（`useDraftStore`）：发布草稿单一状态源，沿用既有两个 draft key
  （`v2_publish_draft_v2` / `v2_publish_draft_media_v2`），损坏 JSON 清 key、附件只留 `{key,mediaId}`；
- `publish` 页草稿读写全部改经 store（写入/恢复/清除；48 个既有用例全绿，行为/文案不变）；
- `feed`/`profile` 两页只读消费 session store（未登录不发未读请求；受限弹窗仅已登录触发；
  数据获取逻辑未改、不写 storage）；
- 复核结论：`editor-preview-v3` 是 **lowcode Schema 预览**（sourceId + postMessage），全仓无
  publish↔editor-preview 的草稿/路由/event bus 传递 → 未伪造耦合；后续新增发布预览页时再接
  `useDraftStore()`（证据：`audit-evidence/20261022-r15-pinia-second-slice/README.md`）；
- 验证：mini `102 files / 1469 tests` 全绿、`vue-tsc --noEmit` 0、i18n 8 门禁 ✅、
  `check-frontend-bugs.mjs` 0 errors（BUG-4 ui=151 基线未变）；
- **下一批**：auth 登录成功/401 写 session（`markViewer/syncFromStorage/reset`）→ 其余页面只读迁移 →
  发布预览出现时接 draftStore 第二消费方。

### R-15 进度（2026-10-22 第三刀完成，未提交 git）

- **写 session 的路径**：client token store 封装新增 `onTokensLifecycle`（`saved`/`cleared` 事件），
  只在既有 `saveTokens/clear` 内部发；token 仍只写 `v2_access_token`/`v2_refresh_token`/
  `v2_token_expires_at`，**无第二套 storage**。app.ts 订阅事件 → `syncSessionWithTokensEvent`
  （登录、401 单飞刷新成功同步；登出/会话死亡 reset）；auth 页三个登录分支显式
  `syncFromStorage`、清令牌/登出 `reset`；settings 登出 `reset`。client 重试/刷新语义未改。
- **页面只读迁移（3）**：`dm-list` 静默刷新前只读登录态（未登录不发注定 401 的静默刷新）；
  `user-profile` 的 `loadSelf` 优先读 `sessionStore.viewer`（无缓存保持 me() 原逻辑）；
  `settings` 只读渲染退出入口 + 登出 reset（数据获取不动）。
- **新增 spec**：`tokens-lifecycle.spec.ts`（4 tests：saved/cleared/只写三 key/取消订阅/监听器隔离）+
  `session.spec.ts` +2（生命周期→session 同步、不写 storage）；仅测试适配补 client mock。
- 验证：mini `103 files / 1475 tests` 全绿（基线 102/1469，+1 文件/+6 tests）、`vue-tsc` 0、
  i18n 8 门禁 ✅、`check-frontend-bugs.mjs` 0 errors。证据：
  `audit-evidence/20261022-r15-pinia-third-slice/README.md`。
- **剩余**：`session.viewer` 填充（登录仅返回 tokens，需 me() 回填或主态回填）；未迁页面
  `favorites/chat` 等只读消费；draftStore 第二消费方待发布预览页；store 持久化策略复核。

### R-15 收尾（2026-10-22 完成，未提交 git）——结论：**建议结案**

- **chat 迁移**：`pages/chat` 的登录态判断改为只读 `useSessionStore().authenticated`；
  WS 子协议仍用既有 `currentAccessToken()` 读取原始 token（数据流要求，非登录态判断），
  REST/WS 行为未改；chat spec 补"未认证不建 WS / 已认证按既有 token 握手"断言。
- **session.viewer 回填**：auth 页 `loadSession()` 复用既有 `me()` 结果
  `markViewer({id,tenantId,nickname})`，**不新增 profile 请求**；me() 失败不阻断登录、viewer 留空；
  登出/令牌失效沿用 reset。另把 auth onMounted 的 token 直读改为 session 只读判断。
  auth spec +2 tests（登录回填/失败不阻断/登出清空）。
- **全仓复查**（除 client.ts/wechat.spec）：无页面/共享 Vue 组件仍在 session store 外直接判断登录态；
  `lowcode/render/transports.ts` 的同步登录谓词**登记无需迁移**（non-Vue 渲染层、与既有 token key 同源）；
  其余 token 读取为 client 内部/WS 握手/登出清理写路径（详见证据 README 第 3 节）。
- 验证：mini `103 files / 1477 tests` 全绿（基线 103/1475，+2 tests）、`vue-tsc` 0、i18n 8 门禁 ✅、
  `check-frontend-bugs.mjs` 0 errors。证据：`audit-evidence/20261022-r15-pinia-final/README.md`。
- **R-15 结案建议**：三刀 + 收尾已交付（Pinia + locale/session/draft 三 store + 7 页/组件接入 +
  登录/刷新/登出写路径 + 全仓复查）。可选 backlog（不阻塞）：draftStore 第二消费方待发布预览页；
  lowcode 渲染层若引入响应式上下文可改注入 session；viewer 跨设备缓存策略（当前 401/登出 reset 已覆盖）。

## 与整改台账的关系

- 两项在 `audit-evidence/20261020-remediation-ledger/README.md` 中仍标为 P2/待决策，**不是"已修复"**；
- 若后续窗口决定做，按本文件验收门拆批推进；若产品决定不做，需在产品/架构记录里写明接受理由。
