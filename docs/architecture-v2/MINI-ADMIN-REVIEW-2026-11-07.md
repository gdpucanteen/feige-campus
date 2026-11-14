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

**Step 1（已落地，2026-11-07）**
1. `cards` 预计算 → 落地为 `cardViews` computed + `cardOf(item)`（每卡一次）。
2. 图片：单图固定 4:3 容器 + `aspectFill`，去掉 `widthFix`；多图 `lazy-load` 保留。
3. 面板去级联：`FeigeActionSheet` `stagger` + 关闭动画。
4. 预取：落地为 `schedulePrefetch()`（离底一屏预取，水位按实测页高算）。
5. 额外落地：分批渲染（`RENDER_CHUNK=60`）；防回退护栏 `index-perf.spec.ts`（8 用例）。

> 量化目标（掉帧率、长按延迟、setData 体积、冷启动）**仍是目标值**，本轮没有任何一项做过真机实测。采集方法、判定阈值与记录表见 `MINI-ADMIN-PERF-VERIFY-CHECKLIST.md`。

**Step 2（已于 2026-11-08 落地：不换滚动容器的"等高占位回收"）**

原计划是 A/B 二选一（A 换 `scroll-view` 绝对定位、B 回收后 `pageScrollTo` 补偿）。**实际执行的是第三方案，它同时消掉了 B 的唯一硬伤**：

| 项 | 内容 |
|---|---|
| 做法 | 窗口起点 `renderStart` + 顶部占位 `spacerTop`：回收掉顶部一批时，把这批卡片的**实测高度和**写成一条空盒，页面总高度与下方每张卡的 y 坐标都不变 |
| 为什么不跳 | **不需要滚动补偿**。B 的跳动源于"删内容 → 再用异步 `pageScrollTo` 追回位置"，本方案让内容量守恒，位置天然不动 |
| 回收三道闸 | ① 窗口 ≥ 120 张；② 顶部那批已**完全**滑出视口（按实测高度判，不凭 `scrollTop` 猜）；③ 量到的矩形条数必须等于窗口条数（量不到就放弃回收） |
| 两个必要细节 | 实测是"全窗口矩形查询"，**500ms 节流**，否则测量自己成为卡顿源；上滑到"占位上方一屏半"就把占位还原成真实卡片，避免撞见空白 |
| 与还位置的关系 | `applyRememberedScroll` 必须先清 `renderStart/spacerTop` 再 `pageScrollTo`，否则目标位置整体下移一段（偏差恰好等于占位高度） |
| 样式坑 | `.v2-feed__list` 是 flex 列，占位盒必须 `flex: none`，否则高度被 shrink 压掉＝页面变短＝下方卡片上移 |
| 首帖判定坑 | 卡片的"首帖无分隔线"必须按**全局下标**（`renderStart + index === 0`）判；只判 `index === 0` 会让回收后窗口的第一张卡误丢分隔线，列表中间突然断一条线 |
| 仍未做 | 底部未放行条目的占位（估高一旦偏大就会把列表尾部拉到视线外，收益小于风险） |

**结论**：A 不再需要拍板。原 B 的"跳动"风险已被绕开，DOM 与滚动条数解耦的收益也拿到了，只是没有做到"DOM 恒定一屏"这一档。

> **真机未验**：回收依赖 `createSelectorQuery` 实测高度，单测环境量不到，代码走"量不到就不回收"的降级分支。验收步骤与判定阈值见 `MINI-ADMIN-PERF-VERIFY-CHECKLIST.md` A 组。

### 5.4 队列形态：不做"管理员入口"，做"待办"

你的要求是"小程序上不需要管理员入口"。但订单/审核这类**没有对象可长按**的工作，光靠长按到不了。折中方案（推荐 A）：

