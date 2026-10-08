# 低代码平台 V3：三个真实页面技术验证报告

> **验证日期：2026-10-01**
> **仓库：** `C:\Users\Admin\Desktop\feige-campus`
> **交付状态：** 代码级技术验证已完成；staging 入口、HTTPS 重定向和客户端版本/鉴权门禁已验证，但真实登录态发布/回滚、浏览器、微信开发者工具、真机和生产发布仍未验证。
> **适用边界：** 仅以 V2 实现为准，后端为 `server-v2`，前端实现位于 `apps/*/src/v2/`，接口统一使用 `/api/v2/**`。

## 0. 先给结论

本阶段已经把低代码平台的**协议、组件注册表、运行时宿主、编辑器、预览、草稿保存、发布入口以及三个真实页面模板**串成了可测试的代码闭环，满足“先完成 Schema、组件协议、发布体系和三个真实页面技术验证”的阶段目标。

但是，当前不能把它描述成“已经对所有页面做到完美、保存后所有已经打开的 H5/小程序页面瞬间热更新、已经达到顶级商业低代码产品交付标准”。原因是以下事项还没有外部环境证据：真实 H5 点击、微信开发者工具编译和交互、微信真机、带真实登录态的 staging 发布/回滚、对象存储真实图片、跨实例缓存失效、弱网/断网、性能和生产发布。

### 当前已具备

- Schema v3 页面协议及运行时校验；
- 组件 Manifest 注册表、属性协议、样式协议、事件协议、数据绑定协议和降级协议；
- H5/小程序共用的低代码运行时宿主；
- `home`、`activity-detail`、`product-detail` 三个真实页面模板；
- 约 30 个可登记组件，组件面板由注册表派生；
- 页面树、组件新增/移动/复制/删除、属性编辑、样式编辑、主题切换、撤销/重做；
- 草稿创建、草稿追加、保存并发布、`expectedVersion` 乐观锁和 409 冲突保留脏状态；
- H5 预览窗口 + `BroadcastChannel` 实时预览同步；
- `assetId` 通过 V2 media `download-url` 解析，不在前端拼接 CDN 地址；
- 路由、动作、数据源、租户敏感字段和危险 URL 的白名单校验；
- loading、empty、error、fallback-safe、fallback-stale 和节点级降级路径。

### 当前不应宣称

- 不应宣称“全部页面已经接入低代码”：当前只验证三类页面，其他页面仍需逐页迁移和验收；
- 不应宣称“保存后所有已打开端立即热更新”：当前运行时在页面进入/重新显示时拉取已发布版本，编辑器预览是实时同步；已打开的线上页面没有经过 WebSocket/SSE 推送热替换验证；
- 不应宣称“已经生产可用”：当前没有 staging/真机/生产证据；
- 不应宣称“功能面面俱到”：组件注册表已覆盖首期验证所需能力，但高级布局、复杂数据表达式、表单编排、权限化组件、AB 发布、审计和可观测性仍需后续版本。

## 1. 三个真实页面范围

| 页面 | `pageKey` | 模板 | H5 路由 | 小程序统一宿主 | 上下文参数 |
|---|---|---|---|---|---|
| 校园首页 | `home` | `campus-home-v1` | `/home` | `/v2/pages/lowcode/index?pageKey=home` | 无业务 ID |
| 活动详情 | `activity-detail` | `activity-detail-v1` | `/activity` | `/v2/pages/lowcode/index?pageKey=activity-detail&activityId=...` | `activityId`、`from` |
| 商品详情 | `product-detail` | `product-detail-v1` | `/product` | `/v2/pages/lowcode/index?pageKey=product-detail&listingId=...` | `listingId`、`from` |

运行时统一宿主：

```text
apps/mini-program/src/v2/pages/lowcode/index.vue
```

运行时通过 `pageKey` 选择已发布页面，通过路由参数传递页面上下文。`activityId`、`listingId` 等参数必须经过路由注册表和数据源上下文白名单校验，不能从请求参数中接受 `tenantId`、`schoolId` 等租户边界字段。

## 2. Schema v3 协议

协议源码和执行校验器：

```text
packages/api-contract/src/lowcode/page-schema-v3.ts
packages/api-contract/generated/typescript/schema.d.ts
```

### 2.1 根结构

