# 小程序管理端深度审查与极致优化方案

> 审查日期：2026-11-07　状态：**审查稿，未开工**（等你拍板第 8 节）
> 范围：`apps/mini-program/src/v2` 的管理能力 + 其依赖的 `/api/v2/admin/**`、`/api/v2/auth/permissions`
> 口径：每条判定都附代码位置；未上真机实测的性能数字一律标"待实测"，不拿结构推算冒充读数。

---

## 0. 一句话结论

**骨架能用，但"权限驱动"没做，一半需求后端根本不存在，体验上有三处硬伤。**

1. 小程序现在只认 3 个内置角色（`admin-mode.ts:27`），**完全不读**服务端已经做好的 `/auth/permissions`。结果是三类人全部错位：内容版主能看到"订单处置"入口却必 403；财务运营有 `trade.orders` 却一个入口都没有；后台新建的自定义角色在小程序里 0 功能。这直接违背你说的"后台设权限、小程序对应有功能"。
2. 你要的"指派骑手""商品拖拽排序""匿名评论处置"，**后端一件都没有**（不是没接，是不存在）。
3. 处置动作有三处硬伤：折叠后本地不回显、刷新即从列表消失且再也找不到入口去撤销、审计理由全是同一句硬编码、匿名评论客户端整组排除。
4. 性能问题是结构性的，不是改个动画能解决：单卡模板一次渲染要算 6 次 `displayOf()` + 5 次 `coverUrlsOf()`，列表无虚拟化，10 条/页无限增长。

---

## 1. 现状盘点

### 1.1 能力矩阵

| 你要的能力 | 小程序现状 | 后端能力 | 判定 |
|---|---|---|---|
| 用户管理（禁言/封禁） | 只在帖子/评论长按菜单里出现；无用户列表、无档案、无时间线、无解禁 | ✅ `/admin/users/**`（读 + 处置 + 时间线 6 个 facet） | 半可用，缺"找人"和"反悔" |
| 帖子管理 | 长按出菜单：折叠/删除/置顶/精选 | ✅ `/admin/contents` 10 个动作 | 只用了 4/10，且不可逆 |
| 评论管理 | 详情页长按评论：删除/禁言/拉黑 | ✅ `/admin/comments/{id}` + `/admin/contents/{id}/comments` | 缺队列、缺批量、匿名评论不可处置 |
| 删除状态（下架/恢复） | 删除有，折叠无回显；恢复没有 | ✅ `UNFOLD` / `RESTORE` / `UNFEATURED` / `UNTOP` 全有 | 缺一半 |
| 二手闲置订单 | "我的 → 管理员订单处置"，5 个动作全要审批单号 | ✅ 列表 + 详情 + 会话 + 5 动作 | 可用但门槛错位 |
| 跑腿订单 | 同上（和二手混在一个列表） | ✅ 列表 + 详情；动作走 `/admin/orders` | 可用但门槛错位 |
| 跑腿指派给谁 | 无 | ❌ 全库无 assign 端点，骑手只能自己抢单 | **不存在** |
| 二手商品排序（拖拽） | 无 | ❌ 无 rank 列、无接口；只有类目/成色的 `sort_order` | **不存在** |
| 二手商品管理（审核/下架） | 无（小程序完全没入口） | ✅ `/admin/secondhand/listings` 列表/审核/下架 | 缺前端，且下架不可恢复 |
| 管理员入口 | 我的页固定一行"管理员订单处置" + 3 个页面常驻黄色横幅 | — | 与"不要入口"直接冲突 |

### 1.2 已经做好的底座（不要重写）

审查中发现四块能力比预期完整，方案应该复用而不是另起：

1. **`GET /api/v2/auth/permissions` 已存在且可用**（`V2AccountRecoveryController.java:103`，契约 `AuthPermissionsView`）。返回有效权限键 + 目录标签 + `source=BUILTIN/CUSTOM`，且**不需要 `roles.read`**，受限账号也能读自己的权限。契约注释明写"前端据此过滤菜单与功能入口"（`openapi.yaml:509-512`）。
2. **四眼原则的后端闭环是完整的**（`V2AdminApprovalController`）：创建（`POST /admin/approvals`）、决策（`POST /admin/approvals/{id}/decisions`）、申请人不得自审（`ApprovalRequest.java:149`）、动作/目标/金额三格逐字校验、单次使用 CAS 推进到 `EXECUTED`。**移动端"取消/完成订单"不需要新后端，只需要把"发起+批准"两步接上**——这是本次审查最大的可回收项。
3. **批量处置已存在**：`POST /admin/content/batch-action` 支持 delete/restore/pin/unpin，逐条落审计、失败 ID 收集（`V2AdminModerationController.java:755`）。小程序一条都没用。
4. **订单详情与对话已存在**：`GET /admin/orders/{id}`、`GET /admin/orders/{id}/conversation`（`V2AdminOrderController.java:304,336`）。小程序只用了列表。
5. 二手商品审核/下架已存在：`GET /admin/secondhand/listings`、`POST .../review`、`POST .../takedown`。

