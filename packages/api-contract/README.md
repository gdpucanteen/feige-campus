# @feige/api-contract — 肥哥校园 V2 接口契约

主执行文档 附录B **Task 5** 的产物：V2 路由、字段、错误与事件协议的**唯一权威来源**。
后端 `server-v2/feige-web` Controller、`apps/admin/src/v2/api`、`apps/mini-program/src/v2/services/api`
三侧都必须与本契约一致，由 `scripts/v2/check-contract-sync.mjs` 双向对账。

## 目录

| 文件 | 内容 |
| --- | --- |
| `openapi.yaml` | OpenAPI 3.1：**253 条路径 / 313 个操作 / 436 个 schema / 92 条 `x-error-catalog` 错误码**（2026-10-22 现读；以 `node scripts/v2/check-contract-sync.mjs --json` 为准） |
| `events/*.yaml` | 领域事件 schema，按 `EventKind` 分类：`money` `trade` `content-access` `notification` `platform`，公共信封在 `envelope.yaml` |
| `tests/contract.spec.ts` | 35 条契约自检：既校验本文件内部一致性，也把 `ErrorCode.java` / `ApiErrorEnvelope.java` / `EventKind.java` 与契约做**双向**比对 |
| `generated/typescript/schema.d.ts` | `pnpm api:generate` 产出，**提交进仓库**，客户端直接消费 |
| `src/index.ts` | 协议常量（幂等键正则、禁用字段、可重试码、401 家族码）+ 生成类型再导出 |

## 常用命令

```bash
pnpm -C packages/api-contract api:generate   # openapi.yaml -> generated/typescript/schema.d.ts
pnpm -C packages/api-contract test           # 契约自检（vitest，node 环境）
pnpm -C packages/api-contract type-check     # tsc --noEmit
node scripts/v2/check-contract-sync.mjs      # A 前端 / B 后端 双向对账门禁
```

改 `openapi.yaml` 或 `events/*.yaml` 后**必须**重跑 `api:generate` 并提交 `generated/`，
否则 `contract.spec.ts` 会用「生成类型未覆盖路径 / 残留 `schoolId?`」两条断言拦住你。

## 七条协议规则（契约，不是建议）

1. **前缀**：一律 `/api/v2`；没有 `/v1`，没有任何兼容旧客户端的业务路由。
2. **游标分页**：请求 `cursor` + `limit`，响应 `{ items, nextCursor, hasMore }`；出现 `page/pageNum/pageSize/size/offset/total` 即测试失败。全部 112 个列表操作都打了 `x-list: true`（2026-10-20 现读），测试据此逐条检查。
3. **幂等**：所有写操作声明 `Idempotency-Key`，格式 `^[A-Za-z0-9_-]{8,64}$`（与 `server-v2` `IdempotencyKey.ALLOWED` 一致），重放返回首次结果。
4. **租户**：请求/响应体一律不含 `schoolId`；安全租户上下文由服务端从 access token 组装。跨校读取用显式命名（`/admin/*`、`/stats/*`），`tenantId` 只作为**响应**字段。
5. **标量**：金额 = 整数 `*Minor` + 同级 `currency`；时间 = RFC3339 UTC `date-time`；ID = UUIDv7 字符串。
6. **错误**：`$Error` = `{ code, number, httpStatus, message, traceId, retryable, details }`，字段与 `ApiErrorEnvelope.java` 逐一对齐（9 个字段，含 Jackson 忽略字段）。401 → 刷新队列；426 = `CLIENT_UPGRADE_REQUIRED`；503 + `WRITE_FROZEN` = 切换窗口冻结写入。
7. **版本**：客户端必须发送 `X-Client-Version`（semver），服务端据此返回 426 强更；每个 path-item 都声明了 `ClientVersion` 参数。

## 三个必须知道的解释性决定

- **426 / 429 / 500 / 503 是横切响应**：只在 `components.responses` 与 `x-error-catalog` 声明一次，
  不在 313 个操作下重复列举（否则文档体积翻三倍且无法保证一致）。测试断言「每个操作都恰好引用了目录里的错误」。
