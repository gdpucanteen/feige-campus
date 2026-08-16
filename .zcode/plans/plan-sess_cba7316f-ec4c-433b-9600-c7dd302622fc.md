# 苹果风格管理后台 UI 全面升级计划

## 设计理念

以 **macOS Sonoma / Vision Pro** 为参考风格，核心要素：
- **毛玻璃质感 (Glassmorphism)** — 侧边栏、头部、浮动卡片使用 `backdrop-filter: blur(20px) saturate(180%)`
- **精致的多层阴影** — Apple 式分层阴影，取代当前的平铺单层阴影
- **弹簧式动画** — 使用 Apple 标准 `cubic-bezier(0.25, 0.1, 0.25, 1)` 缓动曲线
- **更大的圆角** — 卡片 16px，按钮 10px，输入框 10px，头像圆角 12px
- **呼吸感留白** — 间距从 16px 提升到 20-24px
- **优雅的配色** — 保持品牌色 #4f46e5，引入基于不透明度的色彩变体系统

---

## Phase 1: 设计系统基础层 (styles/index.css)

**文件:** `apps/admin/src/styles/index.css`

### 1.1 Apple 式设计 Token 重构
- 扩展 `:root` 变量体系，新增：
  - **动画系统:** `--feige-ease-apple`, `--feige-ease-spring`, `--feige-duration-fast/mid/slow`
  - **毛玻璃:** `--feige-glass-bg`, `--feige-glass-border`, `--feige-glass-blur`
  - **Apple 阴影层级:** `--feige-shadow-sm/md/lg/xl` (4级，多层叠加)
  - **色彩透明变体:** `--feige-primary-10` (10% opacity) ~ `--feige-primary-90`
  - **间距系统:** `--feige-space-xs(4)/sm(8)/md(16)/lg(24)/xl(32)`
  - **更大圆角:** `--feige-radius-xl: 16px`, `--feige-radius-2xl: 20px`
- 保留现有变量名不变，确保向后兼容

### 1.2 Element Plus 全局主题覆盖
- 覆盖 `--el-color-primary` 系列变量，统一为品牌色
- 覆盖 `--el-border-radius-*` 系列，使用更大的 Apple 圆角
- 覆盖 `--el-box-shadow-*` 系列，使用多层 Apple 阴影
- 覆盖 `--el-fill-color-*` 系列，使用更细腻的灰阶
- 覆盖 `--el-font-size-*` 系列，微调字号

### 1.3 全局动画工具类
```css
/* 页面过渡：slide-fade */
.slide-fade-enter-active { transition: all 0.35s cubic-bezier(0.25, 0.1, 0.25, 1); }
.slide-fade-enter-from { opacity: 0; transform: translateY(12px); }

/* 缩放弹入 */
.scale-enter-active { transition: all 0.3s cubic-bezier(0.34, 1.56, 0.64, 1); }

/* 列表项逐个出现 */
.stagger-enter-active { transition: all 0.4s cubic-bezier(0.25, 0.1, 0.25, 1); }

/* 通用交互动画 */
.feige-hover-lift:hover { transform: translateY(-2px); box-shadow: var(--feige-shadow-lg); }
.feige-press:active { transform: scale(0.98); }

/* 加载骨架渐变 shimmer */
@keyframes shimmer { ... }
```

### 1.4 暗色模式升级
- 暗色毛玻璃使用更深的半透明背景
- 暗色阴影使用更强的扩散
- 暗色下 sidebar 保持毛玻璃但透明度更低

---

## Phase 2: 布局组件重构 (layout/index.vue)

**文件:** `apps/admin/src/layout/index.vue`

### 2.1 毛玻璃侧边栏
- 背景: `rgba(255,255,255,0.72)` + `backdrop-filter: blur(20px) saturate(180%)`
- 右侧加 1px 半透明边框 (不是 box-shadow)
- Logo 区域: 更精致的渐变图标，品牌色文字带 -webkit-background-clip
- 菜单项: 圆角激活指示器 (10px 圆角高亮背景，不再是全宽条)
- 菜单 hover: 微妙的背景变化，不是颜色跳变
- 折叠过渡: 从 220px 到 72px (比之前宽一点，更舒适)
- 侧边栏底部添加一个半透明分隔装饰

### 2.2 毛玻璃头部
- 背景: `rgba(255,255,255,0.72)` + `backdrop-filter: blur(20px) saturate(180%)`
- 底部: 1px 半透明边框，移除 box-shadow
- 高度保持 60px
- 折叠按钮: 圆角 hover 背景，不再是纯图标
- 用户头像: 带外圈光晕效果 (品牌色 10% opacity border)
- 通知铃铛: hover 时轻微弹跳动画

