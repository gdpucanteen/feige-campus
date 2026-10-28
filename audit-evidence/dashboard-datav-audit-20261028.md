# 管理后台数据大屏（DataV 模式）PM 深度审查报告

- 审查日期：2026-10-28
- 审查对象：`apps/admin/src/v2/views/dashboard/index.vue`（现有数据看板）
- 对标产品：抖音直播中控台、美团商家版数据中心、阿里云 DataV 大屏
- 审查人：工程代理（PM 视角）
- 结论先行：**V1 不新增路由、不补后端接口、不引新图表库**；在现有 dashboard 页内加"大屏模式"视图，复用 `GET /api/v2/admin/stats/overview` 已有字段，深色主题 + ECharts + 45s 轮询。

---

## 0. 现状盘点（事实基线）

现有 `views/dashboard/index.vue` 已经是一个较完整的运营看板：

| 维度 | 现状 |
| --- | --- |
| 数据接口 | `GET /api/v2/admin/stats/overview`（`statsOverview()`，`skipCache:true`） |
| 时间窗 | 今天/昨天/近7天/近30天/自定义，全部折算显式 `from/to`（RFC3339，本地自然日） |
| KPI 卡 | totals 七项：已发布内容、新增内容、活跃用户、新增认证、订单数、GMV、退款额 |
| 派生指标 | 客单价、退款率、待办积压（前端推导，不新拉接口） |
| 图表 | ECharts 按需引入（Line/Bar/Pie + Grid/Legend/Tooltip/AxisPointer + SVG 渲染器）：每日新增趋势线、订单+GMV 双轴图、待办积压环形图 |
| 队列 | 六个待办队列存量计数（content/overdue/report/verification/secondhand-review/feedback） |
| 其他 | 分校统计表、监控覆盖矩阵（静态审计快照） |
| 测试 | `index.spec.ts`：时间窗载荷、队列卡、覆盖矩阵、错误态、echarts 卸载 |

### 契约里已经有、但现有看板没用到的字段

`AdminDailySeriesPoint`（`packages/api-contract/openapi.yaml` L15564，生成类型 `schema.d.ts` L13362）除基础六字段外，已登记以下**可选**扩展格（V2 运营报表新增，旧客户端可忽略）：

| 字段 | 含义 | 大屏是否消费 |
| --- | --- | --- |
| `newCommentCount?` | 当日新增评论数 | V1 不上（评论不是大屏核心） |
| `errandOrderCount?` | 当日跑腿订单数 | ✅ 上（骑手业务面） |
| `errandGmvAmountMinor?` | 当日跑腿 GMV（分，PAID） | ✅ 上 |
| `secondhandOrderCount?` | 当日二手成交单数 | ✅ 上 |
| `secondhandGmvAmountMinor?` | 当日二手 GMV（分，PAID） | ✅ 上 |

> 这意味着"二手成交"与"跑腿/骑手业务"在日序列层面**已有拆分**，大屏无需新增后端接口就能把订单按业务线拆开画堆叠柱。

---

## 1. 核心指标选择

### 对标结论

- **抖音直播中控台**：核心是"实时在线人数 + 分钟级成交 + 在线主播/骑手数 + 告警红点"。它的关键不是历史趋势，而是**当前态数字 + 异常告警**。
- **美团商家版数据中心**：顶部一排大数字（今日营收/订单/客单价/进店人数），下面才是趋势与排行。
- **阿里 DataV 大屏**：KPI 大数字带、主趋势图、占比图、排行 Top、告警侧栏。

三者共识：**大屏首屏 = 5~7 个超大数字 KPI + 1 张主趋势图 + 1 张占比/结构图 + 1 列告警/待办**。不要把常规页的表格、矩阵、筛选器搬上去。

### 缺口清单（对照任务点名的六类指标）

