# VC-160 交接：门禁"逐条点名"量出来的、不归 L7 写的线索

任务 ID：VC-160（§5·L7 / Task 12 契约门禁判据）
产出者：L7 会话 `qoder/L7-0921`
读者：**L6**（`server-v2/**` 领域与装配）、**L8**（`scripts/v2/**` 其余门禁、`packages/api-contract` 之外的构建面）、**L1**（台账取号）

---

## 0 · 运行时身份（读数只在下面这个树上成立）

```
lane 工作树  C:/Users/Admin/AppData/Local/fg-L7-campus   基线 = 并入主树 27704232 的那笔 merge（现取：git log --merges -1 --format=%h）   分支 qoder/L7-0921
campus 主树  C:/Users/Admin/Desktop/feige-campus         codex/v2-foundation
```

**本文每一处坐标都由 `node audit-evidence/VC-160/probe-handoff-coordinates.cjs` 当场复核**（40 处锚点；事实消失或锚点不唯一即 exit 1）。**钉不钉行号按"这块归谁改"分两类**：L7 自己写域里的文件（门禁脚本本体 + `apps/*/src/v2/**` + 契约 yaml，共 13 处）**只要求锚点唯一命中、不钉号**，现值当场以 `· 现值 文件:行` 打印；别人写域里的坐标（`server-v2` 的 Java、`pom.xml`、`application.yml`、V1 树那两个文件）照旧钉号 —— 那些挪动了才说明交接文真要看新位置。这条规矩是前五次"每轮刷一批行号"刷出来的：第一版写在 `6f1a61a5`，并入 `63117d2e` 后点了 **4 组漂移**，并入 `27704232` 后点第 5 组，本文全部按新值改写：

1. Java 声明处 5 个行号：`PasswordChangeResult` 582→**636**、admin 的 boards handler 172/173→**246/247**、activities handler 180/181→**254/255**（§二十二 并入 H 段后又各挪 3 行：现值 **249/250** 与 **257/258**，探针与本文同步按新值改）；
2. A 侧 4 个未解析点 `client.ts:437/795/800/807`→**454/819/824/831**（这一组由门禁自己点名，不钉在探针里）；
3. `capability.ts` 四条 boards/activities 条目整体上移，且登记清单从 31 条缩到 **27 条**（别的泳道并掉了 4 条 state 类条目）；
4. `application.yml` 端口行 73→**74**，并入 `27704232` 后再挪到 **78**；
5. 并入 `27704232`（L8 那 23 笔）另挪两处：`admin.ts` 的 `aiMessages:` 39→**42**、`path: ADMIN_PATHS.aiMessages` 191→**194**（同一文件加了 `AuditStateFilter`，与 AI 那条无关，只是把行推下去了）。
   ⇒ 这也是本文第一次出现**锚点不唯一**：`tianque/pay` 这个 key 现在同时出现在 `CONTRACT_ONLY_WITH_REASON`（A 侧免对账）与 `BACKEND_MISSING_WITH_REASON`（L8 新增的 B2 缺实现登记）两张表里，探针的 needle 因此改成点理由文本而不是点路由名。

**这就是"别照抄行号"的实跑理由**：主树每并一次，上面这些就会再挪一遍。动作者在自己树上先跑这个探针，它说什么就是什么。

**还有一处"计数不报名字"本轮也收掉了**（它就是上面那张登记表本身）：A 侧免对账登记以前只报 `登记未调用 5 条`，现在每条连同**登记时写下的理由**一起逐条打印（`--json` 里新增 `summary.registeredContractOnlySites` 数组，旧的 `registeredContractOnly` 仍是数字）。⇒ 读这份交接文的人不必再去源码里翻理由；而理由里那句"存在性由 B2 判"会直接暴露"这条登记描述的是一个还不存在的东西"（§2 的四条正是这种）。

门禁读数（`node scripts/v2/check-contract-sync.mjs`，exit 0，problems 0）：

```
契约 116 个操作 / 88 条路径
A 前端：32 个文件、199 个调用点、绑定 111 条契约路由、登记未调用 5 条   ← 这 5 条现在逐条带理由打印，见 §0 末
A 未解析：8 处（上限 8）
A 描述符：8 处（上限 8；2 处已配 method: 属调用、1 处是"只给路径不给动词"的盲区）
B 后端：OK —— 29 个 Controller 文件，112 个 @*Mapping 已比对，前端在调的 111 条已实现 111 条（下限 111）
B2 后端存在性：分母=契约 116 个操作（不看前端调不调）、无处理器 4 条、棘轮上限 4   ← L8 在 27704232 一侧新增，见 §2
C 线格式：OK —— 44 个 Java 文件、151 个记录声明，命中 0 处
D 请求体字段：OK —— 52/57（144 个记录、77 个 handler）｜未对账 5 条（52+5=57）
E 响应体字段：OK —— 该比 107、比了 101、6 条未判分，漂移 0/0
F 管理端筛选值域：19/19 项对账｜分母派生自契约：8 条带 state 参数的管理端列表路由 / 9 枚 Admin*State 枚举   ← L8 在 425d216d 一侧新增，见 §8
G 查询参数绑定：18/20 枚（12 条管理端 GET 路由）处理器真读了、2 枚已登记为 filter 缺口（登记表在册 2 条 filter）｜解析面 47 个 GET   ← L8 在 d4df1f07 一侧新增，见 §9
```

关键区分：**这六条线索里没有一条是门禁判红出来的**。全部来自"把计数改成点名"之后新露出来的**不可判分面**。所以它们不是 bug 报告，是"这一段门禁看不见"的边界说明。

---

## 1 · H-1｜E 段 6 条未判分 = 两族不同的事，别一起处理

### 1a 跨模块记录（2 条）——真正的对账盲区

| 契约路由 | Java 返回类型 | 声明位置 |
|---|---|---|
| `POST /api/v2/auth/password` | `IdentityApplicationService.PasswordChangeResult` | `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/IdentityApplicationService.java:636` |
| `GET /api/v2/auth/me` | `StudentVerificationApplicationService.CurrentProfile` | 同上目录 `StudentVerificationApplicationService.java:384` |

出口在 `AuthController.java:291` / `:300`（`com.feige.v2.web` 包内，C/D/E 共用的 `SHAPE_ROOT` 之内），但**返回的记录类型定义在 `feige-identity` 模块**，门禁按类型名去 `SHAPE_ROOT` 找记录声明找不到，只能判"未判分"——不是判"一致"。

我已把这两条**人工比对过一次**（这是人眼的单次结论，不进门禁）：

