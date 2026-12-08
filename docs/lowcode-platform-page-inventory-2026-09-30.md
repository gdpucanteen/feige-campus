# 飞鸽校园全页面纳管清单（低代码平台 · 阶段0基线）

- **日期**：2026-09-30
- **分支**：`codex/lowcode-platform-foundation`
- **基线证据**：`audit-evidence/lowcode-baseline-20260930-042150.txt`
- **事实来源**：`apps/mini-program/src/app.config.ts`、`apps/mini-program/src/v2/pages/**`、`apps/mini-program/src/v2/pages-trade/**`、`apps/admin/src/router/index.ts`、`packages/api-contract/openapi.yaml`
- **口径说明**：本清单登记的是**当前真实存在**的页面与首期低代码目标页。除 `editor-preview` 外，当前没有任何小程序/H5 页面按 Schema 渲染；"受控区域/原生区域"是低代码平台落地后的**规划边界**，不是现状。

## 1. 工程形态事实

- 唯一客户端工程：`apps/mini-program`（Taro 4.2 + Vue 3），同一份代码双构建 weapp 与 H5（`dev:h5`/`build:h5`），**无独立 H5 工程**。
- 页面注册：`app.config.ts` 主包 16 页 + 交易分包 `v2/pages-trade/**` 4 页；`editor-preview` 仅 H5 条件注册（weapp 构建剔除）。
- tabBar 三页：`feed`、`dm-list`、`profile`。
- V1 已整体下线，`app.config.ts` 注释明确 v2 目录全部主包注册。

## 2. 现有页面纳管清单

