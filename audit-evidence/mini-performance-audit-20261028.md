# 小程序 V2 性能与高并发审查报告

- 日期：2026-10-28
- 范围：`apps/mini-program/src/v2/`（Taro 4.3 / Vue 3）
- 审查人：前端专项（子代理）
- 边界：不碰 server-v2/、apps/admin/；本报告全部结论基于代码静态走读 + 本地单测，**真机/弱网压测未执行**。

---

## 0. 基线结论（先看这里）

| 维度 | 现状评级 | 说明 |
|---|---|---|
| 网络层（client.ts） | 良好 | GET 5s 内存缓存 + 同键单飞去重 + 幂等键 + 指数退避重试已内置 |
| 首屏并行度 | 中等偏上 | feed/详情/跑腿页已并行；**聊天页与二手详情页各有 1 处真实串行链，本轮已修** |
| 长列表虚拟化 | 缺口 | 无虚拟化，无限滚动 DOM 随页数单调增长；本轮**未动**（需引入虚拟列表组件，见 §6） |
| 图片策略 | 受后端约束 | 预签名直链、无 CDN 裁剪参数、`lazy-load` 已普遍使用；客户端无可调空间 |
| 包体积 | 已触顶后收敛 | 主包曾 2177KB 超 2048B 限（2026-10-09 记录），lowcode 主包滞留为已知权衡 |
| 高并发 | 单用户会话视角 | 客户端无并发上限问题；并发拉取媒体已限流（batch 端点 + 并发 6 兜底） |

**本轮已实施 2 处首屏串行链并行化（契约零变更、零行为变更）**，详见 §4。

---

## 1. 首屏耗时：接口串行链审查

### 1.1 feed（`pages/feed/index.vue`）— 健康

- `onMounted`：`load()` + `loadReactionKindSettings()` + `me()` + `alertAccountRestrictionOnEnter()` **并行首发**，无串行等待。
- `useDidShow` 静默刷新命中 HTTP 层 GET 缓存（5s TTL）与同键在途去重——首进重复拉取已被网络层兜住，页面注释与实现一致。
- 列表分页 `limit=10`，`shallowRef` 持有 items，`Object.freeze` + 不可变替换，重渲染面小。

### 1.2 content-detail（`pages/content-detail/index.vue`）— 健康

- `onMounted`：`load()` / `loadSelf()` / `loadReactionKindSettings()` 并行。
- `load()`：`getContent()` 先行（正文必需）→ `Promise.all([loadComments(), loadMedia()])` 并行；`loadThreadChain()` 以 `void` 异步不阻塞。链路合理。

### 1.3 errand-order（`pages-trade/errand-order/index.vue`）— 健康

- `booted` 守卫防止首进 didShow 双拉；列表/详情两条分支在 `getOrder()` 后各自并行收口。

### 1.4 secondhand-order（`pages-trade/secondhand-order/index.vue`）— **已修**

原链路：`getListing()` → `loadListingInteractions()` → `loadMyUserId()` → 卖家概览/评分/关注态三连发。
`myUserId` 只用于 `isViewingOwnListing()` 的匿名跳过重裁，却把整组卖家卡信息挡在一个 RTT 之后。

**修复**：`loadListing()` 入口处 `void loadMyUserId()` 提前首发（函数内已有 `myUserId` 缓存守卫，幂等；深度链接分支的二次调用同样被守卫吸收），与 `getListing()` 并行；交互链内 `.then()` 语义不变。

### 1.5 chat（`pages/chat/index.vue`）— **已修**

原链路：`await me()` → `dmMessagesPager.next()`。本人 id 只裁决气泡左右侧，却串行挡在消息流前。

**修复**：`me()` 与消息分页改为 `Promise.all` 并行首发；**状态落定仍等两者齐备**（selfReady 与 page 一起 await），杜绝"我的气泡先左后右"闪烁——最终渲染结果与原实现逐帧一致。