```text
LowcodePageSchemaV3
├── schemaVersion       固定为 3.0
├── pageKey             页面稳定标识
├── releaseId           发布版本标识
├── target              h5 / mini-program
├── pageMeta            title、route、templateKey
├── themeRef            主题 token 引用
├── regions             页面区域及布局
├── actions             白名单动作
├── dataBindings        白名单数据源到组件字段的映射
├── compatibility       运行时版本、端、节点数和字节数约束
├── fallback            页面级安全降级
└── releaseMeta         创建人、创建时间等发布元数据
```

区域由 `layout.type`、`gap`、`columns` 和 `nodes` 组成；节点由 `componentType`、`componentVersion`、`props`、`style`、`events` 和 `visibleWhen` 组成。页面样式不是任意 CSS，而是受协议约束的长度、颜色、字体、边框、阴影、透明度和溢出字段。

### 2.2 当前硬限制

| 限制 | 当前值 |
|---|---:|
| 最大区域数 | 30 |
| 单区域最大节点数 | 100 |
| 页面最大节点数 | 300（硬上限 1000） |
| 最大动作数 | 64 |
| 最大数据绑定数 | 32 |
| 单节点最大事件数 | 8 |
| 单映射最大字段数 | 16 |
| 最大路由参数数 | 16 |
| 单节点最大 props 数 | 32 |
| Schema 最大体积 | 262,144 bytes |

校验发生在编辑器加载/修改、运行时拉取和服务端发布预检三个层面。校验失败时禁止发布；未知组件或不兼容端能力按 Manifest 定义执行隐藏、占位或页面安全降级。

## 3. 组件协议和首期注册表

组件 Manifest 源码：

```text
packages/api-contract/src/lowcode/component-registry.ts
```

每个组件至少声明：

- `componentType`、`componentVersion`、展示名和分类；
- `orchestration`：`free` 或 `controlled`；
- `securityClass`：内容组件或业务组件；
- `propsSchema`：属性类型、必填项、枚举和边界；
- `styleSchema`：允许编辑的尺寸、颜色、间距、边框等；
- `eventSchema`：可触发的事件；
- `dataBindingSchema`：可绑定的目标字段和数据状态；
- `supportedTargets`：H5、小程序或两者；
- `fallback`：端能力不足时的降级方式；
- `minRuntimeVersion`、负责人和体积预算。

### 3.1 首期 30 个组件

**基础与布局：**

```text
container, text, rich-text, image, icon, divider, spacer,
badge, button, stack, row, grid, card, tabs, collapse
```

**数据与状态：**

```text
swiper-banner, data-list, data-card, empty-state, loading-state,
error-state, load-more
```

**校园/交易业务：**

```text
activity-entry, activity-countdown, signup-entry, product-info,
product-gallery, product-purchase-entry, login-gate, native-order-status
```

所有已登记组件支持 H5 和小程序目标；业务组件使用 controlled 模式，只能调用已登记动作和数据绑定，不允许在 Schema 中写任意脚本、任意 SQL、任意 URL 或任意租户覆盖字段。

### 3.2 样式和主题

编辑器属性面板由 Manifest 的 `propsSchema`、`styleSchema` 自动派生，避免编辑器另写一份组件字段表。当前支持主题引用和主题 token，预览提供浅色/深色主题切换；尺寸使用协议允许的单位/数值，颜色支持白名单颜色值和 `token:*` 引用。

这已经满足“组件样式、框架大小、颜色、文字、图标、间距、圆角等可编辑”的首期技术协议，但不是任意 CSS 编辑器。若后续需要渐变、复杂定位、响应式断点、动画时间线等能力，应先扩展协议和注册表，再扩展编辑器，不能直接放开 CSS 字符串。

## 4. 路由、图标和超链接

路由注册表：

```text
packages/api-contract/src/lowcode/route-registry.ts
```

支持：

- 组件点击事件绑定到 `navigate`、`login-gate`、`native`、`share`、`track-event` 等白名单动作；
- 页面内跳转到已登记的 H5/小程序页面；
- `activityId`、`listingId` 等目标页面允许的参数；
- 受控外链，当前只允许登记域名及其子域的 HTTPS 地址；
- 登录闸门和继续动作链；
- 对循环跳转、未登记路由、未登记参数、危险协议和登录后开放重定向进行发布前拦截。