| pageKey | 当前路由 | 端 | 页面类型 | 允许全编排 | 受控区域（规划） | 原生区域（不得编排） | 数据源（现有 API） | 负责人 | 迁移状态 |
|---|---|---|---|---|---|---|---|---|---|
| feed | `/v2/pages/feed/index` | 双端 | 内容展示（tabBar） | 否（部分） | 页头文案、快捷入口宫格、banner、主题 token | 信息流瀑布流、点赞、tab 切换、跳转发布 | `/api/v2/feed`、`/api/v2/contents` | 待指派 | 未迁移（批次B） |
| dm-list | `/v2/pages/dm-list/index` | 双端 | 聊天会话列表（tabBar） | 否 | 入口引导卡、空态文案 | 会话列表、未读数、屏蔽 | `/api/v2/dm/sessions` | 待指派 | 未迁移（批次C，聊天域） |
| profile | `/v2/pages/profile/index` | 双端 | 个人中心（tabBar） | 否 | 钱包卡/入口卡编排、主题、公告位 | 身份卡、认证状态、钱包余额 | `/api/v2/profile*`、`/api/v2/wallet` | 待指派 | 未迁移（批次B） |
| auth | `/v2/pages/auth/index` | 双端 | 登录/认证 | 否 | 页面标题、协议文案、品牌区 | 登录表单、token、学生认证提交 | `/api/v2/auth/**` | 待指派 | 未迁移（批次C，身份核心） |
| agreement | `/v2/pages/agreement/index` | 双端 | 公开协议与规则阅读 | 否 | 低代码仅配置导航入口，可在 PC 搜索已发布协议并选 `docKey` 直达正文 | 正文与目录由服务端已发布事实提供，不交给装修层改写 | `/api/v2/agreements`、`/api/v2/agreements/{docKey}` | 规则中心 | 原生页及选择器已接通；独立修订与发布验收仍待完成 |
| school-switch | `/v2/pages/school-switch/index` | 双端 | 租户切换 | 否 | 说明文案、样式 | 学校列表、切校提交 | `/api/v2/auth/schools/switch` | 待指派 | 未迁移（批次C，身份核心） |
| content-detail | `/v2/pages/content-detail/index` | 双端 | 内容详情 | 否（部分） | 正文排版、相关推荐区、主题 | 媒体渲染、评论、关注、私信入口 | `/api/v2/contents/*`、`/api/v2/comments` | 待指派 | 未迁移（批次B） |
| publish | `/v2/pages/publish/index` | 双端 | 表单交互 | 否（部分） | 页头、发帖引导文案、话题推荐位 | 发布表单、媒体直传 | `/api/v2/contents`、`/api/v2/media` | 待指派 | 未迁移（批次B） |
| search | `/v2/pages/search/index` | 双端 | 内容展示 | 否（部分） | 热搜/推荐配置区、空态文案 | 搜索执行、历史记录 | `/api/v2/search` | 待指派 | 未迁移（批次A） |
| chat | `/v2/pages/chat/index` | 双端 | 聊天会话 | 否 | 顶部公告条、快捷回复配置位 | 消息收发、撤回、轮询/WS | `/api/v2/dm/**`、`/ws/chat` | 待指派 | 未迁移（批次C，聊天核心） |
| campus | `/v2/pages/campus/index` | 双端 | 内容聚合（公告/活动） | 是（列表区） | 双 tab 版式、卡片样式、头图、主题 | 详情跳转参数合法性 | `/api/v2/announcements`、`/api/v2/activities`、`/api/v2/boards` | 待指派 | 未迁移（批次A，首选） |
| notifications | `/v2/pages/notifications/index` | 双端 | 内容展示 | 是（列表区） | 空态/引导区、卡片样式、主题 | 已读回执、列表分页 | `/api/v2/notifications` | 待指派 | 未迁移（批次A） |
| user-profile | `/v2/pages/user-profile/index` | 双端 | 内容展示 | 否（部分） | 头部卡样式、背景、主题 | 关注/私信动作、内容列表 | `/api/v2/profiles/*`、`/api/v2/contents` | 待指派 | 未迁移（批次A） |
| favorites | `/v2/pages/favorites/index` | 双端 | 内容展示+表单 | 否（部分） | 空态、收藏夹样式、主题 | 收藏夹增删、条目游标分页 | `/api/v2/favorites` | 待指派 | 未迁移（批次B） |
| settings | `/v2/pages/settings/index` | 双端 | 设置 | 否（部分） | 分组标题、说明文案、主题 | 隐私策略档位、钱包开关 | `/api/v2/profile-privacy` | 待指派 | 未迁移（批次B） |
| security | `/v2/pages/security/index` | 双端 | 设置（账号安全） | 否（部分） | 说明文案、安全建议卡 | 改密、会话吊销、MFA | `/api/v2/auth/**` | 待指派 | 未迁移（批次B） |
| feedback | `/v2/pages/feedback/index` | 双端 | 表单交互 | 否（部分） | 引导文案、分类说明卡 | 反馈提交、工单回执 | `/api/v2/feedback` | 待指派 | 未迁移（批次B） |
| editor-preview | `/v2/pages/editor-preview/index` | 仅 H5 | 低代码预览 | 本身即低代码 | 全页（按 Schema 渲染） | 无（只渲染编辑器广播） | 无 REST（BroadcastChannel/postMessage） | 待指派 | 已存在（仅 H5 实时预览） |
| secondhand-order | `/v2/pages-trade/secondhand-order/index` | 双端 | 交易核心（分包） | 否 | 商品详情展示区（图集/卖点/推荐） | 下单、支付、发货、退款、仲裁 | `/api/v2/secondhand/**`、`/api/v2/payments` | 待指派 | 未迁移（批次C，支付/订单核心） |
| secondhand-campaign | `/v2/pages-trade/secondhand-campaign/index` | 双端 | 二手校园专题（分包） | 从低代码导航进入 | 运营可在导航动作中传 `campaignKey`，省略时打开当前专题目录 | 专题排期和商品可见性由服务端裁决 | `/api/v2/secondhand/campaigns` | 二手运营 | 已登记受控原生入口 |
| errand-order | `/v2/pages-trade/errand-order/index` | 双端 | 交易核心（分包） | 否 | 任务展示区、说明卡 | 接单、履约、完结、仲裁 | `/api/v2/errand/**` | 待指派 | 未迁移（批次C，订单核心） |
| listing-publish | `/v2/pages-trade/listing-publish/index` | 双端 | 表单交互（分包） | 否（部分） | 发布引导卡、成色说明 | 商品表单、图片直传、价格 | `/api/v2/secondhand/listings` | 待指派 | 未迁移（批次B） |
| rider-onboarding | `/v2/pages-trade/rider-onboarding/index` | 双端 | 表单交互（分包） | 否（部分） | 权益说明卡、样式 | 资格评估、材料提交 | `/api/v2/errand/rider/**` | 待指派 | 未迁移（批次B） |