### 1.6 setData 体积

- Vue3/Taro 通道下页面普遍使用 `shallowRef` + 不可变更新，避免整树深比较；媒体 URL 经 `LRU(200)` 缓存，重复进页不重复反解。
- 未发现单页一次性注入超大对象的热点；消息/评论分页 50 条/页在 weapp 单帧可承受范围。

---

## 2. 长列表虚拟化

- 现状：feed（10/页）、二手（20/页）、评论（50/页）、聊天（50/页）全部普通 `v-for` 全量渲染；`:key` 均为稳定 id（contentId / message.id / listingId），无 key 漂移。
- 结论：**未虚拟化**。无限滚动翻 10+ 页后 feed DOM 节点数（含 image 组件）单调增长，低端机滚动掉帧风险真实存在，但当前页规模（校园 feed 单页 10 条）尚在可接受区间。
- **本轮不实施**：Taro4+Vue3 下引入 weapp `wx-virtual-list` 或自研窗口组件涉及渲染协议改造与行为回归，超出"改性能不改行为"边界。记入优化清单 P1（见 §6）。

---

## 3. 图片

- 加载：`lazy-load` 在 feed/详情/二手卡片普遍使用；大图查看走 `Taro.previewImage`。
- 缓存：`coverUrls` LRU 200 + HTTP GET 层 5s 缓存；下载 URL 走批量端点 `getMediaDownloadUrls`（并发上限 6 兜底）。
- 尺寸裁剪：**预签名直链到对象存储原图，客户端无 CDN 缩略参数可用**——这是后端对象存储策略决定，前端单边无法解决。记入后端协作清单。

---

## 4. 网络层

- 已有：同键在途去重、GET 缓存、重试退避、幂等键（`Idempotency-Key`）、`mapWithConcurrency` 并发限流。
- 本轮未发现需要新增聚合接口的 N+1 热点；二手"卖家其他在售 → 相关推荐"的串行是数据依赖（去重过滤依赖前序结果），属合理串行，保留。

---

## 5. 包体积与分包

- 现状：`pages-trade` 独立分包（22 页）；主包含 feed/dm-list/profile/detail/publish/chat/lowcode 等；`lazyCodeLoading: 'requiredComponents'` 已开。
- 已知权衡：lowcode 运行时（渲染引擎 + 20 组件）滞留主包——2026-10-09 触顶后经 customRoutes/H5 alias 耦合评估保留，本轮维持原判，不重排路由。

---

## 6. 优化清单

| # | 项 | 状态 | 备注 |
|---|---|---|---|
| P0-1 | chat `me()` 与消息流并行（消 1 个 RTT） | ✅ 已实施 | `pages/chat/index.vue` |
| P0-2 | 二手详情 `loadMyUserId()` 提前首发（卖家卡信息提前 1 RTT） | ✅ 已实施 | `pages-trade/secondhand-order/index.vue` |
| P1-1 | feed/二手/评论/聊天长列表虚拟化 | ⏸ 未实施 | 需虚拟列表组件专项；行为回归面大 |
| P1-2 | 图片 CDN 缩略参数（原图直链） | ⏸ 未实施 | 依赖后端对象存储图片处理能力，客户端单边无解 |
| P2-1 | lowcode 主包滞留评估结论维持 | ⏸ 不动 | 路由耦合，2026-10-09 已有结论 |

## 7. 验证证据

- `vue-tsc --noEmit`：通过（exit 0）。
- 受影响页面单测：chat / feed / content-detail / profile / growth / secondhand-order / errand-order / wallet / dm-new 共 11 文件 **407 tests 全过**。
- V2 门禁：`assert-v2-only.mjs` 通过（hits=0）；`check-docs-index.mjs` 通过。
- **真机首屏耗时 / 弱网 / 并发压测：未实测**（本地无真机与抓包环境）。上述 RTT 收益为代码链推证，数值收益待真机。