| 方案 | 形态 | 评价 |
|---|---|---|
| **A（推荐）** | 通知中心里一条"管理待办"（权限驱动，有积压才出现，带数量）；点进去是分域 tab：待审内容/举报/二手待审/订单异常 | 符合"没入口"，又能在有活时找到活 |
| B | 我的页一行"待处理 N"，仅 N>0 显示 | 更像入口，但最省事 |
| C | 完全无入口，只能从内容/订单对象长按进入 | 订单类工作做不到（管理员自己的订单列表里没有别人的单） |

同时**撤掉三处常驻黄色横幅**（`feed:39`、`detail:38`、`profile:10`）——它们只是在告诉旁人"这人是管理员"，没有功能价值。

### 5.5 订单：日常走业务审批，只有"强制动钱"才四眼

**先纠正一个关键分层**（2026-11-07 复查结论）：小程序里现在的 5 个动作全是 `FORCE_*`（管理员单方面强制干预），所以全要审批单。但真实日常是两类完全不同的动作：

| 场景 | 真实动作 | 现有后端路径 | 是否需要四眼 |
|---|---|---|---|
| 买家在小程序申请退款，管理员看详情后同意 | 卖家侧的"退款审核"由管理员代为执行 | `POST /secondhand/orders/{id}/refund/approve`；领域 `authorizePartyOrAdmin(actor, sellerId, "退款审核")`（`SecondhandOrder.java:606-610`），金额/工单号取订单聚合 | **不需要**。用户的申请本身就是第一道确认，管理员是第二道 |
| 用户打电话要求取消订单、原路退回 | 代买家取消 → 触发退款 | `POST /secondhand/orders/{id}/cancel`；`authorizePartyOrAdmin(actor, buyerId, "取消订单")`（`SecondhandOrder.java:719-723`） | **不需要** |
| 平台主动退款（没有用户申请） | 强制退款 | `POST /admin/orders` `FORCE_REFUND` | 需要（防单人挪钱） |
| 平台强制放款/强制完成 | 强制结算 | `FORCE_RELEASE_ESCROW` / `FORCE_COMPLETE` | 需要 |

**结论**：日常处置（同意退款、代客取消）用**现有 C 端端点 + 管理员身份**即可，一键完成、原路退回，零后端改动。原来的四眼只保护"没有用户申请、平台自己动钱"的场景，这部分留在 PC 或在小程序里标成"强制干预（需审批）"，不与日常按钮混排。

**小程序要做的是**：

```
订单详情（点行进入）
   ├─ 状态区：买家/卖家/金额/当前状态/退款申请金额（来自订单聚合）
   ├─ 证据区：聊天记录（GET /admin/orders/{id}/conversation）、时间线
   └─ 动作区（按状态 + 权限动态出现）
        ├─ 待退款申请 → [同意退款]（一键，可填说明）
        ├─ 未付款 → [取消订单]
        ├─ 已付款未发货 → [取消并退款]
        └─ 需要强制干预 → 折叠在"更多"里，标注"需第二人审批"
```

**留存与追溯**：这两个动作走的是业务路径，服务端照常落 `operation_audit` 与订单时间线；管理员代操作的身份会体现在监督者字段里，事后可查"是谁代卖的同意"。

> 若你坚持"连强制退款也要一键"，那是改 commerce 域审批策略（`ADMIN_ACTION_REQUIRES_APPROVAL`），属于资金风控口径变更，需要单独确认，不在本轮默认范围内。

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
| **P1** | §5.3 Step 1（卡片预计算/图片/预取/乐观更新）；§5.5 日常退款/取消（一键）+ 订单详情；订单分域/筛选；用户处置卡（档案+时间线+解禁）；二手商品审核/下架 | 前端为主，复用现有端点 | 5–7 人日 |
| **P2** | §5.3 Step 2 虚拟列表；多选批量；§5.7-B **全量拖拽排序**（rank 列 + 重排端点 + sort_version）；§5.6-A 定向邀约；匿名评论 reveal | 含后端与迁移 | 14–20 人日 |
| **P3** | 管理员代派单（B 案）；强制动作免四眼（改资金风控口径） | 需产品与风控确认 | 另议 |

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

