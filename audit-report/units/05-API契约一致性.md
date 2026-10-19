# 单元 5：API 契约一致性 —— 审查报告

- 审查时间：2026-10-20
- 审查方式：只读静态审查 + 门禁实测（node 22.23.2）；未运行 `pnpm api:generate` / `pnpm type-check`（按任务边界）
- 范围：`packages/api-contract/openapi.yaml`、生成 TS 类型、`scripts/v2/check-contract-sync.mjs`、前后端实现与契约三方对照抽查、契约测试与 CI 接入、版本管理流程
- 结论分级约定：**已查证** = 本轮命令输出或源码原文直接支持；**一方声称** = 代码注释/文档自述，未独立验证；**未验证** = 本单元未执行到
- Git HEAD：6c2c4d1a

---

## 1. OpenAPI 契约整体结构（已查证）

### 1.1 版本与基本信息

| 项 | 实测值 | 证据 |
|---|---|---|
| openapi 版本 | `3.1.0` | openapi.yaml:1 |
| info.version | `2.0.0` | openapi.yaml:4 |
| servers | `url: /`（同源部署），仅 1 条 | openapi.yaml:33-35 |
| 安全方案 | 全局 `bearerAuth`；公开操作逐操作 `security: []` | openapi.yaml:47-48 |
| 自定义协议规则 | `x-protocol-rules` 声明前缀/游标分页/幂等键格式/租户上下文来源 | openapi.yaml:49-62 |

### 1.2 路径前缀纪律（已查证）

- 全文件路径键 **253 条**，`^  /` 精确匹配，**100% 以 `/api/v2/` 开头**；非 `/api/v2` 路径键 = **0**。
- 全文 grep `/api/v1|/v1/` = **0 命中**。契约内无任何 v1 路径或兼容路由声明。
- 253 条路径覆盖 10 个 tag 域（identity/verification/content/social/trade/money/platform/campus/cutover/admin），含 2 条运维面（`/api/v2/health/ready`、`/api/v2/health/migrations`）与 1 条 lowcode 运行时。

### 1.3 规模实测 vs README 声称（文档漂移发现）

README（`packages/api-contract/README.md:11`）声称：**87 条路径 / 115 个操作 / 169 个 schema / 66 条 x-error-catalog / 30 个列表操作**。

| 指标 | README 声称 | 本轮实测 | 漂移 |
|---|---|---|---|
| 路径数 | 87 | **253** | +166 |
| 操作数（4 空格方法键） | 115 | **313** | +198 |
| components.schemas 键数 | 169 | **436** | +267 |
| x-error-catalog 条目 | 66 | **91**（`- { code: ... }` 行，code 去重 91） | +25 |
| `x-list: true` 标记 | 30 | **112** | +82 |

判定：**README 头部统计数字全面陈旧**（契约经 V78–V95 多轮扩面后未回写 README）。契约本体与门禁、生成类型、ROUTE_TABLE 之间是自洽的（见 §2/§5），陈旧的只是 README 的描述性数字。详见 §7 发现 F-1。

### 1.4 关键 schema 完整性抽查（已查证）

- **错误信封 `Error`**（openapi.yaml:8411-8420）：`required: [code, number, httpStatus, message, traceId, retryable, details]`，`additionalProperties: false`，7 个序列化字段；`code` 引用 `ErrorCode` 枚举。README:36 称"9 个字段（含 Jackson 忽略字段）"——YAML 层 7 个，与 `ApiErrorEnvelope.java` 的 1:1 比对由契约测试钉住（见 §5.2）。
- **横切错误响应**（openapi.yaml:8107-8196）：ValidationError/Unauthorized/Forbidden/NotFound/Conflict/UnprocessableEntity/Gone/RateLimited/UpgradeRequired/InternalError/ServiceUnavailable 全部在 `components.responses` 声明一次，含 `X-Trace-Id`/`Retry-After` 头；426 响应描述明确写了"details.minimumValue 当前为 null、客户端按字段可能缺失降级"的已知缺口（openapi.yaml:8165-8171）。
- **支付回调**（openapi.yaml:4137-4192）：微信/天阙两条回调均 `security: []`、`x-idempotency-source: provider-notification`、`IdempotencyKeyOptional`、声明验签方式（wechatpay-signature-v3 / tianque-md5-signature），与 README:43-45 的解释性决定一致。
- **公开校区列表**（openapi.yaml:4450-4469）：`security: []`、`x-list: false`（个位数学校行、不做游标分页的显式豁免），响应 `CampusPublicListResponse`。
- **登录**（openapi.yaml:135-161）：200/400/401/403/429 响应齐备；幂等键头标注"服务端不消费"的语义说明（openapi.yaml:144-145）。