因此，“某一个图标超链接到其他页面”在协议层和运行时执行器中是可实现的；但是否每个业务页面都能跳转，取决于该页面是否已经登记到 V2 路由注册表并完成真实端验收。

## 5. 运行时与资源加载

### 5.1 页面加载链路

```text
进入/重新显示页面
  -> GET /api/v2/lowcode/pages/{pageKey}/runtime
  -> 校验 schema / 组件 / 路由 / 数据源
  -> 读取主题 token
  -> 拉取白名单数据源并覆盖绑定字段
  -> 按 region layout 渲染 LowcodeNode
  -> 执行动作或显示 fallback/error 状态
```

运行时实现：

```text
apps/mini-program/src/v2/lowcode/render/use-lowcode-page.ts
apps/mini-program/src/v2/lowcode/runtime/runtime-page-store.ts
apps/mini-program/src/v2/lowcode/render/LowcodeNode.vue
```

### 5.2 图片资源

图片节点使用 `assetId`，通过：

```text
GET /api/v2/media/{id}/download-url
```

由 `apps/mini-program/src/v2/services/api/lowcode.ts` 统一解析、缓存、去重和过期刷新。前端不自行拼接对象存储/CDN URL；真实对象存储、签名过期、权限和跨域仍需 staging/真机验证。

### 5.3 失败安全

已覆盖：

- 首次加载 loading；
- 没有有效发布版本的 fallback-safe；
- 新版本拉取失败但已有旧版本的 fallback-stale；
- 数据源 loading/empty/error；
- 未知组件和不支持端的节点级隐藏/占位；
- 资源 URL 解析失败时的图片占位；
- 动作白名单失败时不执行任意操作。

## 6. 编辑器、预览与发布体系

编辑器：

```text
apps/admin/src/v2/views/page-editor-v3/index.vue
apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.ts
apps/admin/src/v2/views/page-editor-v3/panel.ts
```

### 6.1 编辑能力

- 新建页面必须从 `campus-home-v1`、`activity-detail-v1`、`product-detail-v1` 固定模板实例化；
- 页面树选择区域和节点；
- 插入、上移、下移、复制、删除节点；
- 编辑页面标识、标题、H5/小程序路由元数据；
- 根据组件协议生成属性和样式面板；
- 编辑主题、图标、图片资源引用、文案、尺寸、颜色、圆角、间距；
- 撤销/重做；
- 编辑器内校验错误和警告可见；
- 显示 Schema 字节大小和未保存状态。

### 6.2 H5 实时预览

预览页面：

```text
apps/mini-program/src/v2/pages/editor-preview-v3/index.vue
```

编辑器通过 `BroadcastChannel`，并对打开的预览窗口使用 `postMessage`，传输经 Schema 校验的完整文档、主题和递增 revision。预览端拒绝旧 revision、错误 schema、来源不匹配消息。因此编辑器中的修改可实时反映到 H5 预览窗口；这不等于生产端线上页面推送热更新。

### 6.3 草稿保存和发布

管理端 API 封装：

```text
POST /api/v2/admin/pages/drafts
GET  /api/v2/admin/pages/{pageId}/drafts
PUT  /api/v2/admin/pages/{pageId}/drafts
POST /api/v2/admin/pages
```

对应代码：

```text
apps/admin/src/v2/api/admin.ts
```

保存草稿：

- 新页面使用 POST 创建草稿；
- 已有页面使用 PUT 追加新修订；
- 更新携带 `expectedVersion`；
- 服务端使用版本比较/交换，版本不一致返回 409；
- 编辑器捕获冲突后保留当前 dirty 状态，不覆盖用户正在编辑的内容。

保存并发布：

1. 先保存草稿；
2. 再提交 `action=PUBLISH`、`targetVersion=revision`、`expectedVersion=version`；
3. 服务端执行 Schema 预检、发布单和并发约束；
4. 当前 V2 发布器同步把目标 release 置为 `PUBLISHED` 并移动线上指针；
5. 运行时下一次进入/重新显示页面时读取新的不可变发布快照。

后端发布/回滚模型和发布历史已存在；当前编辑器页面已经接入发布操作，但不能把“后端具备回滚模型”误写成“已完成真实 staging 回滚演练”。

## 7. 本次新鲜验证证据

