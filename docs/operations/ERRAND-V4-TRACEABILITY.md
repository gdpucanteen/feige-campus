# Errand V4 需求覆盖矩阵（E01–E12）

> 追踪口径：每个需求编号 → 实现/契约/存储/测试/门禁的位置，以及当前验证状态。
> 验证状态分级：`已验证（本轮）` = 当轮命令输出证据（audit-evidence/errand-v4/）；
> `待工程师验证` = 需要 Docker staging / 真实 provider / 恢复演练 / 真机的发布证据，本轮未冒充通过。

| 编号 | 需求 | 状态/词表 | 存储 | API | 用户端 | 后台 | 测试 | 状态 |
|---|---|---|---|---|---|---|---|---|
| E01 | 真实手机号 | 快照 phone_visible_minutes；窗口=完成后 N 分钟 | `errand_phone_window`；号码在 `account.phone_ciphertext` | GET /orders/{id}/contact + POST contact-events（COPY/CALL 审计）+ 后台 POST /admin/errand/orders/{id}/contact（原因必填+审计回执） | 联系卡片：真实号/脱敏/已隐藏三态+复制/拨打留痕 | 工作台敏感查看弹窗（auditLogId 回显） | V2ErrandFulfillmentControllerTest + V2AdminErrandControllerTest | 已验证（web 测试绿；contract-sync 绿） |
| E02 | 跑腿禁用站内 IM | 全链路无 conversation 字段 | — | errand 契约无 IM 字段 | 页面无 IM 入口（保持） | — | 回归：errand 契约 grep 无 conversation/thread | 已验证（契约层）；运行时回归随 e2e |
| E03 | 强制定位 | consent_version/text_version；Status 六值 | `errand_location_track`（首点/末点/状态/保留期） | accept 携带同意+首点；POST /{id}/location | 骑手端同意版本随接单提交，履约中定位上报已接入 | 工作台详情展示定位摘要/授权状态/异常及采集时间；按权限读取交接定位历史。列表按现行 S14 的订单/来源号、状态、骑手、日期、校区筛选；详情承接定位事实 | `ErrandLocationService`、`ErrandV4FulfillmentFlowTest`；Mini `errand-order/index.spec.ts`、Admin `errand/index.spec.ts` | **本地代码/测试已完成**；微信/Android/iOS 定位权限、锁屏及后台恢复**待真机/目标环境验收**；不将额外列表级定位筛选列作本轮未决需求 |
| E04 | 取货照片 | ErrandEvidencePolicy(REQUIRED/OPTIONAL/DISABLED) 快照 | `errand_evidence`（一行一媒体，hash/审核/归属） | /pickup、/deliver 携带 evidence；GET /orders/{id}/evidence | 骑手拍照上传；用户证据墙按阶段分组（合格/拒绝原因） | 详情证据墙（全状态+uploadedBy） | ErrandEvidenceService + flow + controller 测试 | 已验证（服务层+真库 IT；真实媒体 provider 待 staging） |
| E05 | 送达照片 | 同上 DELIVERY 阶段 | 同上 | /deliver 门禁 | 同上 | 同上 | 同上 | 已验证（真库 IT：BCrypt/AES-GCM 往返、锁定与幂等） |
| E06 | 四位收货码 | 3–10 次上限快照；BCrypt+字段级密文 | `errand_receipt_code`（hash+ciphertext，pii 登记） | POST /{id}/receipt-code；GET 查看及 POST 重生成 | 骑手提交收货码；发布者查看当前码/重签 | 管理员按审计流程重置；不读取原码 | 收货码单测与控制器测试（错误计数/锁定/幂等/格式）；当前报告含跑腿 IT 通过 | **本地代码/测试已完成**；真实设备及目标环境验收另行记录 |
| E07 | 48h 自动完结 | autoCompleteHours 快照 1–720；11 值阻断词表 | auto_complete_deadline_at + block_reason 列；完成事实 `errand_completion_fact` | 列表字段下发；GET /admin/errand/rescue-queue（阻断队列，复合游标） | 倒计时+标签 | 工作台双页签+六枚筛选（出参过词表闸） | 状态机 + flow + controller + fakes 游标测试 | 已验证（真库 IT + controller 测试 + contract-sync H 闸） |
| E08 | 后台高度可控 | 32 字段按新单快照、存量动作实时读取、新报价/创建校验分别生效 | `errand_fulfillment_config` 版本链（V38 起扩展） | `/api/v2/admin/errand/config` 草稿/发布/回滚等端点 | — | `/v2/errand-settings` 设置页 | `V2AdminErrandControllerTest`；Admin `errand/settings.spec.ts` | **本地代码/测试已完成**；目标环境配置与权限验收待验收 |
| E09 | 用户档案跳转 | account/认证事实（既有） | 既有身份/认证事实及跑腿统计投影 | `GET /api/v2/admin/users/{id}/errand-profile`（reason 必填、审计） | — | 骑手列表/跑腿工作台档案入口与详情抽屉 | `V2AdminErrandProfileControllerTest`；Admin 跑腿视图回归 | **本地代码/测试已完成**；目标环境权限与运营流程待验收 |
| E10 | V2 兼容与重构 | 词表 11 值全栈一致 | V37/U37 状态迁移+审计回溯 | /complete 删除、pickup/deliver 直改、新增 3 端点 | 同步迁移 | 同步迁移 | contract.spec/generate-sync/迁移门禁 | 本轮改造完成；契约门禁随代理 B 落地 |
| E11 | 真实依赖 | — | — | — | — | — | — | 待工程师验证（Compose staging、通知/媒体/定位 provider、队列重启） |
| E12 | 生产可用 | — | — | — | — | — | — | 待工程师验证（恢复演练、灰度、事故演练、签字） |
| E13 | 二手订单 → 跑腿来源联动（2026-11-07 新增） | `ErrandSource.kind` 闭集 `{SECONDHAND_ORDER}`；对手方由服务端从来源单读出；买家合票/卖家垫付及取货线规则已确认（依据见当前汇总第7–9项） | `errand_order.source_kind / source_order_id / source_counterparty_id` + `idx_errand_source`（V154/U154）；`covered_by_source_order` / `seller_payout_advance` 资金来源事实 | 请求 `ErrandOrderCreateRequest.source{kind,id}`（可选）；响应 `ErrandOrder.source{kind,sourceOrderId}`（可选，缺席即直接发单） | 卖家 PAID 发货区「叫跑腿送」→ 发单页显示本趟承担方式与金额 + 409 文案；跑腿详情/列表展示「来源」 | 来源列/筛选、订单工作台来源反查已接入 | `ErrandSourceLinkTest`、来源并发 IT、Admin 工作台回归、contract-sync | **本地来源联动代码/测试已完成；资金与配送产品规则已确认**；同项替换等分支按现行计划验收，staging/production 来源数据、资金渠道与运营流程待验收 |