---

## 2. 生成的 TS 类型（已查证）

### 2.1 产物与生成方式

- 产物：`packages/api-contract/generated/typescript/schema.d.ts`（1.15 MB，6500+ 行），文件头为 openapi-typescript 标准自动生成标记（schema.d.ts:1-4）。
- 生成命令（`packages/api-contract/package.json:16-17`）：`openapi-typescript openapi.yaml --output generated/typescript/schema.d.ts`，依赖 `openapi-typescript@^7.13.0`；另有 `api:check`（`--check` 模式）脚本，但 README:16 与 generated-sync.spec.ts:14-16 说明因 Windows CRLF 检出差异该模式在本仓不可用、无人调用。
- 消费方式（README:59-61）：客户端以相对路径 `import type` 引入，编译期擦除、无运行时依赖；协议常量在 `src/index.ts`（幂等键正则、禁用字段、可重试码、401 家族码）。

### 2.2 生成产物与契约的对应关系（已查证）

- schema.d.ts 中 `"/api/v2/..."` 路径键 = **253**，与 openapi.yaml 的 253 条路径**逐条一致**；末条同为 `/api/v2/health/migrations`（schema.d.ts:6534）。
- git 证据：`git status --porcelain -- packages/api-contract` 为空（无未提交改动）；openapi.yaml 与 generated schema.d.ts 的最近 3 个 commit 完全相同（`3414b720`、`806e26d2`、`2a2c07bb`）——契约改动与生成物同 commit 提交，未出现"改了契约忘生成"的在途漂移。
- 生成物同步由 `tests/generated-sync.spec.ts` 把守：真跑仓库自带 openapi-typescript CLI 重生成到系统 tmpdir、EOL 归一后与提交物**逐行 diff**（generated-sync.spec.ts:124-130），并断言契约每条路径都在生成物里（:102-122），含负对照（注入一处改动必须报差异并指认行号，:132-138）。这是真比对，不是形式检查。
- 本地环境：`packages/api-contract/node_modules/openapi-typescript/bin/cli.js` 存在（True），generated-sync 测试在本机可运行。

---

## 3. 门禁实测：check-contract-sync.mjs（已查证）

### 3.1 真实运行结果

命令：`node scripts/v2/check-contract-sync.mjs`（仓库根，node 22.23.2）

**退出码 = 0**。关键输出（原文摘录）：

```
[check-contract-sync] 契约 313 个操作 / 253 条路径
[check-contract-sync] A 前端：89 个文件、335 个调用点、绑定 289 条契约路由、登记未调用 24 条
[check-contract-sync] A 未解析：10 处（上限 10）
[check-contract-sync] A 描述符：17 处（上限 17；其中 4 处已配 method: 属调用、0 处是盲区）
[check-contract-sync] B 后端：OK —— 66 个 Controller 文件，313 个 @*Mapping 已比对，前端在调的 289 条已实现 289 条（下限 110）
[check-contract-sync] B2 后端存在性：分母=契约 313 个操作（不看前端调不调）、无处理器 0 条、棘轮上限 0
[check-contract-sync] C 线格式：OK —— 96 个 Java 文件、430 个记录声明，命中 0 处
[check-contract-sync] D 请求体字段：OK —— 128/130 条有请求体的路由完成分量对账（398 个记录、191 个 handler）
[check-contract-sync] E 响应体字段：OK —— 该比 295 条，比了 292 条，漂移 0/0
[check-contract-sync] F 管理端筛选值域：42/42 项对账
[check-contract-sync] G 查询参数绑定：45/47 枚（28 条管理端 GET 路由）；反向扫 102 枚 @RequestParam 声明（契约外参数 0 条）
[check-contract-sync] H 出参值域闸：契约派生 71 枚管理端响应枚举格、过闸 69 枚、登记"根本不发" 2 枚
[check-contract-sync] 通过：A 侧无断链，未登记差异 0；backend=OK shape=OK、B2 无处理器 0 条（上限 0）
```

### 3.2 脚本逻辑强度评估（已查证，源码 4933 行）

该门禁是**真三方对账，不是形式检查**，证据：