## 8. 已拍板（2026-11-07）

| # | 决策 | 你的选择 | 落地口径 |
|---|---|---|---|
| D1 | 本轮做到哪 | **P0+P1+P2** | 按 §6 分期推进，P0 先交付并回归，P2 含迁移 |
| D2 | 商品排序 | **全量拖拽排序（B 案）** | `rank` 列 + 重排端点 + `sort_version`；拖拽只在"编辑模式"下生效，保存走批量 PUT，提交后作废旧游标 |
| D3 | 订单四眼 | **改成你描述的业务口径** | 日常"同意退款 / 代客取消"走现有业务端点，一键、无需第二人；`FORCE_*` 强制动钱仍四眼，收进"更多 · 需审批" |
| D4 | 管理入口形态 | **通知待办** | 通知中心"管理待办"，权限驱动、有积压才出现；撤掉我的页固定行与三处横幅 |

**关于 D3 的说明**：四眼不是"多一道手续"，它只保护"没有用户申请、平台自己动钱"的场景。你描述的两种日常场景，用户的申请/来电就是第一道确认，管理员点"同意"就是第二道——这已经是四眼，只是第二眼是你本人。所以不需要额外审批单，代码里也是这么分的。

---

## 9. 开工顺序（本轮实际执行）

1. 权限内核：`abilities` 模块 → `admin-mode` 改为能力驱动 → 三处页面 gate 换轨。
2. 撤固定入口与横幅，加入"管理待办"入口。
3. 管理面板：长按直出、去级联、防连点、理由快选、撤销条、反向动作。
4. 匿名评论可删（拆开排除条件）。
5. 回归：`pnpm type-check`、`pnpm test`、i18n 四语言、docs 索引。

---

## 10. 实施进展（滚动更新）

### P0（已落地，工具链路全绿）

| 项 | 落点 |
|---|---|
| 能力内核（`/auth/permissions` 为唯一事实源，60s TTL，失败即清空） | `pages/shared/abilities.ts` + `abilities.spec.ts`（10 用例） |
| 角色白名单彻底移除 | `pages/shared/admin-mode.ts` 改写为兼容层 |
| 三处 gate 换轨（我的页 / 订单页 / 信息流 / 详情） | `profile`、`pages-trade/admin-orders`、`feed`、`content-detail` |
| 撤固定入口与三处横幅，改通知待办 | `NotificationsPanel.vue` `&__work*` |
| 长按直出、零级联 | `FeigeActionSheet.vue` `stagger`（面板最坏 300ms → 0 级联） |
| 处置理由逐次传入、绝不送空串 | `services/api/admin.ts` `normalizeReason` + `ADMIN_REASON_FALLBACK` |
| 撤销条（折叠/置顶/加精/删除可回滚） | `feed`、`content-detail` 的 `undoState` |
| 匿名评论可删（删评论与禁言拆开判） | `content-detail` 评论菜单两段式 |

### P1（本轮已落地 3 项）

| 项 | 落点 | 用例 |
|---|---|---|
| 订单详情抽屉 + 日常一键动作 | `pages-trade/admin-orders/index.vue`（`openDaily/loadDaily/runDailyAction`） | `index.spec.ts` 13 用例（+4） |
| 日常动作按**详情聚合状态**决定（不按列表行猜） | 同上 `dailyActions` computed | 同上 |
| 账号档案抽屉（解禁 / 解除禁言，补上全库缺失的反向出口） | `content-detail/index.vue` + `services/api/admin.ts`（`adminGetUserDetail/adminUnmuteUser`） | `content-detail/index.spec.ts` 127（+3）、`admin.spec.ts` 12（+3） |

**P1 已随 P2-1 一并落地（不再是缺口）**：图片固定比例、卡片视图模型、列表预取三项都在 P2-1 那一轮做完，见下表。

### P2 落地汇总（截至 2026-11-07 晚）

