# DIM 审计：REST 端点契约一致性与文档完整性

- 审计日期：2026-09-10
- 审计方式：静态扫描（`export-openapi.sh` 依赖运行中的后端，本次未运行；改用 Mapping 注解全量提取 + 抽样核对实现）
- 范围：`server/feige-web` 全部 73 个 Controller、508 个方法级端点（495 个 `/v1` + 13 个 `/api/internal`），对照 `feige-common` 的 `CommonResult` / `PageResult` / `ErrorCode` / `GlobalExceptionHandler`，以及 admin / mini-program 前端解包方式
- 性质：只读审计，未修改任何业务代码

---

## A. 分页偏离清单

### 惯例基准

- **参数**：`page`（85 处声明）+ `pageSize`（73 处），默认 `1` / `10 或 20`
- **返回**：`CommonResult<PageResult<T>>`，字段 `list / total / page / pageSize / hasMore`（`PageResult.from(Page)` 转换）
- 前端契约来源：`packages/api-core/src/index.ts:30` 已声明 `hasMore`，admin `apps/admin/src/api/modules.ts` 类型主体按 `PageResult` 编写

### A1. 参数名偏离（前端须按端点切换参数名）

| 端点群 | 实际参数 | 偏离 | 文件 |
|---|---|---|---|
| `/v1/secondhand` 全部 12 个分页端点（`/my`、`/purchased`、`/favorites`、`/history`、列表等） | `page` + **`size`**（默认 10） | `pageSize` → `size` | `SecondhandController.java:45,205,223,373,399,417,439,498,566,580,592,607` |
| `/v1/admin/secondhand` 2 个分页端点 | `page` + **`size`** | 同上 | `admin/AdminSecondhandController.java:49,218` |
| `/v1/common/popup/*`、`/v1/content/hot-topics`、`/v1/content/topic` 等 Top-N 端点 | **`limit`**（默认 10，4 处） | 语义为"取前 N 条"，非翻页；可接受但未文档化 | `CommonApiController.java:53,80`、`ContentController.java:372`、`ContentEnhancedController.java:167` |
| 服务层签名 | `pageNum`（`CommentService`、`PlateService` 等） | 仅服务层命名，未泄漏到 HTTP 契约；无 URL 影响 | `CommentServiceImpl.java:206` 等 |

> 全仓未出现 `pageNum`/`current`/`pageNo` 作为 HTTP 参数——参数维度只有 `page/pageSize`（主流）与 `size`（二手域）两套。

### A2. 返回结构偏离（前端须写两套解包）

| 端点 | 实际返回 | 偏离后果 |
|---|---|---|
| `GET /v1/user/following/{userId}`、`GET /v1/user/followers/{userId}` | **裸 MyBatis-Plus `Page<User>`**（`UserController.java:199,214`） | 字段为 `records/total/current/size/pages`，无 `list/page/pageSize/hasMore`；admin `modules.ts:493` 出现 `Array.isArray(data?.records) ? data.records : []` 的防御式兼容代码——两套解包并存的直接证据 |
| `GET /v1/activity/owner/list`、`/v1/activity/list`、`/v1/activity/admin/list`、`/v1/activity/{id}/participants`、`/v1/activity/my`（5 端点） | `CompatPage<T>`（`ActivityController.java:367-382`，继承 `Page` 并追加 `getList()/getPage()/getPageSize()/isHasMore()`） | **双契约 JSON**：同一响应同时序列化 `records+list`、`current+page`、`size+pageSize`、`hasMore+pages`，payload 翻倍；注释自述"为兼容旧调用方保留 Page" |
| `GET /v1/remind/page`、`GET /v1/inform/page` | `/page` 后缀 + PageResult | 仅命名风格问题，返回结构合规 |
| 若干统计/管理端点 | `CommonResult<List<Map<String,Object>>>`（8+3 处） | 无类型契约（`Map<String,Object>`），OpenAPI 无法生成字段文档 |

**结论**：分页维度共 3 套参数名写法（page/pageSize、page/size、limit）+ 3 套返回结构（PageResult、裸 Page、CompatPage 双写）。前端因此至少需要 `data.list` 与 `data.records` 两条解包路径，`apps/admin/src/api/modules.ts:493` 即实际维护负担的实例。

---

## B. 错误码不一致表（抽样 40+ 端点异常路径）

### B1. 同语义不同码