以下命令在 **2026-10-01** 工作树执行，结果以命令退出码和输出为准。

### 7.1 定向测试

```text
@feige/admin
  page-editor-v3/index.spec.ts + preview-sync.spec.ts
  2 files passed, 11 tests passed

@feige/mini-program
  action-executor.spec.ts
  LowcodeNode.spec.ts
  render-engine.spec.ts
  pages/lowcode/index.spec.ts
  services/api/lowcode.spec.ts
  5 files passed, 40 tests passed

@feige/api-contract
  route-registry / preview-channel-v3 / page-schema-v3 / contract
  4 files passed, 75 tests passed

@feige/mini-program
  services/api/identity-trade.spec.ts
  1 file passed, 11 tests passed
```

### 7.2 全量前端测试和类型检查

```powershell
pnpm test
```

结果：8 个 package 任务成功，退出码 0。全量测试包含 API contract 113 tests、shared-types 11 tests、page-renderer-schema 20 tests，以及 admin/mini-program 的全量 Vitest 测试。

```powershell
pnpm type-check
```

结果：11 个任务成功，退出码 0；包含 admin `vue-tsc`、mini-program Taro 构建链和各共享 package 类型检查。

### 7.3 前端构建

```powershell
pnpm --filter '@feige/admin' build
pnpm --filter '@feige/mini-program' build
```

结果：两条命令均退出码 0；管理端 Vite 构建成功，小程序 Taro `weapp` Webpack 构建成功。

### 7.4 V2 门禁

以下门禁在同一轮执行，结果均通过：

```powershell
node scripts/v2/assert-v2-only.mjs
node scripts/v2/assert-v2-only.mjs --selftest
node scripts/v2/check-schema-catalog.mjs
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-baseline-table.mjs
node scripts/v2/check-ledger-intact.mjs
node scripts/v2/check-metric-emission.mjs
node scripts/v2/check-metrics-contract.mjs
node scripts/v2/check-gate-runtime.mjs --json
```

关键输出：

- `assert-v2-only`：`hits=0`，selftest 通过；
- `check-schema-catalog`：`problems=0`；
- `check-contract-sync`：契约 `182 operations / 148 paths`，门禁通过；
- `check-gate-runtime --json`：`problems=[]`，`gatesChecked=12`。

这些结果只能证明当前代码树通过静态/单元/构建门禁，不能替代外部部署和真机证据。

### 7.5 Docker/staging 入口验证（2026-10-01）

本轮对本机 `docker-v2/docker-compose.yml` 和 Nginx 入口做了外部环境检查：

```powershell
docker compose -f docker-v2/docker-compose.yml ps
```

结果：`backend-1`、`backend-2`、`mysql`、`rabbitmq`、`redis`、`nginx`、`prometheus`、`grafana` 显示 `healthy`；`alertbridge` 显示 `unhealthy`。这只能证明当前本地 Compose 容器的状态，不能替代 staging/生产 HA、密钥和告警送达验证。

```powershell
curl.exe -sS -i --max-time 15 http://localhost/nginx-health
```

结果：`HTTP/1.1 200`，响应体为 `ok`。

```powershell
curl.exe -sS -i --max-time 15 http://localhost/api/v2/health/ready
curl.exe -sS -i --max-time 15 http://localhost/api/v2/lowcode/pages/home/runtime
```

结果：两个 HTTP 地址均返回 `301`，并重定向到 HTTPS；说明明文入口强制 HTTPS。

使用 HTTPS 并携带最低客户端版本头：

```powershell
curl.exe -k -sS -i --max-time 15 `
  -H "X-Client-Version: 2.0.0" `
  https://localhost/api/v2/lowcode/pages/{home|activity-detail|product-detail}/runtime
```

三个页面接口均返回 `401`，错误码为 `TENANT_CONTEXT_MISSING`，响应头包含 `X-V2-Write-Gate: open`。因此可以确认：请求已经越过客户端版本门禁并到达鉴权层；由于本轮没有使用真实登录令牌和租户上下文，尚不能确认三个页面的已发布 Schema 是否能被真实身份读取。没有伪造或记录任何敏感 token。

```powershell
docker compose -f docker-v2/docker-compose.yml config
```