| 项 | 落点 | 状态 |
|---|---|---|
| 批量多选处置 | `feed/index.vue`（`enterBatchMode/onBatchPick`）+ `adminBatchContentAction` | 已落地，`index-admin.spec.ts` 8 用例 |
| 二手商品全量拖拽排序 | 迁移 `V153` + `rank` 列 + `POST /admin/secondhand/listings/order` + `pages-trade/admin-listings` | 已落地（端到端），`index.spec.ts` 5 用例 + 后端 `BUILD SUCCESS` |
| 信息流性能 · 封面定高 `aspectFill` | `feed/index.vue` `.v2-feed__post-cover-wrap` | 已落地（消除每图落地重排） |
| 信息流性能 · 预取水位 | `schedulePrefetch()` + `usePageScroll` | 已落地（离底一屏预取；量不到则退回触底加载） |
| 信息流性能 · 卡片视图模型 | `cardViews` computed + `cardOf(item)` | 已落地：覆盖 `display/covers/body/badge/partyWhen/partyFull/repostLabel/liked/reposted/repostCount` 十项；原先每次渲染要调 `displayOf`×6、`coverUrlsOf`×5、`bodyOf`、`pinnedBadgeOf`、`partyWhenOf`、`repostQuoteAuthorLabel`、`likedOf`×3、`repostedOf`、`repostCountOf` |
| 信息流性能 · 分批渲染 | `RENDER_CHUNK=60` + `renderLimit` + `maybeInflate()` | 已落地（首帧/回填不再整列表挂出） |
| 信息流性能 · 每页 20 条 | `FEED_PAGE_SIZE = 20`（原 10） | 已落地：翻页往返次数砍半。与 `RENDER_CHUNK` 是两个独立旋钮（一个是"一次要多少条数据"，一个是"一次挂多少张上屏"），首帧并未变重 |
| 内容详情 · 评论区分批渲染 | `COMMENT_CHUNK = 30` + `renderedComments` | 已落地：评论区可攒到几百层（每层带回复/媒体/行内动作），一次全挂就是成百上千节点。现在只挂前 30 层，触底放行一批（放完才走服务端翻页）；**楼层锚点跳转前先把窗口推到目标层**，否则 `#c-<id>` 找不到节点、定位静默失效；翻页后把新页整页放行，避免"点了加载更多没反应"。护栏 `index-perf.spec.ts` 4 用例 |
| 信息流 · 顶部回收（等高占位，不跳位置） | `renderStart` + `spacerTop` + `pages/shared/list-window.ts` 的 `decideRecycle` | 已落地：窗口满两批后，把已完全滑出视口的那一批换成一条**实测等高**占位盒，再从 `renderStart` 往后渲染窗口。页面总高度与下方卡片 y 坐标都不变，所以**不需要滚动补偿**（补偿会跳，跳动正落在管理员找帖那一下，跳一下就可能长按错行）。判定（窗口≥两批 / 量到条数与窗口一致 / 本批高度>0 / `scrollTop` 越过"占位+本批高度"）已抽成**纯函数** `decideRecycle`，页面只做测量与记账；500ms 节流；往回滚到"占位上方一屏半"就还原成真实卡片。还位置前必须清占位（否则目标位置整体下移一段）。护栏：内核 7 条单测 + `index-perf.spec.ts` 8 用例 |
| 顶部回收判定内核（共享） | `pages/shared/list-window.ts` + `list-window.spec.ts`（7 用例） | 已落地：把"最容易算错"的判定抽成不碰 Taro/DOM/ref 的纯函数，两个长列表共用。7 条单测钉住：不足两批不收、条数不齐不收、全 0 高度不收、差 1px 未完全滑出不收、刚好越过返回实测高度和、**连续回收门槛必须算累计占位**（`spacerTop=6000` 时 `scrollTop=6100` 不收、`12000` 才收）、高矮不一时按实测累加不用平均 |
| 管理订单页 · 分批渲染 + 顶部回收 | `ORDER_CHUNK = 30` + `renderedOrders` + `orderStart/orderSpacerTop` | 已落地：订单列表靠"加载更多"能攒到几百条，每条还带金额/状态徽标/操作按钮。分批：只挂前 30 条，触底两段式（先放完渲染窗口再翻页），翻页后整页放行。回收：与信息流同一套（共用 `decideRecycle`），把滑出视口的一批换成等高占位盒，不做滚动补偿；首屏加载清零起点与占位；滚动钩子用运行时空值判断注册（mock 缺 `usePageScroll` 不能炸 setup）。护栏 `pages-trade/admin-orders/index-perf.spec.ts` 9 用例（分批 3 + 回收 6） |
| 未做分批/回收的两个列表（判定：不做） | `pages-trade/admin-listings`、`pages/shared/NotificationsPanel` | 商品排序页必须**全量在手**做拖拽下标切分（分批会让落点算错），且行是 132rpx 定高、内容极薄，成本本来低；通知面板是"当前可见待办"，本就有条数收敛。两处都不加窗口，理由记在此处，避免以后被当成漏做 |
| 信息流性能 · 防回退护栏 | `pages/feed/index-perf.spec.ts`（8 用例，读页面源码断言写法） | 已落地：钉住 aspectFill/定高框、`cardOf` 十字段取值、`renderedItems`、单一 `usePageScroll`、每页 20 条、还位置先放行、回收只靠占位不靠补偿 |
| 评论级匿名追溯 | `adminListContentComments` + 评论菜单 `admin-reveal-comment-author` | 已落地（复用账号档案抽屉），2 用例 |
| 跑腿定向邀约 | 迁移 `V175`（邀约表）+ `V176`（通知渠道配置）+ 4 条路由 + `errand.riderInvited` 事件触达（站内 + WS + 微信）+ 后台抽屉「邀约骑手」（小程序 + PC 双端，有效期 6 档自选）+ 骑手待办页 `pages-trade/rider-invites` | **已落地（2026-11-11，口径：邀约 ≠ 指派）**：只写"我请了他"，接单仍走原有 `POST /errand/orders/{id}/accept`（定位同意 + 资质 + 配额 + CAS 一个不少）；过期不落库、读时推导；后台每次发起写 `ERRAND_RIDER_INVITE` 审计（不动钱、不改订单，故不守四眼）。邀约落库后发 `errand.riderInvited` 事件，由 `TradeOrderNotificationHandler` 落通知事实并扇出 WS/微信（同一单同一骑手只提醒一次，失败不回滚邀约；`V176` 种好渠道配置行，模板 ID 待运维填）。设计全文见 [ERRAND-RIDER-INVITE-2026-11-11.md](./ERRAND-RIDER-INVITE-2026-11-11.md)。
| 真正的虚拟列表（视口外回收） | `feed` 已用"等高占位"实现顶部回收（见上）；尚未做的是**底部未放行条目的占位**，仍按 `RENDER_CHUNK` 一批批放行 | 部分落地：无跳动的回收已生效，DOM 上限不再随滚动条数无限增长；差的是"底部也占位"这一步，收益小于风险（底部占位一旦估高就会把列表尾部拉到视线外） |