当前测试基线（本次实跑，非引用旧报告）：

```text
npx vitest run src/v2/services/api/admin.spec.ts src/v2/pages-trade/admin-orders/index.spec.ts
Test Files 2 passed (2) | Tests 16 passed (16) | 2026-11-07 18:13
```

### 1.3 后端确实不存在的三件事

| 需求 | 现状证据 | 说明 |
|---|---|---|
| 指派骑手 | `grep assignRider/reassign/redispatch/rescueQueue` 全库 0 命中；`V2AdminErrandRiderController` 只有骑手档案/停用，无派单 | 骑手侧只能 `accept`（`ErrandApplicationService.java:541`），要管理员指派等于新增一条状态机入口 |
| 商品拖拽排序 | `secondhand_listing` 无 rank/sort 列（`V1__v2_baseline.sql:342` 起）；排序只支持 latest/price/rating（`JooqSecondhandListingRepository.java:310`） | 加列容易，难在游标分页与"重排后游标失效" |
| 匿名评论处置 | `revealContentAuthorIdentity` 只覆盖**帖子**（`V2AdminModerationController.java:173`）；评论侧无 reveal | 小程序还主动把匿名评论的管理动作整组排除（`content-detail/index.vue:2457`） |

---

## 2. P0：阻断项（7 条）

### P0-1　权限模型错位（最严重，直接违背你的核心要求）

**现象**：小程序判断"是不是管理员"只看 `ActorRole`，不看权限点。

```ts
// apps/mini-program/src/v2/pages/shared/admin-mode.ts:27
export const ADMIN_ROLES = new Set(['MODERATOR', 'SCHOOL_ADMIN', 'PLATFORM_ADMIN'])
```

**四条互相印证的后果**：

| 角色 | 后台实际权限（`AdminPermissionCatalog.java:188-208`） | 小程序表现 | 结果 |
|---|---|---|---|
| `MODERATOR` 内容版主 | 只有 `forum.contents / forum.reports / forum.topics / forum.boards` | 被当管理员：我的页出现"管理员订单处置"（`profile/index.vue:132`），三个页面挂黄色横幅 | 进订单页 → `/admin/orders` 需 `trade.orders` → **403 死路** |
| `FINANCE_OPERATOR` 财务运营 | `overview.read / trade.orders / finance.ledger / finance.withdrawals / monitor.exports` | **不在** `ADMIN_ROLES` → 完全没有管理入口，`adminModeEnabled=false` | 有订单权限却什么都点不到 |
| 自定义角色（如只授 `forum.contents`） | `source=CUSTOM`，权限点由后台配 | 不在 `ADMIN_ROLES` → 0 功能 | **后台设了权限，小程序不认——正是你要的能力失效** |
| `SCHOOL_ADMIN` 校级 | 全量减 5 个全局键 | 所有管理 UI 全亮 | 这次恰好对齐，属于"碰巧" |

**根因**：`/auth/permissions` 在契约里写好了，PC 端在用，小程序从没接（`grep auth/permissions apps/mini-program` 0 命中）。

**修法**：见 §5.1。一句话：**小程序全部改成"问能力、不问角色"**，`adminModeEnabled` 退化为"当前是否有任管理能力"，不再是角色白名单。

---

### P0-2　处置不可逆、无回显

