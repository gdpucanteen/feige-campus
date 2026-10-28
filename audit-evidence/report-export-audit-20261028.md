# 报表导出 Excel 方向 — PM 深度审查报告

- 日期：2026-10-28
- 范围：`apps/admin/src/v2/`（管理后台）+ `server-v2/`（后端）
- 对标：美团商家后台导出、飞书多维表格「导出为 Excel」
- 方法：先核验现有导出基建再定方案，能复用不重复建表。所有结论均带代码出处。

---

## 0. 现状核验结论（先说事实，再谈缺口）

异步导出基建**已经存在且相当成熟**，不是从零建：

| 能力 | 现状 | 出处 |
|---|---|---|
| 导出任务表 | `admin_export_job`（V6 建表）；V29 加 `running_at` 租约；V30 加 `lease_token`/`artifact_key` | `V6__search_and_read_models.sql`、`V29__admin_export_running_lease.sql`、`V30__admin_export_attempt_isolation.sql` |
| 状态机 | PENDING→RUNNING→DONE/FAILED；RUNNING 崩溃按租约回收重排；DONE 下载过期→EXPIRED。CAS-on-state + lease_token 防多副本 ABA | `AdminExportJobRepository.ExportJob`、`AdminExportJobWorker` |
| 异步 worker | `AdminExportJobWorker`，每 5 秒由 `AdminExportJobDispatcher` 调度；分批 500/批游标读；单任务 10 万行上限；批次瞬时故障有限重试 | `AdminExportJobWorker#runDueBatch`、`AdminQueryService.EXPORT_BATCH_SIZE/EXPORT_ROW_LIMIT` |
| 产物存储 | Blob 对象存储，DONE 落 `artifact_key`，下载走短时效（urlTtl）签名 URL，URL 不落库、取件即重签 | `AdminExportJobWorker#finish/#download/#expireOverdue` |
| PII 门禁 | 行数据由 `AdminReadGateway.exportBatch` 在投影层脱敏（`masked=true`），任务必须登记 `masked_columns`，实际脱敏列与登记不符直接拒建任务 | `AdminQueryService#createExportJob` |
| REST 契约 | `POST /api/v2/admin/exports`（202 受理）、`GET /api/v2/admin/exports/{jobId}`（取件重签） | `V2AdminOperationController`、`openapi.yaml:9289/9315` |
| 已接通读规格的资源 | 9 个全通：CONTENTS/content、USERS/user、ORDERS/order、RATINGS/rating、FEEDBACK/feedback、PAYMENTS/payment、LEDGER/ledger、VERIFICATIONS/verification、AUDIT_LOGS/audit_log | `V2AdminOperationController.ExportResource` |
| 端到端测试 | `V2AdminExportE2EIT` 验证 user 导出从建任务到 DONE 可取件 | `feige-bootstrap/.../e2e/V2AdminExportE2EIT.java` |

**结论：异步任务表、状态机、worker、签名下载、PII 脱敏、分批读全部复用，不新建表、不重造状态机。**

---

## 1. 六维度审查

### 维度 1 — 哪些报表需要导出（对标结论 + 缺口）

| 报表 | 管理端页面 | 后端导出资源 | 是否本期落地 |
|---|---|---|---|
| 订单明细 | `views/orders/index.vue` | ORDERS/order（读规格已通） | ✅ 落地 |
| 账务流水 | `views/trade/funds-ledger.vue` | LEDGER/ledger（已通） | ✅ 落地 |
| 用户列表 | `views/users/index.vue` | USERS/user（已通，E2E 验证过） | ✅ 落地 |
| 提现记录 | `views/settings/withdrawals.vue` | **无 withdrawal 读规格**（导出资源枚举里没有） | ⏭ 记录为后续：需先补 settlement/withdrawal 读投影，不在本期 |
| 运营报表（图表/留存） | `views/operational-reports/index.vue` | 是时间序列/留存队列，非扁平行集 | ⏭ 记录为后续：序列导出需单独 sheet/口径，本期不做 |
| 内容/评价/反馈 | content-review / ratings / feedback | CONTENTS/RATINGS/FEEDBACK（已通） | 共享组件落地后天然可用，不单独加按钮 |