| 语义 | 使用的码 | 实例 | 不一致点 |
|---|---|---|---|
| 资源不存在 | 通用 `NOT_FOUND`(404) 159 处 **vs** 域码 `USER_NOT_FOUND`/`CONTENT_NOT_FOUND`/`ORDER_NOT_FOUND`/`ERRAND_NOT_FOUND` 31 处 | 帖子：`ContentController:171` 用通用 404；`ContentServiceImpl` 他处用 `CONTENT_NOT_FOUND`(20001) | 同一资源两类码并存；且 HTTP 映射不同（见 C2） |
| 资源不存在 | `VALIDATION_ERROR`(80001) **8 处误用** | `CourseTableServiceImpl:92`"课程不存在"、`TaskOrderServiceImpl:84`"订单不存在或已被接取"、`LotteryServiceImpl:216`、`SocialFeatureServiceImpl:619`、`VipServiceImpl:121,141`、`PageTemplateServiceImpl:195`、`AITokenServiceImpl:221` | "不存在"被归为参数校验错误，HTTP 落 400 |
| 重复提交/已存在 | `CONFLICT` 10 处 **vs** `VALIDATION_ERROR` 26 处 **vs** `BAD_REQUEST` 2 处 | `CONFLICT`"已通过认证，无需重复提交" vs `VALIDATION_ERROR`"已通过认证，无需重复申请"——**近同文案两个码**（认证域两处） | 三种码随机分布；`BAD_REQUEST`"已评价过，不能重复评价" |
| 无权操作 | 通用 `FORBIDDEN` 94 处 **vs** `CONTENT_NO_PERMISSION`(20003) 1 处 **vs** `ERRAND_NO_PERMISSION`(50003) 4 处 | 帖子删除：`ContentController:519` 用通用 FORBIDDEN，`ContentServiceImpl:765` 用 20003 | 域权限码仅覆盖 content/errand，且各自域内也混用；HTTP 均为 403，但业务码前端无法统一判断 |
| 状态冲突（已完成/已取消） | `ORDER_ALREADY_PAID` 7 处 **vs** `VALIDATION_ERROR` 2 处 **vs** `NOT_FOUND` 3 处 | `ActivityController:170`"活动不存在或已取消"→NOT_FOUND、`AdminErrandController:89`、`AdminRewardController:111` 同模式 | 状态类错误被报成"不存在"（HTTP 404），语义错误 |
| 资源/额度不足 | `INSUFFICIENT_BALANCE`(40005) vs `VALIDATION_ERROR`"库存不足"（`ExchangeServiceImpl:97`）/"名额已满"（`SignUpServiceImpl:108`） | 余额不足走专用码+HTTP 402；库存/名额走校验码+HTTP 400 | 同类语义三种形态 |
| 验证码错误（2FA） | `UNAUTHORIZED`（`AuthController:313`）vs `VALIDATION_ERROR`（`AuthController:342`） | 同一控制器同一文案 | 同端点两种码 |
| 用户不存在 | `UNAUTHORIZED`（`AuthController:322`，2FA 流程）vs `USER_NOT_FOUND`(10001)（他处 10 处） | 登录场景可辩护为防枚举，但无注释说明是刻意选择 | 需文档化否则会被"修复" |

### B2. 附带发现（非错误码但同属异常契约）

- **乱码文案已进入线上契约**：`SecondhandController.java:95` 与 `ClockInController.java:89` 存在 GBK/UTF-8 mojibake 消息（"鏃犳硶鑾峰彇瀛︽牎淇℃伅…"、"鎵撳崱娲诲姩涓嶅瓨鍦?"），且与相邻行的正常文案构成重复分支——i18n（MessageUtils messageKey）未覆盖这些硬编码中文。
- `STOCK_INSUFFICIENT` 仅出现在注释中（`CasTemplate.java:79`），枚举中不存在；若解注释将编译失败（潜伏项，非现行问题）。

---

## C. HTTP 状态码语义对照

### C1. 成功路径

- **全部 508 个端点成功一律 HTTP 200**：全仓 Controller 无 `ResponseEntity.status(...)`、无 `@ResponseStatus`、无 `HttpStatus.CREATED`。`@PostMapping` 建资源（发帖 `/v1/content/publish`、下单、创建活动等）返回 200 + `CommonResult.code=200`，**不使用 201**。
- 项目惯例自洽（前端只判 `code==200`），但与 REST 惯例（POST→201）偏离；属于"有意识的统一"而非遗漏，建议在契约文档中显式声明。

### C2. 错误路径（GlobalExceptionHandler 映射表核对）

`HTTP_STATUS_MAP` 仅精确映射 10 个业务码（10004/10007/10009/20001/20003/40001/40005/50001/50003/40901），其余按前缀降级：前缀 1~5→400，7→503，8→400，**默认→500**。