| 动作 | 代码 | 问题 |
|---|---|---|
| 折叠（隐藏） | `feed/index.vue:885` → `adminHideContent()` | 无二次确认、无本地回显（帖子仍留在当前列表里，看不出已处置）；一旦刷新即从信息流消失，管理员**再也找不到它**，无法 `UNFOLD` |
| 置顶 | `feed/index.vue:902` → 恒 `TOP` | 不读当前 `pinned` 状态，管理员**永远只能置顶、不能取消** |
| 精选 | `feed/index.vue:906` → 恒 `FEATURED` | 同上，无法 `UNFEATURED` |
| 删除 | `feed/index.vue:895` | 本地移除（这点对），但无撤销 |
| 解禁 | 全库无 `adminBanUser(id,false)` 调用点 | 封了只能在 PC 解 |
| 二手商品下架 | 后端 `takedown` 单向（`V2AdminSecondhandReviewController.java:113`） | 误下架无恢复路径，卖家只能重新发布 |

**后果**：手机上执行的每个动作都是单向门。管理员一次误触=一条内容永久消失（除非回 PC）。

**修法**：
- 列表/详情内**即时状态回显**（"已折叠""已精选"角标），点击同一项自动发反向动作（`TOP↔UNTOP`、`FEATURED↔UNFEATURED`、`FOLD↔UNFOLD`、`DELETE↔RESTORE`）。
- 处置成功后给 **5 秒撤销条**（底部 snackbar，`UNFOLD/RESTORE` 回滚），而不是 1.5 秒 toast。
- 二手下架需补后端 `restore`，或前端明确提示"下架不可恢复，卖家需重新发布"（先如实告知，不假装可逆）。

---

### P0-3　审计理由被硬编码污染

```ts
// services/api/admin.ts（每条都是同一句）
reason: '小程序管理模式处置'    // 内容/用户/禁言/封禁
reason: '小程序管理模式删除'    // 评论
```

**后果**：`operation_audit` 里几十条处置记录理由完全相同，事后追责、申诉复核、模式分析全部失效。而契约侧理由是**必填 2–500 字**，本意就是给人看。

**修法**：改为"快选标签 + 可选补充"：广告/色情低俗/辱骂攻击/诈骗/隐私泄露/违规交易/其他。一次点击即选中，允许再点开输入补充；落库仍是单句（`标签：补充`）。默认**不预填**任何理由，避免继续污染。

---

### P0-4　匿名评论完全不可处置

```ts
// content-detail/index.vue:2456-2463
// 匿名作者 authorId 是别名，不做用户级处置
if (adminModeEnabled.value && !isSelfComment(target) && !isAnonymousAuthor(target.author)) { ... }
```

**问题拆两层**：
1. **删评论这一层被过度连带**：删评论只需要 `commentId`（`/admin/comments/{id}`），不需要真实 authorId。客户端却把"删评论"和"禁言/拉黑"打包在同一个 `if` 里一起排除 → **匿名辱骂无法删除**。
2. **用户级处置这一层后端确实缺**：帖子有 reveal（`/contents/{id}/author-identity`），评论没有对应的 reveal 端点。所以匿名评论者的真实账号在移动端和 PC 端都揭示不了。

**后果**：匿名是校园社区最高频的滥用面（`匿名功能PM审查与工程执行文档-2026-11-01.md` 已把它列为治理重点），现在恰好这一面没有处置手段。

**修法**：
- 立即：把"删评论"从匿名排除中拆出来，匿名评论可删。
- 需新增：评论 reveal 端点（或复用帖子 reveal 的语义，`forum.contents` 权限 + 审计 + 每次揭示留痕），再做"揭示 → 禁言/拉黑"。

---

### P0-5　移动端只能"执行"审批，不能"发起"

`admin-orders/index.vue:177-181` 的注释写得很清楚：所有基础动作都要求 `approvalId`，而页面只调 `listAdminOrderApprovals`（读已批准的审批单）。

**后果**：手机上看到违规订单，只能干等 PC 上有人先建审批单。移动端的价值退化成"执行器"，与"我在小程序上管理"的目标相反。

**关键事实**：创建与决策端点**都已存在**（§1.2 第 2 条）。所以这不是"做不了"，是"没接"。

**修法**：见 §5.5，把"发起 → 另一位管理员批准 → 执行"整条链搬进小程序。

---

### P0-6　指派骑手不存在（需新后端）

现状：`accept` 由骑手自己发起，且要过接单总开关、骑手资格、服务窗口、并发抢占（`ErrandApplicationService.java:541`）。管理员侧没有任何"把订单给某人"的入口。

**这不是接个接口就能解决的**：指派会绕过骑手的接单意愿与在线状态，需要新状态/新表/新通知/新审计，还可能引出资金责任（骑手被指派后超时算谁的）。详见 §5.6 两案对比。