- **供应商回调不带 `Idempotency-Key`**：`POST /api/v2/callbacks/{wechat,tianque}/pay` 由微信/天阙服务器调用，
  它不会发这个头。两操作标了 `security: []`、`x-idempotency-source: provider-notification`、`x-provider-verification`，
  幂等键由回调适配器从供应商通知 ID 派生。测试里它们是唯一被允许的推导例外（`DERIVED_IDEMPOTENCY_OPERATIONS`）。
- **路由表歧义已一次性展开**：见 `openapi.yaml` 顶部 `x-interpretation-notes`
  （`GET/DELETE …/sessions[/{id}]`、`POST/DELETE /reactions[/{id}]`、`GET /payments[/{id}]`、
  `/errand/riders/me[/eligibility]`、无请求体的状态迁移动作仍需幂等键）。

## 事件 schema 与 EventKind 对齐

`events/*.yaml` 的每个键名是 `name@version`（如 `settlement.succeeded@1`），测试从 `EventKind.java` 枚举
提取 36 个事件后做双向比对：名字集合相等、`category` 与 Java 分类一致、队列名 = `feige.v2.<category>.queue`、
`requiresDurableDelivery()` 为真（money/trade）的事件必须写 `delivery: durable-required` + `ack: manual` **且不得设 TTL**，
通知/搜索/缓存类必须设 TTL。信封 `envelope.yaml` 的 required 就是 `DomainEventEnvelope.java` 的 9 个字段。

## 客户端如何消费

类型通过**相对路径的 `import type`** 引入（`apps/*/src/v2/...` → `../../../../packages/api-contract/generated/typescript/schema`），
编译期擦除、不产生运行时依赖、不需要打包器跨 app alias。运行时的协议常量在两个客户端里各自内联了一份
（小程序 RMB 环境不能解析 workspace 裸包名）。

## 需要主线程对齐的事项

1. `apps/admin/package.json` 与 `apps/mini-program/package.json` **不在本次允许改动的路径内**，所以两处尚未声明
   `@feige/api-contract` 依赖。等允许改 app 清单时，把相对 `import type` 换成裸包名 `@feige/api-contract`。
2. Controller 已接线：2026-10-20 现读 `node scripts/v2/check-contract-sync.mjs --json` 为 **PASS**（B 段
   313/313 操作有后端处理器、无处理器 0）；契约或 Controller 变更后仍须重跑该命令，不得以历史读数代替。
3. 管理端 29 个 `/admin/**` 操作的允许角色写在 `x-roles`，需与后端的 `ActorRole` 守卫逐条核对。
   426 的目标版本：契约把 `details.minimumVersion` 标为**可选**，而 `V2GatewayGateFilter` 现在写的是
   `ApiErrorEnvelope.of(code, null, traceId)`（details 为 null）。强更弹窗要显示"升到哪个版本"，
   后端就得把这个 details 填上——请主线程定夺，前端已按"字段可能缺失"降级为通用文案。
4. `X-Client-Version` 由 app 注入：admin 用构建常量，小程序用 `process.env.TARO_APP_CLIENT_VERSION`。
   后端 `V2GatewayGateFilter` 把**缺失、空白、解析失败**的版本号一律按旧客户端处理直接返 426，
   所以 CI 必须产出真实 semver（如 `2.0.0`），否则全链路未登录也会被闸门拒。
   该过滤器同时说明停写窗口只放行 `GET/HEAD/OPTIONS` 与回调路径，与契约的 503+`WRITE_FROZEN` 语义一致。

## 约定

- 包风格对齐 `packages/shared-types` / `packages/i18n`：`"type": "module"`、`publishConfig.access: public`、
  本地 tsconfig（不碰全局 tsconfig）、vitest 单文件配置。
- 测试里保留了一份手抄 `ROUTE_TABLE`（253 路径 → 方法）。它是**故意**从主执行文档复制的第二份证据：
  只有当 openapi.yaml 和文档表格同时被改，测试才会通过，防止有人单方面改契约。