| 任务点名指标 | 现有 API 是否能给 | 缺口 |
| --- | --- | --- |
| 订单量 | ✅ `totals.orderCount` + `series[].orderCount` + 拆分 `errandOrderCount/secondhandOrderCount` | 无 |
| 营收 | ✅ `totals.gmvAmountMinor` + `series[].gmvAmountMinor` + 拆分 `errandGmvAmountMinor/secondhandGmvAmountMinor`；`refundAmountMinor` 做退款对冲 | 无 |
| 活跃用户 | ✅ `totals.activeUserCount`（窗口内活跃）+ `series[].newSessionCount`（当日新会话） | 无"实时在线人数"——这是 device_session 表的当日累计，不是分钟级在线；校园场景可接受 |
| 二手成交 | ✅ `series[].secondhandOrderCount/secondhandGmvAmountMinor` | totals 层面没有二手合计，需前端对窗口内 series 求和（或只展示今日/近窗合计，前端 reduce） |
| 骑手 | ⚠️ 只有 `series[].errandOrderCount/errandGmvAmountMinor`（跑腿单量趋势）；**没有"在岗骑手数/在线骑手数"聚合** | `GET /admin/errand/riders` 是 keyset 分页列表，响应体无 total 字段；要在岗数需后端在 `AdminQueuesOverview` 扩 `activeRiderCount` 字段 |
| 错误告警 | ⚠️ `queues` 给了 5 类待办存量（content/report/verification/secondhand-review/feedback）+ `overdueContentCount`（SLA 超时）；**没有"客户端 JS 错误 OPEN 数"聚合** | `GET /admin/client-errors?status=OPEN` 是游标分页，无 total；要 OPEN 错误数需后端扩 `openClientErrorCount` |

### V1 大屏上屏指标（最终选定）

**第一排 KPI 大数字（5 个，全部来自 `overview`，不新拉接口）：**

1. 今日 GMV（`totals.gmvAmountMinor`，按当前窗口）
2. 今日订单数（`totals.orderCount`）
3. 活跃用户（`totals.activeUserCount`）
4. 二手成交单（前端对 `series[].secondhandOrderCount` 窗口求和；缺省格按 0）
5. 跑腿订单（前端对 `series[].errandOrderCount` 窗口求和）

**第二排图表（3 张）：**

- 主图：订单趋势（堆叠柱：跑腿 + 二手，双轴叠 GMV 线）——复用现有 `seriesPoints` 补零逻辑
- 副图 1：活跃/会话趋势（`newSessionCount` 线）
- 副图 2：待办积压环形图（复用现有 `renderQueueChart` 的五队列逻辑，深色主题重绘）

**告警侧栏：**

- SLA 超时内容数（`queues.overdueContentCount`，红色高亮）
- 待办积压合计（五个互斥队列之和，复用派生指标）
- 未结反馈（`queues.openFeedbackCount`）

### V1 明确不上屏（写进缺口，不补造）

- 在岗骑手数：**缺口**，需后端扩 `AdminQueuesOverview.activeRiderCount`
- 客户端错误 OPEN 数：**缺口**，需后端扩 `AdminQueuesOverview.openClientErrorCount`
- 分校排行：本校口径 `tenants` 恒一行，大屏无意义
- 监控覆盖矩阵：审计快照，不属于实时大屏
- 留存队列：`statsRetention` 是日粒度留存，大屏不适合

> 后端补字段建议（另起一轮，不在本轮实施）：在 `AdminQueuesOverview` 增两个可选 int64：`activeRiderCount`（`errand_rider.state=APPROVED` 且当日有活跃/在线态）、`openClientErrorCount`（`client_error_report.status=OPEN`）。契约同步改 `openapi.yaml` + 生成类型 + Java 读模型 + 契约测试。本轮前端先把大屏布局留好这两个槽位（数据未下发时显示"—"），后端补字段后自动长出。

---

## 2. 实时性方案

### 对标结论

- 抖音直播中控台：WebSocket 秒级推送（在线人数、礼物消息流）。
- 美团商家版：商家版 App 是 30~60s 轮询（商家不是直播，分钟级足够）。
- DataV：多数大屏项目是 30~60s 轮询或 WebSocket，取决于数据源推送能力。

### 本仓库约束

- 后端**没有**面向管理端的 WebSocket 推送通道（架构里 RabbitMQ 是事件消费，不是浏览器推送）。
- `statsOverview` 已经 `skipCache:true`，每次都是实时查库。
- 校园单校量级，QPS 极低，轮询对数据库无压力。

### 决策

**轮询 45s**（落在任务建议的 30~60s 区间中位），理由：

- 比 30s 少打 1/3 的请求，比 60s 早 15s 看到异常；
- 校园订单密度低，分钟级变化 45s 足够；
- 不引入 WebSocket（后端无通道，前端单独上 WS 等于自建推送，超本轮范围）。

**轮询增强：**

- `document.visibilityState === 'visible'` 时才轮询；切到后台标签页自动暂停（`visibilitychange` 监听），切回立即刷一次。
- 大屏模式下切换时间窗不重置轮询定时器（只触发一次 `reload()`）。
- 手动"立即刷新"按钮随时可用。
- 失败时不停止轮询（下一个 45s 周期继续），但在大屏右上角显示"上次刷新失败"红色态，保留旧数据不白屏。