---

### P0-7　商品拖拽排序不存在（需新后端）

现状：`secondhand_listing` 没有排序权重列；列表按 `(sort_key,id)` 游标分页（`JooqSecondhandListingRepository.java:338-364`）。

**技术难点不在拖拽手势，在分页**：管理员把第 300 条挪到第 1 条后，任何已经发出的游标都会错位/重复/漏项。要么引入 `sort_version`（重排即作废旧游标），要么改成"只有顶部精选位可排序"（不影响主列表游标）。详见 §5.7 两案对比。

---

## 3. P1：体验与效率（10 条）

| # | 问题 | 证据 | 影响 | 改法 |
|---|---|---|---|---|
| 1 | 管理动作混在普通菜单尾部 | `feed/index.vue:503-532`：5 条普通 + 7 条管理 = 12 条一个面板 | 每次处置要先长按再往下扫，重复劳动最慢 | 管理员长按**直接开管理面板**；普通操作留在 `•••` |
| 2 | 面板逐项级联动画 | `FeigeActionSheet.vue:8` `animationDelay: index*50ms` | 12 项时最后一项 **550ms** 才出现，正好落在"点错了？"的犹豫窗口 | 管理面板取消级联，整盘 180ms 一次到位 |
| 3 | 无防连点 | `runAdminAction` 无 in-flight 锁（`content-detail/index.vue:2494`） | 连点两次=两次写请求；禁言/封禁会叠加 | `Map<actionKey, Promise>` 去重 + 按钮 loading |
| 4 | 无批量 | `.batch-action` 后端就绪但 0 调用 | 清 20 条广告要点 20 次 | 长按进多选，底部批量条（删除/恢复/置顶） |
| 5 | 订单列表不能搜 | `GET /admin/orders` 只支持 `bizType/state`（`V2AdminReadController.java:191`） | 知道单号却找不到单 | 先做前端本地筛选（当前页）+ 后端补 `orderNo` 查询 |
| 6 | 订单无详情/无对话 | 详情与会话端点已有，小程序只用列表 | 处置前看不到证据/聊天，等于盲判 | 点行进详情抽屉（证据、对话、骑手、时间线） |
| 7 | 二手/跑腿混排无分域 | `bizType` 支持多值但 UI 只有一个平铺列表 | 找跑腿单要先翻过二手单 | 顶部 segment：全部/二手/跑腿（服务端过滤） |
| 8 | 与"不要管理员入口"冲突 | `profile/index.vue:132` 固定一行；`feed:39`、`detail:38`、`profile:10` 三处常驻黄色横幅 | 打开小程序就暴露"此人是管理员"；别人借手机看屏幕很尴尬 | 撤掉横幅与固定行；改权限驱动、有积压才出现的待办 |
| 9 | 错误提示截断 | 全用 `showToast` 1.5s | 服务端 409 的"需要审批/目标不匹配"一闪而过 | 危险动作的错误改成可停留、可复制的错误条 |
| 10 | 权限被回收后不刷新 | 只在 3 个页面 mount 时 `me()`（`feed:1539`、`detail:978`、`profile:474`） | 后台撤权后，小程序仍亮着管理 UI，点一次失败一次 | 能力缓存 60s + 403 自动刷新 + 前端立刻收 UI |

---

## 4. 性能审查

### 4.1 结构性开销（不是"感觉慢"，是可指认的重复计算）

| 位置 | 问题 | 量级 |
|---|---|---|
| `feed/index.vue:97-109` | 同一张卡里 `displayOf(item)` 调 **6 次**（avatarSrc×2、initial、name、isAnonymous×2） | 每次渲染每卡 6 次对象构造 |
| `feed/index.vue:151-166` | `coverUrlsOf(item)` 调 **5 次**（length×2、[0]、v-for 源、length 再取） | 每次渲染每卡 5 次数组构造 |
| `feed/index.vue:89` | `v-for="(item, index) in items"`，**无虚拟化**，页大小 10 且无上限（`load():1379`） | 翻 30 页 = 300 卡；单卡模板 40+ 节点（含条件分支）→ 过万节点 |
| `feed/index.vue:156` | 多图卡内嵌 `scroll-view` | 一屏 3 个多图卡 = 3 个横向滚动容器同时存在，手势竞争 |
| `feed/index.vue:152` | 图片 `mode="widthFix"` | 加载完成才定高 → 滚动中回流抖动，这是"卡一下"的典型来源 |
| `FeigeActionSheet.vue:8` | 12 项级联 50ms | 面板"开完"要 550ms+300ms 入场 |
| `FeigeBottomSheet.vue:96` | 关闭后等 200ms 才卸载 DOM | 连续处置时，上一层面板还在，下一层已在挂载 |
| 订单页 | `limit` 默认 10/20、无预取，滚到底才请求 | 每翻一页一次白等 |

