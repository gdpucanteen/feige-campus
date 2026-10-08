# P1/P2 余项后端接口依赖规格（Threads 对齐配套）

> 用途：解锁一致化对照文档中标记 🔌需后端 的剩余项。接口草案按本项目惯例（`/api/v2` 前缀、CursorPage 游标分页、信封由 client 剥离、幂等键写操作）起草，最终以 `packages/api-contract/openapi.yaml` 收录为准。
> 优先级排序即建议实施顺序。

---

## 1. 用户搜索（解锁 @ 提及全量联想 + 搜索页"主页"维度）

**现状**：@ 联想已上线的"本地已关注版"只覆盖已关注用户（publish 页 listFollows 本地过滤）。

### `GET /api/v2/users/search`

| 参数 | 类型 | 说明 |
|---|---|---|
| q | string, 必填 | 前缀/包含匹配 handle 与昵称（脱敏/匿名作者不返回） |
| limit | number | 默认 10，上限 20（对齐 Threads"10个搜索建议"） |

**响应**：`CursorPage<UserBrief>`，UserBrief = `{ userId, handle, nickname, verification, followerCount? }`

**权限**：登录用户。**频控建议**：输入节流 300ms 前端已做；服务端按用户限频。

---

## 2. 话题搜索（解锁 # 联想全量版 + 搜索页话题维度）

**现状**：# 联想只用 `topicsPager({ limit: 20 })` 首页（运营配置的前 20 个），非常见词联想为空。

### `GET /api/v2/topics/search`

| 参数 | 类型 | 说明 |
|---|---|---|
| q | string, 必填 | 名称包含匹配 |
| limit | number | 默认 8 |

**响应**：`CursorPage<TopicSummary>`（复用现有 TopicSummary：id/name/contentCount）。

**权限**：公开可搜（话题列表页当前未登录可浏览，保持一致）。

---

## 3. 内容搜索排序与作者过滤（解锁 搜索"热门/近期"与 from_author）

**现状**：`searchContents` 仅关键词；详情/主页缺"搜索 TA 的帖子"。

### 扩展 `GET /api/v2/contents/search`

| 新增参数 | 说明 |
|---|---|
| sort | `TOP`(默认，按互动热度) / `RECENT`(createdAt 降序) |
| authorId | 过滤指定作者（解锁他人主页"搜索 TA 的帖子"入口，对齐 Threads `/search?from_author=`） |
| topicId | 过滤话题（可复用现有 topic-feed 查询，不必新增） |

**验收**：他人主页头部搜索图标 → 结果仅该作者内容；搜索页可切 热门/近期。

---

## 4. 按用户通知订阅（解锁 他人主页"铃铛"）

**Threads 实测**：铃铛面板 = `串文通知` + `回复通知` 两个独立开关（默认开）+ 底注"你将收到×××的相关动态通知。"

### `PUT /api/v2/follows/{userId}/notification-settings`

```json
{ "threads": true, "replies": true }
```

**行为**：仅对已关注关系生效（未关注返回 409 或 404）；铃铛按钮仅关注态展示。通知中心派发时按此过滤。

**前端就绪**：铃铛钮（已关注态出现）+ 面板交互已按此规格预留。

---

## 5. "限制"（比拉黑轻一档的关系操作）

**Threads 实测**：限制=**立即执行无确认框**（对比：拉黑/取关均有确认框）；被限制者看不到你的内容、其回复仅自己可见。

### 复用 `setUserBlocked` 的扩展

```json
{ "targetUserId": "u-9", "restricted": true }
```
（或独立 `POST /api/v2/users/{id}/restrict`；二选一，倾向前者少一个端点）

**语义边界**：限制≠拉黑——被限制者仍可关注你、看你的内容，但其评论/私信进入待审或仅自己可见。

**前端就绪**：feed/主页"限制"入口已在菜单中（点击即执行+可撤销的交互已按 Threads 实测实现）。

---

## 6. 治理台账（解锁"账户状态"页，P2）

**Threads 实测**：账户状态页 = "我们采取的措施" + 三个子页：被移除内容和消息 / 内容已在动态中靠后显示 / 无法使用的功能。

### `GET /api/v2/account_status`

**响应**：
```json
{
  "removedContents": [{ "contentId": "…", "reason": "…", "actedAt": "…" }],
  "feedDemotions": [{ "contentId": "…", "reason": "…", "actedAt": "…" }],
  "featureLimits": [{ "feature": "…", "until": "…", "reason": "…" }]
}
```

**前端就绪**：`settings/account_status` 页面骨架已在（三入口已埋）。

---

## 7. 无需后端即可继续的 P1 余项（备忘）

- 反馈/安全/关注页的未登录守卫统一（等产品拍板方向）。
- 转发确认 BottomSheet 化（现 showModal 功能等价，低优）。
- 举报向导深层（分类后的子原因层级——需与风控分类学对齐后前端补步骤）。