---

## 3. 可视化图表选型（ECharts 已有，不引新库）

| 大屏区块 | 图表类型 | ECharts 组件（已注册） | 数据 |
| --- | --- | --- | --- |
| KPI 数字带 | 纯 HTML（非图表） | — | totals / series reduce |
| 主趋势：订单+GMV | 堆叠柱状图 + 双轴折线 | BarChart + LineChart + GridComponent + TooltipComponent + LegendComponent + AxisPointerComponent | seriesPoints（补零后） |
| 活跃趋势 | 平滑折线 | LineChart | seriesPoints.newSessionCount |
| 待办积压 | 环形图（rose/ donut） | PieChart | queues 五队列 |

**图表主题（深色大屏专用，不动常规页）：**

- 背景透明（落在 `.v2-dashboard__screen` 深蓝底上）
- 坐标轴文字 `#8aa4c8`，分割线 `rgba(120,160,220,0.15)`
- 折线/柱色板：青 `#22d3ee`、橙 `#f59e0b`、紫 `#a78bfa`、绿 `#34d399`、红 `#f87171`
- tooltip 深色卡片 `background: rgba(13,27,42,0.95); border: 1px solid rgba(34,211,238,0.3)`
- SVG 渲染器保持不变（jsdom 测试兼容，无 GPU 依赖）

**不新增 ECharts 组件注册**：现有 `echarts.use([...])` 已经覆盖大屏所需全部组件，不额外加 `DatasetComponent`/`MarkLineComponent` 等，避免 chunk 变大。

---

## 4. 布局密度

### 对标结论

DataV 大屏是"满屏信息、几乎无留白"，但需要**栅格对齐 + 区块间距固定**，不能乱。抖音中控台是"左中右三栏 + 顶部 KPI"。

### 本仓库决策（16:9 优化，不锁死分辨率）

```
┌─────────────────────────────────────────────────────────────┐
│ 标题栏：肥哥食堂·实时运营大屏  |  时钟  |  更新于 HH:mm:ss  | [退出] │
├──────────┬──────────┬──────────┬──────────┬───────────────────┤
│ 今日GMV  │ 今日订单 │ 活跃用户 │ 二手成交 │ 跑腿订单          │
│ ¥ 12,340 │  328     │  1,204   │  56      │  272              │
├──────────────────────────────┬──────────────────────────────┤
│                              │  活跃/会话趋势（线）         │
│  主图：订单堆叠柱+GMV线      ├──────────────────────────────┤
│  （占 2/3 宽）               │  待办积压环形图              │
│                              │  + SLA超时红字               │
└──────────────────────────────┴──────────────────────────────┘
```

- 栅格：CSS Grid，`grid-template-columns: repeat(12, 1fr)`；主图占 8 列，右侧两图各占 4 列堆叠。
- KPI 带：5 列等宽，数字 `font-size: 40px; font-weight: 700; font-variant-numeric: tabular-nums`。
- 间距：区块 `gap: 16px`，内边距 `padding: 16px`，区块背景 `rgba(13,27,42,0.6)`，边框 `1px solid rgba(34,211,238,0.2)`，圆角 8px。
- 深色底：`#0a1628` → `#0d1b2a` 径向渐变；不依赖 `html.dark` 类（大屏模式自带深色，管理后台浅色模式下打开大屏也是深色）。

---

## 5. 大屏 vs 常规页面切换

### 决策

- **不新增路由**（避免与并行"报表导出"agent 的路由注册冲突，也避免浏览器前进/后退状态混乱）。
- 在现有 dashboard 页头操作栏加一个 `el-button`："大屏模式"（图标 `Monitor`）。
- 点击后：`screenMode.value = true`，整页 `v-if` 切换到深色大屏布局，按钮变为"退出大屏"。
- 退出后回到常规 el-card 布局，所有状态（时间窗、overview 数据）保留。
- 大屏模式下**保留**时间窗预设（今天/近7天/近30天），但隐藏自定义日期选择器和覆盖矩阵——大屏是"看数"不是"选数"。
- 不锁全屏 API（`requestFullscreen`）：避免浏览器权限弹窗和 F11 退出路径混乱；管理员要真全屏自己按 F11。大屏布局本身已经是满宽深色。

---

## 6. 刷新策略

