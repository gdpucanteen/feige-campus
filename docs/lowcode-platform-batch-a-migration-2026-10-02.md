# 低代码平台 · §9 批次 A 迁移启动清单

- **日期**：2026-10-02
- **依据**：`docs/lowcode-platform-engineering-runbook-2026-09-30.md` §9；`docs/lowcode-platform-page-inventory-2026-09-30.md`
- **前置状态**：首期三页技术验证已完成（Schema v3 冻结、组件/数据源/路由注册表、发布→换版→回滚真实 MySQL 演练、H5 真实后端端到端渲染存证，见 `audit-evidence/lowcode-real-env-verification-20260930.txt` 及其 2026-10-02 证据修正附记）
- **本文性质**：批次 A 的**启动**清单——范围、逐页迁移方案、技术缺口与验收口径。批次 A **完成**判据仍以 runbook §9 为准（迁移清单、兼容性结果、真机结果、灰度结果、回滚结果、遗留问题缺一不可）。

---

## 1. 批次 A 范围（与页面清单对齐）

页面清单中标注"批次A"的现有页面共 4 页；runbook §9 批次 A 语义（首页、频道、专题、活动、公告、内容聚合、帮助/说明页）映射如下：

| 顺序 | pageKey | 当前路由 | 迁移形态 | 理由 |
|---|---|---|---|---|
| A-1 | campus | `/v2/pages/campus/index` | **列表区全编排**（清单标注"是"） | 公告/活动聚合，纯展示+跳转，与首期 home 验证页能力完全同构；清单列为首选 |
| A-2 | notifications | `/v2/pages/notifications/index` | 列表区编排 + 原生已读/分页保留 | 结构最简单的列表页；数据源为用户个人数据，需验证登录态数据源链路 |
| A-3 | user-profile | `/v2/pages/user-profile/index` | 头部卡受控区编排 + 原生关注/私信动作 | 首个引入"注册社交动作"的批次 A 页面 |
| A-4 | search | `/v2/pages/search/index` | **受控插槽**（热搜/推荐配置区、空态文案） | 搜索执行/历史必须保持原生；只开放配置区，迁移面最窄 |

首期已验证的三个新建页（home/activity-detail/product-detail）不在批次 A 范围内——它们是平台能力验证载体，已随首期交付。

## 2. 核心技术缺口（批次 A 启动前必须补齐）

**缺口 G-A1：受控插槽宿主（ZoneHost）。**
首期运行时宿主是整页模式（`v2/pages/lowcode/index.vue` 独立页 + hash 路由）。批次 A 需要"原生页面内嵌低代码区域"模式：原生页面保留路由、生命周期与核心逻辑，指定区域由 runtime 拉取的 Schema 局部渲染。要求：

- 复用现有 `LowcodeNode.vue` 调度器与 action/data 链路，不另起第二套渲染实现；
- ZoneHost 拉取以 `pageKey + zoneId` 为粒度（服务端同一发布管道，Schema 增加 zone 级页面形态或以整页 Schema + zone 提取实现——**实现前须由契约侧定稿，不得前后端各自发明**）；
- zone 渲染失败只降级该区域（显示 zone fallback），不得拖垮宿主页面原生功能。

**缺口 G-A2：批次 A 数据源注册。**
现有白名单 4 个数据源（ds-activity-list/detail、ds-product-summary/list）不覆盖批次 A。需新增并走同等的 DTO 字段白名单审查：

| sourceId | 映射 API | 端 | 脱敏要求 |
|---|---|---|---|
| `ds-announcement-list` | `GET /api/v2/announcements` | 双端 | 公告为租户内容，字段白名单排除内部状态 |
| `ds-notification-list` | `GET /api/v2/notifications` | 双端 | **用户个人数据**：仅登录态可见，投影排除设备 token 等内部字段；缓存策略必须按用户隔离（cacheKey 含身份上下文） |
| `ds-profile-summary` | `GET /api/v2/profiles/*` | 双端 | 排除手机号等隐私字段 |
| `ds-user-content-list` | `GET /api/v2/contents`（按作者过滤） | 双端 | 复用现有内容白名单投影 |

**缺口 G-A3：社交动作注册。**
user-profile 需要 `social:profile:follow`（关注/取关）注册进 `NATIVE_BUSINESS_ACTIONS`，走登录闸门链；search 空态引导如需跳转发布页则复用已注册动作。未注册前对应按钮不得出现在 Schema 中（发布前校验拒绝）。

