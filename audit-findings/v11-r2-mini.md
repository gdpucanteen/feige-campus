# V11-R2 小程序在途增量复审（apps/mini-program 工作树未提交改动）

- 复审对象：`git status --short -- apps/mini-program` + `git diff HEAD -- apps/mini-program`（22 个修改 + 7 个新增文件），重点为 v9-parallel.md 之后的新功能：content-detail emoji 回应/authorOfficial、user-home isOfficial、creator-center / collect-folders / task-center 三新页、feedback 对接 V44、dynamic countdown-ticker、verify-upload.utils、request-generation.utils、services/api 增量。
- 方法：逐文件 Read 全量代码，后端契约逐一对照（ReactionController / UserController / CollectFolderController+Service / FeedbackController+ServiceImpl / CreatorController / TaskCenterController+TaskProgressService / CommonApiController / SecondhandController / ContentServiceImpl / SecurityConfig / PageResult / Feedback / Content 实体）。
- 日期：2026-09-16。以下行号均为工作树当前内容。

---

## 发现项

### V11-N1 [P1] apps/mini-program/src/package_misc/pages/verify/index.vue:186（配合 :159-197）
```ts
} finally {
  if (generation === uploadGeneration) uploadingImage.value = false
  Taro.hideLoading()
}
...
const delImg = (index: number) => {
  uploadGeneration++
  ...
}
```
- 问题：`uploadingImage` 标志可能永久卡死。上传在途时用户点删除（`Taro.showLoading` 未加 `mask: true`，delImg 可点）→ `delImg` 递增 `uploadGeneration` → 上传完成走 finally 时 `generation !== uploadGeneration`，`uploadingImage.value = false` 被**跳过**。此后 `chooseImg` 第一行 `if (uploadingImage.value) return` 永远早退：imgList 已被删空显示"+"占位，点击无任何反应，用户只能退出页面重来。另外 success 回调里 `res.tempFilePaths[0]` 若 `tempFilePaths` 为 undefined 会在 try 外抛错，同样卡死标志。
- 建议（提交前执行）：① finally 中**无条件** `uploadingImage.value = false`（generation 守卫只用于"是否应用结果"，不用于复位标志）；② 或 `delImg` 开头 `if (uploadingImage.value) return`；③ `Taro.showLoading({ mask: true })` 防上传中误触；④ `const tempPath = res.tempFilePaths?.[0]` 可选链兜底。

### V11-N2 [P2] apps/mini-program/src/pages/content-detail/index.vue:644-649
```ts
if (content.value.userId && content.value.userId !== 'anonymous') {
  userApi.getProfile(content.value.userId).then((p) => {
    authorOfficial.value = Number((p as unknown as Record<string, unknown>)?.isOfficial) === 1
  }).catch(() => { /* ignore */ })
}
```
- 问题：官方徽标直接调 `userApi.getProfile`，绕过了本页已有的 `fetchProfile` 缓存（enrichAuthor 同一 tick 已对同一 userId 发起过一次）。后端 `GET /v1/user/profile/{userId}` 每次调用都有副作用 `userService.incrementHomepageView(userId)`（UserController，Bug#27）——即每浏览一帖，作者主页浏览量被徽标逻辑再 +1（api-core 在途去重可合并同 tick 同 URL 请求而部分掩盖，但语义上是两处独立调用，去重窗口一旦错开即双倍计数，污染作者数据）。
- 建议：改为 `fetchProfile(content.value.userId)`（带缓存去重）的返回值上取 isOfficial（fetchProfile 现只回 nickName/headimgUrl，扩展其返回结构即可）；中长期由后端在 `/v1/content/{id}` 详情响应或作者富化接口里带 isOfficial，避免用带浏览计数的端点做徽标查询。

### V11-N3 [P2] apps/mini-program/src/pages/dynamic/renderers/CountdownBlock.vue:27,30-52 + apps/mini-program/src/pages/dynamic/index.vue:75-82,155
```ts
// CountdownBlock.vue：声明了 countdownMap prop 但全文未使用，仍自建 setInterval
const props = defineProps<{ block: BlockData; props: CountdownBlockData; countdownMap?: Record<string, unknown> }>()
...
timer = setInterval(updateCountdown, 1000)
```
- 问题：本次抽取的 `createCountdownTicker` → `countdownMap` 数据流**没有消费者**。父页为每个 countdown 块维护视图模型并经 LayoutRenderer 传入 CountdownBlock，但 CountdownBlock 忽略该 prop，继续各自 `setInterval`（N 个块 = N+1 个定时器在跑）。重构目标"多块共享单一 interval"未达成，ticker + countdownMap 属于死数据流（CountdownViewModel 的 days/seconds/text 无人读取）。
- 建议：二选一——① CountdownBlock 改为渲染 `countdownMap?.[block.id]`（已声明 props.countdownMap），删除内部 timer，父页 ticker 成为唯一时钟；② 若保留组件内实现，删除父页 ticker/countdownMap 接线，避免假抽象。

