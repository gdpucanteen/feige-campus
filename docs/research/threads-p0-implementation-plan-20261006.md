# P0 一致化实施方案（基于 2026-10-06 代码事实核对）

> **实施状态（2026-10-06 已落地并验证）**：P0-2/P0-3/P0-4/P0-5/P0-6 已全部实施；P0-1 完成 H5 侧（五槽 Threads 序+通知槽+未读红点），**weapp 侧挂起**——新增 通知/发布 两槽需要设计师提供 4 张 PNG 图标（现有 icons.scss 无 PNG 导出链路，自动生成的粗糙图标不应入库），图标到位后改 `app.config.ts` L79-83 即可。
> **P1 提前交付五项（同日）**：# 内联话题联想 + @ 提及联想（本地已关注版，listFollows 懒加载），均带单测（publish spec 16→18 用例）；**举报向导化·详情页**（content-detail：原生 showActionSheet/showModal → BottomSheet 两步向导"分类→确认→提交"，detail spec 举报用例同步重写）；**举报向导化·feed 卡片菜单**（原"固定 OTHER+泛化确认"升级为同款两步向导，REPORT_REASONS 抽至 `shared/report-reasons.ts` 双页共用，feed spec 16→22 用例）；**拉黑确认框**（user-profile：确认框带后果说明+取消路径，user-profile spec 8→9 用例，含"点取消不调用 setUserBlocked"用例）。
> 验证记录：`vue-tsc` 零错误 ✓ · vitest 全量 **586/586 通过** ✓ · `assert-v2-only` 门禁通过 ✓ · H5 构建通过 ✓ · **H5 演示站**（仓库外临时脚本）：localhost:8093 静态+API 代理本机 8080 后端，移动画布实测 ✓ · 残留待人工：Threads 侧一条测试帖 `/@gdpu_canteen/post/DeId4utk4Qm`（环境劣化自动化删不掉，手动删除即可）。
> 改动文件：`app.ts`（H5 导航五槽+红点）、`app.scss`（红点样式）、`app.config.ts`（未改——weapp 挂起）、`follows/index.config.ts`（新增）、`feed/index.vue`（话题广场入口卡+举报向导）、`content-detail/index.vue`（底栏四键+⋯菜单+举报向导）、`publish/index.vue`（定时抽屉迁 BottomSheet+提示文案+#/@ 双联想）、`user-profile/index.vue`（拉黑确认框）、`shared/FeigeBottomSheet.vue`（新增）、`shared/FeigeActionSheet.vue`（改壳复用）、`shared/report-reasons.ts`（新增）。

> 前置：`threads-ui-ux-analysis-20261006.md`（23 轮实测+设计令牌）、`threads-to-feige-alignment-20261006.md`（总览 20 条）。
> 本文把 P0 六项展开为**文件级改动点+验收标准**。所有行号以 2026-10-06 只读核对为准。
> **两处方案修正**（对照代码后发现的与总览表的差异）：
> 1. 总览 #3 中"整卡可点/零计数隐藏"**feed 页已实现**（index.vue L47-54 根节点 tap、L100/104/109 计数 v-if>0）——该项范围收窄为"详情页对齐"；
> 2. 总览 #4 的"退出守卫"**不应照搬**：publish 页 watch(form,deep) 已在每次变更即时落盘草稿（L329-332），比 Threads 的退出时询问更优——该项改为"卸载时轻提示"。

---

## P0-1 底部导航统一 5 槽（含通知槽）

**现状事实**
- weapp：`app.config.ts` L72-84 tabBar 3 槽（广场/消息/我的，PNG 图标，theme 变量着色）。
- H5：`app.ts` L96-103 自绘 5 槽（首页/搜索/创建/私信/我的），**无通知槽、无 badge**；TAB_PAGES（L51）仅 3 页。

**改动点**
1. `app.config.ts` tabBar.list 插入为 5 槽：`广场 / 消息 / 发布 / 通知 / 我的`。
   - `v2/pages/publish/index` 与 `v2/pages/notifications/index` 均在主包，满足微信 tabBar 主包约束（L6-9 注释已确认约束成立）。
   - 发布 tab 的 pagePath 用 publish 页；若希望"点发布 = 打开发布器而非切换页面"，二期再上自定义 tabBar，本期用普通页切换即可。
   - 图标：从 `shared/icons.scss` 的线性 SVG 导出 5×2 张 PNG（默认/选中），风格与 `feige-i-*` 一致。
2. `theme.json` 补 5 槽所需的选中/未选中色（沿用现有 `@tabSelectedFontColor`）。
3. H5（`app.ts`）：NAV 数组（L96-103）插入 `notifications` 槽（`/v2/pages/notifications/index`，铃铛 SVG path）。
4. **通知 badge**：微信端在 notifications 页 `onShow` 与 feed 页 `useDidShow` 时调 `listNotifications` 后 `Taro.setTabBarBadge({ index: 3, text: String(n) })`（n=0 时 `removeTabBarBadge`）；未读数取 `serverUnreadCount`（notifications/index.vue L163-166 已有该口径）。H5 端在 syncNav（L181-189）里给通知槽加未读小圆点（读同一接口，1200s 轮询里顺带刷新）。
5. TAB_PAGES（app.ts L51）加入 notifications 页。

**验收**：weapp/H5 底部均为 5 槽且一致；有未读时通知槽出 badge，进入通知页后消失；发布槽可正常进出发布器；暗色模式 5 槽配色正确。
**工作量**：M（图标导出 + 配置 + H5 插槽 + badge 轮询）。

---

## P0-2 FeigeBottomSheet 泛化与弹层收敛