- `password`：Java `PasswordChangeResult(long passwordVersion, int revokedOtherSessions, boolean currentSessionKept)` ↔ 契约 `ChangePasswordResult` required = 同三个字段、类型 integer/integer/boolean ⇒ **3/3 一致，无漂移**。VC-169 的改密页形状目前是对的。
- `me`：契约 `CurrentUser` 11 个属性（required 5 个）↔ Java `CurrentProfile` 9 个字段 ⇒ 服务端**从不发** `avatarUrl`、`phone`（契约侧均为可选，所以不是 required 违约）。另：`userId` 契约声明 `#/components/schemas/UuidV7`，Java 侧是裸 `String`——**线格式未经任何对账**（C 段只扫 `SHAPE_ROOT`，这个记录在范围外）。

**归属**：L6（`feige-identity` 是它的写域）。
**建议动作**（二选一，别混）：
1. 让出口层自己声明视图记录（像 `AuthController` 里那 5 个 `public record *View` 一样），把 `PasswordChangeResult`/`CurrentProfile` 的字段投影到 web 层记录上 —— 这样 E 段**当场就能判**，不需要改门禁；
2. 或者维持返回应用服务记录，但在 `feige-identity` 侧给这两个记录加一条形状断言（模块内测试即可）。
**为什么 L7 不动手**：方案 1 要改 `AuthController.java`（web 层出口，L6 写域）、方案 2 要改应用服务；两者都动 `server-v2/**`，不是 `check-contract-sync.mjs`。
**注意 1 的副作用**：`CurrentProfile` 的 `toString()` 只打 4 个字段，投影成新记录时别把日志面一起改掉。

### 1b 恒 503 的未装配桩（4 条）——门禁看不见，但现状不是静默错

| 契约路由（声明的 2xx） | Java handler | 现网行为 |
|---|---|---|
| `POST /api/v2/payments`（201 `PaymentOrder`） | `money/V2PaymentController.java:145-147`（`@ResponseStatus(CREATED)` 后 `public void`） | 认证+参数校验后抛 `CAPABILITY_NOT_CONFIGURED` = **503 / code 10008 / retryable=false** |
| `GET /api/v2/reconciliation/runs/{date}`（200 `ReconciliationRun`） | `money/V2ReconciliationController.java:62-63` `public void` | 同上 |
| `POST /api/v2/admin/boards`（201 `Board`） | `admin/V2AdminOperationController.java:249-250` `public void` | 同上 |
| `POST /api/v2/admin/activities`（201 `Activity`） | 同文件 `:257-258` `public void` | 同上 |

四条都有类注释/方法注释写明"显式拒绝而不是伪造 201"，我核到 `ErrorCode.java:27`：`CAPABILITY_NOT_CONFIGURED(10_008, 503, "该能力未在当前环境配置，请联系管理员", false)`。
前端面：**只有 boards / activities 两条在 `apps/admin/src/v2/views/shared/capability.ts` 登记了"新建恒 503"提示**（POST 板块 `:66-71`、POST 活动 `:78-83`，被 `views/boards/index.vue`、`views/activities/index.vue` 消费）；`POST /payments` 与 `GET /reconciliation/runs/{date}` 不在这份清单里（现跑 27 条；并入 `63117d2e` 之前是 31 条，那 4 条是别的泳道并掉的 state 类条目）。

**归属**：L6（money / admin 用例装配）。
**建议动作**：这四条里真正需要拍板的只有一件——**长期不做**还是**待装配**。
- 待装配：现在这样就行，E 段"未判分"是工具的诚实边界，装配完返回 `*View` 记录后自动纳入对账；
- 长期不做：契约侧应把 2xx 声明改掉（只留 5xx 语义或整条删除），否则 `components['schemas']['PaymentOrder']` 会一直作为"前端可以 expect 的成功形状"存在，而它永远不会出现。
**为什么 L7 不动手**：改契约 = 动 `packages/api-contract/openapi.yaml` 与生成物，要连带 `packages/api-contract/tests/generated-sync.spec.ts`（VC-166 刚给它钉过 per-test 超时）和 `apps/admin` + `apps/mini-program` 两侧 typecheck；改 handler = `server-v2/**`。两块都不是 L7 写域。
**顺带**：`capability.ts:72-77`、`:84-89` 还登记着 `GET /api/v2/admin/boards`、`GET /api/v2/admin/activities` **"在服务端必然 500"**（投影引用 `board.created_at`/`activity.created_at`，而 V1~V23 迁移里这两张表没有该列，真进程复现过）。这条比上面四条严重（500 不是 503），且**不在我这轮的点名输出里**——它的归属也是 L6/L8，此处只做交叉指引，别当成已处理。

---

## 2 · H-2｜契约凭空声明、后端整条没有映射（2 条已点名 + 2 条我这轮才查出来）

D 段点名的 5 条未对账里，有 2 条的理由不是"豁免"而是"后端未映射该路由"：

| 契约路由 | 后端 | 客户端侧现状 |
|---|---|---|
| `POST /api/v2/callbacks/tianque/pay` | **无映射**。`PaymentCallbackController.java:33` 挂了 `@RequestMapping("/api/v2/callbacks")`，类里只有 `:42` 一个 `@PostMapping("/wechat/pay")` | 前端不调（正确：供应商回调），登记在 `check-contract-sync.mjs` 的 `CONTRACT_ONLY_WITH_REASON` 表里 |
| `POST /api/v2/ai/conversations/{id}/messages` | **无映射**。`V2AiController.java:53` 根 `/api/v2/ai`，类内只有 `:69 /conversations`、`:90 /usage`（`/conversations/{id}/messages` 只存在于 **dm** 域：`V2DirectMessageController.java:141`，根 `/api/v2/dm`，不是同一条路由） | `apps/admin/src/v2/api/admin.ts:42` 有 `aiMessages(id)` 路径、`:192-198` 有 `aiMessagesRequest()` 描述符（★ 那处就在 `:194`） —— **全仓无调用点**（我 grep 过 `apps/**`，只命中定义本身），所以现在不炸 |

我这轮另外查出 `CONTRACT_ONLY_WITH_REASON`（`check-contract-sync.mjs` 里那张 A 侧免对账登记表）里"登记未调用"的另 2 条也没有实现：