### V11-N4 [P2] apps/mini-program/src/package_misc/pages/feedback/index.vue:61,100
```html
<text class="feedback-page__history-time">{{ item.createTime }}</text>
...
interface FeedbackItem { ...; createTime: string }
```
- 问题：字段名与 V44 后端契约错位。`Feedback` 实体序列化为 `createdAt`（`@TableField("created_at")`，`listMine` 的 select 明确取 `Feedback::getCreatedAt`，不含 createTime），前端读 `item.createTime` 恒为 undefined，"我的反馈"历史时间行永远空白。本次 diff 只修了 `list`/数组的包裹层兼容，漏了字段层。
- 建议：`FeedbackItem` 增加 `createdAt?: string`（删除 createTime），模板改 `item.createdAt`；如需旧格式兼容可 `(item as any).createTime || item.createdAt`。

### V11-N5 [P3] apps/mini-program/src/package_misc/pages/feedback/index.vue:144,129,152
- 问题：① 提交 body 携带 `userId: auth.user?.id`——后端 `SubmitDTO` 只有 type/content/contact，userId 以 token attribute 为准，多余字段属死载荷；② :129 与 :152 注释仍写"后端暂无 /v1/feedback 路由（BUG-20）"——V44 FeedbackController 已就绪（`/v1/feedback/list`、`/v1/feedback/submit` 均实测存在），注释误导后续维护。
- 建议：删除 userId 字段；更新两条 BUG-20 注释为"V44 已对接"。

### V11-N6 [P3] apps/mini-program/src/pages/content-detail/index.vue:644-649
- 问题：authorOfficial 无请求序号守卫也不在加载时重置：`.then` 不校验 `currentRequestId`/`content.value.userId`；且当新帖作者是 anonymous 时走 skip 分支，`authorOfficial` 保留上一帖的旧值（刷新同一实例场景下可能出现错误"官方"徽标；每次导航都是新页面实例，故导航路径不受影响）。
- 建议：`loadData` 开头 `authorOfficial.value = false`；`.then` 内校验 `currentRequestId === loadRequestId && content.value?.userId === <发起时的 userId>`。

### V11-N7 [P3] apps/mini-program/src/package_misc/pages/collect-folders/index.vue:160-171
```ts
const res = await collectFolderApi.contents(currentFolder.value.id, 1, 50) as unknown as { list?: typeof items.value }
```
- 问题：夹内内容固定 `(1, 50)` 一次拉取，无翻页/加载更多/下拉刷新；后端单夹上限 500 条（`MAX_ITEMS_PER_FOLDER`），超 50 条的部分静默不可见。
- 建议：按 `hasMore` 追加翻页（`PageResult` 已返回 hasMore），或至少放大 pageSize 并提示截断。

### V11-N8 [P3] apps/mini-program/src/package_misc/pages/verify/verify-upload.utils.ts:7-13
```ts
export function applyVerificationImage(current: string[], uploaded: string): VerificationImageState {
  const value = uploaded.trim()
  ...
}
```
- 问题：任务点名的"文件校验"实际只做了 URL trim——无大小/类型前端预检。当前防线是 chooseImage `sizeType:['compressed']` + 后端扩展名白名单与每日配额（OssController:55/219/244/267），无大小上限拦截，超大压缩图上传体验差（转圈到后端/网关拒绝）。
- 建议：chooseImg success 后先 `Taro.getFileInfo(tempPath)` 校验 size（如 ≤5MB）再 uploadFile，超限给友好 toast；utils 层可加"扩展名/URL 域名白名单"纯函数并补 spec。

### V11-N9 [P3] apps/mini-program/src/pages/dynamic/countdown-ticker.ts:61-65 + apps/mini-program/src/pages/dynamic/index.vue:155（附带 /v1/reaction 公开性说明）
- 问题：① 页面无任何 countdown 块时 `countdownTicker.start()` 仍挂一个每秒空转的 interval（refresh 遍历 0 个 target），白耗电；② 顺带核实：`GET /v1/reaction/{contentId}` 未标 `@PublicApi` 也不在 SecurityConfig GET 白名单 → 未登录用户 `loadReactions` 必 401，回应计数对游客恒为空（前端静默降级为纯 emoji 栏，行为可接受但产品上"游客可见热度"落空；如需游客可见需后端放行 GET，非本次前端改动缺陷）。
- 建议：① `const targets = getTargets(); if (targets.length === 0) return` 放在 start 的 setInterval 之前（或 refresh 时发现 0 目标自停）。

