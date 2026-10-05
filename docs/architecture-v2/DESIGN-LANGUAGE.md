# 飞鸽校园 V2 小程序 — 设计语言（Threads 基准）

> 对标对象：threads.com（2026-10 实测采集，截图见 `tmp/ui-shots/40~93`）。
> 本文档是**新页面的唯一视觉依据**：新建页面时按本文档选令牌、选组件、抄版式，
> 不要再自创色值/圆角/间距。所有令牌实现在 `apps/mini-program/src/v2/shared/design-tokens.scss`，
> 图标在 `src/v2/shared/icons.scss`（生成器 `tmp/gen-icons.cjs`）。

## 1. 颜色（实测 Threads 值）

| 令牌 | 浅色（Threads light） | 深色（Threads dark） | 用途 |
|---|---|---|---|
| `--feige-bg` | `#ffffff` | `#101010` | 页面底 |
| `--feige-text` | `#000000` | `#ffffff` | 正文/昵称（Threads 正文就是黑/白，不用灰） |
| `--feige-text-secondary` | `#737373` | `#777777` | 次要说明 |
| `--feige-text-tertiary` | `#999999` | `#666666` | 时间戳/图标默认色 |
| `--feige-border` | `#efefef` | `#262626` | 分隔线（Threads 只用 1px hairline，不用卡片描边） |
| `--feige-surface-muted` | `#efefef` | `#262626` | 输入框/楼中楼块/chip 底 |
| `--feige-danger` | `#ed4956` | `#ed4956` | 点赞红/危险动作（Threads 红心实测值） |

品牌靛蓝（`--feige-primary` 系）**只**出现在：logo 头像渐变、认证徽章、焦点态。
不做全局主题色——Threads 没有主题色，黑白灰就是它的语言。

## 2. 版式规则（帖子层）

- **无边框流式帖子**：不用卡片/阴影/圆角容器，帖子之间只有 `1px --feige-border` 分隔线。
- **头像 36px（72rpx）正圆**，左列固定宽；正文、图片、操作行整体在头像右侧（`margin-left: 90rpx` 缩进）。
- **作者行**：`昵称(700字重) · 相对时间(灰)`，昵称可点进主页。
- **相对时间**：刚刚 / N 分钟 / N 小时 / N 天 / N月N日（`relativeTimeOf`，feed 与 content-detail 各有一份，新页面复制）。
- **操作行**：纯图标 36px + 数字（0 不显示数字），间距 48rpx，无文字标签。
- **点赞动画**：`feige-heart-pop` 关键帧（scale 1→1.45→0.85→1，350ms 弹性）。

## 3. 图片布局（实测规则）

| 张数 | 布局 | 尺寸 |
|---|---|---|
| 1 | 全宽单图卡 | 高 420rpx，圆角 20rpx，右缩进与头像列对齐 |
| 2 | 双列 | 各 50%，高 340rpx，圆角 16rpx，gap 8rpx |
| 3 | 双列（第三张+N 蒙层） | 同上，第三格黑 55% 蒙层白字 +N |
| 4 | 2×2 | 各 50%，高 240rpx，圆角 16rpx |
| ≥5 | 三格 + 蒙层 | 高 240rpx，第三格 `+N` |

## 4. 组件清单（shared/，直接复用）

| 组件/类 | 文件 | 用法 |
|---|---|---|
| `FeigeErrorPhase` | `pages/shared/FeigeErrorPhase.vue` | 错误态：认证→"去登录"，其余→"重新加载"（图标气泡+标题+文案+按钮） |
| `FeigeActionSheet` | `pages/shared/FeigeActionSheet.vue` | Threads 底部动作抽屉（遮罩淡入+面板上滑+danger 红项+取消栏） |
| `describePageError` | `pages/shared/page-utils.ts` | 错误分类（auth/error），配 FeigeErrorPhase |
| `relativeTimeOf` | 各页面内 | 相对时间 |
| `.feige-phase / .feige-spinner / .feige-empty__*` | design-tokens.scss | 加载/空态（白圈图标气泡） |
| `.feige-avatar--sm/md/lg` | design-tokens.scss | 渐变字母头像 |
| `.feige-pill / .feige-button` | design-tokens.scss | 胶囊按钮/主按钮 |
| `.feige-i-*` | icons.scss | 46 个描边图标（base64 背景图，双端通用） |

## 5. 交互动画（实测口径）

- 底部抽屉（更多菜单/回复）：遮罩 `fade-in 180ms` + 面板 `translateY(45%→0) 260ms cubic-bezier(.22,1,.36,1)`。
- 表态面板（长按赞）：`scale(.85→1) 150ms` 弹出。
- 点赞心形：`scale 1→1.45→0.85→1 350ms`。
- 按压：`:active scale(0.98)`（`.feige-press`）。
- **字号缩放**：全部字号写 `calc(Nrpx * var(--feige-font-scale, 1))`（用户无障碍字号）。

## 6. 页面骨架对照表

| 页面 | Threads 对应 | 要点 |
|---|---|---|
| feed 首页 | 首页流 | 顶栏 logo+发布胶囊；三板块卡保留；帖子流（§2）；≥900px 右侧面板+640px 中栏 |
| content-detail | 帖子详情 | 作者行置顶；图片右缩进；楼中楼=灰底圆角块+「—— 展开 N 条回复」；底部胶囊回复栏+图标操作行；回复=底部抽屉 |
| publish | intent/post 弹窗 | 顶部 取消|类型胶囊|发布；作者行；无边框大输入；底部工具行（图片/匿名） |
| user-profile | 个人主页 | 168rpx 大头像+操作按钮行；粗昵称；N 帖子/关注/粉丝计数行（可点）；分隔线帖子流 |
| follows | 关系列表 | 关注/粉丝双 tab；行=头像+粗昵称+关注时间+「已关注」胶囊 |
| dm-list / chat | 消息 | 极简标题；贴边会话行；聊天气泡带小尖角+时间轴分组+已读状态 |
| notifications | 动态页 | 按类目分组（类目灰标题）；未读左侧 8rpx 主色边 |

## 7. 响应式（H5）

- `<600px`：手机原生。
- `600~899px`：居中 640px 中栏，黑底。
- `≥900px`：Threads 三栏——中栏 640px 居中 + 右侧 fixed 面板（搜索胶囊+校园服务 320px）。左栏由 tabBar 承担。
- 实现：`src/app.scss` 的 `@media (min-width:600px/900px)`，rem 基准锁定 37.5px。

## 8. 新页面 Checklist

1. 根节点 `class="v2-xxx feige-page"`，背景交给令牌。
2. 加载态=spinner phase；错误态=FeigeErrorPhase+describePageError；空态=图标气泡。
3. 列表=分隔线流式（不套卡片）；间距单位 rpx；字号带 font-scale。
4. 图标只用 `.feige-i-*`（缺的图标去 `tmp/gen-icons.cjs` 加后重新生成）。
5. 弹窗一律 FeigeActionSheet/底部抽屉，不用原生 showActionSheet。
6. 金额用 `feige-price`（红、tabular-nums）；时间用相对时间。