### 2.3 主内容区
- 背景升级为微妙的渐变 (不再是纯平色 #f5f5f5)
- padding 从 16px 提升到 24px
- 路由视图包裹在 `max-width: 1600px; margin: 0 auto` 中

### 2.4 页面过渡升级
- 从简单 fade 改为 slide-fade (上滑 + 淡入)
- 持续时间 0.35s (Apple 标准)

---

## Phase 3: 登录页重新设计 (views/login/index.vue)

**文件:** `apps/admin/src/views/login/index.vue`

### 3.1 视觉重做
- **背景:** 改为深色渐变 (#0f0f1a → #1a1a2e)，添加动态 mesh gradient 光斑
- **卡片:** 毛玻璃效果，`rgba(255,255,255,0.08)` + blur，深色下优雅
- **圆角:** 24px (更 Apple)
- **阴影:** 多层发光阴影 (品牌色 glow)
- **Logo 区域:** 品牌 icon 带 glow 效果，标题使用渐变文字

### 3.2 表单升级
- 输入框: 暗色半透明背景 `rgba(255,255,255,0.06)` + blur
- 输入框边框: 半透明白 20%
- Focus 状态: 品牌色外发光 (box-shadow glow)
- 登录按钮: 渐变背景 (品牌色渐变) + hover 发光
- 按钮 hover: 微微上浮 + 阴影增强
- 按钮 press: scale(0.98) 回弹

### 3.3 动画
- 卡片进入: slide-up + fade (0.6s)
- 输入框 focus: border-color 过渡 (0.3s)
- 登录按钮加载: 品牌色旋转环 (替换 Element Plus 默认)

---

## Phase 4: 仪表盘升级 (views/dashboard/index.vue)

**文件:** `apps/admin/src/views/dashboard/index.vue`

### 4.1 统计卡片升级
- 改为毛玻璃卡片: `backdrop-filter: blur(12px)` + 半透明背景
- 图标区域: 更大的 60px，更圆润 (14px radius)，渐变背景
- 数值: 更大的字号 28px，添加数字跳动动画效果
- 卡片 hover: translateY(-4px) + shadow 增强 (0.3s Apple ease)
- 添加微妙的渐变底边装饰

### 4.2 图表区域升级
- 图表卡片也使用毛玻璃效果
- ECharts 配置优化:
  - tooltip: 更精致的 Apple 风格 (圆角、阴影、毛玻璃)
  - 曲线: 使用更平滑的 tension 值
  - 面积填充: 添加渐变色 (不是纯色 opacity)
  - 饼图: 圆角更大 (borderRadius: 12)
  - 字体颜色使用 CSS 变量而非硬编码
- 图表卡片添加微妙的上边框装饰线

### 4.3 帖子表格升级
- 表格容器: 圆角 12px + overflow hidden
- 去掉 `border` 属性，用极淡的背景色区分行
- 行 hover: 使用品牌色 5% opacity 背景
- 表头: 更精致的背景色，字号稍小 (13px)

### 4.4 页头升级
- 标题: 更大的字号 (24px)，字重 600
- 按钮: 圆角更大，hover 效果更柔和

---

## Phase 5: CrudTable 组件升级 (components/CrudTable.vue)

**文件:** `apps/admin/src/components/CrudTable.vue`

### 5.1 页头升级
- 标题: 24px 字号，字重 600 (和 Dashboard 统一)
- 搜索框: 圆角 10px，更柔和的边框
- 搜索框 focus: 品牌色 glow 边框

### 5.2 表格升级
- 移除 `border` 属性，改为圆润容器 (border-radius: 12px + overflow hidden)
- 表头: 使用 `--el-fill-color-light` 背景
- 行 hover: 品牌色 4% opacity 背景 (不再是 Element Plus 默认的高对比)
- 加载: 使用品牌色 loading 动画

### 5.3 分页升级
- 容器添加内边距和微妙的背景
- 按钮圆角更大

---

## Phase 6: 404 页面升级 (views/error/404.vue)

**文件:** `apps/admin/src/views/error/404.vue`

- 移除 Element Plus `el-result`，自定义设计
- 大号 "404" 使用渐变文字
- 添加微妙的浮动动画
- 返回首页按钮使用品牌色渐变 + hover glow

---

## Phase 7: App.vue & 暗色模式适配

**文件:** `apps/admin/src/App.vue`, `apps/admin/src/stores/app.ts`

- 确保 `el-config-provider` 使用新的设计 Token
- 暗色模式下毛玻璃使用适当的半透明值
- 头部主题切换按钮增加太阳/月亮图标平滑过渡

---

## 不修改的文件

- **所有 business/ 下的 24 个业务页面** — 自动受益于 Element Plus 主题覆盖 + CrudTable 升级
- **settings/ 下的页面** — 自动受益于全局样式升级
- **page-builder/** — 这是独立子系统，改动风险高，不做修改
- **packages/ui/** — 共享包，不在本次范围
- **API 层 / stores / router** — 纯逻辑层，不涉及 UI

---

## 影响评估

| 变更范围 | 文件数 | 风险 |
|---------|--------|------|
| Phase 1: 设计系统 (styles/index.css) | 1 | 低 — 向后兼容 |
| Phase 2: 布局 (layout/index.vue) | 1 | 中 — 核心布局 |
| Phase 3: 登录页 (login/index.vue) | 1 | 低 — 独立页面 |
| Phase 4: 仪表盘 (dashboard/index.vue) | 1 | 低 — 独立页面 |
| Phase 5: CrudTable (components/CrudTable.vue) | 1 | 中 — 被多个页面使用 |
| Phase 6: 404 页面 (error/404.vue) | 1 | 低 — 独立页面 |
| Phase 7: App.vue 适配 | 1 | 低 — 小幅调整 |

**总计: 7 个文件修改，0 个新依赖安装**

所有业务页面 (business/*, settings/*, content/*, users/*, data/*, mini-program/*) 将自动通过 Element Plus CSS 变量覆盖和 CrudTable 升级获得视觉提升，无需逐页修改。