### 验证基线（2026-11-11 复核，含订单页顶部回收 + 定向邀约 + 字号/键位修复）
- 小程序：**2181 用例全过**（2026-11-11 复跑，并行会话新增 10 条后仍全绿）；`vue-tsc` 0 error。此前并行的 lowcode 字号红（`LowcodeSettings{Account,Appearance,Consent,Notification}.vue` 的 `34rpx / 30rpx`）已改为随 `--feige-font-scale` 缩放，a11y 用例转绿。
- `i18n-check`：`mini` **3145 × 4 对齐**、`admin` 四语全量对齐（ja-JP 那 22 处 `payoutHold*` 键位漂移已从 `agreements` 归位到 `accessPolicy`）。
- `check-docs-index`：139 份通过。`check-v2-migrations`：工作树 V1..V177 连续、回滚一对一（本任务用 V175/V176，V177 属并行批次）；链上 HEAD V1..V152（并行批次已推进）。`check-contract-sync`、`check-schema-catalog`：通过。
- PC 后台：`apps/admin` 全量 **1453 条，1450 过 / 3 红**（2026-11-11 复跑）；`vue-tsc` 0 error。3 条红全在 `views/page-editor-v3`（`registry-descs.spec.ts` 2 条 + `panel.spec.ts` 1 条），失败原因是**并行会话正在给低代码注册表加 `admin.v2.propFieldDescs.*` 描述键而语言包还没补齐**（`propFieldDescs` 在 `admin.json` 里尚不存在），不在本任务范围。
- 本任务迁移 `V153__secondhand_listing_rank.sql` 在并行批次合并后**仍在链上且无撞号**（V154 起为他人新增）；`V175__errand_rider_invite.sql` 为本轮新增，未与任何并行迁移撞号。