| 错误类别 | 业务码 | 实际 HTTP | 语义评价 |
|---|---|---|---|
| 参数校验失败（@Valid） | 80001 | 400 | 正确；但 `IllegalArgumentException`/JSON 解析失败等同样 400 却带 **`BAD_REQUEST`(400)** 业务码——同类错误两种业务码（80001 vs 400） |
| 未登录 | 401/10007/10009 | 401 | 一致 |
| 无权 | 403/20003/50003 | 403 | HTTP 一致 |
| 帖子/订单/跑腿不存在 | 20001/40001/50001 | 404 | 正确 |
| **用户不存在** | 10001 | **400**（不在精确表，前缀 1 降级） | **同类"不存在"只有用户是 400，其余 404** |
| 订单已支付 | 40002 | 400 | 应为 409 |
| 余额不足 | 40005 | **402 PAYMENT_REQUIRED** | 非标准用法（402 几乎无人实现），前端 axios 分类器通常不识别 |
| **文件类错误**（过大/类型不允许/上传失败） | 60001~60003 | **500**（前缀 6 落 default） | **客户端错误被报成服务端错误**，会污染 5xx 告警与重试策略 |
| AI 积分不足 | 70001 | 503（前缀 7 全段映射 503） | "积分不足"是业务拒绝，不是服务不可用；会误导前端重试 |
| 唯一约束冲突 | DuplicateKeyException | **HTTP 409 + 业务码 80001(VALIDATION_ERROR)** | 状态码与业务码语义脱节 |
| 并发冲突 | 40901 | 409 | 正确（BUG-3 已修） |

---

## D. 命名冲突清单（仅列易混淆项）

| 冲突类型 | 实例 | 说明 |
|---|---|---|
| **camelCase 残留**（6 处） | `/v1/lottery/checkParticipated`、`/v1/lottery/detail/byContent`、`/v1/payment/paySearchStatus`、`/v1/payment/paySuccess`、`/v1/payment/refundSuccess`、`/v1/payment/transferSuccess` | 其余全仓 kebab-case（clock-in/sign-up/page-builder…），这 6 个是唯一例外；payment 三件为微信回调，公开暴露 |
| **同概念双命名：打卡** | `POST /v1/user/checkin` + `GET /v1/user/checkin/status`（UserController）vs 整个 `/v1/clock-in/*`（ClockInController，含 `check-today`） | "今日是否已打卡"存在两个端点两种风格；新开发者必然找错 |
| **列表两种风格** | 用户侧 36 个 GET 端点用 `/list` 后缀（`/v1/activity/list`、`/v1/errand/list`…）；管理侧用复数集合（`/v1/admin/contents`、`/v1/admin/comments`、`/v1/admin/badges`） | 两套子惯例各成体系，跨端移植时易混 |
| **单复数混用（同域）** | `GET /v1/comment/main/{id}`（单数根）vs `GET /v1/admin/comments`（复数根）；`/v1/secondhand`（单数）vs `/v1/sensitive-words`（复数） | 根段单复数无规则 |
| **动词在路径** | `PUT /v1/inform/{informId}/handle`、`POST /v1/clock-in/activity/create`、`GET /v1/payment/paySearchStatus` | RPC 风格混入 REST；`handle`/`create`/`paySearchStatus` 与其余 `POST /{id}/approve` 类端点风格相悖 |
| 缩写不一致 | `/v1/admin/adv`（adv）vs `/v1/operation/adv` vs 完整词 `announcement` | 缩写无对照表 |

---

## E. OpenAPI 文档缺口统计

背景：`SPRINGDOC_ENABLED` 默认 false（prod 强制 false，dev true）；`scripts/export-openapi.sh` 是团队契约的唯一来源，因此源码注解即文档本体。

| 项目 | 数值 | 缺口 |
|---|---|---|
| 方法级 Mapping | 508 | — |
| `@Operation` | 490（96.5%） | **18 个端点无 summary**：`AdminVipController` 0/4、`AuthInternalController` 0/4、`ContentInternalController` 0/3、`ErrandInternalController` 0/3、`PaymentInternalController` 0/3、`ActivityController` 1/15、`OperationController` 19/20 |
| `@Tag`（类级） | 68/73 | 5 个 Controller 无分组（含 internal 的部分） |
| `@Parameter` / `@ParameterObject` | **0 / 0** | 所有查询参数（page/pageSize/schoolId/filter 等）无描述、无示例、无取值范围；`@RequestParam(defaultValue)` 之外的枚举语义（如 `state` 的 -1=全部）只存在于代码注释 |
| `@Schema`（DTO/VO） | **1/18 文件**（仅 `AdminCertificationVO`） | 17/18 请求/响应模型字段无描述；OpenAPI 导出后 DTO 是裸字段名，前端与后端对字段含义的共识完全依赖口头/注释 |

**结论**：注解覆盖呈"方法名有、参数与模型全裸"形态。对 springdoc 而言 `@Operation` 能撑起 path 列表，但 schema 粒度契约（字段含义/必填/枚举）实际为 0——这是本次审计中最大的文档性缺口。

---

## F. 幂等性表（前端重试策略依据）