**缺口 G-A4：并行组件批次合入。**
data-list 等渲染组件当前在另一会话 WIP 中（见证据修正附记）。批次 A 依赖该批次合入主干后，在**干净工作树**上重建双端产物并复验 H5 浏览器级渲染（多会话并行期间浏览器 E2E 结论不可信，教训已登记）。

## 3. 逐页迁移方案

### A-1 campus（首选）

- **低代码区**：页头说明卡、双 tab 版式样式、公告/活动卡片样式、主题 token、空态文案。
- **保留原生**：tab 切换逻辑、详情跳转参数、列表分页加载。
- **迁移步骤**：注册 G-A2 数据源 → ZoneHost 落地（G-A1）→ campus 页接入 zone → 模板化 `campus-board-v1` 快照 → 测试租户发布 → 双端验证。
- **回滚**：ZoneHost 拉取失败自动回退最近已验证版本；首次失败显示 zone fallback；宿主页面原生功能始终可用（低代码区失败≠页面不可用）。

### A-2 notifications

- **低代码区**：空态引导区、卡片样式、主题。
- **保留原生**：列表分页、已读回执（写操作不进 Schema——数据源仅 GET 白名单）。
- **特别验证**：登录态数据源（ds-notification-list）的用户隔离缓存；未登录进页面的 zone 降级。

### A-3 user-profile

- **低代码区**：头部卡样式/背景、主题、说明文案。
- **保留原生**：关注/私信动作（注册后由 Schema 按钮触发，但执行在原生模块）、内容列表。
- **特别验证**：`social:profile:follow` 动作未登录→登录闸门→回跳继续（复用首期链路，回跳只取运行时真实路径）。

### A-4 search

- **低代码区**：热搜/推荐配置区、空态文案（受控插槽，面积最小）。
- **保留原生**：搜索执行、历史记录、搜索结果渲染。
- **定位**：批次 A 收尾页，验证"最小插槽"形态，为批次 B/C 的窄插槽迁移提供范式。

## 4. 每页验收口径（runbook §8.4 矩阵 + 批次 A 增项）

runbook §8.4 十项矩阵逐页逐端执行（Schema 拉取、主题样式、组件渲染、站内跳转、数据绑定、三态、新版本可见、回滚、恶意配置拦截、性能预算），批次 A 增项：

1. **宿主页面可用性**：zone 拉取失败/Schema 非法时，宿主页面原生功能零降级（原生回归用例先行）；
2. **个人数据隔离**：notifications 数据源在双账号下的缓存隔离抽查；
3. **动作注册完备**：Schema 中出现的每个 native-business-action 均在注册表中（发布门禁应已拦截，测试证明）；
4. **干净树复验**：H5 浏览器级验证必须在无未提交 WIP 的快照上执行。

## 5. 顺序与入口条件

```text
组件批次合入（G-A4） ──┐
数据源注册（G-A2）  ──┼─→ ZoneHost 契约定稿（G-A1）→ A-1 campus → A-2 → A-3 → A-4
社交动作注册（G-A3） ──┘
```

- A-1 启动条件：上述四前置全部合入且 H5 干净树复验通过；
- 每页完成后按 runbook §11 提交标准交付证据，不满足不进入下一页。

## 6. 风险与未决

| 风险 | 处置 |
|---|---|
| ZoneHost 契约（zone 级 Schema 形态）未定稿即开工会导致前后端分叉 | 定稿前不写实现；契约变更走 openapi.yaml → api:generate → 契约测试同一提交 |
| 并行会话 WIP 持续变更 lowcode 渲染层 | 批次 A 实现排队在组件批次合入之后；避免同文件并行 |
| notifications 个人数据源的缓存误共享 | 数据源注册时强制 cacheKey 含身份上下文，测试双账号用例 |
| 页面负责人仍全部"待指派" | PM 评审落实（页面清单 §6 已登记）；负责人未定不阻塞技术实现，但阻塞灰度上线 |

---

**结论**：批次 A 技术路径已定（ZoneHost 受控插槽 + 4 数据源 + 1 社交动作 + 4 页顺序），启动条件明确。批次 A 完成定义以 runbook §9/§13 为准，本清单不构成"已完成"声明。