## 第二批补充（本轮"继续"阶段交付）

- 后台跑腿工作台 `/v2/errand`：订单列表（五枚服务端筛选）+ 救援队列 + 详情抽屉（证据墙/争议/定位摘要/手机号窗口/收货码计数）+ 重置收货码（审批+审计）+ 敏感查看联系方式（原因+审计回执）。admin 测试 468 绿，errand 视图覆盖率 98.65%。
- completionMethod 不设独立筛选——它与 state 一一对应（COMPLETED_MANUAL/AUTO/ADMIN），这是契约评审后的简化决策。
- 契约 +9 路径/16 schema，check-contract-sync 全绿且 --selftest 93/93（新增 F 段登记 + AdminStateVocabulary 6 枚出参闸 + 控制器实参内联过闸）。
- 第三批（本轮"继续"第二阶段交付）：E09 用户档案（GET /admin/users/{id}/errand-profile，reason 必填 + ERRAND_PROFILE_VIEW 审计 + 脱敏号 + 五项计数 + 最近 5 单，工作台详情抽屉一键跳转）与 E08 配置中心（V38 迁移 errand_fulfillment_config 版本链 + 草稿/发布/回滚服务 + /admin/errand/config 四端点 + 设置页 `/v2/errand-settings`）。发布生成新版本不覆盖历史行，回滚 = 以历史 payload 发布新版本；payload 依赖规则经 ErrandFulfillmentPolicy 构造校验兜底（违规 422 ERRAND_EVIDENCE_POLICY_VIOLATED）。
- 第四批（6.2/6.4 收尾交付）：分层 SLA 救援任务（V39 errand_sla_task，WARN/BREACH/CRITICAL 只升不降、同单同类型幂等去重、关闭审计）与风险误判申诉（errand_risk_appeal，一单一申诉、UPHELD/OVERTURNED CAS 单胜、结论审计；风险改写仍走 markRisk 审批通道）；自买自送拦截（聚合级不变量+回归测试）。
- 当时仍属明确未交付：campus zone/楼栋/门岗/交接（6.1），需独立一轮。此处保留该阶段的历史状态；当前源码与本地测试状态见下方“当前未决/已交付状态汇总”。
- 第四批收尾：申诉列表改为命名信封 ErrandRiskAppealListResponse、创建响应改为行+X-Errand-Task-Deduped 响应头（消除形状歧义/漂移）；contract-sync **0 差异**、自证 93/93 全绿。管理端 SLA/申诉界面在 CONTRACT_ONLY_WITH_REASON 登记待接入（接入后必须删除登记）。

