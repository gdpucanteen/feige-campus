# 低代码发布管道与运行时拉取（阶段五交付说明）

- **日期**：2026-09-30
- **分支**：`codex/lowcode-platform-foundation`
- **服务端**：`PagePublisher`（新增运行时读取/预检取数）、`LowcodeSchemaPrecheck`、`V2LowcodeRuntimeController`
- **客户端**：`runtime-page-store.ts`（§7.4 语义）、`services/api/lowcode.ts`
- **契约**：`GET /api/v2/lowcode/pages/{pageKey}/runtime`（operationId `lowcodeRuntimePage`）+ `LowcodeRuntimePage` schema + ROUTE_TABLE 第 169 条操作

## 1. 发布前红线预检（手册 §7.2 第 2/3 步的服务端执行点）

- `LowcodeSchemaPrecheck.requireV3Safe(schema)` 接入 `POST /api/v2/admin/pages` 的 **PUBLISH 与 ROLLBACK** 两条路径（回滚也过红线：不允许旧修订带着危险内容回线上）。
- **口径：带 `schemaVersion` 字段的内容才按 v3 校验**；存量 v2 block 模型（无该字段）直接放行，既有页面管道与既有测试零影响。
- 服务端红线：JSON 合法性、版本白名单（3.0）、pageKey 形态、512KB 体积、节点 ≤1000、危险内容深扫（`javascript:`/`vbscript:`/`data:text/html`/`<script`）、动作白名单、外链 https、租户参数禁列、`ds-` 数据源形态。不通过 → `VALIDATION_FAILED`（复用既有错误码，零目录变更），消息携带最多 5 条问题。
- **登记的缺口**：组件 manifest / 数据源字段面 / 路由登记的全量服务端镜像**未实现**——这三层语义校验由共享契约包在编辑器与模板自检执行（同仓同源，两侧不分叉）；服务端全量镜像在 Java 侧重建成本高，登记为后续决策点（可选：发布 Worker 内调 TS 校验或生成 Java 镜像）。

## 2. 运行时拉取端点（手册 §7.3/§7.4 的消费链闭环）

`GET /api/v2/lowcode/pages/{pageKey}/runtime`（默认需登录，scope 取自服务端身份上下文）：

- 服务端组合既有端口方法（`findBySlug` → `publishedRelease` → `revision`）取当前 PUBLISHED release 的解密 schema——**零新表、零迁移**（复用 V7 的 page_template/page_revision/page_release 三表）。
- 响应 `LowcodeRuntimePage{pageKey, releaseId, revision, schema, publishedAt}`（与服务端视图 record 同名同形，过契约同步门禁 E 段）。
- 没有已发布版本 → 404（端侧走兜底，不用草稿冒充线上）；跨租户访问被拒。
- 缓存失效口径：无独立失效事件需求——发布/回滚改写的是 DB 指针，下一次请求即见新 `releaseId`（§7.4 "下一次请求可见"）；`page.releaseRequested` Outbox 事件继续供异步渲染/观测用。

## 3. 端侧运行时存储（§7.4 语义，双端共用）

`createRuntimePageStore`：每次生命周期检查重新拉取 → 解析 + Schema v3 校验 + 注册表红线复核 → 通过则成为"最近一次已验证有效版本"；拉取失败或内容未过校验 → 回退旧版本（`fallback-stale`）；首次加载失败 → 安全兜底（`fallback-safe`）。换版判据 = `releaseId` 不相等即替换。

## 4. 状态机覆盖口径（如实登记）

- ✅ 已覆盖：draft（append-only 修订）→ publish（Outbox 受理 PENDING/RENDERING → worker 终态）→ published；published → rolled_back / archived（offline）；发布失败不改线上（release 终态 FAILED 时指针未动）；乐观锁防并发；rollback 校验历史 checksum。
- ⚠️ **幂等缺口（既有管道事实）**：重复 PUBLISH 同一修订会新增多条 release 行（`page_release` 无 `(template_id, revision)` 唯一键）——手册 §7.1 要求幂等，**未达标**；修复需要迁移加唯一键 + 幂等语义（同 revision 活跃 release 复用），登记为下一批次。
- ❌ 未实现：preview / submit-review / scheduled / gray 独立端点（现由 page-release 视图的人工发布承担"审核通过后激活"最小闭环）；`/lowcode/components|themes` 端点（编辑器直用同仓 TS 注册表，跨服务消费出现时再加）。

## 5. 测试与验证

- feige-platform：210/210（含新增 4 例：运行时读取按 pageKey/无发布 404/跨租户拒绝/revisionSchema 预检取数）。
- LowcodeSchemaPrecheck 10 例 + V2LowcodeRuntimeController 4 例（200/404/400/401）：**已编写，主代码编译通过；执行被并行 WIP 的 `V2ListingControllerTest` 测试编译错误阻断**（非本任务文件），待其修复后随套件执行。
- 契约包 105/105（ROUTE_TABLE 第 169 条 + 生成物同步）；**check-contract-sync 三方对账通过**（A 侧无断链、backend=OK、shape=OK、B2 无处理器 0）。
- assert-v2-only / schema-catalog 通过（零新表）。
- 客户端 runtime store 6/6；mini 全量与构建结果见 `audit-evidence/lowcode-phase5-*.txt`。

## 6. 未验证项

- staging 环境端到端发布→拉取→换版演练（需可运行集群）；`page.releaseRequested` 的异步 worker 仍不存在（发布回执停留 PENDING/RENDERING 由 markResult 推进，无调用方——既有事实，登记）；真机 H5/小程序拉取链路（阶段六三页验证）。