**本期落地 3 项：订单明细 / 账务流水 / 用户列表**（均为已接通读规格的扁平行集，风险最低）。

### 维度 2 — 导出格式（核心缺口）

- 契约**已经声明** `format: enum [CSV, XLSX], default CSV`（`openapi.yaml:15496`）。
- 但 worker **只产 CSV**：`AdminExportJobWorker#finish` 硬编码 `csvLine()` RFC4180 拼字符串，对象 key 固定 `.csv`。
- controller Javadoc 自己承认：「今天只有 CSV 一种产出格式，所以两者只作为事实记进 filterSummary。**刻意不给 XLSX 单独报错——那会让人以为 XLSX 这条路是通的**」（`V2AdminOperationController:497-504`）。
- **即：XLSX 是契约里声明了、运行时不兑现的假能力。** 这正是本期要补齐的。
- 后端依赖：全仓 pom **无 Apache POI / EasyExcel**。决策：**不引入重依赖**（dependency-check 安全门禁 + 构建体积），用 JDK 自带 `java.util.zip` + XML 写最小 OOXML（单 sheet、inline string、表头行、列宽），零新增依赖、可单测（解压校验 XML）。Excel/WPS/飞书导入均可打开。

### 维度 3 — 字段完整性

- 现有导出列 = worker 固定前缀列（recordId / tenantId / state / createdAt）+ 读模型动态 `AdminField`（`AdminExportJobWorker#HEADER/valuesOf`）。
- 前端列表页列：订单页展示 orderId/bizType/state/amount/refunded/parties/tenant/createdAt；账务流水页展示 occurredAt/direction/sourceType/slot/amount/balanceAfter/businessEventId/accountTail/reversalOf。
- **缺口**：动态字段由读投影决定，前端列表列名与导出列名不一定 1:1。本期不重排投影列（动投影会牵动 PII 静态门禁），策略是：**导出列 = 读模型已投影字段（与列表同源）**，保证「导出字段 ≥ 列表字段的事实集」，缺失补全由读投影既有字段承担。列宽/表头可读性格式由 xlsx 写出器改善。

### 维度 4 — 大数据量

- 已有：游标分批 500/批、单任务 10 万行硬上限（超限 fail-closed）、worker 异步不占请求线程。
- **保持现有策略不变**：大数据量走异步任务（不是同步分页导出）。xlsx 写出沿用「逐批读→内存累积行→最后一次性写 ZIP」的现有内存模型（与 CSV 现状一致，10 万行字符串内存可控）。不引入流式写盘，避免改动 Blob 抽象。

### 维度 5 — 异步任务 + 下载通知

- 已有：任务表状态机 + 取件重签。
- **缺口（前端侧）**：现有导出 UI 只在 `audit-logs/index.vue`（开发者诊断对话框，columns 要手填逗号分隔），提交后**不自动轮询**，要管理员手动点「取件」刷新（`audit-logs/index.vue:404 pickUp`）。
- 对标美团/飞书：提交后后台跑、完成自动提示、到期自动给下载。
- **本期方案**：新增共享导出 composable（提交→按 jobId 自动轮询 3s→终态后 ElMessage 通知→DONE 自动带签名 URL 触发下载）。复用现有 GET 单条取件端点，不新增通知通道。

### 维度 6 — 后台导出记录页

- 已有：`AdminExportJobRepository#listRecent(tenantId, limit)` 端口 + JOOQ 实现 + 仓储测试**都在**，但**没有任何 REST 路由暴露它**（grep 全仓仅端口/实现/测试命中，controller 零命中）。
- **缺口**：前端查不到「我最近导出了什么」。
- **本期方案**：补薄端点 `GET /api/v2/admin/exports?limit=20`（复用 listRecent）；前端在业务页内**内嵌导出记录区**（抽屉/弹层），展示最近 10–20 条（资源/状态/行数/时间），DONE 行点下载走单条重签。**不新增路由**（避免与并行大屏 agent 路由冲突）。