## 第五批（2026-11-07 PM 跨业务审查：二手订单 → 跑腿来源联动）

- 审查产出：`audit-findings/跑腿功能-PM多维审查与二手来源联动-2026-11-07.md`（11 维度审查、断点清单、风险与回滚）。
- 设计定调：**来源是事实投影，不是状态轴也不是资金轴**。跑腿送达**绝不驱动**二手订单确认收货/放款（两笔钱永不互相驱动）；只用于 ①后台对账 ②同源去重 ③对手方接单拦截。直接发单三列全 NULL，与历史单同形，不回填、不编造来源。
- 四个断点关掉三个：①来源字段（V154 三列 + 请求/响应契约）②同源在途去重（409）③对手方接单拦截（`ERRAND_RIDER_NOT_ELIGIBLE`）；④后台对账视图**未做**（数据已下发，管理端字段/筛选待接，见下）。
- 归属/时机/对手方全部服务端裁决：kind 与 id 同给 → kind 闭集 → `findByIdInTenant` → 只认 `TradeOrderState.PAID` → 必须 buyer 或 seller → 对手方取另一侧；解析放在事务之前，失败不留半张单。
- 幂等指纹追加来源：同一 Idempotency-Key 改来源重放 → `IDEMPOTENT_KEY_REUSED`（禁止"一个幂等键漂成另一笔来源"）。
- 迁移改号记录：本次来源迁移原为 V152，因并行会话占用 V152（收藏夹唯一键）/V153（二手人工排序位），已改为 **V154 + U154**（`rollback/U154__errand_source_link.sql`）。当轮 `check-v2-migrations`：V1..V154 连续、回滚一对一、problems 0。
- 小程序：卖家 `PAID` 发货区「叫跑腿送」入口 + 发单页来源提示/409 文案 + 跑腿详情「来源」展示；i18n 六键四语逐一对齐。
- 当轮验证：`mvn -B -ntp -o "-Dtest=Errand*"` 177 绿（含新增 10 例）；`pnpm api:generate` + `api:check` 绿；`check-schema-catalog` / `check-v2-migrations` / `check-frontend-bugs` / `type-check` / eslint 绿。
- 当轮**红项（不属本次）**：`check-contract-sync` 2 项未登记差异（并行会话在 `apps/mini-program/src/v2/services/api/admin.ts` 新增 `/api/v2/admin/content/{}/comments` 调用，契约未落）；`packages/i18n` 的 `check-translation-placeholders` 3 处（`zh-TW/admin` ×2、`zh-TW/mini` ×1，亦属并行会话）。

## 第六批（2026-11-07 第二轮：后台来源对账 + 二手侧反查，断点④收口）