### 2026-11-11 事实核对（避免把别人的状态算成我的）
- 跑腿域**仍在并行作业**（`errand-order` / `errand-publish` / `rider-earnings` / `ErrandApplicationService` 等在改）。**定向邀约已开工并落地**（V175，见上表），落点刻意与并行批次的文件错开：新表 + 新控制器 + 新页面，不修改 `ErrandOrder` / `accept` 状态机；唯一碰到的共用点是 `admin-orders` 详情抽屉与 `admin.ts`，两边都是本任务的落点。
- 全仓未提交文件 1044 个（多域 WIP），**不能**据此判断"别人做完了"；唯一判据是跑腿域相关文件是否清零。
- 并行批次提交 `e540f75e8` 已把本任务的 `admin-listings` / `abilities` / `feed` 等落点带上链；`content-detail/index.vue` 仍是本任务未提交的在途改动。

### 明确未验证（不得当作已验证）

1. **性能量化目标全部未真机采样**：掉帧率 <5%、长按→面板 P95 ≤100ms、单次 setData ≤100KB、冷启动 ≤800ms。当前只有结构性证据（消除重排、降低分配次数、限制首帧节点数）。
2. **预取水位 / 分批放行无端上实测**：两者都依赖 `createSelectorQuery` 实测高度，单测环境量不到（代码刻意降级为"不预取 / 按到底处理"），需真机验证水位是否过早或过晚。
3. **虚拟列表只做了一半**：`feed` 与管理订单页已做**顶部回收**（滑出视口的一批换成等高占位盒，无滚动补偿），DOM 不再随滚动条数无限增长；**底部未放行条目的占位仍未做**，底部仍按批次一批批挂上屏（底部占位一旦估高就会把列表尾部拉到视线外，收益小于风险）。
4. **订单页顶部回收同样未真机验证**：与信息流同一套实测逻辑，单测环境量不到卡片高度，代码走"量不到就不回收"的降级分支；真机要确认的首屏是否回收、连续回收是否收早。

### P1 尚未落地：无（原缺口已随 P2-1 合并完成）


### P2（本轮已落地 1 项）

| 项 | 落点 | 用例 |
|---|---|---|
| 批量多选处置（`POST /admin/content/batch-action`，1~100 条，失败收进 `failedIds` 不回滚） | `pages/feed/index.vue`（`selectMode/selectedIds/onBatchPick`）+ `services/api/admin.ts`（`adminBatchContentAction`） | `pages/feed/index-admin.spec.ts` 8 用例（+3）、`admin.spec.ts` 12（+1） |

批量入口仍在长按菜单里（「批量选择」），信息流顶部不放常驻管理按钮；多选态下点卡片=切换选中、长按=切换选中，不跳详情。