> 表中"数据源"仅标注该页现在调用的 V2 API 域；成为低代码数据源时必须另行按《Page Schema v3》的数据源白名单登记 `sourceId`，不允许 Schema 直接引用 URL。

## 3. 首期低代码目标页（新建，非现有页面改造）

首期三个技术验证页面在当前仓库**不存在对应独立页面**，由低代码运行时新建承载：

| pageKey | 路由（规划） | 端 | 模板 | 受控区域 | 原生区域 | 数据源（规划 sourceId） | 迁移状态 |
|---|---|---|---|---|---|---|---|
| home | `/v2/pages/home/index`（H5 与小程序一致，待登记） | 双端 | `campus-home-v1` | 主题、导航、banner、快捷入口、卡片、列表 | 无（纯展示+跳转） | `ds-activity-list`（白名单列表） | 首期技术验证目标 |
| activity-detail | `/v2/pages/activity-detail/index` | 双端 | `activity-detail-v1` | 封面、标题、时间、富文本、报名入口、推荐区 | 登录闸门、报名提交动作 | `ds-activity-detail` | 首期技术验证目标 |
| product-detail | `/v2/pages/product-detail/index` | 双端 | `product-detail-v1` | 图集、标题、卖点、详情、推荐区、购买入口展示 | 库存、价格一致性、支付、订单创建、订单状态、鉴权 | `ds-product-summary`（脱敏） | 首期技术验证目标 |

> `product-detail` 的购买动作只能通过注册的 `native-business-action`（如 `trade:secondhand:order-create`）进入原生交易页，支付/库存/订单状态机不进入 Schema，与手册 §8.3 一致。

## 4. 现有低代码资产盘点（事实）

| 资产 | 位置 | 状态 | 评估结论 |
|---|---|---|---|
| PageTemplate 三表管道 | `server-v2/feige-platform/.../operation/PageModel.java`、`PagePublisher.java`、`port/PageTemplateRepository.java`、`feige-infrastructure/.../JooqPageTemplateRepository.java`、迁移 `V7__community_operation_course_ai.sql` | 已投产（append-only revision、Outbox 异步发布、乐观锁、审计） | 可复用为 v3 发布底座的存储/发布层；schema 目前是 512KB JSON 字符串，需叠加 v3 结构化校验 |
| Admin 页面管理接口 | `openapi.yaml` `/api/v2/admin/pages**`（L3500-3621）；`V2AdminOperationController`、`V2AdminReadController` | 已投产（列表/建草稿/追加草稿/发布/回滚/下线） | 保留；v3 校验在服务端作为发布前校验环节接入 |
| Admin 页面编辑器 | `apps/admin/src/v2/views/page-editor/`（index.vue、usePageEditor.ts、useEditorTheme.ts、preview-sync.ts） | 已有最小闭环（token+pages 文档模型、localStorage 快照、乐观锁保存） | 数据模型需升级为 v3（Regions/Actions/DataBindings） |
| Admin 页面发布视图 | `apps/admin/src/v2/views/page-release/index.vue` | 已有（PUBLISH/ROLLBACK/OFFLINE） | 保留复用 |
| 渲染规范包 | `packages/page-renderer-schema/`（types.ts ~50 block 类型、validation.ts、styles.ts、units.ts、preview-channel.ts） | 已投产（H5 预览在用） | v2 block 模型与 v3 结构不同；validation/styles/units 可借鉴，组件协议需按手册 §4 重建 manifest |
| 小程序 H5 预览页 | `apps/mini-program/src/v2/pages/editor-preview/`（index.vue、renderer.ts、BlockRenderer.vue） | 仅 H5；17/56 block 实际渲染；按钮 disabled 不消费 action | weapp 运行时渲染器缺失，是首期最大实现缺口；BlockRenderer 仅可作为 v3 运行时参考实现 |
| 小程序运行时消费 | 无（`parsePageSchema` 只在 editor-preview 出现） | 缺失 | 需新建运行时拉取/缓存/降级链路（手册 §7.4） |
| 管理后台装修类旧文案 | `packages/i18n/src/locales/zh-CN/admin.json` 的 `pageBuilder`/`miniDecoration` 残留 | V1 遗产，未接 V2 | 不作为实现依据 |