| 端点 | 幂等语义 | 服务端保护 | 前端可否安全重试 |
|---|---|---|---|
| `POST /v1/payment/create` | **有键幂等** | Redis `setIfAbsent("pay:idempotent:bizType:…")` 24h（`PaymentServiceImpl:323-336`）+ 限流 5/min | 可（短窗口内重试命中同一键） |
| `POST /v1/payment/paySuccess|refundSuccess|transferSuccess`（微信回调） | 幂等 | MQ + `MqIdempotentService` | 不适用（服务端间） |
| `POST /v1/ai/*` 消耗积分链路 | **有键幂等** | `consumeTokenIdempotent(userId, amount, idempotencyKey)`（`AITokenServiceImpl:93`） | 可，但 key 由调用方传入，需前端生成并复用 |
| `POST /v1/content/{id}/like`、`/{id}/collect`、`POST /v1/secondhand/{id}/favorite` | **toggle 语义**（Lua 原子脚本/`toggleFavorite`） | 无 | **不可盲目重试**：重试两次回到原状态，与用户意图相反；响应体携带新状态，应以响应为准 |
| `POST /v1/exchange/{itemId}/redeem` | **无键**，check-then-act（库存 + limitPerUser count，`ExchangeServiceImpl:90-108`） | 无 CAS 占位 | **不可**：连点/重试可双扣积分（快速路径仅 count 校验） |
| `POST /v1/wallet/withdraw` | **无键** | 仅限流 3/h + 金额校验（Bug#34/35） | **不可**：重试可产生重复提现申请 |
| `POST /v1/activity/{id}/sign-up` | 近幂等（`hasSignedUp` 预检 + 名额原子自增） | 预检非占位 | 提交后重试会得到"已报名"(80001)；连点窗口内有超卖风险，按钮需前端防抖 |
| `POST /v1/errand/{id}/accept`、各类状态机 PUT | 状态守卫式（`ERRAND_ALREADY_ACCEPTED` 等） | CAS 更新 | 首次成功后重试得到确定性错误，可安全重试但需按错误码吞掉 |
| `DELETE /v1/**`（35 个） | 幂等 | 软删/硬删 | 可（第二次 404/20002） |
| `POST /v1/content/publish`、`/v1/comment/publish`、聊天发送 | **无键非幂等** | 无请求去重键 | **不可**：重试产生重复内容；api-core 有请求去重但仅覆盖并发去重，不含失败重放 |
| 内部 `POST /api/internal/payments/create` | 无键 | 仅内网（`/api/internal/**` 被 `SecurityConfig:121` denyAll） | 调用方（内部服务）自行负责 |

---

## G. 版本与路径规划

- `/v1` 覆盖 495/508 端点，**无 /v2**，版本一致性良好。
- 13 个 internal 端点统一在 `/api/internal/*`（Auth/Content/Errand/Payment 各 3~4 个），**游离于版本体系之外**（无 /v1），且 HTTP 层 `SecurityConfig.java:121` 对 `/api/internal/**` 一律 `denyAll`，外部不可达——公私路径区分清晰。风险点：internal 无版本号，一旦内部服务间契约变更没有演进轨道；4 个 internal Controller 同时是 `@Operation`/`@Tag` 全缺的重灾区，openapi.json 导出时它们要么缺失要么无描述。
- 公开端点中 `/v1/payment/paySuccess` 等回调路径公开可达（依赖微信签名校验），命名与内部回调语义易混淆，建议契约文档单列。

---

## 统计

| 维度 | 数值 |
|---|---|
| Controller / 端点总量 | 73 / 508（GET 254、POST 155、PUT 64、DELETE 35） |
| A：分页偏离端点 | 参数偏离 14（page/size 二手域）+ 4（limit Top-N）；返回偏离 7（裸 Page 2 + CompatPage 5）；双解包负担实例 1（admin modules.ts:493） |
| B：抽样的错误路径端点 | 40+；不一致类别 8 类（含 8 处"不存在"误用 80001、26 vs 10 vs 2 的重复三分、域权限码仅 5 处使用） |
| C：状态码问题 | 建资源 201 使用率 0/155；映射缺陷 5 项（用户不存在→400、文件类→500、40002→400、402 非标、409+80001 脱节） |
| D：命名冲突 | 6 类：camelCase 6 处、打卡双命名、/list 36 处 vs 复数集合、单复数混用、动词路径 3+、缩写不一致 |
| E：OpenAPI 缺口 | @Operation 缺 18/508（96.5% 覆盖）；@Tag 缺 5/73；@Parameter 0；@Schema 1/18 文件 |
| F：需禁止盲目重试的端点 | 9（toggle 3、redeem、withdraw、publish 2、聊天、报名连点）；有键幂等 3（payment.create、AI consume、MQ 回调） |
| G：版本/隔离 | /v1 覆盖 97.4%；internal 13 个全部 denyAll 隔离但无版本号 |