**P2 未落地（均含后端/迁移，需各自一轮完整闭环）**：
1. **虚拟列表**（与 P1 剩余三项合并）：信息流改 `scroll-view` + 测高回收，需重排页面滚动骨架与滚动位置记忆。
2. **二手商品全量拖拽排序**（`secondhand_listing.rank` 列 + 重排端点 + `(rank,id)` 排序分支 + 契约与测试）：
   后端与前端均已落地，见下表；尚未真机实测拖拽手感与 300 条列表性能。

| 层 | 落点 |
|---|---|
| 迁移 | `V153__secondhand_listing_rank.sql`（`rank INT NULL` + `idx_listing_rank(tenant_id, rank)`）/ 回滚 `U153` |
| 排序口径 | `SecondhandListingRepository.Sort` 新增 `CURATED`；`JooqSecondhandListingRepository.compositeScan` 以 `COALESCE(rank, Integer.MAX_VALUE)` 升序 + id 升序，复用既有双键游标（NULL 不排到最前） |
| 读路径 | `GET /api/v2/secondhand/listings?sort=CURATED`（`V2ListingController.Sort` 同步扩枚举） |
| 写路径 | `SecondhandListingReviewApplicationService.promoteOrder`（1~200 条闸）+ `SecondhandListingRepository.writeCuratedRank`（事务内按步长 10 落位，只写本租户 ON_SALE 未软删行） |
| 端点 | `POST /api/v2/admin/secondhand/listings/order`（`adminReorderSecondhandListings`，理由 4~200 字进审计，返回 `requested/applied`） |
| 权限 | 命中既有路径规则 `/api/v2/admin/secondhand/listings**` → `secondhand.review`，未新增权限键 |
| 小程序 UI | `pages-trade/admin-listings`（长按进排序模式、定高行拖拽、保存整批提交）；入口在管理员订单页顶栏「商品排序」（`can('secondhand.review')` 才出现） |
| 用例 | `admin-listings/index.spec.ts` 5 用例（进排序/换位不发请求/整批提交/部分落位/取消不丢状态） |

**为什么拖拽用定高行**：拖拽位移要按行高切分下标，变高卡片每帧 measure 必然掉帧；排序模式把卡片压成"缩略图+标题+价格"的 132rpx 定高行，位移计算是纯算术（`ROW_RPX` 与样式同值，改一处必须同时改两处）。

3. **信息流滚动骨架（P2-1 第一部分已落地）**：

| 改动 | 落点 | 为什么 |
|---|---|---|
| 单图封面固定 4:3 + `aspectFill` | `pages/feed/index.vue` `.v2-feed__post-cover-wrap` | 原先 `widthFix` 要等图片解码完才知道高度，每张图落地都重排一次；定高后卡片高度渲染前确定，滚动不再为图片重排 |
| 预取水位 | `schedulePrefetch()` + `usePageScroll` | 从"触底才拉"改成"离底一屏就拉"，把下一页请求藏进滚动里；水位按列表实测高度算，量不到就退回触底加载 |
| 列表容器 id | `#feed-list` | 预取水位测量的锚点 |
| 卡片视图模型 `cardOf(item)` | `cardViews` computed（按 `item.id` 缓存，10 个字段） | 模板里 `displayOf` 每卡调 6 次、`coverUrlsOf` 调 5 次（多图那支还带 `v-for`）、`bodyOf`/`pinnedBadgeOf`/`partyWhenOf`/`repostQuoteAuthorLabel`/`likedOf`×3/`repostedOf`/`repostCountOf` 各若干次，每次调用都要新建对象/数组或做字符串处理；落成每卡算一次后，点赞/面板开合/多选勾选这类渲染直接命中缓存 |
| 分批渲染 `RENDER_CHUNK=60` | `renderLimit` + `renderedItems` + `maybeInflate()` | items 可攒到几百条（翻十几页 + 切 Tab 回填），一次全挂就是上千节点 + 一次上千节点 diff；首帧只挂 60，滚到渲染区尾部再放行下一批，未渲染条目仍在 `items` 里（翻页/去重/撤销口径不变） |