## 5. 缺口与阻断项确认

按手册 §2.3 逐项自检：

1. **页面清单完整性**：`app.config.ts` 全部注册页已逐条登记（21 页 + 3 目标页），无遗漏 → 不阻断。
2. **现有路由识别**：主包/分包/H5 条件注册均已确认（`app.config.ts:12-50`）→ 不阻断。
3. **H5 入口**：同一 Taro 工程 `taro build --type h5`，nginx `docker-v2/nginx/conf.d/mini-h5.conf` 挂载 dist → 已确认，不阻断。
4. **原生核心区域区分**：登录/聊天/支付/订单/切校已在表中标注为不可编排 → 不阻断。

**结论：无阻断项，可进入阶段一（Page Schema v3）。**

## 6. 遗留风险登记

- `editor-preview` 的 `window.postMessage` 监听无 origin 白名单、Admin 侧 `postMessage(msg, '*')`（`preview-sync.ts:40`）——在 v3 运行时实现时必须改为显式 origin 校验。
- `BlockRenderer.vue:197` 本地放行 `data:image/` 与 schema 层拒绝 `data:` 不一致——v3 校验统一收敛。
- 页面负责人列均为"待指派"，由 PM 在评审时落实到人（手册 §2.1 第 4 条要求）。

## 7. 壳页 pageKey 登记（2026-11-10 补齐）

端侧 7 个原生页里已经挂了 `LowcodeShell`（`page-key=`），但这 7 个 key 在 `route-registry.ts` 里**零登记**。表现不是报错而是"安静地不生效"：后台编辑器下拉里没有这些 key ⇒ 运营选不到，配好的 Schema 永远渲染不出来，壳一直走默认插槽。本轮已把它们补进注册表（44 → 51 条），并同步 `route-registry.spec.ts` 的精确键序断言。

| pageKey | 宿主页 | requiresAuth | allowedParams |
|---|---|---|---|
| `publish-shell` | `/v2/pages/publish/index` | 是 | 无 |
| `chat-shell` | `/v2/pages/chat/index` | 是 | `targetUserId` |
| `content-detail-shell` | `/v2/pages/content-detail/index` | 否 | `articleId` |
| `dm-list-shell` | `/v2/pages/dm-list/index` | 是 | 无 |
| `settings-lowcode` | `/v2/pages/lowcode/index` | 是 | 无 |
| `user-profile-shell` | `/v2/pages/user-profile/index` | 否 | `userId`、`from` |
| `search-shell` | `/v2/pages-trade/search/index` | 是 | `scope` |

> 壳页不登记 `h5`：它们只在小程序原生页内部使用，H5 入口沿用宿主页那条登记，避免同一路由出现两条登记、`routeRegistrationFor` 命中顺序变成隐式契约。