- `GET /api/v2/ws/chat`、`GET /api/v2/sse/remind`：`server-v2` 的 main 源里按**能力**查过一遍，零命中 —— `SseEmitter`、`@ServerEndpoint`、`TextWebSocketHandler`、`WebSocketHandler`、`addHandler`、`HandshakeInterceptor`、`ServerSentEvent`、`Flux<`、`TEXT_EVENT_STREAM` 全部 0 处（`feige-web/pom.xml:61` 引了 `spring-boot-starter-websocket`，但没有端点）。
- 唯一的 `/ws/chat` 客户端在 **V1 树**：`apps/mini-program/src/composables/useChatWebSocket.ts:164` → `httpToWsUrl(BASE_URL, '/ws/chat')`，而 `BASE_URL` 缺省 `http://localhost:8082` = V1 口（V2 本机缺省 8092，见 `feige-bootstrap/.../application.yml:74-78`）。**它不是契约 `GET /api/v2/ws/chat` 的实现或消费者。**

⇒ 登记项的理由文本"由 ws 通道实现使用 / 由 EventSource 使用"目前**描述的是一个还不存在的东西**。这不是假绿（门禁没说过它存在），但它是"读清单的人会当成已实现"的那种文档债。

**归属**：L6（回调适配器 = Task 5，依赖 money 写域）+ L8（`ai` 域装配与 SSE/WS 通道）。
**建议动作**：`tianque` 那条最实际——**先确认天阙渠道是否真要接**。真要接，Task 5 的适配器得同时给 `/wechat/pay` 和 `/tianque/pay`（`V2PaymentController.java:222` 的 `PaymentBizType` 枚举里已经有 `TIANQUE`，而 `V2WalletController.java:142-143` 对 `TopUpChannel.TIANQUE` 明确抛 503"未迁入 V2"）；不接，则契约里该删。（**注意渠道口径冲突**：`PaymentBizType` 有 TIANQUE、`TopUpChannel` 契约有 TIANQUE 但服务端 503 —— 枚举命名不一致的既有案底，登记时写清楚是哪一层。）
**为什么 L7 不动手**：新增 handler / 改契约都不在 `check-contract-sync.mjs` 里。
**这一条已被 L8 收编，不用再等 L7**：主树 `27704232`（其中 `44986d0f`）在本门禁里加了 **B2 后端存在性** —— 分母换成"契约声明的每个操作"，与前端调不调无关，`BACKEND_MISSING_WITH_REASON` 逐条写明"缺哪一层、归谁"，`BACKEND_MISSING_MAXIMUM = 4` 只许降（现跑 4/4）。我 grep 出来的那四条正是它登记的这四条；A 侧那 5 条理由文本从此不再兼任"后端存在性证据"（对方还把 `CONTRACT_ONLY_WITH_REASON` 的理由文本逐条改写成"存在性由 B2 判"）。⇒ §2 的"下一次得靠人记得查"这个洞闭了。

**剩下两条我认领的**（都不需要别人配合，也不需要新口径）：
1. ~~**B2 判据一条承重样本都没有**~~ —— **本轮已补，判据代码一行没改**。自证段新增 `S18`（棘轮压到对方注释里写明的目标值 0，期望同时点名 `GET /api/v2/ws/chat`）、`S19`（删掉一条登记 ⇒ `CONTRACT_UNBACKED` 必须响）、`S20`（塞一条契约里没有的登记 ⇒ B2 侧 `STALE_ALLOWLIST` 必须响），反向对照 `M10`/`M11` 各摘掉一个循环。跑出来的过程里还发现一条新的假绿形状：**期望值派生自基线读数的样本，会被变异"自我调适"掉**（那一刀把基线打到 0 ⇒ `onlyIf` 不成立 ⇒ 样本整条退出分母，`failedSamples` 看不见它）——harness 现在同时解析跳过行，"意外退出分母"直接判该变异失败。详见 `execution.md` §十四。
2. **写域被撞了一次，如实记**：`scripts/v2/check-contract-sync.mjs` 按 `docs/8人并行执行文档-2026-09-20.md` §3.7 是"全员例外、只归 L7"的那一个文件，L8 直接在里面加了 B2。这次合并我**原样保留判据**、只把打印去重（B2 的行并到 B 段之后，后端 SKIP 时靠末行"未对账段：B"覆盖，不重复播报），并保住我这版的 `if (!asJson)` 守卫：上游那版把末行 `通过：…` 放在 `if (asJson)` **之外**（`27704232` 的 :992-1000），判绿时 `--json` 会在 JSON 之后多打一行文本，任何 `JSON.parse(stdout)` 的消费者当场崩。
   **这条我只按代码结构陈述，没有实测到**：我把上游那份单独抽出来跑 `--json`，它在本树上报 `STALE_ALLOWLIST :: POST /api/v2/auth/password 已被前端调用，请从 CONTRACT_ONLY_WITH_REASON 中删除`（他们的 `CONTRACT_ONLY_WITH_REASON` 还留着 `auth/password` 那条登记，而本树前端已接线）⇒ 走的是 `process.exit(1)` 的红路径，压根没走到那行打印。要坐实它，得在**他们的树**上跑一次绿判定，那不是我该动的树。
   **我不追这笔**（他们的改动本身是对的、也正是我要的），但请 L1 把 §3.7 那句话补上"他人不得改本文件；需要新判据就提给 L7"，否则下次冲突还是我先解一遍才知道。

---

## 3 · H-3｜A 段 8 处未解析：我判过了，**不需要任何人接线**

8 处全部在两个传输层客户端里，形态是 `apiClient.get(this.path)` / `(path)` 这种**转发器**，静态解析不出具体路由（上限棘轮 `CLIENT_UNRESOLVED_MAXIMUM = 8` 已钉在 `check-contract-sync.mjs`，只能收紧）。**这 8 条由门禁当场点名**（行号随合并会挪，以下为 `39eb83c1` 上的读数）：

```
apps/admin/src/v2/api/client.ts:454, :819, :824, :831
apps/mini-program/src/v2/services/api/client.ts:436, :769, :773, :780
```

**归属**：无。这不是线索，是"我核对过、判成正常"的记录 —— 写在这里是为了让下一个读点名输出的人不必再查一遍。
**判据**：真实调用点在客户端内部（`url: \`${resolvePath(spec.path)}${buildQuery(spec.query)}\``，`admin/client.ts:587`、`mp/client.ts:566`），路由由上层 `*PATHS` 表传入 ⇒ 上层已经计入 199 个调用点。把它们"解析"出来只会得到重复计数。

---

## 4 · L7 自己认领的部分 —— **本轮已做掉**（原来的"看不见"现在有了读数）

H-2 里 `admin.ts:191`（并入 `27704232` 后为 :194）那条暴露了**我这把量具的**形状覆盖缺口：`extractClientCalls` 只认 `apiClient.<method>(path, …)` 与"`method: 'X', path: Y` 成对"两种形态，`{ path: ADMIN_PATHS.aiMessages(id) }` 这种**把路径交给别人去 fetch、且不声明动词**的描述符完全不在分母里。