- 契约：`AdminErrandOrderSourceKind`（`NONE` / `SECONDHAND_ORDER`）；`AdminErrandOrderRow.sourceKind` **必发**（`NONE` = 直接发单，含 V154 前历史单）+ `sourceOrderId`（有来源时下发）；`AdminErrandOrderDetail` 经 allOf 继承；`GET /api/v2/admin/errand/orders` 新增 `sourceKind` 与 `sourceOrderId` 两枚可选查询参数。
- 出参闸：`AdminStateVocabulary` 新增 `ERRAND_SOURCE_KIND` 并登记 `AdminErrandOrderRow.sourceKind`；行与详情两处构造都走 `requireEmitted`（无来源发 `NONE`，不再是"省略"）。
- 仓储：`AdminFilter` 追加 `sourceKind` / `sourceOrderId`；`findAdminPage` 两条谓词（`NONE ⇒ source_kind IS NULL`、来源单号 `= ?`）。`sourceOrderId` 是**反查面**：给一张二手订单 ID 即"这笔交易叫过哪几张跑腿单"。
- 管理端：跑腿工作台加「来源」列与来源筛选（全部 / 直接发单 / 二手订单）；订单工作台二手详情抽屉加「关联跑腿单」区块（单号/状态/来源/赏金/创建时间），查不到时给出可执行说明，反查失败如实显示失败。
- 门禁登记：`check-contract-sync` F 段加两条对账（`AdminErrandOrderSourceKind ⇄ ERRAND_SOURCE_KIND_DOMAIN`、`errand/orders#sourceKind ⇄ 行字段`），F 段 62/62；H 段新增格已登记；G 段两枚新参数均被处理器真读。
- 当轮验证：`mvn -B -ntp -o -DskipTests test-compile -pl feige-web -am` BUILD SUCCESS；`-pl feige-commerce,feige-web "-Dtest=Errand*,CommerceFakesErrandAdminQueryTest,AdminStateVocabularyTest"` → commerce `181 绿`（含新增"按来源筛/按来源单反查/NONE 只看直接发单"三例）+ web `13 绿`；`pnpm api:generate` + `api:check` 绿；`vue-tsc --noEmit` 绿；admin 三个 spec `78 passed`；`check-frontend-bugs` 0/0；i18n `check-source-keys`/`check-params` 绿。
- 当轮**红项（不属本次）**：`check-contract-sync` 仍 2 项（并行会话 `/admin/content/{}/comments` 断链）；`mvn` 全仓编译会被并行会话在 `feige-identity`（`PasswordAcceptanceTest` 缺 `Duration`）与 `feige-bootstrap`（`V2IdentityConfiguration:613` 缺 `setPasswordCompositionSource`）的红挡住，故本批用 `-pl feige-web -am`。
- **仍未做**：小程序侧二手订单页"已发起跑腿送货（单号/状态）"提示——需要一条用户侧来源反查读接口 + 契约 + 买家/卖家可见性口径，不塞进后台批次充数。

## 第九批（2026-11-07 第五轮：后台「关单原因」可筛，closeKind 恒下发）

- 契约改动只有两处：新 `AdminErrandOrderCloseKind`（`NONE` + 六值），`AdminErrandOrderRow.closeKind` 改 `$ref` 它并进 `required`；`GET /api/v2/admin/errand/orders` 加 `closeKind` 查询参数。
- 为什么必须恒下发：契约门禁 F 段（`ENUM_PARAM_ROW_NOT_REQUIRED`）要求"能按它筛的格每行都发"，否则就是"筛得出、行上读不回"。非取消态没有可发的值，只能发 `NONE` 哨兵——`NONE` 不是第七种关法，是"这单还没被关"。
- 语义边界：`closeKind=NONE` → `close_kind IS NULL`（履约中 + 已正常完结）；**不传参数**才含取消单。二者近似但不相等，已写进契约 description，别当同一个查询用。
- 详情抽屉仍走"仅取消态携带"：`AdminErrandOrderDetail` 复用行 schema，前端遇 `NONE` 显式回落成"非取消态"说明，不把哨兵渲染成一条关单原因。
- 客服用法：核对自动退款是否误关 → `?closeKind=SOURCE_INVALIDATED`；查"某一种人工关法" → `USER_CANCEL` / `ADMIN_CANCEL`；查 `EXPIRED_NO_RIDER` 可回答"这单是不是没人接才关的"。
- 当轮验证：四模块全量 commerce `447 绿` / platform `418 绿` / infrastructure `1055 绿` / web `1094 绿`（Failures 0、Errors 0、Skipped 0），`JooqErrandOrderRepositoryTest` 13 绿、`V2AdminErrandControllerTest` 45 绿（新增参数透传 + `SOURCE_INVALID` 域外 400）、`api:generate`/`api:check` 绿、F 段两条新登记转绿（余 2 条红为并行会话小程序断链，未代改）、G 段 68/70、admin `type-check` + lint（0 error）绿、i18n 12 模块 × 4 语言一致、`check-v2-migrations` 仍 `V1..V154`。