结果：Compose 配置可以渲染，但仍包含 `CHANGE_ME_*` 示例值（包括 JWT、数据库、Redis、RabbitMQ、微信和支付配置）。因此当前本地 Compose 不能被标记为生产可用。

## 8. 尚未验证和必须补做的验收

### P0：发布前必须完成

- [ ] 在真实 staging 配置中完成 Flyway、后端、nginx 和前端完整链路；本地 Compose 仅已验证入口健康、HTTPS 重定向和鉴权门禁，尚未完成带登录态的页面发布/读取。
- [ ] 通过管理端真实浏览器操作三个模板：改主题、改颜色、改尺寸、改文案、改图标/图片、绑定跳转；
- [ ] 分别保存草稿、刷新读取草稿、并发编辑触发 409，确认 dirty 内容不丢；
- [ ] 对三个页面执行真实 PUBLISH，确认 H5 和小程序重新进入页面读取新版本；
- [ ] 执行真实回滚，确认旧 release 恢复且页面行为、数据绑定和跳转正确；
- [ ] 微信开发者工具编译小程序，验证 `home`、`activity-detail`、`product-detail` 的点击、返回、登录闸门和原生交易入口；
- [ ] 微信真机验证不同屏幕、图片签名 URL、弱网、断网、缓存过期和登录态；
- [ ] 对象存储配置真实 asset，验证无权限、过期、404 和跨域/域名配置；
- [ ] 多实例部署后验证发布缓存失效和旧版本回退；
- [ ] 保存带时间戳的 staging/真机证据到 `audit-evidence/`。

### P1：平台化增强

- [ ] 低代码迁移清单覆盖其余所有 V2 Taro 页面；
- [ ] 增加数据列表条目级上下文动作，例如点击列表项携带 `id` 跳转；
- [ ] 增加更完整的表单、弹窗、分页、筛选、富文本安全策略和响应式断点；
- [ ] 增加角色/权限化组件面板、操作审计、版本对比、发布审批和定时发布；
- [ ] 增加线上发布推送/失效通知，使已经打开的页面也能按产品要求刷新，而不是只在下一次进入或重新显示时拉取；
- [ ] 用真实 H5 和真机数据补齐 Lighthouse、首屏、包体、长列表和弱网性能基线。

## 9. 工程师交付验收标准

只有同时满足以下条件，才能把本阶段标记为“可对外验收”：

1. Schema、组件 Manifest、路由注册表、数据源注册表和 OpenAPI/generated types 同步；
2. 三个页面均能从固定模板创建、编辑、保存草稿、发布和读取；
3. 编辑器修改组件属性后，预览窗口实时显示，真实 H5/小程序重新进入后显示发布版本；
4. 图标/图片/按钮/卡片至少各完成一次真实点击或跳转验收；
5. 409 并发冲突、未知组件、无效路由、数据源失败、资源失败和登录闸门均有可见失败态；
6. 测试、类型检查、构建和 V2 门禁全通过；
7. staging、微信开发者工具、微信真机和回滚演练有新鲜证据；
8. 报告中分开标注“代码已验证”和“外部环境未验证”，不得用单元测试替代生产结论。

## 10. 代码索引

```text
packages/api-contract/src/lowcode/page-schema-v3.ts
packages/api-contract/src/lowcode/component-registry.ts
packages/api-contract/src/lowcode/route-registry.ts
packages/api-contract/src/lowcode/data-source-registry.ts
packages/api-contract/src/lowcode/templates.ts
packages/api-contract/src/lowcode/preview-channel-v3.ts

apps/admin/src/v2/views/page-editor-v3/index.vue
apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.ts
apps/admin/src/v2/views/page-editor-v3/panel.ts
apps/admin/src/v2/views/page-editor-v3/preview-sync.ts
apps/mini-program/src/v2/pages/lowcode/index.vue
apps/mini-program/src/v2/pages/editor-preview-v3/index.vue
apps/mini-program/src/v2/lowcode/render/use-lowcode-page.ts
apps/mini-program/src/v2/lowcode/render/LowcodeNode.vue
apps/mini-program/src/v2/services/api/lowcode.ts

server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/PagePublisher.java
server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java
server-v2/feige-web/src/main/java/com/feige/v2/web/rest/lowcode/V2LowcodeRuntimeController.java
server-v2/feige-web/src/main/java/com/feige/v2/web/rest/media/V2MediaController.java
```