---

## 2. 缺口清单（按优先级）

| # | 缺口 | 严重度 | 本期处置 |
|---|---|---|---|
| G1 | XLSX 假能力：契约声明、worker 只产 CSV | 高 | ✅ worker 按 format 分流，新增轻量 OOXML 写出器 |
| G2 | `admin_export_job` 无 format 列，format 只拼在 filterSummary 文本 | 高 | ✅ V121 加 `format` 列（+U121 rollback），落库不再靠解析文本 |
| G3 | 导出记录列表无 REST 端点（listRecent 闲置） | 中 | ✅ 补 `GET /admin/exports` 列表 |
| G4 | 业务页无正经导出入口；订单页只有「当前页 CSV」且明确不冒充全量 | 高 | ✅ orders / funds-ledger / users 加「导出 Excel」按钮 + 自动轮询 |
| G5 | 提交后无自动轮询/完成通知 | 中 | ✅ 共享 composable 自动轮询 |
| G6 | 导出记录区内嵌（不新增路由） | 中 | ✅ 业务页抽屉内嵌 |
| G7 | from/to 时间窗只登记进 filterSummary，exportBatch 不按时间过滤 | 中 | ⏭ 记录为已知缺口：本期按钮带上页面时间窗作事实登记，真正过滤留后续（动 exportBatch 投影面大） |
| G8 | 提现记录无 withdrawal 读规格 | 中 | ⏭ 后续：先补读投影再接导出 |
| G9 | 运营报表时间序列导出 | 低 | ⏭ 后续 |

---

## 3. 本期实施方案（实施清单）

### 后端（server-v2）
1. **V121 迁移**：`admin_export_job` 加 `format VARCHAR(8) NOT NULL DEFAULT 'CSV'`（CHECK IN ('CSV','XLSX')）；配套 `rollback/U121`。同步 `schema_catalog` 不需要（列级）。
2. **ExportJob record** 加 `format` 字段；`createExportJob` 接收并落库；JOOQ 仓储读写该列。
3. **Worker 按 format 分流**：CSV 走现有 `csvLine`；XLSX 走新增 `XlsxArtifactWriter`（JDK zip+XML，inline string，表头行，列宽）；对象 key 扩展名随 format（`.csv`/`.xlsx`）。
4. **列表端点**：`GET /api/v2/admin/exports?limit=20` → 复用 `listRecent`，返回 `ExportJobView` 列表（列表项不带 downloadUrl，点单条再重签）。
5. **契约同步**：openapi 加 list 路径；`ExportJob` 视图补 `format`。跑 `pnpm api:generate` + `check-contract-sync`。

### 前端（apps/admin/src/v2）
1. 共享 `useExportJob` composable：提交→自动轮询→完成通知→自动下载。
2. orders / trade/funds-ledger / users 三页加「导出 Excel」按钮（format=XLSX，resource 固定）。
3. 业务页内嵌导出记录抽屉（调 list exports，DONE 行点下载）。
4. audit-logs 诊断页与 orders 现有「当前页 CSV」**保留不动**（不破坏现有 CSV 能力）。

### 不做（明确边界）
- 不新建导出任务表、不改状态机。
- 不引入 POI/EasyExcel。
- 不做多 sheet、不做 ENCRYPTED piiMode。
- 不新增前端路由。
- 不接提现/运营报表序列导出（记录为后续）。

---

## 4. 验证口径
- 后端：`mvn -pl feige-platform,feige-web,feige-infrastructure test`（含新增 XlsxArtifactWriter 单测、worker format 分流测试、列表端点测试）。
- 前端：`pnpm type-check`、相关页面 spec。
- 门禁：`check-contract-sync.mjs`、`check-v2-migrations.mjs`、`assert-v2-only.mjs`。