1. **真解析契约**：`loadContract()`（脚本:255-286）用 `yaml` 库完整 parse openapi.yaml，提取全部 313 个操作；带三道防写坏闸（U+FFFD 替换符、CRLF 行尾、标题金丝雀 `肥哥校园 V2 API`），并断言解析出的操作数 ≥100（防空输入假绿）。
2. **A 段（前端）**：对 `apps/admin/src/v2` 与 `apps/mini-program/src/v2` 做静态调用点抽取——路径表提取、常量路径提取、表达式解析（脚本:380-543）；调用了契约里没有的路径/方法 = 断链判红；契约声明但前端未调用且未登记 = 判红。
3. **B/B2 段（后端）**：扫描 66 个后端文件的 `@*Mapping`（SPRING_MAPPING 正则，脚本:607）；B2 以契约全部 313 个操作为分母（不管前端调不调），无处理器 = 0 条、棘轮上限 0——**当前契约每个操作都有后端处理器，且新增一个无实现操作会立即判红**。
4. **形状级比对不止路径**：C 段 tenantId 线格式、D 段请求体 record 分量对账（128/130）、E 段响应体分量（292/295，漂移上限棘轮已归零 `RESPONSE_DRIFT_MAXIMUM = 0`，脚本:134）、F/G/H 三段管理端筛选值域/参数读取/出参枚举格互为补集。
5. **登记纪律 + 棘轮**：所有已知豁免（回调裸 String 请求体、3 条 Map 响应、条件必填、24 条前端未调用路由、10 处静态不可解析点）都在脚本内显式登记并写明理由出处，棘轮"只许降不许涨"；脚本头注释（:14-19）明确"空输入不等于零结果"（VC-160 教训）。
6. **自证**：`--selftest` 喂坏样本断言每条规则都能咬住；CI 同时跑 `check-contract-sync.mjs` 与 `--selftest`（ci-v2.yml:79-82）。

### 3.3 登记在册的已知盲区（已查证，非遗漏）

- **24 条契约路由前端未调用**，全部有登记理由：errand 交接 4 条（前端下一迭代接入）、供应商回调 2 条（只能由微信/天阙服务器调用）、活动报名/课程域 11 条（前端排期，后端与契约已闭环）、`/ws/chat`（WebSocket 不走 JSON 客户端）、`/admin/review-notifications/stream`（SSE 手解帧）、health 2 条（发布脚本消费）。
- **10 处前端调用点静态不可解析**：全部是 apiClient 传输层/低代码渲染层的内部通道（`this.path`、动态 `path` 形参）及一处故意拆段构造的 `AUTH_PATHS.changePassword`（apps/admin/src/v2/api/auth.ts:43，为过凭据字面量扫描而拆写），上限 10、逐条点名。
- **D 段 2 条请求体豁免**：`POST /callbacks/wechat/pay`、`POST /callbacks/tianque/pay` 用 `@RequestBody String` 拿原始报文验签（PaymentCallbackController.java:55/67），绑 DTO 会丢字段毁验签——理由合理且在册。
- **E 段 3 条未比**：`GET /auth/permissions`、`GET /users/{id}/listings`、`GET /forum-settings/client` 返回 `Map`/非本层 record。

---

## 4. 前后端实现 vs 契约：端点抽查（已查证）

独立于门禁输出，本轮手工抽查 7 个关键端点，三方（openapi ↔ 后端 Controller ↔ 前端 api 层）逐一比对：

| # | 端点 | openapi | 后端 | 前端 | 判定 |
|---|---|---|---|---|---|
| 1 | POST /api/v2/auth/login | :135-161（200/400/401/403/429） | AuthController.java:241 `@PostMapping("/login")`（类 :63 `/api/v2/auth`） | admin auth.ts:38；mini identity.ts:29 | 一致 |
| 2 | GET /api/v2/auth/me | :461 | AuthController.java:375 | admin auth.ts:49；mini identity.ts:40 | 一致 |
| 3 | GET /api/v2/campuses（公开校区） | :4450-4469（security:[]、x-list:false） | V2CampusController.java:106 `@GetMapping("/campuses")` | mini campus.ts:33 | 一致 |
| 4 | POST /api/v2/secondhand/orders（下单） | :2548 | V2SecondhandOrderController.java:107/135（javadoc 逐行引用契约路径） | mini trade.ts:73 | 一致 |
| 5 | POST /api/v2/callbacks/wechat/pay | :4137-4166（security:[]、IdempotencyKeyOptional） | PaymentCallbackController.java:54-60（`@RequestBody String rawBody`） | 无前端调用（在册豁免） | 一致 |
| 6 | POST /api/v2/contents（发帖） | :789 | V2ContentController.java:87（类 `/api/v2/contents`） | mini content.ts:24 | 一致 |
| 7 | GET /api/v2/dm/conversations（IM 会话） | :1750 | V2DirectMessageController.java:99（类 :73 `/api/v2/dm`） | mini content.ts:48 | 一致 |