> 以上是结构事实；**具体 FPS、setData 体积、内存峰值需真机 profile 实测**，本稿不虚构读数。

### 4.2 量化目标（验收即按这张表）

| 指标 | 目标 | 测量方式 |
|---|---|---|
| 长按 → 管理面板可见 | P95 ≤ 100ms | 真机 trace，`touchstart` 到首帧 |
| 面板首项可点 | ≤ 150ms | 同上（取消级联后应达标） |
| 处置动作"看得见反馈" | ≤ 120ms（乐观更新） | 点击到本地状态变化 |
| 处置服务端确认 | P95 ≤ 2s，超时给明确失败态 | 埋点 |
| 300 卡连续滚动 | 掉帧率 < 5%，JS 线程帧 ≤ 16.7ms | 微信开发者工具 Performance + 真机 |
| 单次 setData 负载 | ≤ 100KB | 开发者工具 setData 面板 |
| 热启动到可长按 | ≤ 800ms | 真机冷/热启动各 10 次取 P95 |
| 管理能力首取 | 与 `me()` **并行**，不叠加一个串行 RTT | 网络瀑布 |

### 4.3 手段与代价

| 手段 | 收益 | 代价/风险 |
|---|---|---|
| 卡片数据预计算（`cards` computed，按 id memo） | 消除每帧 11 次重复构造；代码改动集中在模板绑定 | 低；需保证点赞/计数变化时正确失效 |
| 虚拟列表（`scroll-view` + 估高 + 实测回填 + 上下缓冲） | 节点恒定在可见区，是"不卡"的唯一根治手段 | 中高；会动滚动位置恢复（`settleScrollRestore`）和"双击点赞"命中区，需回归 |
| 先做"渲染上限 + 预取"（过渡方案） | 不改滚动模型，30 分钟内见效 | 只是把墙推远，不根治 |
| 图片固定比例容器 + 首图优先 + `lazy-load` | 消除 `widthFix` 回流 | 低；需按比例裁切，视觉略变 |
| 面板去级联 + 180ms | 感知提速 3 倍 | 极低 |
| 乐观更新 + 撤销条 | 处置"即时生效" | 中；失败回滚要写对，否则出现"假成功" |
| 权限与身份并行预取 | 省一个 RTT | 低；需处理其中一个失败 |

---

## 5. 方案设计

### 5.1 权限内核（一次性换轨，所有页面受益）

**唯一事实来源**：`GET /api/v2/auth/permissions`。客户端只做"展示层过滤"，服务端仍是唯一裁决（契约原文就这么写）。

```ts
// services/api/abilities.ts（新增）
export type Ability =
  | 'forum.contents' | 'forum.reports' | 'users.read' | 'users.act'
  | 'trade.orders' | 'secondhand.review' | 'errand.orders' | 'errand.riders'

// pages/shared/admin-mode.ts（改造，不新建概念）
export const abilities = ref<Set<string>>(new Set())
export const adminModeEnabled = computed(() => abilities.value.size > 0)  // 只表示"有任一管理能力"
export function can(key: Ability): boolean { return abilities.value.has(key) }
```

**动作 → 权限键映射表**（与拦截器注册表逐条对齐，`AdminPermissionInterceptor.java:54-119`）：

| 管理动作 | 权限键 |
|---|---|
| 帖子折叠/删除/置顶/精选/恢复、评论删除、批量处置 | `forum.contents` |
| 举报队列 | `forum.reports` |
| 用户档案/时间线 | `users.read` |
| 禁言/封禁/解禁/揭示匿名 | `users.act` |
| 二手订单动作、审批创建/决策 | `trade.orders` |
| 二手商品审核/下架/评论 | `secondhand.review` |
| 跑腿订单列表/动作 | `errand.orders` |
| 骑手档案/停用 | `errand.riders` |