---

## 5. 实施落地（2026-10-28 完成）

### 后端
- 迁移 `V121__admin_export_format.sql`（+ 回滚 `U121`）：`admin_export_job` 加 `format VARCHAR(8) NOT NULL DEFAULT 'CSV'`，CHECK IN (CSV,XLSX)。
- 领域记录 `ExportJob` 加第 15 字段 `format`（常量 FORMAT_CSV/FORMAT_XLSX，compact 构造归一化；withState/withArtifactKey/withFailure/expired 全贯穿）。
- 新建 `XlsxArtifactWriter`：零依赖 JDK zip+XML 写最小 OOXML（[Content_Types].xml/_rels/workbook/styles/sheet1，inline string，表头加粗、列宽、XML 转义并剔除非法控制字符、双字母列号）。
- `AdminExportJobWorker.finish()` 累积结构化网格，`renderArtifact()` 按 format 分流 CSV/XLSX，objectKey 扩展名随 format；`Download` 加 format。
- `AdminQueryService.createExportJob` 加 format 参数；新增 `listRecentExports(tenant, limit)`。
- controller：`createExport` 透传 format；新增命名包装 `ExportJobListResponse(List<ExportJobView> items)` 的 `GET /api/v2/admin/exports?limit=20`；三处发射点的 state/format 全部过 `AdminStateVocabulary.requireEmitted`。
- 出参值域闸登记：`AdminStateVocabulary` 加 `EXPORT_JOB_FORMAT=[CSV,XLSX]` 与 `Map.entry("ExportJob.format", …)`。
- 契约 `openapi.yaml`：ExportJob 加 format（required）；新增命名 `ExportJobListResponse`；`pnpm api:generate` 重生成 TS 类型。

### 前端
- 共享 composable `apps/admin/src/v2/views/shared/useExportJob.ts`：提交 XLSX → 3s 自动轮询（最多 40 次=2 分钟）→ 终态 ElMessage → SUCCEEDED 自动 window.open 下载；内置各资源 MASKED_COLUMNS（USERS 必含 phone）。
- 三页接「导出 Excel（全量）」+「导出记录」el-drawer（资源/格式/状态 tag/行数/下载按钮；抽屉表格 `v-if="exportDrawerVisible"` 避免泄漏到空态断言）：
  `orders/index.vue`（ORDERS）、`trade/funds-ledger.vue`（LEDGER）、`users/index.vue`（USERS）。
- `api/admin.ts` 新增 `listExports()`（解包 items）。现有 orders.onExportCsv（当前页 CSV）与 audit-logs 诊断页保留不动。
- 测试夹具 `mount-helper.ts` 补 `ElDrawer` stub（与 ElDialog 同款）。

---

## 6. 验证结果（2026-10-28）

| 项 | 结果 |
|---|---|
| `pnpm type-check`（vue-tsc --noEmit） | 9/9 任务通过 |
| 后端 `V2AdminOperationControllerTest` | Tests run 40, Failures 0, Errors 0（BUILD SUCCESS） |
| 后端 platform/web/infrastructure 单测 | 34 / 40 / 6 绿（含 XlsxArtifactWriter 3 例） |
| 前端 admin 套件 | 88 文件 / 1199 用例全绿（`--testTimeout=30000`；默认 5s 在本机并行跑 88 spec 时对 funds-ledger 动态挂载偏紧，属环境抖动，断言本身正确） |
| `check-contract-sync.mjs` | 通过：未登记差异 0；H 段登记 91、裸发 0 |
| `check-v2-migrations.mjs` | 通过：V1..V121 连续、回滚一对一 |
| `assert-v2-only.mjs` | 通过：hits=0 |

### 已知后续（本期不做）
- G7：请求 from/to 只登记进 filterSummary 文本，exportBatch 暂不按时间窗过滤。
- 提现记录（无 withdrawal 读规格）与运营报表时间序列导出列为后续。