补充反证扫描：

- **契约外端点排查**：后端全部 65 个 `*Controller.java`（+1 个 `@RestControllerAdvice` = 门禁口径 66）的类级 `@RequestMapping` **无一例外全部以 `/api/v2` 开头**，无 `/v1`、无根路径 Controller。方法级映射均拼在类级基路径下，故后端不存在契约外业务路由面（与门禁 B 段"契约外路径 0"互证）。
- **死契约排查**：B2 段 313/313 操作有处理器（棘轮上限 0），即不存在"契约声明、后端无实现"的死契约；前端未调用的 24 条全部在册登记（§3.3）。
- **响应形状漂移**：E 段实测漂移 0/0（见 §3.1）。
- 唯一基础设施例外：Spring Boot 自带 `/actuator/**`（Prometheus/liveness）不在契约内，`V2GatewayProperties.java:64/72` 显式将 `/actuator/` 列入免鉴权公开集——属运维面而非业务 API，可接受；门禁豁免表脚本:102 另登记了一条 `GET /api/v2/actuator/{}`，实际后端无此映射（actuator 在 `/actuator` 下），**该豁免条目与现实轻微错位但不影响判分**（观察项 O-1）。

---

## 5. 契约测试与 CI 接入（已查证）

### 5.1 契约测试文件与覆盖

- 主测试：`packages/api-contract/tests/contract.spec.ts`（93.7 KB）：**35 个 `it` 用例、9 个 describe**（README:13 称 34 条，实测 35，见 F-1）。
- 覆盖域（describe 清单）：V2 路由表（:639）、游标分页协议（:779）、租户上下文（:857）、金额/时间标量（:948）、幂等键（:1024）、错误协议（:1115）、客户端版本与安全面（:1220）、事件契约与 EventKind 对齐（:1374）、TypeScript 生成物（:1444）。
- **跨语言双向比对**（contract.spec.ts:37-39 读取三个 Java 文件）：
  - `$Error` 与 `ApiErrorEnvelope.java` 记录字段 1:1（:1122-1131）；
  - 错误码目录与 `feige-kernel/ErrorCode.java` **双向一致**（:1166-1196：Java 枚举集合 === 契约 `ErrorCode` 枚举集合）；
  - `events/*.yaml` 与 `EventKind.java` 双向比对（28 个事件、category、队列名、durable 投递要求）。
- **ROUTE_TABLE 钉法**（contract.spec.ts:42-373）：手抄路由表含 **253 条路径键**，:646 断言其键集合 === openapi.yaml 路径键集合——表格本身是现行的（README:82-83 声称"87 条"为陈旧描述）。
- 生成物测试：`tests/generated-sync.spec.ts`（3 用例，见 §2.2）。
- 运行方式：`pnpm -C packages/api-contract test`（vitest，node 环境）；根脚本 `test:contract` 同义。

### 5.2 CI 接入（ci-v2.yml）

| CI 位置 | 内容 | 证据 |
|---|---|---|
| `v2-purity` job | `node scripts/v2/check-contract-sync.mjs` + `--selftest` 各一步 | ci-v2.yml:79-82 |
| `v2-frontend` job | `pnpm api:generate` → `pnpm type-check` → `pnpm test`（turbo test 全 workspace，含 api-contract 的 vitest） | ci-v2.yml:318-320 |
| `evidence` job | 门禁输出归档 `audit-evidence/ci/contract-sync.log` 并上传 artifact（90 天） | ci-v2.yml:344, 350-354 |
| 变更触发 | `packages/api-contract/**` 在 workflow paths 内 | ci-v2.yml:21, 34 |
| 接线对账 | `check-gate-runtime.mjs --json` 断言每个登记门禁被真实调用 | ci-v2.yml:95-96 |

即：契约同步门禁 + 门禁自证 + 契约 vitest（含生成物逐行 diff）三层全部在 CI 闭环。

---

## 6. 版本管理与变更流程（已查证）