**分批渲染的已知代价（诚实记账）**：
1. **顶部已回收，但底部不占位**：滚过去的卡片换成等高空白（见 §5.3 Step 2），所以 DOM 不再随条数无限增长；但"还没放行"的尾部条目不做占位，靠一批批放行（每批 60）。也就是说它**不是**"DOM 恒定一屏"的完整虚拟列表。
2. **与"返回原位置"冲突时以正确性优先**：`applyRememberedScroll` 要还到深处时先把 `renderLimit` 放到 `items.length` 并清掉占位（否则页高不够或坐标整体下移，`pageScrollTo` 会还错位置）。这一次渲染的代价与改动前相同（改动前本来就全渲染），属"没有新增开销"，但也意味着**返回旧位置的那一屏不享受分批收益**。
3. **占位依赖实测**：量不到卡片高度（H5 骨架期、部分基础库）时回收自动停用，退回"只分批不回收"，属预期降级。

**仍未做的最后一档**：底部占位（要求能估准入屏高度）。估高偏小会露出空白、偏大会把列表尾部拉出视线，收益小于风险，故不做；需要时再单独立项。
**预取水位未单测**：它依赖端上 `createSelectorQuery` 实测高度，单测环境量不到（代码里刻意降级为"不预取"），需真机验证。
**性能量化目标仍未实测**：掉帧率、面板 P95、单次 setData 体积都要真机/开发者工具采样，当前只有"结构性优化已落地"这一层证据。

4. **跑腿定向邀约（2026-11-11 已落地，V175）**：新表 `errand_rider_invite`，状态只有 `PENDING/DECLINED` 两个落库值——`EXPIRED` 不落库、由读时的 `expires_at` 比较推导（避免定时任务漏跑出现"过期了还显示待处理"）。**口径定为"邀约 ≠ 指派"**：后台只写"我请了他"，`riderId/ACCEPTED` 仍只能由骑手本人的 `accept` 动作写入（定位同意/资质/配额/CAS 一个不少）。端点 4 条（后台邀约/查询、骑手收件箱/拒绝），小程序后台抽屉 + 骑手待办页 + "我的"页入口。未做：邀约推送（拉取式待办）、管理后台 PC 端入口、真机全链路实测。设计全文 [ERRAND-RIDER-INVITE-2026-11-11.md](./ERRAND-RIDER-INVITE-2026-11-11.md)。
5. **评论级匿名追溯（P2-5 已落地）**：核实结论与审查时的假设不同——**服务端早就有了**：治理视角评论列表 `GET /api/v2/admin/content/{contentId}/comments`（`adminListContentComments`）本就"不过滤状态、作者给真实账号 ID + 匿名标志"。所以不需要新增端点，缺的只是小程序里的入口。本轮做的是**入口**：`adminListContentComments(contentId, {limit})` + 评论长按菜单 `admin-reveal-comment-author`（仅 `users.read` + 匿名 + 非本人）→ 命中后复用已有的账号档案抽屉。口径是"先看是谁，再决定处置"，**不拿别名去猜账号**；治理列表按内容分页、没有"按评论 ID 取单条"，故只扫第一页（50 条），翻不到的深楼层如实提示"这一页里没有该评论"。用例 2 条（命中打开档案 / 未命中只提示不猜）。

**跑腿管理员一键取消/完成的最终裁定（本轮已核到源码，不再是"未证实"）**：`ErrandSettlementService.cancelInTx` → `supervisionFor(actor, reason, approvalRef)`；`ErrandServiceSupport.supervisionFor` 对 `actor.role().administrative()` 一律走 `requireApproval(approvalRef)`，且跑腿取消在 `abortsIntoRefund()` 时投递退款命令。结论：**管理员侧代取消/代完成必须携带审批单（四眼），不能做成一键**。小程序订单抽屉对跑腿保持只读是正确口径，不是缺陷。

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