**缓存与失效**：
- 登录成功、`me()` 返回、切换租户、收到 403 → 刷新；
- 内存 + `Taro.setStorageSync` 缓存 60s，冷启动先用缓存渲染（避免白屏），后台静默校正；
- 403 的降级文案统一为"权限已变更，已为你刷新"，并立刻重拉，不再报"操作失败"。

**收益**：自定义角色即插即用；版主不再看到订单入口；财务运营能看到订单；不再有"点了必失败"的死路。

### 5.2 交互内核（长按是主入口，但不是唯一）

**手势模型**

```
普通用户：  点击卡片 → 详情；••• → 普通菜单（复制/收藏/不感兴趣/举报）
有权限用户：长按 220ms → 管理面板（震动 + 卡片轻微缩放）
            ••• → 普通菜单
            面板分组：[处置] 折叠/删除/置顶/精选  [用户] 禁言/封禁/查看档案  [更多] 多选
```

- 自定义 220ms 长按（不用原生 `longpress` 的 ~350ms）：`touchstart` 起计时，位移 > 8px 或 `touchend` 取消。收益是手感，代价是要自己处理滚动/点击冲突——**建议做，但作为独立可回退改动**。
- 管理面板**不级联**、180ms 一次到位、分组标题固定、危险项红字。
- 处置成功 → 底部撤销条 5s（删除/折叠/精选/置顶都可反向），而不是 toast。
- 多选：面板里点"多选"进入选择态（不劫持长按，避免误入），底部固定操作条，提交走 `batch-action`。

**理由快选**

底部 chips：`广告` `色情低俗` `辱骂攻击` `诈骗` `隐私泄露` `违规交易` `其他`。点即选，长按可加补充。落库 `标签：补充`。**不给默认值**。

**分级确认**

| 级别 | 动作 | 交互 |
|---|---|---|
| 一级（可逆） | 折叠/展开、置顶/取消、精选/取消、禁言 | 直接执行 + 撤销条 |
| 二级（重） | 删除帖子、删除评论、封禁、下架商品 | 二次确认 + 理由快选 |
| 三级（钱） | 退款、放款、强制完成/取消 | 四眼（§5.5），不可撤销 |

### 5.3 性能内核（分两步走，先止血再根治）

**Step 1（低风险，先落地）**
1. `cards` 预计算：`computed(() => items.map(toCard))`，模板只读 `card.xxx`，消灭 11 次/卡重复构造。
2. 图片：固定比例容器（按 4:5 / 1:1 两档）+ 首图 `priority` + 其余 `lazy-load`；去掉 `widthFix`。
3. 面板：去级联、180ms、关闭 120ms。
4. 预取：剩余 ≤ 5 条时拉下一页；首页 20 条（现状 10）。
5. 乐观更新：本地先改状态并落"待确认"队列，失败回滚 + 明确文案。

**Step 2（根治，需回归）**

虚拟列表：`scroll-view` + 估高（文本按行数估、图片按比例估）+ 渲染后 `createSelectorQuery` 回填真实高度 + 上下各 1 屏缓冲。风险点：
- 滚动位置恢复（`settleScrollRestore`）要改为"锚定 item id + 偏移"；
- 双击点赞（`onMediaTap` 的 280ms 判定）不能跨节点丢失；
- 卡片内 `scroll-view` 横向轮播与纵向虚拟滚动的手势冲突，需要回归。

> 若你更看重"这周就不卡"，Step 1 + "渲染上限 80 条（超出折叠为'继续加载'占位）"能立刻把最坏情况压住；Step 2 再排期。

### 5.4 队列形态：不做"管理员入口"，做"待办"

你的要求是"小程序上不需要管理员入口"。但订单/审核这类**没有对象可长按**的工作，光靠长按到不了。折中方案（推荐 A）：

| 方案 | 形态 | 评价 |
|---|---|---|
| **A（推荐）** | 通知中心里一条"管理待办"（权限驱动，有积压才出现，带数量）；点进去是分域 tab：待审内容/举报/二手待审/订单异常 | 符合"没入口"，又能在有活时找到活 |
| B | 我的页一行"待处理 N"，仅 N>0 显示 | 更像入口，但最省事 |
| C | 完全无入口，只能从内容/订单对象长按进入 | 订单类工作做不到（管理员自己的订单列表里没有别人的单） |

同时**撤掉三处常驻黄色横幅**（`feed:39`、`detail:38`、`profile:10`）——它们只是在告诉旁人"这人是管理员"，没有功能价值。