## 第八批（2026-11-07 第四轮：来源失效补偿，二手退款 → 在途跑腿收口）

- 新事实：`ErrandCloseKind.SOURCE_INVALIDATED`（第六值）。落 `errand_order.close_kind`，**不需要迁移**（值不是列）；契约 `ErrandOrder.closeKind` 与 `AdminErrandOrderRow.closeKind` 两处枚举、`AdminStateVocabulary.ERRAND_CLOSE_KIND`、管理端 `closeKindText` 映射与四语 `admin.json` 同批补齐。
- 触发点只有一个：`SecondhandOrderService.commit(...)`（二手所有状态迁移的唯一咽喉）里判 `before.paymentState` 未全退、`next.paymentState` 已全退（`REFUNDED_FULL`）→ 调 `ErrandSourceInvalidationPort`。**部分退款不触发**——钱只退一半说明货还要送。
- 端口 `ErrandSourceInvalidationPort`（默认 `NOOP`）由 `CommerceConfiguration` 用 `errands::invalidateSource` 注入；交易域不认识跑腿状态机、退款工单与关单词表，单测零装配。
- 收口边界（刻意保守）：只有 **未支付 / 已付但没人接单** 会被自动关掉，走既有 `submitRemainingRefund` 同一咽喉退款（"货一次都没动过"，自动退款无争议）；**已接单及之后一律不关**，只广播 `errand.source-refunded-pending` 交人工——骑手已投入时间路程，"白跑怎么补、是否免责"是补偿口径，不由系统替业务决定。
- 幂等：同一来源最多一张在途（发起时的同源去重闸），关单后是终态、再被通知直接返回 0；重复退款回执不会重复投退款（测试钉住）。
- 伪造闸：`SOURCE_INVALIDATED` 只接受管理员或系统（`executedByAdmin()`），下单人不能自己声称"我交易退了"把单关掉。
- 当轮验证：commerce `446 绿`（`ErrandSourceLinkTest` 16 例含新增 5 例、新增 `SecondhandSourceInvalidationHookTest` 3 例）、web `1093 绿`、`api:generate`/`api:check` 绿、E 段 440 条比对漂移 0/0、F 段 62/62、admin `type-check` + eslint 绿、i18n 12 模块 × 4 语言一致、`check-v2-migrations` 通过、`check-docs-index` / `check-frontend-bugs` 绿。

## 第七批（2026-11-07 第三轮：小程序侧「已发起跑腿送货」用户可见）

- 契约：`SecondhandOrder.errand`（可选）+ 新 schema `SecondhandOrderErrandLink{orderNo, state, createdAt}`。挂在**已有的**二手订单详情上，不新开路由——每条新路由都要付一次"多请求 + 多一个失败态"的代价。
- 端口/仓储：`ErrandOrderRepository.findLatestBySource(tenant, kind, sourceOrderId)`（主键降序取最新一张，**不判状态**：取消过的单也是事实）。实现与 `fetchOne` 同形，必须带 `COMPLETIONS` 左连接（`COLUMNS` 含完成事实列）。
- 应用：`ErrandApplicationService.sourceLink(...)` 只做**租户隔离**，身份判定继续由 `TradeApplicationService.findForActor` 一处负责——不造第二套权限判据。
- 可见性边界：只下发单号 / `ErrandOrderState` 原词 / 发起时刻；**不下发**骑手、手机号、收货码、赏金（那是跑腿单自己的可见性口径）。
- 展示分组：客户端按终态派生（三种完成态=已完成、`CANCELLED`=已取消、其余=进行中），服务端不下发第二套词表。
- 失败态：反查异常不拖垮详情主路径（附加事实）；无来源/历史单/旧构造器一律整格缺席，不编假单。
- 当轮验证：commerce `355 绿`（含新增 1 例）、web `78 绿`（含新增 2 例）、`api:generate` + E 段 435 条比对漂移 0/0、mini `type-check` 绿、eslint 绿、i18n 三查绿。
- 当轮**红项（不属本次）**：`check-contract-sync` 仍 2 项（并行会话 `/admin/content/{}/comments` 断链）。