- 版本号：契约 `info.version: 2.0.0`（openapi.yaml:4）= 包版本 `@feige/api-contract@2.0.0`（package.json:3）；`x-protocol-rules.clientVersionHeader = X-Client-Version`，服务端缺/错版本返 426（openapi.yaml:57, 8165-8171）。
- 变更流程与 AGENTS.md 一致且有机器兜底：改 openapi → `pnpm api:generate` → `pnpm type-check` → `pnpm test`（含 generated-sync 逐行 diff 与 contract.spec）→ `check-contract-sync.mjs`。CI 顺序即此流程（§5.2）。
- git 历史：openapi.yaml 与 generated schema.d.ts 最近 3 个 commit 完全同笔（3414b720/806e26d2/2a2c07bb），"改契约同笔提交生成物"的纪律在执行。
- 变更流文档自述（README:63-76）列了 4 项"需主线程对齐事项"，其中第 2 条声称"后端侧打印 SKIP——后端未接线"——**与本轮实测不符**（实测 B 段 OK、66 个 Controller 已比对），属 README 陈旧描述（并入 F-1）。

---

## 7. 发现清单与风险登记

### F-1【低风险·文档漂移】README 统计数字与接线描述全面陈旧

- 证据：README:11（87 路径/115 操作/169 schema/66 错误码/30 列表）vs 实测 253/313/436/91/112；README:13（34 条自检）vs 实测 35 个 it；README:67（后端侧 SKIP 未接线）vs 实测 B 段 OK；README:82（ROUTE_TABLE 87 条）vs 实测 253 条。
- 影响：误导审计者与新人对契约规模的判断；不影响运行时一致性（契约本体、生成类型、门禁、ROUTE_TABLE、Java 跨语言比对之间全部自洽）。
- 修复建议：刷新 README 头部统计与"需要主线程对齐"第 2 条；后续契约扩面后同步回写 README，或改为从门禁输出动态生成数字。

### F-2【信息·已知在册】前端 24 条契约路由未调用 + 10 处静态不可解析调用点

- 证据：§3.1 门禁输出、§3.3 逐条例由；脚本内棘轮上限（CLIENT_UNRESOLVED_MAXIMUM=10、CONTRACT_ONLY_WITH_REASON 登记 24 条）。
- 影响：主要是前端接入排期（errand 交接、活动报名、课程域），后端与契约已闭环；非漂移。
- 修复建议：随对应前端迭代落地后从登记表删除并下调棘轮；无紧急动作。

### F-3【信息·已知在册】形状对账小缺口

- E 段 3 条响应返回 `Map`/非 record 未比形状（`/auth/permissions`、`/users/{id}/listings`、`/forum-settings/client`）；D 段 2 条回调豁免裸 String。均在册、理由合理。
- 修复建议：后续将 `Map` 响应收敛为 record 后自动进入对账面；无需现在处理。

### O-1【观察·不修】门禁豁免表残留条目与现实轻微错位

- 证据：脚本:101-104 `RESPONSE_EXEMPTIONS` 含 `GET /api/v2/actuator/{}`，实际后端无此映射（actuator 在 `/actuator/**`，由 Spring 渲染）。
- 影响：不判分、不挡道；豁免条目挂空。
- 修复建议：下次维护该表时顺手清理或改为 `/actuator/{}` 口径。

### O-2【观察·不修】`packages/api-contract/packages/api-contract/.mimosa` 嵌套工具残留

- 证据：目录树实测；仅含 `.mimosa` 工具状态，无业务文件。
- 影响：无；建议清理工具残留时一并删除。

---

## 8. 结论

- **契约本体一致性：通过（已查证）**。253 路径全部 `/api/v2/**`、零 v1；生成类型与契约逐路径一致且 git 同笔；门禁实测退出码 0，B2 段 313/313 操作有后端处理器、请求/响应形状漂移 0、契约外参数 0；7 个关键端点三方手工比对全部一致；契约测试与生成物同步测试在 CI 三层闭环。
- **门禁强度：真对账（已查证）**。真 YAML 解析 + 前端调用点静态抽取 + 后端 @*Mapping 比对 + record 形状分量对账 + 枚举值域/参数读取/出参格三段互补 + 防写坏闸 + 棘轮登记 + selftest 自证，不是形式检查。
- **主要残留：README 描述性文档陈旧（F-1，低风险）**；无契约外业务端点、无死契约、无未登记的路径/参数/响应结构漂移。