### 5.5 订单：把四眼闭环搬进小程序（零后端改动）

```
管理员 A 发现异常订单
   └─ 长按订单 / 详情页 → 选动作（退款/放款/完成/取消/关闭）
        └─ 若已有 APPROVED 审批单 → 直接用
        └─ 否则 → [发起审批]（POST /admin/approvals：action+targetType+targetId+amount+reason）
              └─ 管理员 B 在手机"审批待办"里看到 → [批准]/[驳回]
                    └─ A 的手机收到"已批准" → [执行]（POST /admin/orders 带 approvalId）
```

- 后端已保证：申请人不能自审、动作/目标/金额必须逐字一致、单次使用、并发 CAS（`ApprovalRequest.java:137-155`）。
- 需要至少 2 名持 `trade.orders` 的管理员。若只有你一个人，四眼永远走不通——这时才需要讨论"零金额动作免审批"（见决策 D3）。
- 建议按金额分级：`FORCE_REFUND` / `FORCE_RELEASE_ESCROW` 恒四眼；`CLOSE`（未收款）与 `FORCE_CANCEL`（未收款）可只要求理由。**这需要改 commerce 域的审批策略，属于后端改动**，不在"零改动"范围内。

### 5.6 指派骑手：两案

| | A. 定向邀约（推荐先做） | B. 管理员代派单 |
|---|---|---|
| 做法 | 新增 `errand_rider_invite(order_id, rider_id, expires_at, status)`；管理员把订单"推给"指定骑手，骑手端出现"指派给你"卡片；骑手仍走现有 `accept` | 新增 `adminAssign` 命令，代骑手执行 accept |
| 动状态机 | 否（只加可见性） | 是（要处理在线/资格/服务窗口/并发抢占） |
| 风险 | 低；最坏情况是没人接，订单回到公开池 | 高；指派后超时责任、资金归属、骑手拒单都要定义 |
| 工作量 | 后端 1 表 + 2 端点 + 通知 ≈ 2–3 人日 | 后端 5–8 人日 + 通知/审计/回归 |

**结论**：先做 A，"指派给哪个人"在体验上已经成立（他能看到并优先接），且不碰资金链路。B 作为后续可选。

### 5.7 商品排序：两案

| | A. 精选位（推荐） | B. 全量拖拽 |
|---|---|---|
| 做法 | `secondhand_pin_slot(position 1..N, listing_id, expires_at)`，N=8；主列表顶部固定渲染这 8 个；拖拽只改槽位顺序 | `secondhand_listing.rank` + 重排端点 + 列表排序键改 `(rank,id)` |
| 分页影响 | 无（精选位单独一段，主列表游标不变） | 大：重排会让在途游标错位，需要 `sort_version` 作废旧游标 |
| 工作量 | 后端 1 表 + 3 端点 ≈ 2 人日；前端拖拽 ≈ 1.5 人日 | 后端 4–6 人日；前端同 |
| 风险 | 低；且"顶部 8 个"本来也是运营最常用的手法 | 中高；数据量、并发改序、缓存都要重算 |

**结论**：先 A。你需要"挪、排序"的诉求，在顶部精选位上 100% 满足；全量重排等有明确运营场景再上。

---

## 6. 分期与工作量

| 期 | 内容 | 交付物 | 估算 |
|---|---|---|---|
| **P0** | §5.1 权限换轨（含撤入口/横幅、403 降级）；§5.2 管理面板独立 + 去级联 + 防连点 + 理由快选 + 撤销条；P0-2 反向动作；P0-4 匿名评论可删 | 纯前端 + 契约无改动 | 3–4 人日 |
| **P1** | §5.3 Step 1（卡片预计算/图片/预取/乐观更新）；§5.5 审批闭环（创建+决策 UI）；订单详情/分域/筛选；用户处置卡（档案+时间线+解禁）；二手商品审核/下架 | 前端为主，复用现有端点 | 4–6 人日 |
| **P2** | §5.3 Step 2 虚拟列表；多选批量；§5.6-A 定向邀约；§5.7-A 精选位；匿名评论 reveal | 含后端与迁移 | 8–12 人日 |
| **P3** | 全量拖拽排序；管理员代派单；零金额动作免四眼 | 需产品与风控确认 | 另议 |