本轮在门禁里补了 `extractDescriptorSites`，现在人读输出多一行 `A 描述符：8 处（上限 8；其中 2 处已配 method: 属调用、1 处是"只给路径不给动词"的盲区）`，并且**★ 只打真正盲的那一处**：

```
★ apps/admin/src/v2/api/admin.ts:194 path: ADMIN_PATHS.aiMessages(conversationId) ⇒ /api/v2/ai/conversations/{}/messages（A 的绑定与 B 的覆盖判定都不含它）
```

⇒ 全仓写在 A/B 分母之外的请求**就这一条**，而它指向的正是 §2 里"契约声明、后端没映射"的那条路由。两件事实对上之后，L6/L8 清 §2 时顺手就能决定它的落地形状（走 `apiClient` 还是留在描述符里）。
判据是**只许收紧的上限 + 点名**（`CLIENT_DESCRIPTOR_MAXIMUM = 8`，超了 `CLIENT_DESCRIPTOR_GROWTH` 并把超出那几处贴出来），**没有**把它并进绑定 —— 并进去会让 `CONTRACT_ONLY_WITH_REASON` 的登记当场判"过期，请删除"，而删除的前提是后端先把路由映射上。可见性归 L7，判定权留给清完后端的人。

**给接手做同类改造的人留的两条坑**（都是本轮实跑撞到的，详见 `execution.md` §十一）：
1. **锚点别写死字符串**：`MUTATIONS.muteBodyNaming` 用结构正则（`/^[ \t]*skipped\.push\(`\$\{key\} —— 后端未映射该路由[^\n]*$/m`）而不是引用自身源码字面量，否则"变异脚本改到自己"会命中 2 处（VC-160 §九 有记录）。
2. **中间量往下传要显式传**：`paired` 判据第一版没抄进 `summary.descriptors.push({…})`，于是 `item.paired` 恒 `undefined`，输出把两处已计入调用的刷新点也说成盲区（"3 处盲区"，真值 1）。**单层计数看着完全合理时才最该怀疑** —— 这次是靠"人读行说 0 配对 vs 我手动 grep 到 `method: 'POST'`"两条口径互相咬才暴露的。

---

## 5 · 扫描根宽化的实测成本收益（一次自还原实验，供拍板用）

把 `SHAPE_ROOT` 从 `feige-web/src/main/java/com/feige/v2/web` 扩到 `server-v2`（= 让 C/D/E 看得见模块内记录，直接解掉 H-1a）。实验脚本已随证据入库：**`node audit-evidence/VC-160/probe-widen-shape-root.cjs [仓库根]`** —— 改→跑→按 sha256 还原，跑完门禁脚本自身 sha 必须与动手前一致（不一致就当场抛错退出，不给下一轮留半个变异体）。我在 `6f1a61a5` 上重跑过一次，下表读数逐字复现。

| 段 | 现根 | 宽根 |
|---|---|---|
| C 线格式 | 43 文件 / 151 记录 / 命中 0 | 853 文件 / 606 记录 / **命中 142** |
| D 请求体 | 52/57 | 52/57（未变） |
| E 响应体 | 该比 107、比了 101、未判分 6、漂移 0 | 该比 107、**比了 103**、未判分 **4**、漂移 0 |

- 收益精确：**未判分 6→4，回收的两条正是 H-1a 的 `auth/password` 与 `auth/me`**，且这两条我人工比对过是无漂移 ⇒ 宽根不会带来新红。
- 代价：**142 条 `TENANT_ID_WIRE_TYPE` 判红**（exit 1），按位置分账 `src/main` 137 条 / `src/test` 5 条。
- **这 142 条不等于 142 个 bug**（拍板前必须知道）：C 段规则的口径写在 `check-contract-sync.mjs` 里 `scanTenantIdWireType` 上方那条注释（锚点"视图记录里出现"）——"**视图记录**里出现 `long tenantId` / `Long tenantId` 即为漂移（用 `V2Wire.tenant` 转）"，它管的是**出到响应里的形状**。宽根会把应用服务的**命令入参记录**一起纳入，而那些 `long tenantId` 本来就在域内、不过线。
  例：`server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandApplicationService.java:111`（`PlaceErrandOrder`）、`:124`（`PaymentSucceededNotice`）、`:131`（`AcceptErrand`）、`:134`、`:138`、`:142` —— 全是命令/通知入参，不是响应视图。
  ⇒ 宽根要连带决定"C 段对命令入参适不适用"，否则第一次跑就制造 142 条待解释的红。**这一层判断是 L6/L8 的领域口径，我没有替它们判。**
- 结论：**宽根是 lane 级口径决定**（要 L6/L8 + L1 认下这 142 条的处置节奏），L7 不单方面改；本文只交读数。谁决定做，请连带决定 `--selftest` 的样本会不会因分母变化而失效（我用 `baselineReadout()` 现量、不钉死现网读数，正是为了让这一步不需要改测试）。

### 5a 这次实验顺手抓到的两个"自称 OK"（L7 已在本轮修掉，无需谁配合）

宽根读数第一版打印的是 **`C 线格式：OK，… 命中 141`** —— 状态词与命中数脱钩。现网命中 0 处时看不出来，一宽根就露馅；这正是 VC-160 修过的"零对账不许自称 OK"那枚硬币的另一面。（并入 `63117d2e` 后复跑，同一个实验的读数是 **142 处命中 / 851 文件 / 605 记录** —— 数字会随主树长，判据不变。）

1. **门禁**：`scanTenantIdWireType` 的 `status` 表示"扫描跑起来了"，打印行却把它当"判定结论"用。改成状态词跟命中数挂钩（`不 OK —— …`，锚点 `[check-contract-sync] C 线格式：`）。
2. **承重样本**：`TENANT_ID_WIRE_TYPE` 这条判据**此前一条 selftest 样本都没有** —— 现网命中 0，所以它到底会不会响，全凭代码写着。新增 `MUTATIONS.plantWireDrift`（往夹具的交付层种一条 `WireDriftProbeRecord(long tenantId, …)`）+ 样本 **S15**，期望 `exit=1` 且同时点名规则 ID 与新状态词。
   先红证据：只加样本、不修打印行时 `✘ S15-wire-drift-bites｜exit=1｜…｜输出缺 C 线格式：不 OK`（规则本身响了，打印面没改口）⇒ 修完 `分母：14 条样本｜未达期望 0 条`。
   反向对照：`mutate-VC-160.mjs` 新增 **M8**（把状态词重新只绑扫描健康度）→ 恰好 S15 失效，9/9 项通过、sha256 还原一致。
3. **本探针自己**也中了同一枪（`C 线格式：${s.shape.status}` 直接打印"扫描可用"当判定）—— 已改成 `扫描 OK／判定 N 处命中` 两段式，并把门禁自己的人读行原样带出来：现在宽根下它打印的是 `C 线格式：不 OK —— 851 个 Java 文件、605 个记录声明，命中 142 处`（`widen-shape-root.txt`）。

**给 JSON 消费者的一句提醒**：`summary.shape.status` / `summary.wire.status` / `bodies.status` / `responses.status` 语义都是"**这一段扫起来了吗**"，不是"这段落没落在红线上"；判定只看 `summary.verdict` 与 `problems[]`。这四个字段本轮**没有改名**（改会把 L6/L8 的 CI 解析一起牵动），所以读 JSON 的人必须知道这件事。

**还有一条要先修的不是判据、是接线**：这把量具的 `--selftest`（14 条坏样本）**全仓没有任何地方跑它** —— CI 跑的是不带 `--selftest` 的本体（`ci-v2.yml:56`），pre-commit 是 `lint-staged` + `check:bugs`。所以"改一行判据会不会把别处判空"这类问题，今天只能靠人手动跑。修法是一行 CI，`.github/**` 归 L1 ⇒ 已单列进给 L1 的交接摘要，L6/L8 若在自己树里想自测，用 §6 那条命令。

---

## 6 · 复现 / 自测命令（动作者人手一份）

```bash
export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"   # 仓约 Node 22，本机另有 24
cd <lane 或 campus 主树>
node scripts/v2/check-contract-sync.mjs                # 人读面：含 §1/§2/§4 的逐条点名 + 分母
node audit-evidence/VC-160/probe-handoff-coordinates.cjs  # 40 处锚点按内容复核（先跑它，再信本文行号）
node scripts/v2/check-contract-sync.mjs --json         # stdout 是纯 JSON（VC-160 已修：诊断走 stderr）
node scripts/v2/check-contract-sync.mjs --selftest     # 打印"分母：95 条样本｜未达期望 0 条"（声明 96 条，S8 因现网漂移已归零不计入，不是漏跑）
node scripts/v2/check-contract-sync.mjs --self-test    # 同上：与 CI 里邻居门禁的拼法对齐，两个 flag 等价（首行会打印是哪一个触发的）
node audit-evidence/VC-160/mutate-VC-160.mjs           # 分母 89 项 = 1 条加载证明 + 1 条 CLI 别名判据 + 87 个变异体（M1-M87）；一趟 ≈67 分钟 ⇒ 实务上分批。**从 §二十六 起它会自己拒跑**：开跑前断言门禁在工作树里没有未提交改动（`git status --porcelain -- scripts/v2/check-contract-sync.mjs` 非空即 exit 2 并点名）。确实要带脏跑：`--allow-dirty-workface=<为什么>`，理由必须写、会打印
node audit-evidence/VC-160/mutate-VC-160.mjs --guard-only   # 只走"工作面 + 锁"两件事，一个变异都不跑、磁盘不动；用来确认守卫在放行而不是在乱拒
node audit-evidence/VC-160/probe-workface-guard.cjs    # 上面那条守卫的五条控制（干净放行 / 脏面拒且不动文件 / 摘掉守卫后红可归因 / 豁免要理由 / 真树未动）。它自己也要求 harness 与门禁干净，未提交会先拒
node audit-evidence/VC-160/probe-ci-node-deps.cjs      # 逐作业对账"跑 node 脚本之前有没有装过依赖"（VC-162 的判据面，读 `.github/workflows/*.yml` 不 require 任何包）；现跑 `6 个跑 node 的作业｜违例 2 个` ⇒ exit 1 是已知欠账
node audit-evidence/VC-160/probe-ci-node-deps.cjs --self-test   # 它的五条控制（含"install 排在门禁之后仍须红"）
node audit-evidence/VC-160/probe-evidence-continuity.cjs # **改过 harness 或门禁之后必跑**：它回答"上一批变异读数还描述得动磁盘上这一版吗"。四面（基线号与门禁 sha 都从证据文件头部现读）：门禁零改动 / 变异表逐字节相同 / 切片自证 / 实跑首末两条变异并与证据逐字比 ⇒ ≈2 分钟、现跑 5 条全 ✔ exit 0。`--skip-rerun` 只跑静态三面，分母行写着"实跑 3 面，F4 未跑"并**返回 exit 1** —— 主动降级不是通过
node audit-evidence/VC-160/mutate-VC-160.mjs --only=M31,M32,M45   # 分批（按 id 前缀）；`--only=C1,M1,M2` 把别名判据那一趟并给首批。**同一时刻只许一趟**：它会就地改写门禁再还原，并跑会互相踩（踩过一次，现在有 pid 锁拦）
node audit-evidence/VC-160/assemble-mutation-check.cjs <批次文件...> [--full=<一趟全量>] [--note=<表头一行>]  # 把分批打印拼成 mutation-check.txt：期望集**从探针自己的 id 列表现派生**（并断言编号连续），核对"逐项打印行齐、每批分母未达期望 0、每批自报的'全量 N 条'等于探针现在的条数（上一轮残留的批次文件据此会被拒）、同一枚判据不许有两份正文、产物无 NUL"，任一不成立就抛错不写盘
node audit-evidence/VC-160/test-assemble-negctl.cjs [批次文件...]  # 上面那把装配量具的 11 条控制（N1–N7、N9、N10、N11 各喂一种糊弄，N8 正向对照）；不给文件名则回扫 %TEMP%/hb*.txt，**跨泳道共用 %TEMP%** ⇒ 一律显式传本轮批次（旧 glob 收来的批次现在会在读入阶段就报"不是本轮探针的读数"，不再拖到 N4 才以一种像用例坏了的形式炸）
node audit-evidence/VC-160/probe-rule-coverage.cjs     # 判据覆盖度分母现跑：会响的 85 枚全部有样本点名（有孤儿即 exit 1，含 3 条负向控制）
node audit-evidence/VC-160/f-floor-probe.cjs [--old-floor]  # F 段覆盖度地板的改前/改后对照（同一把刀；本轮现跑 19/19 → 19/20，真基线 20/20；上一轮那两份 18/18→18/19 已按新分母更正）
node audit-evidence/VC-160/tmp-scope-probe.cjs         # 门禁里两枚同名 `resolveSchema` 的作用域指纹（现跑：顶层 4／E 段两处 2／F 段两处 4）；读数在 resolve-schema-shadowing.txt
node audit-evidence/VC-160/probe-coordinate-guard-negatives.cjs  # 3 条负向控制：钉号会报挪、不钉号仍报消失/歧义
node audit-evidence/VC-160/probe-gate-3x-stability.cjs <本轮 gate-3x.txt> <上一轮 gate-3x.txt>  # 三段同哈希 + 与上一轮比"只许插点名行"
node audit-evidence/VC-160/check-md-tables.cjs         # 本目录四份 md 的表格形状（裸竖线/格数/围栏奇偶）
node audit-evidence/VC-169/prove-vc169-bites.mjs       # 5 个变异体
# H-2 的两条"无映射"用 grep 复核最快：
grep -n "@PostMapping\|@RequestMapping" server-v2/feige-web/src/main/java/com/feige/v2/web/rest/PaymentCallbackController.java
grep -n "@GetMapping\|@PostMapping\|@RequestMapping" server-v2/feige-web/src/main/java/com/feige/v2/web/rest/ai/V2AiController.java
```

## 7 · 交接方式（我不做的事）

- **不改别人的写域**：`server-v2/**`、`packages/api-contract/**` 之外的 `openapi.yaml` 语义、`apps/admin` 业务页，本文只给坐标和建议。
- **不复跑别人的门禁**：L6/L8 自测口径以各自的 `--selftest` / Java 测试为准；本文所有读数的**基线提交不钉在这里**，由坐标探针第一行 `读取树：<路径> @<sha>` 当场打印（钉了提交号，每 rebase 一次就剩下一个只描述指针、不描述事实的"读数"）。
- **取号交给 L1**：H-1/H-2 若各自立案，号由 L1 现扫台账 D-2 取；本文不预分配号（上一轮我自己预分配的 `VC-170/171` 中途被 L8 占掉，教训已记）。

---

## 8 · F 段的两处（§十七 记的欠账，本轮已代改，请 L8 复核口径）

| §十七 那条观察 | 现在 | 为什么归我改而不是等 L8 | 回滚 |
|---|---|---|---|
| F 不在 `--json` 里（人读面有那行，机器读不到 `compared`） | `summary.adminDomains = {compared, coverageFloor, derivedParams, derivedEnums}`，实测 `16/16/8/9`；旧键一个没动 | 与 §十一 之前 C/D/E 同一格状态；加键不破任何按退出码读的消费者 | 删那一个键 |
| 覆盖度地板 `8+7=15` 而 `compared` 上限 16（差一格） | 地板改成三条清单求和 `= 16`，现网仍绿（`16/16`） | §十七 我写的"今天不可利用，所以不单方面改对方刚写下的判据"**这句错了**：实测 `f-floor-before-after.txt` —— 把子集那段循环体掏空，旧版在**现网代码**上 `exit=0` 且打印 **"F 管理端筛选值域：15/15 项对账"**。分母跟着被掏空的那一段一起缩，是本卡"自我调适分母"那一族最纯的一枚：不是"少比了不响"，是"少比了还自称比满了" | 去掉 `+ ADMIN_PARAM_SUBSET_PAIRS.length`（同时会让 M21 失去 collateral，并使 `f-floor-before-after.txt` 的"修后"那一半变成假证） |

**留给 L8 的只剩口径，不是代码**：地板的语义是"三条清单的条数"，而子集那一条内部实际做**两**次比较（筛选侧对齐 + 响应侧包含），记 1 还是 2 是口径选择。两种都自洽且现网都绿（记 1 ⇒ `16/16`；记 2 ⇒ `17/17`），所以我按"记 1"落地，没替对方挑那个更紧的数。

### 那 9 枚"会响、但零样本"的判据 —— 本轮已闭到 0，且从此是硬判据

`probe-rule-coverage.cjs` 首跑点到 9 枚（`STATE_*` 之外全在 A/B/D/E 侧）：

```
BACKEND_BAD_PREFIX  BACKEND_METHOD_MISMATCH  BACKEND_UNDOCUMENTED  BACKEND_UNPARSEABLE
CLIENT_METHOD_MISMATCH  CLIENT_UNBOUND  CLIENT_UNBOUND_LITERAL  CONTRACT_UNCONSUMED  RESPONSE_DENOMINATOR_BROKEN
```

§十九 那一轮逐条补到 **33 枚会响的判据全部有样本点名**（`S33`~`S40` + `M23`~`M30`；最后那一枚是 E 段的**闭合式**判据，种不出坏夹具，改钉在 `S1-pristine` 的 `mustNotInclude` 上、由既有 `M7` 反向对照打塌）。同时把探针的孤儿口径从"只点名"升成"判红" ⇒ **以后任何人往这个门禁里加一枚 `fail(…, 'NEW_RULE')` 而不带样本，`probe-rule-coverage.cjs` 就直接红**（AGENTS.md 那条"新增门禁必须内置 `--selftest`"第一次有了机器可查的读数）。**下一轮（§二十一）它第一次兑现就把 G 段的 18 枚点名判红，现已补到 51 枚全有样本。**

给 L6/L8 的实际影响只有一条：**这两侧的判据从此会被夹具样本喂到**，你们改 Java 注解形状（`@GetMapping` 的写法、类级 `@RequestMapping` 前缀）或改 `apps/admin/src/v2/api/**` 的调用形状时，如果 `--selftest` 里某条样本红，第一嫌疑是形状真变了（路径/动词与契约不再对上），而不是判据坏了 —— 样本名会直接点出是哪一格。夹具里那枚探针 Controller 只在 `--selftest` 的临时目录里存在，不落进真树。

---

## 9 · G 段（`d4df1f07` 一侧并入）：判据是真的，样本曾是零 —— **这笔账 L7 已在 §二十一 做掉**

`probe-rule-coverage.cjs` 在合并态首跑把它判红了：**会响的判据 51 枚、被样本点过名 33 枚、孤儿 18 枚**，18 枚全在 G 侧：
**本轮复跑：51 枚会响 / 51 枚点过名 / 孤儿 0 / 空洞期望 0 ⇒ exit 0**（`rule-coverage.txt`）。补法是 20 条夹具样本（S41–S60）+ 20 枚反向对照（M31–M50）—— 之所以是 20 不是 18：`QUERY_PARAM_UNRESOLVABLE` 与 `QUERY_GAP_STALE` 各有**两处 `fail`**（悬空 $ref／没有 name；登记的路由没了／登记的参数没了），一处一刀 ⇒ 各两条样本。逐条种法与读数见 `execution.md` §二十一。

```
ENUM_PARAM_DOMAIN_UNPAIRED  ENUM_PARAM_PAIR_STALE  ENUM_PARAM_ROW_NOT_REQUIRED
ENUM_PARAM_SIDE_DRIFT       ENUM_PARAM_STALE       ENUM_PARAM_UNREGISTERED
QUERY_GAP_DEAD              QUERY_GAP_KEY_SHAPE    QUERY_GAP_STALE
QUERY_HANDLER_DUPLICATE     QUERY_HANDLER_UNPARSEABLE
QUERY_PARAM_DECL_UNPARSEABLE  QUERY_PARAM_NOT_DECLARED  QUERY_PARAM_NO_HANDLER
QUERY_PARAM_UNBOUND  QUERY_PARAM_UNRESOLVABLE  QUERY_REGISTRY_MISSING  QUERY_REGISTRY_UNPARSEABLE
```

（`ENUM_PARAM_*` 六枚其实长在 F 段函数里 —— 对方在 F 的收尾又加了一段"契约参数"配对，地板我按并集解了，见 `execution.md` §二十 的②。）

**为什么归我**：自证段在 L7 写域里，补法与 §十八/§十九 同形（夹具变异 + 一条样本 + 一枚反向对照）。

### 9.1 · 一处**动了判据**的地方，请 L8 复核口径（说好的"不动判据代码"我破了一次）

`QUERY_REGISTRY_UNPARSEABLE` 原来只报两个数字（`能力登记表有 N 条 key，只解析出 M 条配对`）。要拿它当判据的人面对的是 30 条登记 —— 少一条配对**指不出是哪条键**，那就只能挨条翻（本卡 §九 那族"只报计数不报名字"的最后一处，这次落在我要钉的样本上）。改法只动报告面：拿同一枚键求差，多打一行 `对不上的键：<key>`。计数口径一字未改（仍是"配对数 ≠ 键数 ⇒ 红、整段跳过"），S55 的期望从此钉在"点名"上（M43 摘掉那枚 `fail` 会当场让 S55 失效）。**若 L8 认为这一格该保持"只报两个数"，回滚点在 `collectFilterGapRegistry` 里那三行**，回滚则 S55 的第三条期望要一起摘。

### 9.2 · 给 L8 的两个口径问题（不需要你写代码，等一个判）

1. `bound + registered` 与 `params` 之间没有闭合式（E 段那枚 `RESPONSE_DENOMINATOR_BROKEN` 的对偶）。今天靠 `QUERY_PARAM_NO_HANDLER` / `QUERY_PARAM_UNBOUND` 在各自分支里响 —— 如果解析器哪天真漏出一条分支，这两枚都不响，也就没人知道。要不要加一条"三边求和 = 分母"的断言由你判；**样本侧我已经把 18 枚判据全喂上了**，缺的只是这一格"漏分支自己也看得见"的自证。
2. `--probe-nonadmin` 那份"只测量不判分"的读数（G′）现在**不进 `--json`**（实测：`summary.queryParams` 里没有 `probe` 键），所以那份台账 §72.7 的数字只能从人读面抄。若要它可复算，加个键就行——同样是你的口径。
   实测细节（本轮复跑，两种跑法同一结论）：`summary.queryParams = {routes:12, params:20, bound:18, registered:2, registryFilters:2, handlers:47}`，带与不带 `--probe-nonadmin` 键集合一模一样 ⇒ "量过了"这件事在机读面上看不出来。


### 9.3 · 第六次并入（主树 `ba57e2c7`，H 段 + G 段反向扫）—— 覆盖度探针第二次兑现，本次点名 19 枚

我把 H 段并进来之后现跑 `probe-rule-coverage.cjs`：**会响的判据 70 枚｜被样本点过名 51 枚｜孤儿 19 枚 ⇒ exit 1**。这把尺上一轮才立成硬判据（"加判据不带样本就红"），这是它第二次真兑现 —— 且本轮它同时把我自己新加的那枚也点了名。逐枚归属如下（探针那侧还顺带把每枚 ID 的 `fail` **调用点数**打出来了：同一枚 ID 挂在两个分支上，一刀只摘得掉一处，就得配两条样本、两把反向对照 —— 见 `execution.md` §二十一 的 `QUERY_PARAM_UNRESOLVABLE` / `QUERY_GAP_STALE`）：

- **按"这枚 `fail` 长在哪个函数里"分**（我逐枚用行号反查过外层函数，不按 ID 前缀猜）：
  `checkAdminEmittedDomains`（H 段，起于 1586）里 **13 枚** —— `EMIT_CALLSITE_UNREGISTERED`、`EMIT_CELLS_EMPTY`、`EMIT_CELL_NO_CALLSITE`、`EMIT_CELL_STALE`、`EMIT_CELL_UNREGISTERED`、`EMIT_CONST_UNRESOLVED`、`EMIT_DOMAIN_DRIFT`、`EMIT_GAP_CALLSITE_CONFLICT`、`EMIT_GAP_STALE`、`EMIT_MODE_WRONG`、`EMIT_REGISTRY_MISSING`、`EMIT_REGISTRY_UNPARSEABLE`、`EMIT_SCHEMA_UNNAMED`；
  `checkAdminQueryParams`（G 段，起于 1223，这次被 L8 加了反向扫）里 **5 枚** —— `PATH_VAR_NOT_IN_TEMPLATE`、`PATH_VAR_UNBOUND`、`PATH_VAR_UNUSED`、`QUERY_PARAM_UNDOCUMENTED`、`QUERY_REVERSE_EMPTY`（前缀是 `PATH_VAR_` 但住在 G 段函数里，所以别按前缀归段）。
- **第 19 枚是我自己造的**：并入时磁盘上出现两枚同名不同义的 `QUERY_PARAM_DECL_UNPARSEABLE`（`@RequestParam` 与 `@PathVariable` 各一处），而 harness 的变异锚点按整行匹配 ⇒ 命中 2 处、M40 直接拒跑（这正是 §二十一 新加的"锚点体检"第一次真拦下东西）。我把 `@PathVariable` 那一支**改名**成 `QUERY_PATHVAR_DECL_UNPARSEABLE`（消息一字未动、不改判据形状），并认下"我加的我喂样本"这一格欠账。
- 谁欠的账：**18 枚归 L8**（H 段 13 + G 反向扫 5，判据是你写的、夹具形状你最清楚）、**1 枚归 L7**（那枚改名是我动的）。补法与 §十八/§十九/§二十一 同形：夹具变异 + 样本点名规则 ID + 一条反向对照，**不动判据本身**。
- 并入侧我还做了两件事，都不改判据语义：① `PATH_VARIABLE_DECL` 字符类里的 `\[` 去掉转义（`no-useless-escape`，与 §二十 那颗 `REQUEST_PARAM_DECL` 同一形，落在我这个文件里就得由我消）；② 登记表解析失败那条消息从我方的"G 段的第三边"升到 **"G/H 段的第三边"**（对方那侧的措辞），同时保留我方"点名对不上那条键"的打印面（§9.1 那处改动不变，回滚点仍在 §9.1）。
- 合并态读数：门禁 `exit=0`；`--selftest` **59/59/未达期望 0**（G 段那 20 条样本在 L8 扩了 `V2AdminReadController` 之后仍全部判住）；F 段 `20/20`、G 段 `18/20`、H 段 `27 枚派生 / 25 登记 / 25 有调用点 / 25 过闸 / 2 登记不发`；人读面三段同 sha `a72b3321be`，与并入前比 5 增 4 改**逐条声明放行**（其中两条 `· 显式豁免` 行的变化只是 L8 在该文件里加了 3 行导致行号漂移）。

## 10 · §9.3 那 19 枚孤儿**已由 L7 全部补完**（2026-09-22）—— L8 不必再动，但有两格请你们判一下形状

上一条写"18 枚归 L8、1 枚归 L7"。这格欠账我在 `2b5fee99` 一次做完了，**不用再等 L8 排期**（并行做同一件事本仓已经烧过两次）：

- 现跑 `probe-rule-coverage.cjs` ⇒ **`70 枚会响｜70 枚点过名｜孤儿 0`**、样本 80 条、空洞期望 0、exit 0。上一轮是 70/51/19 ⇒ exit 1。
- 变异检验从 50 枚升到 **70 枚（M1–M70）**，全量 72 项分 10 批跑完、逐批未达期望 0；`mutation-check.txt` 的并集行由装配脚本核对。
- **判据本体一个字没动**。若你们后来重读 H 段觉得某条判据本来就该换个形状，那是新话，不要按"样本是谁补的"来算。

要你们判的两格，都是"样本逼出来的问题"，不是缺陷：

1. **`EMIT_GAP_CALLSITE_CONFLICT` 与 `EMIT_CALLSITE_UNREGISTERED` 结构上同生**：前者只在"登记说不发 + 登记表里没有这一格 + `rest/admin` 里仍有调用点"时响，而第三个条件本身就是后者的触发条件 ⇒ 任何夹具都拿不出"只响前者"的样本。我把两条一起钉进 S79（`mustInclude` 两枚 ID 都在），反向对照则各摘各的那一处 `fail`。**若你们想让它们可分**，就得给 `EMIT_GAP_CALLSITE_CONFLICT` 换一个不必同时缺登记的条件（例如"登记说不发"改为比对 `EMITTED` 里是否存在该键的非空登记）—— 那是改判据，要你们点头。
2. **`EMIT_MODE_WRONG` 的夹具只能靠"改出口函数名"来种**（`requireEmitted` → `emitOrOmit`），因为它判的就是这两枚函数。这意味着：**将来若给 `requireEmitted` 加一个同义重载或改名，S77 的锚点会失效**（`editFixture` 命中数≠1 就抛，不会静默空转）。改名前先想这条。

复现入口（都在 L7 写域里，你们只读）：`H_MUTATIONS`（`check-contract-sync.mjs` 里 `G_MUTATIONS` 之后那一段）逐条写着"摘哪一边"，`M51–M70` 逐条写着"摘了之后应该只有哪条样本塌"。

## 11 · 第七次并入（`9389610e`）带进来的 15 枚也已补完，变异证据重跑到 89 项（2026-09-22）

§9.3/§10 那两格之后，你们又把 H 段从一刀长成四刀（第二刀"逐发射点"、第三刀"必发格到场"、第四刀"折算口径三方对账"），`probe-rule-coverage.cjs` 当场点名 15 枚零样本判据。**同样由 L7 补齐，不必再排 L8 的期**：

- 现跑 `85 枚会响｜85 枚点过名｜孤儿 0`、样本 96 条、`--selftest` 95/95/未达期望 0；**判据本体一个字没动**。
- 变异 harness 从 72 项重跑到 **89 项（L0 + C1 + M1–M87）**：新增的 17 条反向对照是 M71–M87（15 枚里两枚各有两处 `fail` ⇒ 13 + 2×2），**M1–M70 也在新基线上整批重跑**，没有跟上一轮那 10 批拼接（上一轮跑在 `2b5fee99`，此后门禁自己改了 234 行，而期望失效样本集合是逐条精确断言）。
- 你们那三刀把人读面改了 `6 增 1 改`（`H 出参值域闸` 那行从"27 枚派生 / 25 登记 / 25 有调用点"变成"28 / 26 / 40"，另加五行细分读数）。稳定性探针按声明放行，声明逐条打在 `gate-3x-stability.txt` 里 —— **这不是判据问题，是提醒**：以后 H 段再改打印面，`--allow-new/--allow-gone` 得有人逐条说，红是预期内的红。
- 两处**将来会咬到你们**的形状，写在 `execution.md` §二十五：① 装配证据的批次文件现在必须自报与探针一致的"全量 N 条"，跨轮混批会被拒；② `EMIT_MODE_WRONG` 那条样本仍靠 `requireEmitted`/`emitOrOmit` 两个函数名当锚点，H 段若要改名或加重载，先想 S77。
## 12 · 又补了一支"证据保质期"判据：改过 harness 或门禁之后请跑它（2026-09-22，§二十七）

第 9 行那枚守卫管的是"开跑前工作树干净"，管不到另一头：**旧证据今天还描述不描述得动磁盘上这一版**。
本轮撞见的正是这一格 —— 89 项读数跑在 `4487d61d`，之后 `1a0bf941` 改的恰好是**跑变异的 harness 自己**。
新探针 `probe-evidence-continuity.cjs`（≈2 分钟）四面：门禁零改动（基线号与门禁 sha **从证据文件头部现读**）/ 变异表在两棵 HEAD 之间逐字节相同 /
切片自证（改表内首条或末条的一个字符都必须让它变红，否则 F2 是恒真断言）/ 端到端实跑证据里的**第一条与最后一条**变异，逐项行与证据**逐字**比。

对你们的要求只有一句：**并进来新判据、或改了 `H_MUTATIONS`/`G_MUTATIONS` 那两段的正文之后，跑一遍它。**
它现跑 5 条全 ✔、exit 0（读数 `evidence-continuity.txt`，v22 与 v26 两份输出逐字节相同）。如实两条：中间 85 条没被实跑，
靠"整张表逐字节相同"兜住（表内任一条被改即红）；以及这一支**也没有地方会自动跑** —— 目前三支配据（第 7 行那支、§十九 那把覆盖度尺、这一支）都是同一个欠法。