## 本轮已运行的验证命令（当轮证据在 audit-evidence/errand-v4/）

- 全部 V2 门禁当轮绿：assert-v2-only / schema-catalog / v2-migrations / baseline-table / ledger-intact / contract-sync / metric-emission / metrics-contract / gate-runtime（T7-v2-gates.txt）
- `mvn -B -ntp test`（feige-commerce 82 绿；feige-web 620/621 绿——唯一失败属并行二手批次 V2ListingControllerTest）
- **`mvn -B -ntp -Pintegration test`（Docker 真库）：244 tests, 0 failures, 0 errors, BUILD SUCCESS** —— 含 Flyway V37 在 MySQL 8.4 的执行、跑腿全生命周期链（下单→支付→同意定位→证据取送→收货码完成→收益结算→SETTLED）、全应用 E2E（T7-integration-suite.txt）
- `pnpm type-check` 11/11、`pnpm test` 8 工作区全绿、`pnpm build` 3/3（T7-*.txt）
- 状态机红→绿证据：T1.1-red.txt（编译失败=新规则不存在）→ 测试全绿输出
- 本轮自查修复的三个真实缺陷（均有测试/IT 覆盖）：完成事实重复插入（PK 冲突，ErrandLifecycleChainIT 实证）、接单 CAS 落败时同意轨迹记错人、E2E 装配缺 Bean

## 当前未决/已交付状态汇总

本节区分本地源码与测试、产品决策、真实环境验收。早期批次中的“未交付/拟”描述保留为当时状态，不覆盖本节的当前结论。

产品与资金口径以[校园跑腿优化计划](../superpowers/plans/2026-11-29-campus-errand-optimization.md)首段、§四及 S2/S3/S8/S15，和其引用的[费用收取规则](ERRAND-V4-FEE-SHARING-DESIGN.md)§1、§5.1、§10、§11、§12.25–§12.27 为准。2026-12-08 复核后，第7/8/9/11项不再把已定稿规则登记成产品待决；本地实现与目标环境证据仍分别验收，历史批次状态保留。