**回归面**（每期必跑）：
`pnpm type-check`、`pnpm test`、`node scripts/v2/check-contract-sync.mjs`（若动契约）、i18n 四语言同步（`scripts/v2/i18n-check.cjs`）、小程序真机冒烟（长按/滚动/返回手势）。

---

## 7. 验收标准（可判定）

1. **权限**：用后台建一个只有 `forum.contents` 的自定义角色账号登录，小程序长按帖子能处置、且看不到订单入口；用 `FINANCE_OPERATOR` 登录，能看到订单队列、看不到帖子处置。两条都过才算换轨成功。
2. **可逆**：折叠后 5s 内可撤销且列表恢复；置顶可取消；删除有二次确认；每类处置的审计理由互不相同。
3. **订单**：A 发起、B 批准、A 执行，全流程在手机上完成，审计里能看到申请人/批准人/执行人三条记录，且 A 无法自批（服务端拒绝）。
4. **性能**：300 卡滚动掉帧率 < 5%；长按面板 P95 ≤ 100ms；单次 setData ≤ 100KB（真机实测记录入 `audit-evidence/`）。
5. **无入口**：默认登录态下，三处黄色横幅消失；非管理员看不到任何管理 UI；管理员在无积压时也看不到"待办"。

---

## 8. 需要你拍板的 4 个决策

| # | 决策 | 选项 | 我的建议 |
|---|---|---|---|
| D1 | 本轮做到哪 | A. P0+P1 前端闭环（不动后端）／B. 再加 P2（含迁移）／C. 只留审查，不改代码 | **A**：先把"权限对了、可撤销、不卡"做实，P2 单独立项 |
| D2 | 商品排序 | A. 精选位 8 槽（可拖拽）／B. 全量拖拽排序／C. 暂不做 | **A**：满足"我能挪"，且不破坏分页 |
| D3 | 订单四眼 | A. 保留四眼 + 手机端审批闭环／B. 零金额动作免审批（改域策略）／C. 维持现状 | **A**：后端已完备，风险最低；B 等你确认只有一名管理员时再谈 |
| D4 | 管理入口形态 | A. 通知待办（有积压才出现）／B. 我的页待办行／C. 完全无入口 | **A**：最接近"不要入口"，又不会让订单类工作变成死路 |

---

## 附录 A　证据索引

| 结论 | 位置 |
|---|---|
| 角色白名单 | `apps/mini-program/src/v2/pages/shared/admin-mode.ts:27-32,58-60` |
| 我的页固定入口 / 三处横幅 | `pages/profile/index.vue:132,10`；`pages/feed/index.vue:39`；`pages/content-detail/index.vue:38` |
| 12 项混排菜单 / 恒 TOP 恒 FEATURED | `pages/feed/index.vue:503-532,885-926` |
| 折叠无回显、删除本地移除 | `pages/feed/index.vue:885-900` |
| 匿名评论整组排除 | `pages/content-detail/index.vue:2456-2463` |
| 固定理由 | `services/api/admin.ts`（`adminHideContent/adminDeleteContent/adminMuteUser/adminBanUser/adminDeleteComment`） |
| 订单 5 动作 + approvalId 必填 + 只能读审批单 | `pages-trade/admin-orders/index.vue:177-181,251,410` |
| 权限目录与内置键 | `server-v2/feige-identity/.../AdminPermissionCatalog.java:188-232` |
| 路径 → 权限键注册表 | `server-v2/feige-web/.../AdminPermissionInterceptor.java:54-119` |
| `/auth/permissions` | `server-v2/feige-web/.../V2AccountRecoveryController.java:103`；`packages/api-contract/openapi.yaml:502-519` |
| 四眼闭环 | `V2AdminApprovalController.java:68,93`；`ApprovalRequest.java:137-155` |
| 内容 10 动作 / 批量 | `V2AdminModerationController.java:291-356,755` |
| 订单详情 / 会话 | `V2AdminOrderController.java:304,336` |
| 二手审核 / 下架（单向） | `V2AdminSecondhandReviewController.java:62,85,113` |
| 无 rank 列 | `V1__v2_baseline.sql:342` 起；`JooqSecondhandListingRepository.java:310-364` |
| 无指派骑手 | `grep assignRider|reassign|redispatch` 全库 0 命中；`ErrandApplicationService.java:541` |
| 测试基线 | 2026-11-07 18:13 实跑 2 文件 16 用例通过 |