---

## 正确项（一行带过）

- v9 报告点名的 `let reacting = false` 按 `.value` 使用的类型错误**已在工作树修复**：content-detail/index.vue:555 `const reacting = ref(false)`，569/570/590 守卫与复位齐全。
- emoji 回应乐观更新正确：同表情再点取消（-1）、换表情旧减新加（Math.max(0,…) 防负），成功以服务端 summary 重同步、失败 `loadReactions()` 服务端回滚 + toast，`reacting` 单飞锁防连点；EMOJIS 六枚与 ReactionService.ALLOWED 白名单逐字一致。
- user-home 移除"管理"tab（与帖子同数据源、后端无 manage 契约）消除假功能，圈子 tab 索引同步 3→2，圈列表保持仅本人可见（BUG-15 隐私约束未回退）；`getMyPlates` 收编 `PlateVO` 与 shared-types/后端过滤一致。
- user-home 新增 loadGeneration 竞态守卫完整：loadUserInfo/loadPosts/loadPlates 全链路 isCurrentRequest 校验 + loadMore 失败页码回退带 `postPage===requestedPage` 防误回退 + finally 状态复位同样受守卫，旧请求无法污染新视图。
- countdown-ticker 单 interval、幂等 start（getTimerCount 断言）、stop 置空防泄漏，loadPage 前置 stop + onUnmounted 双保险，countdownMap 在 loadPage 清空（无跨页残留）；invalid endTime（NaN）回退"已结束"。
- collect-folder 归属越权防护到位：后端所有端点经 `requireOwned`（非本人 404）、同名/50 夹/500 条上限、rate limit 全覆盖；mini 端 useDidShow 登录防护 + create/create 后刷新 + `contents` 读 `PageResult.list` 与后端一致。
- `commonApi.unreadCount` 返回类型与 CommonApiController Map 键（remind/chat/secondhand/offlinePending/total）逐一吻合，total 不含 offlinePending 防双计。
- feedback 列表双读兼容（数组 / `{list}`）与 PageResult 实际形状对齐；verify 单图语义改造（imgList/1、delImg 后 idCardUrl 回退 `imgList[0]||''`、旧多图截断）与后端单 idCardUrl 字段一致，证件照不进任何分享/日志（console 仅 error 对象）。
- reward 页改走服务端过滤：`requestType:'reward'` 与 ContentServiceImpl:352 `eq(haveReward,1)` 契约一致（含分页 hasMore），去掉前端过滤消除"过滤后每页不足额"问题，content.spec.ts 断言真实。
- secondhand `want`（POST /v1/secondhand/{id}/want → {wantCount}）、`offerState`（V45 camelCase，isOfferAccepted 优先持久化态、通知扫描兜底 pre-V45）与后端一致；want 失败 toast 不阻断进聊天。
- creator-center / task-center 契约核对一致：CreatorController stats 字段（postCount/totalRead/totalUp/totalComment/totalForward/followerCount/topPosts 含 isSpecial）与页内渲染一一对应；TaskProgressService daily 键（code/target/reward/progress/claimed）与 claim 返回 {reward} 一致，task-center 开启下拉刷新且 finally stopPullDownRefresh。
- 三个新页面均无 useShareAppMessage/ShareTimeline 钩子（小程序默认不可分享），creator 数据/任务/收藏夹无外泄面；config/index.ts 仅新增 creator-center 注册、未删既有页面，页面文件真实存在。
- ai-chat `sessionItems`（`page?.list ?? page?.records`）双读兼容 + SSE while 循环重构与原 do-while 语义等价；markdown.ts 正则循环重构等价；schedule 两个 spec 的 stub（picker、showActionSheet 默认取消）属测试稳健性收紧，无行为回退。
- 新增 4 个 spec（countdown-ticker / request-generation / verify-upload.utils / collectFolder）均为真实断言而非摆设。

---

## 统计

| 级别 | 数量 | 项 |
|------|------|----|
| P0 | 0 | — |
| P1 | 1 | V11-N1（verify 上传标志卡死） |
| P2 | 3 | V11-N2（徽标查询放大 homepageView）、V11-N3（countdownMap 无消费者/双定时器）、V11-N4（feedback 时间字段错位） |
| P3 | 5 | V11-N5、V11-N6、V11-N7、V11-N8、V11-N9 |
| 合计 | 9 | 正确项 15 条带过 |