1. **本地代码/测试已完成：E08 配置中心。** 版本化配置、草稿/发布/回滚 API 与 Admin 设置页已实现并有控制器和前端回归；32 字段跨契约/DTO/存储/PC/生产消费门禁通过，配置效力区分快照、实时动作及新报价/创建校验；对应源码及测试见上方 E08 行。目标环境的配置值、管理员权限与操作流程仍待验收。
2. **本地代码/测试已完成：E09 用户档案、跑腿工作台与救援队列。** 档案投影、审计、工作台详情及 SLA/救援页面已实现并有控制器和前端回归；对应源码及测试见上方 E09 行。真实管理员账号和目标环境流程仍待验收。
3. **本地代码/测试已完成：campus zone、楼栋/门岗信息及交接能力。** 区域与交接服务、管理页面、API 和本地测试均已存在（例如 `ErrandCampusZoneService`、`V2AdminErrandZoneController`、`ErrandHandoffService`、`zones.vue`）。真实校区数据及线下门岗交接流程仍待运营/目标环境验收。
4. **本地代码/测试已完成：已登记的跑腿来源指标。** 来源订单、同源拦截、对手方拒绝计数及 Grafana 来源面板已实现；见 `docs/architecture-v2/OBSERVABILITY.md` §来源指标和 `docker-v2/monitoring/grafana/dashboards/v2-overview.json`。告警阈值尚未绑定，告警送达与面板在目标环境的可用性仍待验收。
5. **真实环境待验收（E11/E12）：** staging/production 全链路、真实支付/退款/出款与通知 provider、RabbitMQ 集群及恢复、真实媒体/定位 provider、真机定位权限与后台恢复、告警送达、容量和恢复演练、灰度/事故演练及签字。静态门禁或本地 IT 不替代这些证据。
6. **本地代码/测试已完成：E13 来源联动及后台对账。** 来源字段、同源去重、对手方接单限制、Admin 来源筛选/反查和二手订单关联跑腿单提示均已实现并有本地回归；staging/production 的真实数据和运营流程仍待验收。
7. **费用承担与收款口径已确认：** 发布商品时由卖家按商品选择买家或卖家承担。买家承担走商品款、服务费与冻结跑腿费合票收取，关联跑腿单不重复收费；卖家包邮走平台先垫、二手结算时按已发生的履约成本扣回。卖家 PAID 发货区保留呼叫入口，服务端按来源交易买卖双方身份授权，费用不由谁点击发起决定。费用设计 v2 已作废买家独立入口开关、自付上限及按比例共担；现行计划保留 EXPRESS 原交付分支，不以跑腿替代。生产依据为 `ErrandLifecycleService.resolveSource/coverageOf` 的来源授权、`coveredBySource` / `sellerAdvance` 分支；规则依据为费用设计§1、§5.1、§11及优化计划§四。
8. **取消、取货线与终止补偿口径已确认：** 取货前取消沿二手整笔退款协商，卖家同意后商品款及合票运费按实收归属退回，已接未取也不结算骑手、不补偿、不扣回卖家垫付成本；卖家拒绝则继续原配送。已取货普通取消/退款受阻，仲裁可退上限排除已履约运费，显式管理端 `FORCE_REFUND` 独立审计。来源失效时，已取货合票/垫付单终止并以 `RIDER_COMPENSATION` 幂等入账，按本单冻结骑手应得收入50%、最低2元、不超过本单全款；买家原因由买家承担，卖家/平台原因由平台承担且不找卖家追偿。已取货普通自付来源单保留人工处置。生产依据为 `ErrandSettlementService.invalidateSourceInTx/compensateRiderIfPickedUp`、`CommercePolicy.riderCompensation`；规则依据为费用设计§10、§12.25–§12.27及优化计划§四/S3/S5。真实资金渠道与目标环境验收仍见第5项。
9. **同项替换与无返程边界已确认：** 不提供退货物流、返程跑腿或交易完成后的第二趟，不新增 `FORWARD/RETURN` 产品轴。仅在原跑腿单取货前取消、资金处置完成且来源二手订单仍为 `PAID` 时，允许替换同一项未履约配送；买家合票沿用冻结运费且不重复支付，卖家垫付按当前价重新报价并由卖家确认。已取货、已履约、交易完成或售后争议后不得再建一趟；`POST_COMPLETION_DISPUTE` 不构成新配送授权。依据为费用设计§4/§10及优化计划首段、§四/S2；同源占用、任意历史取货/送达/完成事实已接入；普通自付来源取消退款未完成时的替换资金守卫也已修复，覆盖未知、拒绝与部分退款且不误伤合票/垫付合法取前替换；后续较新的未取货取消单不能掩盖更早取货记录。当前来源服务层 43 项、jOOQ 19 项与真实 MySQL 来源并发 7 项通过，0 failure/error/skipped；原键重放、取前合法替换及跨租户隔离保留，不再等待产品重定口径。
10. 来源指标现已实现（见第4项）；其它 V4 专项告警、阈值及真实送达情况仍按第5项验收，不再登记为“来源指标未实现”。
11. **人工调度边界已确认：** 系统提供定向邀约，由骑手本人确认接单；换人使用邀请或真实双骑手交接，不由管理员强制覆盖 `riderId` 或模拟骑手确认。沿用接单资格、定位同意、学校/交易参与方校验和并发裁决；依据为优化计划§一、S8/S9/S15，生产入口为 `ErrandRiderInviteService`、`ErrandHandoffService` 与骑手接单流程。目标环境权限和线下交接流程仍待验收，不再登记为产品待决。
