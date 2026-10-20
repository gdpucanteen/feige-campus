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

## 与整改台账的关系

- 两项在 `audit-evidence/20261020-remediation-ledger/README.md` 中仍标为 P2/待决策，**不是"已修复"**；
- 若后续窗口决定做，按本文件验收门拆批推进；若产品决定不做，需在产品/架构记录里写明接受理由。