**现状事实**
- `FeigeActionSheet.vue`（92 行）：props `{ visible, actions: SheetAction[] }`、emits `select/close`、**无插槽**、遮罩点击关闭已有、grip 纯装饰。
- publish 定时发布抽屉是页面内自绘 mask+panel；拉黑确认走 `Taro.showModal`。

**改动点**
1. 新建 `v2/pages/shared/FeigeBottomSheet.vue`：以 ActionSheet 为基座改造——保留 `visible`/遮罩关闭/grip/动画；props 增加 `title?: string`；**新增默认插槽**（内容区）；emits 增加 `close`。动作列表场景用 `actions` 快捷属性保留兼容。
2. 迁移三处：a) publish 定时发布抽屉改嵌 BottomSheet（内容为 date/time picker + 快捷 chip，逻辑不动）；b) 拉黑/取关等确认框从 `Taro.showModal` 换成 BottomSheet+危险按钮变体（标题问句+一行后果说明+取消/红色动词钮，文案结构照 Threads 拉黑框）；c) 收藏夹选择走插槽形态。
3. `FeigeActionSheet.vue` 保留为 BottomSheet 的动作列表封装（内部改用插槽版），对外 API 不变，调用方零改动。

**验收**：全仓 `Taro.showModal` 在 v2 页面仅剩"系统级强提示"场景；定时抽屉/确认框/选择列表均为底部滑出面板；背景点击关闭；暗色模式样式正确。
**工作量**：M。

---

## P0-3 操作栏与详情页对齐（范围修正后）

**现状事实**
- feed（index.vue）：根节点 tap 跳详情（L53）、图片 `.stop` 跳详情、赞（toggleLike+长按表态）、评（跳详情）、转（toggleRepost 确认）、分享（open-type）；计数 0 隐藏已实现。
- 详情页（content-detail）：操作栏 5 键 = 赞/评论/收藏/转发/举报——与 feed 不一致。

**改动点**
1. `content-detail` 操作栏改 4 键：`赞/评论/转发/分享`（与 feed 同集）；`收藏/举报` 移入页面 `···` 菜单（复用 FeigeActionSheet；举报在详情页本就带 REPORT_REASONS 枚举，保留枚举选择）。
2. 分享对齐：详情页分享也走 `open-type="share"`（feed 已是），`useShareAppMessage` 落地页改为对应内容详情。
3. 转发确认：feed 用 `Taro.showModal`——迁移到 BottomSheet 确认（P0-2 顺带）。
4. **零计数隐藏**：核对 content-detail 计数控件，补 `v-if > 0`（feed 已达标）。

**验收**：feed 与详情操作栏同为 4 键同序；次级动作全在 ⋯；计数 0 无数字；卡片 tap 跳详情不与操作行/头像冲突（现有 `.stop` 已正确）。
**工作量**：S-M。

---

## P0-4 发布页卸载轻提示（方案修正后）

**现状事实**：watch(form,deep)（L329-332）每次变更即时 `setStorageSync(DRAFT_KEY)`；onMounted 自动 `restoreDraft()`（L246）且恢复后 UI 提示"已恢复上次未发布的草稿"（L176）；发布成功清草稿（L547）；图片附件不落草稿（L360 清空）。**无退出守卫，也不需要**（自动保存已覆盖）。

**改动点**
1. 补 `onUnload`：正文或附件非空时 `Taro.showToast({ title: '草稿已自动保存', icon: 'none' })`（weapp 卸载后 toast 可能不可见，则改为**进入时**的恢复提示已有——此项降级为**可选**，仅 H5 有意义）。
2. 真正的缺口：**图片附件不落草稿**（Threads 的媒体同样不落）——保持现状，但在恢复提示文案后追加"（图片需重新添加）"半句，管理预期（S）。
3. 顺带：`resetForAnother`（取消钮）当前直接重置并保留草稿文件——确认产品语义为"清空输入但草稿保留上次内容"是否合理，若"取消"应视为放弃，需同步 `removeStorageSync`（S，产品拍板项）。

**验收**：任何路径退出发布页，再次进入均自动恢复文字/类型/投票/话题（图片按现状清空且有预期文案）。
**工作量**：S。

---

## P0-5 topics 孤儿页入口

**现状事实**：`pages/topics`（话题广场，144 行，自绘顶栏+行列表+分页，有 config）**无任何跳转入口**；feed 话题 chip 跳的是 `topic-feed`。

**改动点**
1. feed 页话题 chips 区尾部追加 `# 全部话题 ›` chip → `navigateTo /v2/pages/topics/index`（S）。
2. campus 页或宽屏 aside 可加第二入口（可选）。

**验收**：topics 页可从 feed 两步内到达；话题广场行点击进 topic-feed（已有）。
**工作量**：S。

---

## P0-6 follows 页补 index.config.ts

**现状事实**：`v2/pages/follows/` 仅 index.vue，缺 config（其余 19 页均有）。

**改动点**
1. 新建 `v2/pages/follows/index.config.ts`：`navigationBarTitleText: '关注与粉丝'` + `enablePullDownRefresh`（若页面有下拉逻辑）——对照同类页（如 notifications）取齐字段。

**验收**：该页导航栏标题与其余页面一致，构建无告警。
**工作量**：S。

---

## 实施顺序与依赖

1. P0-6（S）与 P0-5（S）先行热身。
2. P0-1（M，图标导出是关键路径）。
3. P0-2（M）→ P0-3（依赖 P0-2 的确认框迁移）。
4. P0-4（S，最后收尾）。

## 明确不在本批（避免范围蔓延）

- @/# 联想、搜索维度、铃铛订阅、举报向导化、确认框后果说明（P1，需接口或设计先行）。
- 全局 unread store（P0-1 先用"进入页+轮询时刷新 badge"的轻方案，跨页 store 等 pinia 引入时一并做）。