| 项 | 行为 |
| --- | --- |
| 自动轮询 | 45s，仅在 `document.visibilityState==='visible'` 且 `screenMode===true` 时运行 |
| 手动刷新 | 大屏右上角按钮，立即 `reload()`，不重置轮询定时器 |
| 数据新鲜度提示 | 右上角固定显示"更新于 {overview.generatedAt 本地 HH:mm:ss}"；轮询成功后刷新该时间戳 |
| 失败态 | 轮询失败不白屏，保留旧数据；右上角变红色"刷新失败 · HH:mm:ss"；下周期继续重试 |
| 标签页切回 | `visibilitychange` → visible 时立即刷一次（不等下一个 45s） |
| 退出大屏 | 清除轮询定时器，移除 `visibilitychange` 监听 |

---

## 7. 实施清单（本轮执行）

### 前端改动（全部在 `apps/admin/src/v2/` 内）

1. `views/dashboard/index.vue`：
   - 新增 `screenMode` ref + 切换按钮（页头操作栏）
   - 新增大屏模板块 `v-if="screenMode"`（深色布局 + 5 KPI + 3 图表 + 告警侧栏）
   - 现有常规模板包进 `v-else`（**不删一行现有逻辑**）
   - 新增大屏 chart refs（`screenOrderChartEl/screenActiveChartEl/screenQueueChartEl`）与对应 render 函数（深色 option）
   - 新增轮询 timer + `visibilitychange` 处理 + `lastRefreshedAt`/`refreshFailed` 状态
   - 新增大屏 KPI 计算：窗口内 `secondhandOrderCount/errandOrderCount` reduce（缺省格按 0，沿用补零逻辑）
   - `defineExpose` 追加 `screenMode` 供测试断言
2. `views/dashboard/index.spec.ts`：补 2~3 条用例（大屏切换按钮存在、轮询 timer 在 visible 时启动、退出大屏清 timer）；现有用例不动。

### i18n 改动（`packages/i18n/src/locales/`）

- 在 `zh-CN/admin.json` 的 `admin.v2.dashboard` 下新增约 12 个 key：`screenMode`、`exitScreen`、`screenTitle`、`dataFreshness`、`refreshFailed`、`kpiSecondhandOrders`、`kpiErrandOrders`、`screenTrendOrderTitle`、`screenTrendActiveTitle`、`screenBacklogTitle`、`screenSlaAlert`、`screenBackdownTotal`。
- 同步在 `en-US/admin.json`、`zh-TW/admin.json`、`ja-JP/admin.json` 加英文/繁体/日文译文（保持 key 对齐，避免 i18n 缺 key）。

### 明确不做

- ❌ 不新增路由（不改 `router/index.ts`）
- ❌ 不补后端接口（不碰 `server-v2/`、不改 openapi.yaml、不跑契约同步门禁）
- ❌ 不引新图表库（不装 echarts-gl/antv/chartjs）
- ❌ 不破坏常规视图的任何现有 DOM/逻辑/测试
- ❌ 不上 WebSocket
- ❌ 不做 `requestFullscreen`

---

## 8. 风险与回滚

| 风险 | 缓解 |
| --- | --- |
| 大屏 v-if 切换导致 echarts 容器销毁/重建，实例绑在旧 DOM | 复用现有 `ensureChart()` 模式；切换时 dispose 旧实例，进入大屏后 init 新容器 |
| 轮询定时器在常规模式下泄漏 | `onBeforeUnmount` 统一 clear；`screenMode` watch 退出时 clear |
| 标签页后台轮询打数据库 | `visibilitychange` 守卫；后台不轮询 |
| 大屏深色样式污染常规页 | 全部 scoped 到 `.v2-dashboard__screen` 前缀；常规页 class 不动 |
| i18n key 漏译 | 四个 locale 文件同步加 key |

回滚：本改动只加 `screenMode` 分支与新增 key，常规路径零改动；`git revert` 单 commit 即可。

---

## 9. 验证清单（第三阶段执行）

1. `pnpm type-check` 通过
2. `pnpm test -- dashboard`（现有 6 条用例 + 新增大屏用例）全绿
3. 常规视图手动验证：时间窗切换、KPI 渲染、图表渲染、队列跳转、错误态——与改动前一致
4. 大屏视图手动验证：切换进入深色、KPI 数字、3 张图渲染、45s 轮询、新鲜度时间戳、退出回常规
5. `node scripts/v2/assert-v2-only.mjs` 通过（无 V1 残留）
6. 本报告落盘 `audit-evidence/dashboard-datav-audit-20261028.md`（本文件）
