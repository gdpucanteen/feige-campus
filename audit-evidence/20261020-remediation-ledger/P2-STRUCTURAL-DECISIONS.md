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

## 与整改台账的关系

- 两项在 `audit-evidence/20261020-remediation-ledger/README.md` 中仍标为 P2/待决策，**不是"已修复"**；
- 若后续窗口决定做，按本文件验收门拆批推进；若产品决定不做，需在产品/架构记录里写明接受理由。
