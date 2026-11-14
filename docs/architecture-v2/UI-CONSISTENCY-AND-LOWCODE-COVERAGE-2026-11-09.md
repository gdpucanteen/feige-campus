# 飞鸽校园 UI 一致性与低代码自定义覆盖报告（2026-11-09）

> **时点说明（2026-11-12 晚）**：本文 §0.29 / §0.38 中提到的 `GET/PUT /api/v2/admin/secondhand/risk-reserve`
> 与 `admin.*.riskReserve*` 文案，已随 V181 把平台风险准备金整体拆除而退场；那两节只作当时审查记录，
> 现状以 `docs/operations/ERRAND-V4-FEE-SHARING-DESIGN.md` §12.8.4 为准。

> 结论先行：**"输入框灰块贴黑底"的根因已修完**（令牌 + 29 处输入面 + 低代码渲染层去硬编码），
> **"每根线/每个边框/每个按钮可自定义"已打通到页面级**（四边独立宽/色 + 线型 + 79 处分隔线 +
> 按钮/胶囊令牌化 + 五类按钮变体逐项可配 + `/v2/page-skin` 覆盖 54 个原生页）。
> 仍未完全达成的是**"每个页面都能在低代码里逐节点自定义"**：route-registry 68 个 pageKey
> 对应 **30 套整页模板 + 12 套原生页壳模板**，信息流/发布/帖子详情/私信/会话/通知/收藏/地址簿/话题/搜索/全站聚合搜索/个人主页
> 已有低代码版；设置页在 0.17 补齐隐私区整页模板 + 真实写回，0.18 再把通知/外观/协议/账号
> 四块做成语义区块并升级为**整页 11 块 1:1**，入口切到 `LowcodeShell page-key="settings-lowcode"`
> 整页宿主（未发布回退原生）；0.26 又把钱包/邀请/反馈三页补齐整页模板、专用只读组件与路由入口，
> 0.27 再把帮助与客服补齐为整页模板（FAQ 与原生同源，不另造后端），0.28 把跑腿订单补齐为
> “只读列表 + 回原生写”的整页模板（状态机与履约写动作仍只在原生页），0.29 把二手订单补齐为
> 同一口径的整页模板（9 值交易状态只读、支付/发货/退款/仲裁全部留在原生页），0.30 再把骑手入驻
> 补齐为“资格/档案/收益只读 + 材料/考试/改档案回原生”的整页模板。
> 页面级颜色/圆角/线宽/输入框/按钮外观已可改；节点位置/层级/文案仍需转模板。
> 文案多语言机制已打通到组件 `props` 与页面外壳（`pageMeta.title` / 导航栏 / 分享标题，
> 见 0.20–0.21）；30 套整页模板的页面标题已在 0.23 补齐四语言键，模板内按钮/标题/空态/选项卡/
> 设置说明等可见文案已在 0.24–0.42 补齐（`mini.lcTxt` 共享词池 **209 键 × 4 语言**）。
> 跑腿订单/二手订单/骑手入驻三页原先只有顶部运营位壳：0.25 已把整页化缺口
> 拆成“数据源登记 → 专用只读组件 → 固定写操作动作 → 模板与发布回归”四步，0.26 完成了前两步中的
> 钱包/邀请/反馈三项，0.27 完成帮助页，0.28 完成跑腿订单的只读整页，0.29 完成二手订单的只读整页，
> 0.30 完成骑手入驻的只读整页；三页的写动作（履约/交易/入驻写回）仍只在原生页执行，不做假整页。

## 0. 第二轮增量（同日，用户授权"打磨到极致"后）

### 0.1 底栏边框进入可配置（切片 A，已全绿）

`NavConfigPayload / NavConfigClient / AdminNavConfig / AdminNavConfigUpdateRequest` 各加
`borderWidth`（0–16rpx）、`borderColor`（`#rrggbb`）、`borderLineStyle`（solid/dashed/dotted）；
后台「底部导航」面板新增粗细滑杆、线型单选、颜色选择与色块；端上 `navBorderCss()` 统一折算
`rpx→px` 且下限 1px（1rpx 在部分设备会消失），无边框统一输出 `0px solid transparent`
（H5 inline `none` 会被样式系统清空反而透出默认边框）。服务端配置缓存同步从 60s 降到 10s，
多实例部署下保存后最多 10 秒收敛；小程序冷启动、登录、回前台都会补拉一次。

### 0.2 原生页皮肤（切片 B）：让 54 个原生页也有"页面级外观开关"

低代码只覆盖 9 套模板，而 `app.config.ts` 注册了 54 个页面。若只往 `templates.ts` 加模板、
真实页面不消费，就是假闭环。因此先打通"页面级令牌覆盖"通道：

- 契约：`PageSkinTokens`（36 个颜色键 + 13 个长度键：基础 25+10，本轮补 5 类按钮变体 11 色 + 3 长度）、`PageSkinCatalog`、
  `AdminPageSkinCatalog`、`AdminPageSkinUpdateRequest`；`GET /api/v2/page-skins`、
  `GET/PUT /api/v2/admin/page-skins`（复用 `miniapp.editor` 权限，PUT 带幂等键与
  `expectedVersion`）。
- 服务端：`PageSkinService`（白名单、HEX/整数/上限校验、空值=撤销该 token、10s TTL 缓存）、
  `JooqPageSkinRepository`（单行 JSON + CAS）、两个控制器；迁移 `V160__page_skin_config.sql`
  与回滚 `U160__page_skin_config.sql`。
- 小程序：`shared/page-skin.ts` 按当前路由算 `pageKey`，weapp 写 `page-meta page-style`、
  H5 写 `documentElement`；颜色映射 `--feige-*`，长度按 rpx / H5 px 折算；
  `theme.ts` 与 `app.ts` 在启动、登录、回前台时刷新（10s 去重）。
- 后台：`/v2/page-skin` 三栏面板（54 页按 5 组分类、49 个 token 按 8 组渲染、手机壳浅/深实时预览、
  从其他页复制、恢复缺省、逐 token 预检、409 冲突提示）。

### 0.3 "每根线、每个按钮"继续收口

- 79 处 `border-top/bottom: 1rpx solid var(--feige-hairline)` 改为
  `var(--feige-divider-width) solid var(--feige-divider-color)`，页面皮肤里改分隔线宽/色**真的会生效**。
- `.feige-pill`、信息流发布胶囊、帖子详情关注/组局按钮、引导页主按钮切到
  `--feige-btn-bg/text/radius/border-*`，按钮皮肤不再只作用于 `.feige-button`。
- 裸色值基线从 **43 文件 / 119 处**降到 **13 文件 / 31 处**，剩余均为遮罩层、画布绘制、
  微信品牌绿与主题预览壳等不该令牌化的位置。

### 0.4 补齐"有后端能力没有入口"：学生认证中心 + 板块内容流

新增 `apps/mini-program/src/v2/pages-trade/verification/index.vue`：当前认证状态（未认证/审核中/
已认证/已驳回/已过期/已撤销）+ `listMyVerifications` 历次提交记录（提交时间、审核时间、预留审核截止、
驳回原因、撤销原因），被驳回可直接回 auth 页重新提交。入口：`profile` 认证标签、
`auth` 认证状态卡。此前 `listMyVerifications` 全仓零引用，被拒用户看不到原因。

新增 `apps/mini-program/src/v2/pages-trade/board/index.vue`：板块内容流，按 `boardId` 消费
`content.listContents` 游标分页，卡片进帖子详情；校园页板块卡片从"只能看名字"变为可点入。

### 0.5 新增机械护栏：页面 ↔ 皮肤目录一一对应

`scripts/v2/check-page-skin-coverage.mjs` 对比 `app.config.ts` 与 `page-catalog.ts`：
页面缺皮肤条目、或目录指向不存在的页面、或 key 重复，直接失败。当前 **54 页面 = 54 条目**。
`package.json` 新增 `check:page-skin`。

### 0.6 本轮验证状态（如实记录）

> 下表是 **2026-11-09 当时的读数**，用于证明那一轮改了什么、哪些是红的；不是当前基线。
> 当前基线见 0.26 末段（低代码契约 154、小程序 lowcode 34 文件 / 376、Java 33、管理端 97）。

| 项 | 结果 |
| --- | --- |
| `packages/api-contract` vitest | 214 用例 208 通过 / 6 失败：路由表路径与方法集合、金额 `currency` 同级豁免、写操作规模、错误码目录、管理端角色、`TypeScript 生成物`（`ROUTE_TABLE` 仍要求 `/api/v2/admin/errand/fee-sharing-config`，当前 `openapi.yaml` 已无该路径）。6 项全部指向 `contract.spec.ts` 手抄表与并行在途契约的差异，本轮未改在途契约。低代码与皮肤相关 `component-registry.spec.ts` 26/26、`templates.spec.ts` 25/25、`data-source-registry.spec.ts` 7/7、`route-registry.spec.ts` 14/14、`templates-valid.spec.ts` 2/2、`generated-sync.spec.ts` 3/3 全绿 |
| 小程序低代码单测 | `src/v2/lowcode` 29 文件 / 331 用例全绿（新增 textarea 输入上抛、输入/选择本地态保持、地址选择器空选项/令牌缺省、输入面源码门禁；路由矩阵、token 完整性、动作跳转目标存在性均绿） |
| 小程序构建 | `pnpm build:mini` 通过（仅 `common.js` 960 KiB 体积告警） |
| 服务端低代码预检 | `LowcodeSchemaPrecheckTest` 31/31（P1 五 pageKey + 三页新壳 pageKey 均过预检；14 个数据源字段表已与前端注册表对齐；新增 `declaredPageKey` 只认已支持 schemaVersion） |
| 编辑器样式面板 vitest | `panel.spec.ts` 25 + `fallback-canvas.spec.ts` 15 = 40/40（9 枚新边框键自动出控件） |
| 小程序单测 | `page-skin` 6 + `button-variant-tokens` 6 + `nav-config` 12 + `custom-tab-bar` 12 + `app.h5` 36 = 72/72；变体门禁断言五类按钮只重映射令牌、无硬编码色/边框 |
| `pnpm type-check` | 9/9 通过（api-contract / mini-program / admin / ui / i18n / api-core） |
| `apps/admin` page-release vitest | 18/18（模板行自动含 19 套整页 + 6 套壳） |
| `check-ui-tokens` | 通过（96 个样式文件，裸 hex 未超基线；输入类控件无 `surface-muted` 底色） |
| `check-page-skin-coverage` | 通过（54/54） |
| `check-contract-sync` | **未通过（1 项，非本轮）**：`CLIENT_DESCRIPTOR_GROWTH` 54 > 53（`apps/mini-program/src/v2/shared/nav-config.ts:150` 导航项数据字段）。上一轮读到的 8 项 `errand-fee-sharing` 处理器/参数差异，已随并行在途契约变动消失；本轮未抬高棘轮、未改在途业务 |
| `check-docs-index` | 通过（137 份 md 均登记；新增 `operations/V2-LOWCODE-PUBLISH-SYNC.md`） |
| `check-v2-migrations` | 通过（工作树 V1..V166 / 166 迁移 / 166 回滚，链上 HEAD 159） |
| `check-schema-catalog` | **通过**：166 张建表 / 165 目录行 / 孤儿表 0（上限 0），主代码 1120 个 `.java` 全部扫描；上一轮的 `errand_fee_sharing_settings` 孤儿已随并行在途迁移变动消失 |
| `i18n verify-all` | **上一轮读数未通过（3 处），本轮未复跑**：3 处均在在途 `errand-fee-sharing` 的 `admin.v2.errandConfig.feeSharingPreview*`（ja-JP/zh-TW）；`verify-all` 会重写 `packages/i18n/src|dist/locales/**`，本轮新增能力不涉及后台 i18n 资源，故不触发该副作用 |
| 服务端主代码 `compile` | 通过（含 PageSkin 4 类、LowcodeSchemaPrecheck） |
| 服务端 PageSkin 测试 | `PageSkinServiceTest` 8/8、`V2PageSkinClientControllerTest` 3/3、`V2AdminPageSkinControllerTest` 5/5（合计 16/16；新增变体 token 归一用例） |
| 按钮变体令牌一致性 | 契约 36 色 + 13 长度 = 服务端 `COLOR_TOKENS`/`LENGTH_TOKENS` = 管理端 `SKIN_TOKEN_GROUPS` 49 枚，三方逐键比对无缺无多 |
| 服务端 NavConfig 测试 | `NavConfigServiceTest` 9/9（含 10s TTL 命中） |
| Flyway V160 | 未执行（需起服务连库） |

### 0.7 第三轮增量（"按顺序全部做完"）：MFA / 权限 / 支付退款 / 跑腿评分

第三轮起点是上一轮列的 6 项"有后端无页面"。复核后分两类落地：4 项确为缺口，2 项旧结论不成立。

**A. 两步验证 + 我的权限（真缺口，已闭环）**

- 契约黑洞修复：`MfaEnrollRequest / MfaEnrollChallenge / MfaVerifyRequest / MfaVerifyResult`
  原为空的 `type: object`，前端拿到的 `schema.d.ts` 是无字段空对象；本轮补成真实属性
  （method / currentPassword / challengeId / verifyRequired / provisioningUri / expiresAt /
  code / verified / recoveryCodes）。
- 新增 `MfaStatusView{enrolled, method}` 与 `GET /api/v2/auth/mfa/status`（operationId
  `authMfaStatus`）。V2 域层只支持 TOTP，SMS 走 `CAPABILITY_NOT_CONFIGURED`；绑定要求再次校验
  当前口令；非管理员查状态返回 `ACCESS_DENIED`。
- `AuthPermissionsView` 增加 `isAdmin`（required），服务端 `V2AccountRecoveryController`
  写 `actor.isAdmin()`；小程序据此决定是否展示 MFA 自助入口。
- `security` 页新增两个区块：**我的权限**（只读展示 source / roleName / 权限 label+key，
  含空态/失败重试）与**两步验证**（`idle → password → challenge` 三步状态机，展示可复制的
  TOTP 密钥，`CONFLICT`=已绑定、`ACCESS_DENIED`=非管理员均给人话文案）。
- i18n：`mini.security` 新增 30 键，四语（zh-CN / en-US / zh-TW / ja-JP）全部补齐；
  支付与评分文案同样四语齐备。

**B. 支付/退款详情（修正旧结论：二手退款不是缺口）**

- 复核发现 `secondhand-order/index.vue` 早已完整消费
  `requestSecondhandRefund / rejectSecondhandRefund / withdrawSecondhandRefund /
  openSecondhandArbitration`，退款理由、补充说明、协商倒计时、拒绝留痕都在页面上；
  上一轮"二手退款无页面"的结论作废。
- 真实缺口是通用资金详情：`money.refundPayment / getRefund` 零页面消费，`getPayment`
  仅被 `payment-flow` 轮询间接使用。本轮新增：
  - `pages-trade/payments/index.vue`：`listPayments` 游标列表（业务类型/状态/渠道/已退金额）。
  - `pages-trade/payments-detail/index.vue`：单笔支付详情 + 退款单状态；仅对非担保型支付
    （`WALLET_TOP_UP`）给"申请退款"按钮，金额用 `parseYuanToMinor` 转分、以剩余可退额为上限，
    提交走 `refundPayment`（客户端不重试换 key），刷新走 `getRefund`。
  - 钱包页新增"支付记录"入口；二手/跑腿/活动资金在担保户，页面明确引导回对应订单页，
    不摆一个必败 409 的按钮。
- 新页面同时登记 `app.config.ts` 与 `page-catalog.ts`，`check:page-skin` 从 52 升到 54。

**C. 跑腿评分汇总（真缺口，已闭环）**

- `errand-order` 详情页新增"评分与评价"卡：`getErrandRatingSummary(对方 accountId)` 展示
  平均星级与评价条数；`getErrandOrderRating(orderId)` 展示我的评价/对方评价，对方在互不可见
  窗口内时如实显示"暂不展示"。两个函数此前全仓零消费。
- 列表页不逐卡打聚合接口（避免 N 次请求），只在详情页取一次。

**D. 搜索聚合 + 内容审核（复核后不成立）**

- `search` 页已有内容/用户/商品/跑腿四个分域 tab，分别消费 `searchContents / searchUsers /
  listings / openErrandOrders`，等价覆盖聚合搜索的用户感知能力；`aggregateSearch` 是后端
  一次返回多域的优化入口，不再单做"聚合页"制造重复入口。
- 管理端 `views/content-review/index.vue` 已在 `router` 注册，`moderateContent` 在
  行内审核动作中真实调用；"管理端无内容审核页"的旧结论作废。

**E. 第三轮验证（实测）**

| 项 | 结果 |
| --- | --- |
| `apps/mini-program` type-check | 通过（MFA/权限/支付/评分全部纳入） |
| `apps/admin` type-check | 通过（page-catalog 54 条） |
| `identity.spec.ts` | 13/13（含 `mfaStatus` GET 契约路径） |
| `security/index.spec.ts` | 21/21（新增我的权限只读展示、MFA TOTP secret 解析 2 例） |
| `V2IdentityEndpointTest` | 18/18（新增 `/auth/mfa/status` 用例） |
| `MyPermissionsEndpointTest` | 3/3（新增 `$.isAdmin=false` 断言） |
| `check-page-skin-coverage` | 通过（54/54） |
| `check-contract-sync` | 通过（未登记差异 0） |
| `packages/api-contract` vitest | 198/202（4 条失败仍为在途 `errand-fee-sharing`，与第三轮无关） |
| `pnpm --filter @feige/i18n verify-all` | 通过（四语 key/参数/占位/源码引用全绿；25230 个字符串键 × 3 语言插值一致） |
| `pnpm build:mini` | Webpack 编译成功（仅 `common.js` 体积告警） |
| 服务端 `compile` | 通过 |

仍未实测：真机/H5 视觉验收、Flyway V160 执行、低代码模板节点级覆盖（见第 3 节）。

### 0.8 第四轮增量（"继续做，把能做的做完"）：高频页低代码模板 + 真实数据源

**A. 5 套高频页模板（模板 9 → 14）**

- `feed-v1`（`feed-lowcode`）：页头 + 信息流 `data-list` + 空态 + 发布按钮；列表绑 `ds-content-feed`，
  行点击把 `id` 作为路由参数跳 `content-detail-lowcode`，发布走原生 `content:post:create`。
- `publish-v1`（`publish-lowcode`）：发布引导卡 + 说明 + 原生发布器按钮；不在低代码里重造草稿/图片/话题。
- `content-detail-v1`（`content-detail-lowcode`）：标题 `text` 绑 `ds-content-detail` 的 `title`，
  正文 `rich-text` 绑 `body`，评论 `data-list` 绑 `ds-content-comments`；正文可配字号/行高/颜色。
- `dm-list-v1`（`dm-list-lowcode`）：会话 `data-list` 绑 `ds-dm-conversations`，发起私信走 `social:dm:new`，
  行点击带 `conversationId + peerUserId` 跳 `chat-lowcode`。
- `chat-v1`（`chat-lowcode`）：消息 `data-list` 绑 `ds-dm-messages`，"去回复"走 `social:dm:open`，
  目标用户从路由参数 `targetUserId` 取。

**B. 5 个真实数据源（4 → 9）**

`ds-content-feed`（`GET /api/v2/feed`）、`ds-content-detail`（`GET /api/v2/contents/{id}`）、
`ds-content-comments`（`GET /api/v2/contents/{id}/comments`）、`ds-dm-conversations`
（`GET /api/v2/dm/conversations`）、`ds-dm-messages`（`GET /api/v2/dm/conversations/{id}/messages`）。
字段白名单按 openapi 真实 DTO 投影：内容含 `author/topics/stats/hotScore`，评论不含举报字段，
会话含 `peerHandle/pendingRequest/pinned/muted`，消息含 `recalled/readStatus`。
`ds-dm-messages` 的 query 名是 `conversationId`，后端路径占位符是 `{id}`，用 `pathParam` 解耦。

**C. 路由 / 动作 / 别名 / 组件能力**

- 路由登记 30 → 35；H5 别名 9 → 14；原生动作 6 → 8（`social:dm:new`、`social:dm:open`），
  服务端 `LowcodeSchemaPrecheck.NATIVE_ACTIONS` 同步加两条。
- `text` 放开 `props.content` 绑定、`rich-text` 放开 `props.markdown` 绑定，并补 `states` 能力；
  帖子标题与正文才能灌真实值，而不是静态示例。
- `LowcodeDataList` 的标题/描述兜底增加 `peerHandle / handle / body` 与
  `lastMessagePreview / excerpt`，避免会话/评论/消息列表首行全变占位。
- 模板长度样式统一 `{ value, unit: 'rpx' }`；`token:bg` 修正为 `token:background`；
  动作目标 `/v2/pages-trade/dm-new/index` 与 `app.config.ts` 实际注册对齐。

### 0.9 第五轮增量（"继续"）：原生页壳槽位接线 + 返回动作

**A. 三个原生高频页接上低代码壳槽位**

| 原生页 | 槽位 pageKey | 接管方式 | 未发布时的行为 |
| --- | --- | --- | --- |
| 帖子详情 | `content-detail-shell` | 主帖卡上方插入运营位 | 槽位自闭合，不渲染任何东西 |
| 消息列表 | `dm-list-shell` | 整体替换页头（标题 + 发起私信） | 渲染原 `v2-dm-list__header`，逐像素不变 |
| 聊天 | `chat-shell` | 原生聊天栏上方插入运营位 | 槽位自闭合；返回/搜索/更多保留原生 |

`content-detail` 与 `chat` 采用"上方运营位"而不是替换业务芯：聊天栏的搜索、⋯ 菜单和返回
是导航能力，搬进低代码后一旦漏配就会出现"点不动"的缺口；把可配区放在原生栏上方，
既满足运营改公告/加提示，又不牺牲原生导航。`dm-list` 页头没有额外能力，才允许整体替换。

**B. 壳模板（不是整页模板）**

- `templates.ts` 新增 `LOWCODE_SHELL_TEMPLATES` 与 `shellTemplateCatalog()`：
  `content-detail-shell-v1`、`dm-list-shell-v1`、`chat-shell-v1`，各带 `shellFor` 标明宿主页。
- 壳模板不混进 `LOWCODE_TEMPLATES`（整页模板计数不含壳；第六轮扩到 6 套壳），因此不参与
  `route-entry-matrix.spec.ts` 的"模板必须指向低代码宿主 + H5 别名"矩阵；
  但 `validateLowcodeTemplates()` 与 `instantiateTemplate()` 已同时覆盖壳模板，
  后台从模板新建时可直接实例化。
- 后台 `page-release/index.vue` 的模板行改为整页模板 + 壳模板合并目录。
- 服务端 `LowcodeSchemaPrecheck.PAGE_ROUTES` 补三条壳 pageKey（h5 分别是
  `/content-detail-shell`、`/dm-list-shell`、`/chat-shell`，miniProgram 指向宿主原生页），
  否则壳 schema 会在发布预检被当"未登记页面"误杀。

**C. 第 10 类动作 `back`（返回上一页）**

- 契约：`ACTION_TYPES` 9 → 10、`ACTION_RULES.back = { required: [], allowed: [] }`、
  `action-registry` 新增 `displayName: '返回上一页'` 的无字段表单、openapi enum 同步并重新
  `pnpm api:generate`。
- 运行时：`ActionPlatform.navigateBack()`；执行器 `case 'back'`；
  Taro 适配器 `navigateBack()` 失败时兜底 `switchTab('/v2/pages/feed/index')`——信息流是 tabBar 页，
  只有 `switchTab` 能落地，`navigateTo/reLaunch` 到 tabBar 页都会失败。
- 服务端：`LowcodeSchemaPrecheck.ACTION_TYPES` 与 `ACTION_CONFIG_KEYS` 同步；
  该表正好 10 对，**再加第 11 类动作必须把 `Map.of` 改成 `Map.ofEntries`**。
- 护栏：`shell-slots.spec.ts` 静态断言三页都有槽位且已 import；动作/适配器各补一条行为用例。

### 0.10 第六轮增量（"继续"）：P1 高频页批次一（通知/收藏/地址簿/话题/话题流）

本轮把阶段 C 的八页里**数据面最干净、能直接绑定真实契约**的五页先做成整页低代码模板。
选择标准不是"页面看起来简单"，而是"有没有一个端点能一次给出整页列表，且字段能安全投影"：

| 模板 | pageKey / H5 别名 | 真实数据源（openapi 端点） | 写操作去哪 |
| --- | --- | --- | --- |
| `notifications-v1` | `notifications-lowcode` / `/notifications-lowcode` | `ds-notifications` → `GET /api/v2/notifications` | 按钮回原生 `pages-trade/notifications`（已读/置读仍由原生处理） |
| `favorites-v1` | `favorites-lowcode` / `/favorites-lowcode` | `ds-favorite-folders` → `GET /api/v2/favorites/folders` | 按钮回原生 `pages-trade/favorites`（新建/改名/条目管理） |
| `address-book-v1` | `address-book-lowcode` / `/address-book-lowcode` | `ds-address-book` → `GET /api/v2/addresses`（无游标，一次拉全） | 按钮回原生 `pages-trade/address-book`（新增/置顶/删除） |
| `topics-v1` | `topics-lowcode` / `/topics-lowcode` | `ds-topics` → `GET /api/v2/topics` | 行点击进 `topic-feed-lowcode`（`topicId` 取行 `id`） |
| `topic-feed-v1` | `topic-feed-lowcode` / `/topic-feed-lowcode` | `ds-topic-feed` → `GET /api/v2/topics/{id}/contents` | 行点击进 `content-detail-lowcode`（`id` 取行 `id`） |

设计取舍：

- **低代码负责"看得见的部分"，写操作不重造**。通知已读、收藏夹增删改、地址新增/置顶都是
  状态迁移型写操作，重造一遍等于把幂等、乐观锁、权限校验复制到第二套实现；模板用按钮把用户
  送回原生页，展示层可自由改文案/颜色/间距/卡片/分隔线，功能路径保持唯一。
- **数据源字段只取渲染层真正能表达的列**。`data-list` 每行只渲 title → description → price →
  status 四行（见 `LowcodeDataList.vue`），因此：
  `snippet` 进入 description 兜底；`pointName` 进入 title 兜底；`doorDetail` / `phoneMasked`
  进入 description 兜底。`actorIds` 是内部用户 ID 组合，**刻意不登记**（只给展示用 `actors`），
  与收藏夹 `visibility`、地址 `phoneMasked`（服务端脱敏）一致，保持脱敏面。
- **话题两层路由参数全程可追**：`topics-v1` 的行点击把 `{ type: 'item', value: 'id' }` 写进
  `topicId` → `topic-feed-lowcode` 的路由白名单允许 `topicId` → 数据源上下文键也叫 `topicId`
  （契约路径占位符是 `{id}`，用 `pathParam: 'id'` 解耦），再点击进内容详情。
- **服务端预检同步扩表**。`LowcodeSchemaPrecheck.PAGE_ROUTES` 新增五条；
  `DATA_FIELDS` 原先只登记 4 个旧数据源，导致已有 9 个数据源里 5 个在服务端"未注册"、
  发布会被误杀。本轮把 **14 个数据源字段表**一次性补齐，并新增用例：
  五个新 pageKey 放行、`ds-notifications.snippet` 放行、`actorIds` 拒绝。
- **前端数据源字段兜底**：`LowcodeDataList` 的 `titleOf` 增加 `pointName`，`descriptionOf`
  增加 `snippet` / `doorDetail` / `phoneMasked`；这只影响"字段存在但通用标题为空"的行，
  不改变原有二手/活动/内容的渲染顺序。
- **H5 别名与路由矩阵**：`H5_LOWCODE_ALIASES` 14 → 19 条；五个 pageKey 的 `miniProgram`
  统一指向 `/v2/pages/lowcode/index`，`route-entry-matrix.spec.ts` 自动纳入；
  `topic-feed-lowcode` 允许参数只有 `topicId`。
- **后台零改动即生效**：`page-release` 合并整页 + 壳模板目录，五套新整页与三套新壳自动出现；
  `page-editor-v3` 的"从模板新建"只列整页模板（壳用于已有宿主，不走新建页流程）；
  `page-release/index.spec.ts` 18/18 仍绿。

**D. 剩余三页先补壳槽位（不硬造假整页）**

`user-profile` / `settings` / `search` 三页原先把"顶部壳（低代码可配区）"只写成注释，
没有真正接 `LowcodeShell`。本轮补三个壳模板与宿主接线：

| 宿主原生页 | 壳 pageKey / 模板 | 壳内默认块 | 未发布时 |
| --- | --- | --- | --- |
| 个人主页 | `user-profile-shell` / `user-profile-shell-v1` | 公告条（资料归属/举报提示） | 槽位自闭合，逐像素不变 |
| 设置 | `settings-shell` / `settings-shell-v1` | 说明条（设置保存范围） | 同上 |
| 搜索 | `search-shell` / `search-shell-v1` | 提示条（搜索维度说明） | 同上 |

> 0.18 更新：设置行已升级为 `settings-lowcode` / `settings-v1` 整页宿主，旧 `settings-shell`
> 模板与路由已整体下线；本节其余两行仍保持"顶部壳 + 原生主体"。

三页的搜索框、四档私信策略、主题/字号选择、关注/举报/私信按钮全部保留原生——
这些控件一动就牵状态机，壳槽位只接管"上方可放运营内容"的位置。
`lowcode-render` 的 `shell-slots.spec.ts` 从 3 页扩到 6 页，服务端 `PAGE_ROUTES` 同步
三条壳 pageKey（h5 `/settings-shell` `/search-shell` `/user-profile-shell`），
Java 新增用例逐条过发布预检。至此阶段 C 剩余三页**顶部可配、主体不再假装可配**。

**未纳入本批整页模板的三页（说明原因，不假装做完）**

- `user-profile`：本轮（0.14）已补 `GET /users/{id}/profile` 只读公开资料端点 +
  第 21 套整页模板，不再需要"聚合投影"；关系/评分/橱窗仍是分块数据源，模板只取公开昵称、
  认证态、帖子与在售闲置，不硬拼评分卡与关注计数。
- `settings`：设置项大部分是本地状态 + 多个写端点，需要先做读写聚合与状态机；
  `search` 已在 0.13 打通"表单值 → 数据源入参"并出模板，此条只剩 settings。

## 0.11 按钮变体令牌补齐（本轮追加）

之前只有主按钮（`btnBg/btnText/btnBorderColor`）进了页面皮肤，`.feige-button--soft / --plain /
--ghost / --danger / --ghost-danger` 仍是硬编码，等于"五类次级按钮在后台改不到"。
本轮把变体也切成令牌，并登记进契约、服务端白名单和后台面板：

| 变体 | 新增可配令牌 | 缺省来源 |
| --- | --- | --- |
| 软底 `--soft` | `btnSoftBg` / `btnSoftText` | `surface-muted` / `text-secondary` |
| 朴素 `--plain` | `btnPlainBg` / `btnPlainText` | `surface-muted` / `text-secondary` |
| 描边 `--ghost` | `btnGhostText` / `btnGhostBorderColor` / `btnGhostBorderWidth` | `primary` / `primary` / 2rpx |
| 危险 `--danger` | `btnDangerBg` / `btnDangerText` / `btnDangerBorderWidth` | `danger-bg` / `danger` / 0rpx |
| 描边危险 `--ghost-danger` | `btnGhostDangerBg` / `btnGhostDangerText` / `btnGhostDangerBorderColor` / `btnGhostDangerBorderWidth` | `surface` / `danger` / `danger` / 2rpx |

实现方式是"变体类只改局部 CSS 变量，基础 `.feige-button` 继续读同一组 `--feige-btn-*`"，
因此不会出现两份按钮样式；页面皮肤把令牌写到页面根节点后，变体自动跟随。
契约 `PageSkinTokens` 增加 11 色 + 3 长度，`PageSkinService` 白名单、管理端
`token-groups.ts` 的"按钮变体"分组逐项对齐；`api:generate` 已重生成 `schema.d.ts`。
未覆盖时默认值全部指向既有令牌，浅色/深色外观与改造前一致。
新增 `button-variant-tokens.spec.ts` 作为回归门禁：五类变体块只允许出现 `--feige-btn-*` 重映射，
出现 `background/color/border` 字面量或硬编码颜色即红。

## 0.12 低代码运行时输入面修复（本轮追加）

这一轮没有继续铺模板，而是把低代码运行时的输入面逐组件复查了一遍。发现并修掉五个真实缺陷，
都属于"后台能配、端上却不生效"的类型：

| 缺陷 | 位置 | 现象 | 修法 |
| --- | --- | --- | --- |
| 输入/选择后视觉回退 | `LowcodeFormInput.vue`、`LowcodeAddressPicker.vue` | 组件只 `emit`，模板直接绑 `props.value`；父层（`LowcodeNode`/`formValues`）不回写，重渲染就把用户刚输入的字/刚选中的地址冲回旧值 | 各加本地 `innerValue`，仅在外部 `value` 真正变化时 `watch` 同步；输入/选择立即更新本地态并上抛 |
| 长文本字段不进表单 | `LowcodeFormInput.vue` `textarea` 分支 | `<textarea>` 没有 `@input`，用户输入不 `emit('input')`，页面级 `formValues` 看不到该字段，`form-submit` 的 `fieldMapping` 对长文本恒为空 | 补 `@input="onInput"`；`onInput` 类型放宽到 `HTMLInputElement \| HTMLTextAreaElement` |
| 地址选择器白底 | `LowcodeAddressPicker.vue` 默认 props | 缺省 `bgColor: '#ffffff'`，深色页面上是一块刺眼白块，且与 `form-input` 的 field 令牌不一致 | 缺省改 `var(--feige-field-bg)` / `var(--feige-field-border)` |
| 空选项/未匹配值崩溃 | `LowcodeAddressPicker.vue` `selectedIndex` | `Math.max(0, findIndex)` 在无选项或值不匹配时返回 0，随后 `options[0].label` 抛 TypeError | 先判断 `index >= 0`，`selectedLabel` 用 `options[index]?.label` 兜底 |
| 边框线型不可编 | `component-registry.ts` `form-input` `styleSchema` | 运行时读 `style.borderStyle` 画 solid/dashed/dotted，但注册表没放行该字段，后台面板不出现，等于"端上支持、编辑器配不了" | `styleSchema` 加入 `borderStyle`，并加契约定向用例 |

另外把 `LowcodeFormButton` 的缺省字色从硬编码 `#ffffff` 改为 `--feige-on-cta`：CTA 底色是页面皮肤可配的，
若运营把 CTA 调成浅色，白字会直接看不见；`on-cta` 令牌就是为这种反色场景准备的。

验证：`LowcodeFormInput.spec` + `LowcodeFormButton.spec` + `lowcode-core-components.spec` = 25/25，
`lowcode-input-surface.spec` 源码门禁 3/3，`component-registry.spec` 26/26（含 form-input `borderStyle` 定向用例），
`src/v2/lowcode` 全量 29 文件 / 331 用例全绿。

新增 `lowcode-input-surface.spec.ts` 作为源码级门禁：`input`/`textarea` 必须都有 `@input`，
`LowcodeFormInput` 缺省面必须是 `--feige-field-bg`，`LowcodeAddressPicker` 缺省必须是
`--feige-field-bg`/`--feige-field-border` 且不得出现 `bgColor: '#ffffff'`，`LowcodeFormButton`
缺省字色必须是 `--feige-on-cta`。`check-ui-tokens` 只扫 CSS，扫不到这些写在 `<script setup>` 里的缺省值，
所以这道门禁是必要的补位。

## 0.13 搜索整页模板化：打通"表单值 → 数据源 query"（本轮追加）

搜索页此前只有一个顶部壳（`search-shell`），主体仍是原生页。卡点不在"缺模板"，而在运行时
取数入参通路缺失：数据源上下文只从 `routeContext` 按 `contextParam.key` 取值，`formValues`
只被 `form-submit` 动作读取；取数器也没有 query 注入面，缓存键不含 query —— 换关键词会命中
同一页缓存。照这种状态硬加模板，搜索框就是装饰。

### 通路设计（三层，不新增动作类型）

1. **注册表声明上下文来源**：`LowcodeDataSourceContextParam` 扩三个可选字段
   `source?: 'route' | 'form'`（默认 route）、`in?: 'path' | 'query'`（默认 path）、
   `required?: boolean`（默认 true）。详情类数据源行为完全不变；只有搜索类显式声明
   `source:'form', in:'query', required:false`。
2. **取数器按来源组装 query**：`data-source-fetcher.ts` 先建 `{cursor, limit}`，再遍历
   `contextParams`。`required:false` 且值为空/纯空白时**直接返回空页不发请求**（空关键词不该撞
   一个必然 400 的请求）；`in:'query'` 写入 query，否则沿用路径占位替换。缓存键改为把整条
   query 排序序列化后拼入，`q` 与 `cursor`/`limit` 同权。
3. **组合式按表单值重取**：`use-lowcode-page.ts` 的 `pickContext` 按
   `contextParam.source === 'form' ? formValues.value[key] : routeContext[key]` 取值（详情页
   路由参数不会串进搜索，搜索表单值也查不了详情）；`formContextKeys(schema)` 聚合本页所有
   `source:'form'` 的 key，`setFormField` 命中这些 key 时走 **300ms 防抖**后 `loadData`；普通表单
   （跑腿地址/费用等）没有此类绑定故不触发。新增 `dataLoadSeq` 代际号，旧请求回来若
   `seq !== dataLoadSeq` 直接丢弃，避免并发输入时旧关键词覆盖新结果。

### 新增模板与配套

- 数据源 `ds-search-contents`（`内容搜索结果`）：`GET /api/v2/search/contents`、`cursor` 分页、
  10s 缓存、失败态 `empty`，字段即 `CONTENT_FIELDS`；`q` 声明
  `{ pattern:'^.{1,64}$', source:'form', in:'query', required:false }`。
- 模板 `search-v1`（`search-lowcode`）：顶栏返回 + `form-input`（`fieldKey:'q'`，placeholder
  "搜索帖子、话题，输入即搜"，左右各 24rpx 外边距）+ `data-list`（绑 `ds-search-contents`，
  行点击进 `content-detail-lowcode`）+ `load-more`。`form-input` 的 `styleSchema` 本轮补放
  `marginLeft`/`marginRight`（此前只有上下/整体外边距，运营做不出页边距）。
- 路由：`route-registry` 40 → 41 条；`H5_LOWCODE_ALIASES` 19 → 20 条；
  Java `LowcodeSchemaPrecheck.PAGE_ROUTES` / `DATA_FIELDS` 同步。

### 空态与分页（顺手修掉的两个"看起来有、其实没有"）

- **空态文案可配**：`data-list` 新增 `emptyText`（契约 `propsSchema` 0–40 字 + 组件 prop +
  `LowcodeNode` 透传）。搜索页配"输入关键词开始搜索"，不再叠加独立 `empty-state` 造成
  "暂无数据 + 输入关键词开始搜索"双空态。
- **全量去双空态**：其余 10 处带独立 `empty-state` 的模板（通用列表、二手、信息流、私信列表、
  会话、通知、收藏夹、地址簿、话题、话题流）全部改为 `data-list` 的 `emptyText`，并删除
  对应 `empty-state` 节点。`empty-state` 组件仍保留在注册表里供运营手动拖入，但**内置模板
  里已归零**——`data-list` 无数据时自己就渲染空态，再叠一个必然出现两个"暂无数据"。
  各模板空态文案：通用"暂无内容，点击下方按钮发布第一条"、二手"还没有闲置，点击下方按钮
  发布第一件"、信息流"还没有内容，发一条动态让同学看到你"、私信"还没有私信，从主页或商品
  详情发起对话"、会话"还没有消息，去原生聊天页发出第一条"、通知"暂无通知，互动与系统提醒
  会出现在这里"、收藏"还没有收藏夹，在原生收藏页新建第一个"、地址"还没有地址，新增后跑腿
  与二手自取可用"、话题"暂无话题，话题由管理侧维护，稍后再来"、话题流"话题下还没有内容，
  发布时带上该话题"。
- **load-more 真正翻页**：`load-more` 新增 `sourceId`；点击先上抛 `load-more` 事件让页面按
  当前游标取下一页，再照常触发节点 tap 动作（埋点不丢，`@tap.stop` 防重复）。
  `use-lowcode-page.loadMore(sourceId)` 把新一页 `items` **追加**到目标节点（不是替换），
  `hasMore=false` 后写回 `state:'exhausted'`，末尾显示"没有更多了"；无绑定/取数中/无更多直接忽略。
  信息流、通用列表、二手列表、搜索、私信列表、通知、收藏夹、话题、话题流、帖子评论十处
  `load-more` 均已带 `sourceId`；地址簿契约一次拉全（`pagination:'none'`）故不加，会话消息需要
  “往前插历史”而不是末尾追加，留待翻页语义扩展后再做。
- **空结果自动隐藏分页行**：`load-more` 新增内部 `hidden` 属性；`applyLoadMoreStates` 每次取数后
  检查该数据源绑定的目标节点是否真的拿到了 items，为空就把 `hidden` 写 true。否则搜索页首屏
  还没输入关键词时，列表写着"输入关键词开始搜索"，下面还挂一行"没有更多了"，像坏了。
  有数据后 `hidden` 自动恢复 false，用户仍然可以手动点下一页。渲染层用 `v-show` 而不是
  把 `hidden` 并进 `v-else-if` 条件——后者会让隐藏的 load-more 掉进模板末尾的未知节点 fallback，
  反而显示一行"未知组件"。首屏取数失败也登记一个
  `{cursor:null,hasMore:false}` 游标，分页行同样藏起来——不给用户一个点了没反应的假按钮。
- **翻页不复活已降级的交易入口**：`loadMore` 原先重建 regions 时只传 overlays，丢掉了首屏的
  `degradePlan`；一次"加载更多"就可能把身份源失败后已禁用报名/购买按钮重新放出来。现在
  `currentDegrade` 随首屏保存，翻页重建沿用它；`loadData` 每次重算前先清空，避免旧页降级
  串到新页。
- **补齐其余分页列表的翻页入口**：私信列表、通知、收藏夹、话题、话题流、帖子评论也各自补了
  `load-more` + `sourceId`，这些模板此前只显示第一页，用户看不到后面的数据。地址簿契约一次
  拉全故不加；会话消息需要把历史**往前插**而不是末尾追加，本轮不硬套 `loadMore`。

### 验证读数（本轮实跑）

| 项 | 结果 |
| --- | --- |
| 契约低代码定向 | `data-source-registry` 7 + `templates` 24 + `templates-valid` 2 + `route-registry` 14 + `component-registry` 26 + `action-registry` 8 = **87/87** |
| 小程序低代码全量 | `src/v2/lowcode` **29 文件 / 337 用例全绿**（新增搜索防抖/路由同名参数不串入、load-more 游标追加/耗尽不再请求、空结果与取数失败隐藏分页行、空态文案可配） |
| 服务端低代码预检 | `LowcodeSchemaPrecheckTest` **29/29**（新增 `search-lowcode` 放行、`ds-search-contents` 字段表） |
| 根 `pnpm type-check` | **9/9 通过**（16.0s；含 admin `vue-tsc`、api-contract `tsc`、mini-program Taro weapp 构建） |
| 后台 `page-release` | **18/18**（模板目录自动多出 `search-v1`，无需改后台） |
| 静态门禁 | `check-ui-tokens` ✓ 96 样式文件；`check-page-skin-coverage` ✓ 54/54；`check-schema-catalog` ✓ 0 problems |
| 契约全量 | **214 用例 / 208 过 / 6 红**，6 红仍在 `contract.spec.ts` 的在途契约差异，与本轮无关 |

仍未做（0.13 时点）：`settings` 整页模板（需要设置项状态机）、跨域聚合搜索
（内容域已出 `search-v1`；`/api/v2/search` 的用户/商品域各自游标，单 `data-list` 绑不了整页）、
真机/H5 视觉验收。**跨域聚合搜索已在 0.15 以“一页三段、三个独立 data-list”完成**。

## 0.14 公开个人主页整页模板：先补一个只读资料端点（本轮追加）

`user-profile` 此前只有顶部壳（`user-profile-shell`），主体仍是原生页；原生页的注释写得很直白：
“契约没有公开用户资料读端点，作者资料只能从内容项的作者快照里取”。本轮先把这句话变成可验证的
事实：全仓 `operationId: get*Profile` 只有四个，`getSecondhandUserProfile` 是管理端审计档案
（`x-roles` + `reason` 必填 + 每次调用写访问审计），`getProfilePrivacy` 是“我的隐私设置”，
`getMyRiderProfile` 是骑手资质，`getAdminUserErrandProfile` 是管理端跑腿档案——**C 端确实没有
公开资料读端点**。这不是模板缺字段，是数据面缺口。

### 先划公开边界（不新增存储、不伪造）

身份域 `Account` 只有 `displayName`，没有头像/简介字段；全仓 `avatar_url|avatarUrl` 仅 4 处
注释性命中。可公开且已有事实源的只有：昵称（`display_name`）、当前学校认证态
（`student_verification` 最新一条、只认归属学校）、账号是否可用（`status != ACTIVE`）。
因此新端点只回这三类事实；手机号/学号/学校 ID/简介/头像一律不出口，头像由客户端用昵称首字
生成字母头像。

### 契约与服务端

- `openapi.yaml` 新增 `GET /api/v2/users/{id}/profile`（`getPublicUserProfile`，`tags: [social]`），
  与 `/users/{id}/contents` 同源；目标不存在、已注销、跨校**统一 404**（不区分原因，避免枚举）。
- 新增 `PublicUserProfile`：`userId/handle/verification/verified/disabled` 全必填、
  `additionalProperties: false`；`verified` 是 `verification=VERIFIED` 的布尔投影，供卡片直出。
- `V2UserDirectoryController` 复用 `SocialActorQueryPort.findActor(targetId)`，过滤
  `homeSchoolId == actor.tenantId()` 后返回；`V2UserDirectoryControllerTest` 用 `doesNotExist()`
  钉死 `avatarUrl`/`bio`/`phone`/`schoolId` 不得出现，并覆盖跨校 404、查无此人 404、非法 ID 400、匿名 401。

### 低代码接入

- 数据源 15 → **18**：`ds-user-profile`（`pagination:'none'`、`public`、失败态 `error`）、
  `ds-user-contents`（游标、`masked`、`empty`）、`ds-user-listings`（游标、`masked`、`empty`）；
  后两者分别复用 `CONTENT_FIELDS` / `LISTING_FIELDS`，不另造字段表。
- `user-card` 补 `dataBindingSchema`（此前没有绑定面，后台无法把昵称/认证挂上去）：
  `props.name/avatar/bio/isVerified/disabled` + `loading/empty/error`；同时新增
  `disabled` / `disabledText` 两个 props——账号停用时渲染状态胶囊，不再渲染一个点下去只会失败的
  关注/私信按钮。胶囊用 `surface + border` 而不是 `surface-muted`，避免深色皮肤上又出现“灰块贴黑底”。
- 模板第 **21** 套 `user-profile-public-v1`（`user-profile-lowcode`）：顶栏 + 公开资料卡
  （`handle→props.name`、`verified→props.isVerified`、`disabled→props.disabled`）+ “发布的帖子”/
  “在售闲置”两段 `data-list`，各带独立 `load-more`（`ds-user-contents` / `ds-user-listings`），
  空态文案分别是“TA 还没有发布内容”“TA 还没有在售闲置”。没有 `avatar`/`bio` 绑定——不显示身份域
  不提供的字段。
- 路由 41 → **42**，H5 别名 20 → **21**，Java `LowcodeSchemaPrecheck` 的 `PAGE_ROUTES` /
  `DATA_FIELDS` 同步到 42 / 18。
- 原生 `user-profile` 页同一轮接上新端点：资料优先取 profile，404/旧服务端再回落到内容作者快照；
  这样对方没有公开内容时也不会整页昵称显示“—”，头像仍是昵称首字，不伪造图片；`disabled=true`
  时页内显示“该账号当前不可用”提示条，并隐藏关注/私信/更多三枚操作，避免误导点击。
  i18n 新增 `mini.userProfile.unavailableNotice`（zh-CN / zh-TW / en-US / ja-JP 四份）。

### 验证读数（本轮实跑）

| 项 | 结果 |
| --- | --- |
| 契约低代码定向（templates / templates-valid / data-source / route / generated-sync） | **5 文件 / 37 用例全绿** |
| 契约 component/action registry | **40/40 全绿**（`user-card` 新增 `disabled` 绑定面与白名单一致） |
| 服务端低代码预检 | `LowcodeSchemaPrecheckTest` **29/29** |
| 小程序低代码全量 | `src/v2/lowcode` **29 文件 / 338 用例全绿**（新增 `LowcodeUserCard` 停用态用例） |
| 根 `pnpm type-check` | **9/9 通过**（18.9s，缓存命中；mini-program `vue-tsc` 另行复跑也通过） |
| 原生用户主页 + content API | **2 文件 / 68 用例全绿**（新增“无公开内容仍显示 profile 昵称/认证”与“停用账号显示提示条、隐藏操作”） |
| 后台 `page-release` | **18/18**（模板目录自动多出 `user-profile-public-v1`） |
| i18n | 新增 `mini.userProfile.unavailableNotice` 已进 4 语言（zh-CN / zh-TW / en-US / ja-JP）；`verify-all` 仍红于 **2 个既有 admin 缺失键**与 **registry 派生标签既有缺口**（模板/数据源/动作的中英日繁标签从未补全，本轮新增模板后又增加，未代收口） |
| 契约全量 | **214 用例 / 208 过 / 6 红**，6 红仍是 `contract.spec.ts` 的在途契约差异 |
| 静态门禁 | `check-ui-tokens` ✓ 96；`check-page-skin-coverage` ✓ 54/54；`check-schema-catalog` ✓ 0 problems；`check-docs-index` ✓ 137；`check-contract-sync` ✗ 1（`nav-config.ts:150` 的 `CLIENT_DESCRIPTOR_GROWTH 54>53`，本轮未碰） |

仍未做：`settings` 整页模板（需要设置项读写聚合与状态机）；会话消息历史“往前插”分页；
P2 六页模板化；真机/H5 视觉验收；registry 派生标签的 i18n 全量补齐（既有缺口，含 22 套模板
与 20 个数据源的名称/描述/字段 label）；Java `V2UserDirectoryControllerTest` 因工作区
`feige-commerce` 在途编译错误无法进入 `feige-web` 测试阶段（与本轮改动无关）。

### 0.15 全站聚合搜索：一个输入框、三段独立游标

前一版把“跨域聚合搜索”记为“单 `data-list` 绑不了整页”，这个判断只对了一半：**单列表绑不了，
但一页可以绑三个列表**。本轮按三域各自游标做成第 22 套整页模板，不新增后端、不伪造聚合接口。

**契约事实（逐个端点核对，不靠印象）**
- 内容域：`GET /api/v2/search/contents`，参数 `q`（1~64），游标 `cursor`，已有 `ds-search-contents`。
- 用户域：`GET /api/v2/users`，参数 `query`（1~64，昵称前缀），游标 `cursor`，返回 `UserSummaryListResponse`
  （只有 `userId` / `handle`，没有认证态与学校字段）。
- 商品域：`GET /api/v2/secondhand/listings`，参数 `keyword`（≤64，标题子串），游标 `cursor`，
  返回 `SecondhandListing`（标题/价格/成色/状态等，卖家身份不在低代码字段白名单内）。
- 三个端点都是真实 V2 契约端点；没有为了“聚合”去造 `/api/v2/search/all` 之类的第二套语义。

**一个通用能力补齐：`contextParam.queryParam`**
同一个页面表单只摆一个 `q`，但三个域的契约参数名不同。原运行时只能把 `key` 同时当表单键和
query 名，硬做只能摆三个输入框。本轮给 `LowcodeDataSourceContextParam` 增加可选 `queryParam`
（缺省 = `key`），取数器按它下发：
- `ds-search-users`：表单 `q` → 契约 `query`；
- `ds-search-goods`：表单 `q` → 契约 `keyword`；
- `ds-search-contents` 保持 `q` 原样。
空关键词仍按“可选参数”短路为空页，不会一次打出三条 400。

**模板与路由**
- 第 **22** 套 `search-all-v1`（`search-all-lowcode`）：顶栏 + 一个搜索框 + “帖子/同学/闲置”三段，
  每段一个 `data-list` 与一个 `load-more`，三个 `sourceId` 各自维护游标；内容点进
  `content-detail-lowcode`，同学点进原生 `user-profile`，闲置点进原生 `secondhand-order`
  （`listingId` 直达详情，`mode:detail` 明示不是下单页）。
- 数据源 18 → **20**；路由 42 → **43**；H5 别名 21 → **22**；Java `PAGE_ROUTES` 43 /
  `DATA_FIELDS` 20 同步。`route-entry-matrix` 的“H5 别名必须命中路由表”覆盖新别名。

**如实边界**
- 这是“前端三域聚合”，三次独立请求并发；没有使用 `/api/v2/search` 的单响应分组（该响应是
  内容/用户/商品三组同包，游标键分别为 `cursor` / `usersCursor` / `goodsCursor`，当前取数器
  没有分组抽取能力）。用户看到的是同一页三段结果，代价是三个请求而不是一个。
- 用户域是**昵称前缀匹配**，商品域是标题子串，内容域走策略过滤链；三者匹配口径不同，
  不在前端伪装成同一套模糊搜索。
- 小程序端入口仍走既有低代码宿主约定（`/v2/pages/lowcode/index` + pageKey）；没有新增底部导航项，
  H5 可由 `/search-all-lowcode` 直达。

**验证读数（2026-11-09 实跑）**

| 验证 | 读数 |
| --- | --- |
| 契约低代码六文件 | `templates` / `templates-valid` / `data-source-registry` / `route-registry` / `generated-sync` / `component-registry` = **79/79**（6/6 文件） |
| 小程序低代码全量 | `src/v2/lowcode` **29 文件 / 339 用例全绿**（较 0.14 的 338 多一条 fetcher 参数别名用例；三条定向 spec 23/23） |
| 服务端预检 | `LowcodeSchemaPrecheckTest` **29/29**（`PAGE_ROUTES` 43、`DATA_FIELDS` 20 已重新编译通过） |
| 后台模板目录 | `apps/admin` `page-release` **18/18**（模板目录自动包含第 22 套） |
| 根类型检查 | `pnpm type-check` **9/9 通过**（32.4s，含 mini `vue-tsc --noEmit`） |
| 静态门禁 | `check-ui-tokens` ✓；`check-page-skin-coverage` ✓ 54/54；`check-schema-catalog` ✓；`check-docs-index` ✓；`check-contract-sync` 仍 ✗ 1（既有 `nav-config.ts:150` 的 `CLIENT_DESCRIPTOR_GROWTH 54>53`，本轮未碰） |

### 0.16 注册表派生标签 i18n 收口（56 键 × 4 语言）

0.15 把模板加到 22 套、数据源加到 20 个、动作加到 10 类之后，后台「页面装修」的
组件/动作/数据源/模板下拉仍会显示原始 key。本轮把这条派生标签链补齐。

**门禁脚本自身先修（否则会掩盖真实缺键）**
`packages/i18n/scripts/check-registry-labels.mjs` 每类都带“分母自检”：从 `.ts` 源码抽不到预期条目数就直接失败。
三处期望值长期没跟上注册表增长，已改为：

| 类别 | 旧 | 新 | 依据 |
| --- | --- | --- | --- |
| 动作 | 9 | **10** | `action-registry.ts` 新增 `back` |
| 数据源 | 4 | **20** | `data-source-registry.ts` 两轮扩到 20 |
| 模板 | 9 | **28** | 22 套整页 + 6 套原生页壳 |

**补的 56 个键（每个键 × zh-CN / en-US / ja-JP / zh-TW）**
- `actionNames.back` / `actionDescs.back`：返回上一页；关闭当前页返回上一页，无上一页由宿主兜底回首页。
- `dataSources.*` 20 条：信息流、内容搜索、用户搜索、闲置搜索、内容详情、评论、私信会话、会话消息、
  通知、收藏夹、地址簿、话题广场、话题内容流、用户公开资料、用户主页内容、用户在售闲置，以及原有 4 条。
- `templateNames.*` 28 条 + `templateDescs.*` 28 条：6 套壳（帖子详情/消息/聊天/设置/搜索/个人主页的顶部槽位）
  + 22 套整页（信息流、内容搜索、全站聚合搜索、发布入口、帖子详情、私信列表、会话、通知、收藏、
  地址簿、话题广场、话题内容流、公开个人主页等）。

**写法约束**
- zh-CN **逐字对齐注册表原文**（门禁判据 b 是字符串相等，不是“语义相近”）；
- zh-TW 用“貼文 / 搜尋 / 使用者 / 私訊 / 閒置”，不混简体词；
- en-US 用 “Cross-domain search / Post detail · top ops slot” 一类短标签；
- ja-JP 用 “サイト横断検索 / 投稿詳細・上部運営枠”。

**顺带修掉的三处既有 i18n 红**
- 6 处插值参数不一致：`admin.v2.announcements.submitted` 在 en/ja/tw 多 `{repeat}`（已删），
  `admin.v2.users.blacklistBanner` 三语缺 `{until}`（已补，文案与 zh-CN 的“封禁至 …”对齐）。
- 2 处繁体简体残留：`mini.secondhandV2.errandFeeBearerHint` 的“後台” → “後臺”、
  `propFieldDescs.load-more.sourceId` 的“游標” → “遊標”。
- 2 个 zh-CN 缺键：`admin.v2.announcements.repeatSuffix`、`admin.v2.contentReview.notifyConsumed`
  已在模块与聚合文件补齐，`check-missing` 转绿。

**验证读数（2026-11-10 实跑）**

| 验证 | 读数 |
| --- | --- |
| 注册表派生标签 | `check-registry-labels` → **✅ 231 键 × 4 语言**（zh-CN 逐字对齐注册表） |
| 语言包 key 对齐 | `check-missing` → **✅ 所有语言包 key 一致，无缺失** |
| 占位/残留 | `check-translation-placeholders` → **✅ en-US 无 CJK、ja-JP 无整句中文、zh-TW 无简体残留** |
| 插值参数 | `check-params` → **✅ 无差异（基准 zh-CN，25290 个字符串键 × 3 语言；具体计数随构建产物扫描小幅浮动）** |
| 发布校验消息 | `check-validation-msgs` → **✅ 契约 145 站点 × 4 语言，52 个带参数，无差异** |
| 模块 key 一致性 | `check-modules` → **✗** en-US / zh-TW / ja-JP 各缺 **80** 键（既有缺口，见下） |
| 源码引用键 | `check-source-keys` → **✗ 237 处**（既有缺口，见下） |

**如实边界**
- 这 56 个新键写进了**模块文件** `src/locales/{lang}/admin.json`；`src/index.ts` 运行时就是按模块
  `import('./locales/<lang>/admin.json')` 懒加载，所以后台页面装修面板能直接命中新标签。
  已执行 `pnpm --filter @feige/i18n build`，`tsc` 把模块 JSON 同步进 `dist/locales/{lang}/admin.json`
  （已抽查 `dist/locales/zh-CN/admin.json` 含 `back` 与 `search-all-v1`），走构建产物的消费方也能拿到。
- 聚合文件 `src/locales/{lang}.json` **没有重跑 `aggregate-locales.cjs`**，因此它仍不含这 56 键；
  该文件不是运行时入口，但 `check-missing` 只比较四个聚合文件之间的 key 对齐，不比较“模块 vs 聚合”，
  它的绿不等于聚合已同步。若后续跑 `verify-all`，会整份重写四个聚合文件。
- `check-modules` 的 80 键 × 3 语言是既有缺口，集中在页皮肤面板、跑腿计价档位、活动结算、
  公告受众、内容审核作者通知、反馈裁决、用户封禁、认证到期等**在途业务**；按既定口径不代为改文案。
- `check-source-keys` 的 237 处也是既有缺口（59 个键 × 语言），不是本轮新增。
- 旧 `check-source-keys` / `check-modules` 红不会因为补派生标签而变绿；要全绿必须逐项补这 80 + 59 个键，
  其中跑腿计价属于用户明确要求不碰的在途业务。

### 0.17 settings 整页低代码化（第 23 套模板）+ 受控写回

0.16 之后清单里只剩 `settings` 一页“只有顶部壳、主体改不动”。本轮把它做成**可整页装修、
并且能真的保存**的低代码页——不是又一套只能看不能写的假模板。

**先补两个真实控件（组件 46 → 48）**
`settings` 隐私区是 5 个开关 + 四档单选（共 6 个字段），低代码里没有对应控件，只能摆死文字。新增：

| 组件 | props | 关键约定 |
| --- | --- | --- |
| `switch-row` | `label`(必填)、`description`、`value`、`disabled`、`accentColor`、`textColor`、`fieldKey`、`bgColor`、`borderColor`、`borderWidth`(0–20)、`radius`(0–48) | change 上抛 `'true'/'false'` 字符串；`fieldKey` 把值写进表单管道 |
| `radio-group` | `label`(必填)、`options`(必填，最多 12)、`value`、`direction`、`accentColor`、`textColor`、`fieldKey`、`bgColor`、`borderColor`、`borderWidth`(0–20)、`radius`(0–48) | `options` 是对象数组（`value/label/hint`） |

两个控件**不进 `eventSchema`**：动作系统只认 actionId，控件值必须走节点 `props.fieldKey`
→ `emit('form-field')` → `use-lowcode-page` 的 `formValues`。这是复用 `form-input` 既有管道，
不是新造一条状态通道。`bgColor/borderColor/borderWidth/radius` 四键是 0.1.4 边框能力在
“整行/整卡”粒度上的落点：运营可以单独改某一行开关的底色、圆角、四边框，不必改全局主题。

**第 23 套整页模板：`settings-v1` / `settings-lowcode`**
页头（返回）→「隐私设置」标题 → `radio-group`（`directMessagePolicy`，四档含 hint）→
5 个 `switch-row`（`showFollowingList / showFavoritesList / showWalletEntry /
allowSearchIndexing / showCampusBadge`）→「保存隐私设置」按钮（`settings-save`）→
生效说明 `notice-bar`。3 个区域、2 个动作（`back` + `settings-save`）、6 条**字段级**
`dataBindings`（`{ from: 'showFollowingList', to: 'props.value' }`）。

为什么是字段级而不是 `items`：新数据源 `ds-profile-privacy`（第 21 个）是
`GET /api/v2/profile-privacy` 的**单对象**响应，没有数组。取数器会把单对象包成
`items:[record]`；`from:'items'` 只能投影整行，拿不到“某个开关的布尔值”。
字段级映射让每个控件各自绑定自己的服务端字段，页面上任意增删一行开关都不影响其它行。

`showFavoritesList` 刻意保留，并在模板说明里写明“收藏夹当前没有对外查看入口，开启后也不会
出现新的公开位置”。原生设置页此前故意不展示该开关；低代码页不隐藏事实，也不做假承诺。

**受控写回：页面只能引用操作，不能带接口**
`settings-operations.ts` 登记唯一一条 `profile-privacy`（`PUT /api/v2/profile-privacy`，
`successMessage: '隐私设置已保存'`），6 个字段全部 `required`，其中 1 个 string + 5 个 boolean。
动作注册表第 11 项 `settings-save` 的 `fields` 只有 `operationKey` 一个 enum，
`supportsParams: false`。**刻意不放开 method/path/body**：放开等于给页面一条可写任意后端的通道。

- `page-schema-v3.ts`：`ACTION_TYPES/ACTION_RULES/ACTION_CONFIG_FIELDS` 加 `settings-save`，
  `checkAction` 在 `form-submit` 分支之后校验 `findSettingsOperation(...)`，未登记报
  `ACTION_CONFIG_INVALID` + `validationMsgs.settingsOperationUnknown`。
- Java `LowcodeSchemaPrecheck.java`：`ACTION_TYPES` 10 → 11、`ACTION_CONFIG_KEYS` 由
  `Map.of` 换 `Map.ofEntries`（`Map.of` 上限 10 对）、新增 `SETTINGS_OPERATIONS` 与
  `checkSettingsSave()`、`DATA_FIELDS` 加 `ds-profile-privacy`、`PAGE_ROUTES` 加
  `settings-lowcode`。实跑时发现 `ACTION_CONFIG_FIELDS`（全局 config 键白名单）漏了
  `operationKey`，导致合法 schema 被预检判“未知字段”——已补，这条是测试真正抓出来的，
  不是靠读代码猜的。
- 运行时 `action-executor.ts`：`saveSettings?` 是**可选**能力（不打断所有既有 fake）；
  `settings-save` 分支先查登记操作、再逐字段校验必填。隐私接口是全量 upsert，
  **半个 body 会把未提交字段写成默认值**，所以缺任何必填项都整单拒绝（`SETTINGS_FIELD_MISSING`）；
  boolean 只认 `'true'/'false'`，收到 `'1'` 报 `SETTINGS_FIELD_INVALID`；宿主无能力报
  `SETTINGS_PLATFORM_UNAVAILABLE`。执行器对外是同步契约，写回是 fire-and-forget：
  成功后 toast `successMessage` + `track('lowcode.settings.saved')`，失败只 toast 错误原文；
  同一页面连点保存由 `settingsSaveInFlight` 单飞挡住，第二次返回
  `{ ok: true, code: 'SETTINGS_SAVE_IN_FLIGHT' }` 且不再发请求。
- `transports.ts`：`saveSettings` 动态取 `apiClient`，按登记操作的 `path` 发 `PUT`；
  未登记返回 `SETTINGS_OPERATION_UNKNOWN`，异常转 `SETTINGS_SAVE_FAILED`，不向页面抛。
- `use-lowcode-page.ts`：新增 `hydrateSettingsFormValues(regions)`。overlay 把服务端值写进
  `switch-row/radio-group` 的 `props.value` 后，把该值字符串化同步进 `formValues`；
  只回填这两类控件（`form-input` 有本地输入态，不能冲掉用户正在输入的值）。
  没有这一步，用户只改一个开关时“全量必填”校验会缺项，保存按钮看起来像坏了。

**验证读数（2026-11-10 实跑）**

| 验证 | 读数 |
| --- | --- |
| 契约注册表 7 spec | **142 passed**（组件 26 / 动作 15 / 数据源 8 / 页面 schema 51 / 模板 26 / 模板合法 2 / 路由 14） |
| 设置操作注册表 spec | **4 passed** |
| 小程序低代码全域 | **31 文件 / 356 passed**（0 红；`action-token-matrix` 的 `text-primary` 已改为主题表内 `token:text`） |
| 动作执行器 | **28 passed**（新增 5 个 settings-save 用例：未登记/缺必填、布尔值域、成功写回、服务失败、连点单飞） |
| 传输层 | **16 passed**（新增 2 个 saveSettings 用例） |
| 页面组合式 | **25 passed**（新增“服务端隐私值回填 formValues”） |
| Java 发布预检 | `LowcodeSchemaPrecheckTest` → **30 passed / 0 failed**（新增 settings-save 合法/未登记/缺 key/自填 path 四断言） |
| 后台页面装修 | `page-editor-v3` + `page-release` → **271 passed**（registry-descs 分母 244 → 252） |
| 管理端订单页 | `admin-orders` 两 spec → **21 passed**（VIP 单挡在动作前置校验） |
| 类型检查 | 根 `pnpm type-check` → **9/9 tasks successful** |
| 注册表派生标签 | `check-registry-labels` → **✅ 239 键 × 4 语言** |
| 语言包 / 占位 / 插值 / 校验消息 | 全部 ✅（25 683 键 × 3 语言、146 站点 × 4 语言） |
| UI 令牌 / 皮肤覆盖 / schema / 文档索引 / 契约同步 | ✅ 98 文件；54/54；problems 0；137 份；契约 481 操作 / 397 路径，未登记差异 0 |

**顺手修掉的一处工作区坏文件**
四个 `packages/i18n/src/locales/{lang}/admin.json` 在 `bizType` 里 `"SECONDHAND"` 后缺逗号
（`"VIP"` 直接跟上来），四个文件都无法被 `JSON.parse` 读取，后台单测 14 个套件集体加载失败。
已补逗号并复扫全部 JSON 通过。这不是本段新增功能引起的，但不修就无法验证本段 i18n 面。

**如实边界（0.17 时点；已被 0.18 取代）**
- 0.17 时原生 `pages/settings/index.vue` **没有切入口**到 `settings-lowcode`：它仍是默认页，通知偏好、
  主题/字号/语言、账号与协议等原生能力都在原页；低代码页是“隐私区的可装修版本”，与原生页并存。
  0.18 已补齐四块并切成整页宿主，见 0.18 节。
  全网关未把原生设置入口改为 `?pageKey=settings-lowcode`，因为那会静默丢掉通知/主题/账号区块。
- 低代码页只覆盖隐私 6 字段，不覆盖通知偏好、本地主题/字号/语言；后三者不落服务端，
  低代码要接管需先定义“本地偏好写入”语义，本轮不造这个语义。
- 模板尚未在真实发布环境发布，也没有真机/H5 视觉验收；“发布后实时同步”仍是既有机制的能力，
  本轮只保证新模板能通过发布预检、数据源能取到、写回能发出。
- `check-contract-sync` 本轮实测**通过**（契约 481 操作 / 397 路径，前端未登记差异 0）；
  上一轮读到的 `BODY_FIELD_MISSING_IN_CONTRACT` 已不在当前工作树复现。
- 修 `bizType` 缺逗号后，`VIP` 键重新进入类型推导，管理端与小程序订单页各暴露一处
  `bizType` 收窄失效（`"VIP"` 不能进 `AdminOrderActionRequest`）：已在前置校验挡住 VIP 单、
  并用局部常量承接收窄，两处 `vue-tsc` 均转绿。

### 1.1 设计令牌（唯一事实源）

`apps/mini-program/src/v2/shared/design-tokens.scss` 新增：

| 令牌 | 浅色 | 深色 | 用途 |
| --- | --- | --- | --- |
| `--feige-field-bg` | `#f2f2f2` | `#161616` | 所有输入框/搜索框/输入区底色 |
| `--feige-field-border` | `#e3e3e3` | `#2f2f2f` | 上述控件的默认描边 |
| `--feige-on-cta` | `#ffffff` | `#ffffff` | CTA 蓝底/图片上的压白文字与指示点 |

`.feige-input` / `.feige-textarea` 已从 `surface-muted` 改为 field 令牌并显式描边。
**运营要改"全站输入框底色/边框"只需改这两枚令牌**（页面各自不再有独立定义）。

深色下页面底是 `#101010`，旧输入面 `#262626` 亮度差 22/255，观感就是"一整块灰贴黑底"；
新值 `#161616` 只差 6/255，靠 `#2f2f2f` 描边界定区域——与 Threads/IG 深色 composer 同语言。

### 1.2 全站输入面统一（29 处）

逐条按选择器命中 `input|textarea|field|composer|search|form` 才替换
`background: var(--feige-surface-muted)` → `var(--feige-field-bg)`，涉及：

appeal、chat（composer + search）、content-detail、dm-list、feed、help、
notification-settings、publish（投票/活动/预约输入）、FavoriteFolderSheet、
FeigeAddressPicker、address-book、admin-orders、dm-new、errand-order、favorites、
invite、rider-onboarding、search、secondhand-order、wallet。

`admin-orders` 两处审批态空块被误命中，已回滚为 `surface-muted`。

### 1.3 低代码渲染层去硬编码

- `LowcodeNode.vue`：卡片/布局/状态/加载更多/业务入口/订单状态统一 `--feige-surface` + `--feige-hairline`；
  tabs 激活色 `#1677ff` → `--feige-primary`；文本/边框/危险色全部令牌化；`form-input` 透传 `border-style`。
- `LowcodeFormInput.vue`：默认面 `surface` → `field-bg`，默认描边 → `field-border`，新增 `borderStyle`；
  `textarea` 与 `input` 一样上抛 `input(value)`，长文本字段可参与 `form-submit` 映射；
  加本地 `innerValue`，父层不回写 `value` 时输入内容也不会被冲回。
- `LowcodeAddressPicker.vue`：缺省白底 `#ffffff` → `field-bg`，缺省边框 → `field-border`；
  无选项/未匹配值不再崩溃（`options[index]?.label` 兜底）；选择后本地选中态立即生效。
- `LowcodeFormButton.vue`：缺省字色 `#ffffff` → `--feige-on-cta`，CTA 换浅色时不会丢字。
- `LowcodeButton.vue`：`--secondary` 由"灰底 + 次级字色"改为"透明底 + `border-strong` 描边 + 主字色"；
  primary 文字改用 `--feige-on-cta`。
- `LowcodeBannerCarousel` / `LowcodeControlledEntry`：白点/白字改用 `--feige-on-cta`。

### 1.4 "每根线、每个边框"能力四层同源

新增 9 枚样式键：`borderStyle`（solid/dashed/dotted）、`borderTop/Right/Bottom/LeftWidth`（0–20）、
`borderTop/Right/Bottom/LeftColor`。

| 层 | 文件 | 改动 |
| --- | --- | --- |
| 契约 | `packages/api-contract/openapi.yaml` `LowcodeStyle` | 9 字段（线型带 enum） |
| 规格 | `packages/api-contract/src/lowcode/style-spec.ts` | 面板标签/分组/取值范围 |
| 白名单 | `packages/api-contract/src/lowcode/component-registry.ts` | `STYLE_FIELD_KEYS` 追加 9 键，`FULL_STYLE` 自动覆盖 |
| 运行时 | `apps/mini-program/src/v2/lowcode/render/normalize-style.ts` | 简写带线型；逐边覆盖；`width=0` 显式拆边；只给边色只改该边 |
| 画布 | `apps/admin/src/v2/views/page-editor-v3/fallback-canvas.ts` | 与运行时同语义（px） |

编辑器的 `styleFields` 是表驱动（`LOWCODE_STYLE_FIELDS` 按组件 `styleSchema` 过滤），
新增键会自动出现在「装饰 / 颜色」分组，无需改面板代码。

### 1.5 回归护栏

`scripts/v2/check-ui-tokens.mjs` + `package.json` 的 `check:ui-tokens`：

1. 输入类控件选择器上禁止再出现 `--feige-surface-muted` 底色；
2. `lowcode/render` 禁止 Element 遗留色（`#fff`/`#ebeef5`/`#1677ff`/`#606266`/`#909399`/`#f56c6c`/`#c0c4cc`），
   编辑器拖拽手柄与注释不算；
3. 页面样式裸 hex 数量棘轮：基线 `scripts/v2/ui-color-literal-baseline.json`（43 文件 / 119 个），
   任何文件只许减不许增。

### 1.6 验证结果（2026-11-09 本轮实测）

| 命令 | 结果 |
| --- | --- |
| `pnpm api:generate` | 通过（openapi → schema.d.ts 重新生成） |
| `pnpm -C packages/api-contract exec vitest run tests/page-schema-v3.spec.ts tests/component-registry.spec.ts` | 76/76 通过 |
| `apps/mini-program pnpm type-check` | 通过 |
| `apps/admin pnpm type-check` | 通过 |
| `normalize-style.spec.ts`（含新增逐边边框用例） | 14/14 通过 |
| `fallback-canvas.spec.ts` | 15/15 通过 |
| `node scripts/v2/check-ui-tokens.mjs` | 通过 |

**未验证**：小程序真机/H5 视觉验收、后台编辑器面板实测新增控件、发布 → 运行时同步链路、完整 `pnpm test`。

`contract.spec.ts` 有 6 个失败（路由数 389 vs 385、`POST /api/v2/admin/secondhand/listings/order`
缺 Idempotency-Key 等），来自工作区**既存**未提交的 openapi 改动（新增端点/CURATED 排序等），
不是本轮样式字段引入；**本轮不代为收口**，避免覆盖在途业务改动。

### 0.18 设置页 11 块全量进模板 + 整页宿主切换 + 多方案发布边界

0.17 只把设置页的**隐私区**搬进 `settings-v1`，通知、外观、协议同意、账号与退出仍在原生页里，
运营改完隐私区仍要回原生页改另外六块。本轮把设置页拆成四个**语义区块组件**，模板升级为
**整页 11 块 1:1**，并把入口切到整页低代码宿主（未发布时原生兜底）。

**新增 4 个设置语义区块（组件 48 → 52）**

| 组件 | 覆盖原生块 | 关键行为（全部复用原生服务/原生执行器） |
| --- | --- | --- |
| `settings-appearance` | 语言 / 主题 / 字号 | `useLocaleStore().setLocale`、`useTheme().setTheme`、`useFontScale().setFontScale`；三项只存本机，不落服务端 |
| `settings-notification` | 通知设置入口 + 按类型退订 | 入口跳 `/v2/pages/notification-settings/index`；退订走 `get/updateNotificationPreferences` 全量替换，保留 latest-wins 收敛循环与单飞闸 |
| `settings-consent` | 协议同意记录 | `listMyConsents` + `listConsentsRequired` 并行；未同意项就地 `recordConsent`；可选历史记录 |
| `settings-account` | 协议入口 / 注销 / 退出 | 协议跳 `/v2/pages/agreement/index`；注销两步 `showModal` + `deleteAccount`；退出二次确认 + `logout(CURRENT_SESSION)`；成功后清 token/session/cache 并 `reLaunch` 登录页 |

四个组件合计 **57 个可配属性**（标题/说明、区块底色、边框色、边框粗细、圆角、正文色、说明色、
强调色、分隔线色、行底色，以及各区块的显隐开关与按钮配色），后台「页面装修」按注册表自动出面板，
不需要手写面板代码。组件的静态导入保持零 Taro 依赖（`taro-lazy.ts` 懒加载运行时），
否则 `LowcodeNode.spec.ts` 在 jsdom 收集阶段就会因 Taro DOM 扩展的编译期全局缺失而 0 test。

**`settings-v1` 从“隐私区”升级为“整页 6 区域 + 1 组绑定”**

1. `settings-header`（返回 + 标题）
2. `settings-notification`（通知入口 + 7 类退订）
3. `settings-privacy`（私信四档 + 5 个展示开关 + 保存 + 保存说明）
4. `settings-appearance`（语言/主题/字号）
5. `settings-consent`（必签协议与历史记录）
6. `settings-account`（协议/注销/退出）
7. 原有 `ds-profile-privacy` 6 条字段级绑定与 `settings-save` 受控写回保持不变（绑定/动作，不单独算 region）

原生 11 块对照：① 通知入口 → `settings-notification.showEntry`；② 私信四档 → `settings-privacy`；
③④⑤ 语言/主题/字号 → `settings-appearance`；⑥ 展示开关 → `settings-privacy` 的 5 个 `switch-row`；
⑦ 按类型退订 → `settings-notification.showKinds`；⑧ 协议/隐私/注销 → `settings-account`；
⑨ 协议同意记录 → `settings-consent`；⑩ 保存 → `settings-privacy` 的 `form-button` + `settings-save`；
⑪ 退出登录 → `settings-account.showLogout`。**没有一块留在模板外。**

**入口切法（薄宿主，不双轨长期并存）**

- 路由仍是 `/v2/pages/settings/index`；页面根节点改为
  `<LowcodeShell page-key="settings-lowcode">` 包住原生业务芯。
- `settings-lowcode` 有已发布版本 → 整页低代码渲染，原生芯不渲染；
- 未发布 / 拉取失败 / Schema 校验未过 → `LowcodeShell` 渲染默认插槽（原生页），与切换前逐像素一致；
- 原顶部 `settings-shell` 壳已移除：原生页不再挂它，模板目录里的 `settings-shell-v1`、契约路由与 Java 预检
  路由也一并删除（壳模板 6 → 5），避免“整页模板 + 旧壳”两层叠加、后台多一个永远不生效的假入口。
- 这是**发布开关即灰度**：先在后台只发布给内部租户，再全量；回退只需下线 `settings-lowcode`，
  原生芯仍在，秒级恢复。没有“两套页面同时长草”的长期并行。

**“同一页可新建多套方案、只应用一套”的当前事实**

- 现有发布模型**已经支持多方案**，载体是 `page_revision`：同一模板可不断追加不可变修订
  （草稿/方案 1、方案 2……），`publish` 只把其中一个修订置为 PUBLISHED，其余修订与历史 release 全部保留；
  `markResultInternal` 会把被取代的 release 置 `ROLLED_BACK` 并移动模板指针，`uk_page_release_active`
  兜住并发，因此**同一模板同一时刻最多一个线上版本**。
- 但“在后台**新建两个页面**、slug 都叫 `settings-lowcode`”在数据层不成立：
  `page_template` 有 `UNIQUE KEY uk_page_slug (tenant_id, slug)`，`createDraft` 命中重复 slug 直接 409；
  运行时 `publishedRuntimePage(tenant, pageKey)` 只有一条 `slug → 已发布 schema` 的读路径。
  后台 `page-release` 里“两条同 key 行、只一条 applied”的用例是**前端 mock**，服务端造不出第二行。
- 本轮结论：**不硬造同 slug 第二行**。要做“同逻辑页多套互斥方案”，需新增一层变体/别名
  （建议 V174：`page_template.page_key` 逻辑页键 + `applied` 标记/独立 applied 指针表，
  slug 仍唯一如 `settings-lowcode--v2`；运行时按 `page_key + applied` 解析；发布变体时在同一事务内
  清除旧 applied）。这是一次带迁移的读写路径改造，必须同时改 `PagePublisher`、仓储、运行时读路径与后台
  “应用/回滚”面板，**不适合塞进本轮模板改造里半做**。本轮先把“一页一模板、只发布一套”做实；
  变体层作为独立任务推进。
- “剩下的……一个月就好了”的确切口径未确认：按上下文记录为“未应用方案保留一个月作为回滚窗口”，
  但当前模型的历史修订是**永久保留**（append-only），不需要额外定时清理；若要做 30 天自动清理，
  必须先确认是清草稿还是清 release，避免误删可回滚证据。

**本轮验证读数**

| 项目 | 结果 |
| --- | --- |
| `packages/api-contract` 组件/模板/动作/路由/数据源/设置操作 | **149 passed**（组件 27、模板 27、模板校验 2、页 Schema 52、动作 15、路由 14、数据源 8、设置操作 4） |
| `apps/mini-program` `src/v2/lowcode` | **31 文件 / 356 passed / 0 红** |
| `apps/admin` `page-editor-v3/registry-descs.spec.ts` | **2 passed**（描述键 309：属性 277 + 条目 22 + 动作 10） |
| Java `LowcodeSchemaPrecheckTest` | **32 passed / BUILD SUCCESS**（clean 编译后与 `PagePublisherTest` 19 合计 51） |
| `apps/mini-program pnpm type-check` | 通过 |
| 根 `pnpm type-check` | **9/9 通过**（含 mini `vue-tsc --noEmit` + `taro build --type weapp`；`common.js 1.02 MiB` 体积告警仍在） |
| i18n `check-registry-labels` | 通过（241 键 × 4 语言；组件分母 48 → 52，模板分母 29 → 28） |
| i18n `check-translation-placeholders` | 通过（新增 57 条属性说明 × 4 语言无占位） |
| 静态 | `check-ui-tokens` ✓（102 文件）；`check-page-skin-coverage` ✓ 54/54；`check-schema-catalog` ✓ problems 0；`check-docs-index` ✓ 137 |
| `check-contract-sync` | **仍 2 红**，均为工作区既存的 `GET /api/v2/admin/forum/settings/history` 登记缺口（`CONTRACT_UNCONSUMED` + `AdminForumSettingChange.actorRole` 值域未登记），与本轮设置模板无关，**不代改在途业务** |
| 收尾清理：下线 `settings-shell` + 新增整页结构守卫 | 契约 8 spec **148 passed**（模板 27，含 settings-v1 六区守卫）；Java **50 passed**（PagePublisher 19 + LowcodeSchemaPrecheck 31）；`apps/admin` page-release + page-editor-v3 **273 passed**；i18n **241 键 × 4**；`check-docs-index` ✓ 137 |

**仍未验证**：H5/真机视觉与交互验收（尤其语言/主题/字号切换后的整页低代码重渲染）、
`settings-lowcode` 真实发布 → 端上拉取链路、后台发布面板对新组件的属性面板实测。

**已知边界**：整页模板里的标题/说明/选项文案默认仍是 Schema 字面值；
组件内建文案（加载中、保存中、错误提示、退出确认等）会跟随 i18n，但模板 props 里的标题不会自动翻译。
现已提供 `*I18nKey` 解析层（见 0.20）：模板可给任一文本 prop 配语言键，运行时按当前语言取词；
未配 key 的存量模板行为不变，仍是字面值。

### 0.19 同逻辑页多方案变体层（V174 `page_key` + applied 指针）

**问题**：运营需要在同一页建多套方案（A/B 版式、活动期临时方案），但同一时刻只能应用一套；
存量模型 `uk_page_slug (tenant_id, slug)` 只允许同租户一个 slug 一行，运行时也按 slug 取发布版本。

**定调**：不让多方案抢同一个路由。`page_key` 成为逻辑页身份（同页多套方案共用），
`slug` 退化为“这一套方案”的存储标识；存量数据回填 `page_key = slug`，行为 1:1 不变。

- **迁移** `V174__page_template_page_key.sql`：`page_template` 新增 `page_key VARCHAR(64)` →
  回填 `page_key = slug` → 改 `NOT NULL` → 建 `idx_page_key_applied (tenant_id, page_key, state, updated_at)`；
  回滚 `U174__page_template_page_key.sql` 同步 DROP INDEX / DROP COLUMN。
- **领域模型** `PageModel.Template` 由 10 字段扩到 11 字段（`slug` 后插 `pageKey`）；
  `create(id, tenant, slug, name, now)` 保留四参重载并委托 `create(..., slug, slug, ...)`，
  新增六参 `create(id, tenant, slug, pageKey, name, now)`。
- **仓储**：`PageTemplateRepository` 新增
  `findAppliedByPageKey(tenantId, pageKey)`（同 pageKey、`state=PUBLISHED`、`published_revision` 非空，
  按 `updated_at` 倒序取第一行兜历史残留）与
  `archivePublishedSiblings(tenantId, pageKey, exceptTemplateId, at)`（把兄弟方案 release 标
  `ROLLED_BACK`、模板标 `ARCHIVED` 并 `version+1`；`published_revision` 保留为历史事实）。
  jOOQ 实现先回收 release 状态再归档模板，避免子查询里 `state=PUBLISHED` 先失效。
- **发布器**：`PagePublisher.createDraft(tenant, slug, pageKey, name, schema)`（slug 第二、pageKey 第三）；
  发布成功并 `repointPublished` 后调用 `archivePublishedSiblings`，落点就是“同一时刻只应用一套”；
  运行时 `publishedRuntimePage` 改走 `findAppliedByPageKey`，返回的 `RuntimePage.pageKey` 是逻辑页 key。
- **控制器**：`createPageDraft` 对 v3 schema 用 `LowcodeSchemaPrecheck.declaredPageKey(schema)`
  取逻辑页 key 并 `requireV3Safe(schema, pageKey)`，非 v3 仍走旧三参；幂等顺序保持
  replay → reserve → try/abandon。`appendPageDraft` 的 v3 预检比对 `template.pageKey()`，不是方案 slug。
  `declaredPageKey` 只认已支持 `schemaVersion` 的文档，非 v3 / 非法 JSON / 空串返回 `null`。
- **契约与读模型**：`openapi.yaml` 的 `PageTemplate` 新增可选 `pageKey`（`key` 描述改为“方案存储标识”）；
  `JooqAdminReadGateway` 的 `page` 读模型投影 `page_key → pageKey`，`V2AdminReadController` 的
  `PageTemplateView` 同步补字段；`pnpm api:generate` 重建类型。
- **后台**：`page-release/index.vue` 卡片同时显示逻辑页 `pageKey` 与方案 slug，新增
  “复制为新方案”：取 head schema 原样复制、生成独立 slug、新方案 pageKey 由 schema 保持同一逻辑页，
  创建后直接打开编辑器。
- **验证**：`PagePublisherTest` **19 passed**（含“发布新方案后兄弟方案自动归档、运行时仍按 pageKey
  取到唯一应用方案”）；`LowcodeSchemaPrecheckTest` **31 passed**（含 `declaredPageKey` 版本门）；
  `apps/admin page-release` **19 passed**；`feige-platform` 主编译通过；V2 迁移门禁 174/174、
  schema-catalog 孤儿 0；根 `pnpm type-check` 9/9。

**仍缺口**：`JooqPageTemplateRepository` 的 jOOQ 语句只在 `-pl feige-platform,feige-infrastructure`
  编译中通过，模块单独编译仍被既有 `Account.bannedUntil()` / `com.feige.v2.kernel.uuid` 阻断；
  归档兄弟方案未投 outbox 事件（只改库），渲染 worker 不会收到“方案被回收”的通知。

### 0.20 整页模板文案 i18nKey 机制（模板存 key、运行时取词）

**问题**：低代码整页模板的标题/说明/按钮文案存在 Schema `props` 里，是中文/单一语言字面值。
切换语言后组件内建文案会跟 i18n 走，模板文案不会——同一套模板无法服务四语言。

**定调**：不复制模板，也不给每个组件逐条登记语言键字段。约定 `<prop名>I18nKey` 与 `<prop名>` 成对出现：
`<prop名>` 是运营兜底字面值，`<prop名>I18nKey` 是语言包点路径键；运行时优先取词，缺键回退字面值。
存量模板不配 key，行为 1:1 不变。

- **契约层** `packages/api-contract/src/lowcode/i18n-key-spec.ts`（组件 props 与 pageMeta 外壳共用）：
  新增 `LOWCODE_I18N_KEY_PROP_SUFFIX = 'I18nKey'` 与
  `LOWCODE_I18N_KEY_RE = /^(?=.{1,96}$)[a-zA-Z0-9_][a-zA-Z0-9_-]*(?:\.[a-zA-Z0-9_-]+)*$/`
  ——禁空段、禁末尾点、总长 96，避免 `mini..tpl` 这类键进 `t()` 后静默回退。
  `component-registry.ts` 重导出同一组常量。组件 props 的 `additionalProperties:false` 白名单校验
  对 `*I18nKey` 统一放行，但只对 `code === 'COMPONENT_PROPS_INVALID'` 生效——样式对象不接受
  `colorI18nKey`；放行时仍校验取值必须是合法语言键字符串，否则报 `COMPONENT_PROPS_INVALID`，
  messageKey `validationMsgs.jsonSchemaI18nKeyInvalid`（四语言已补）。
  52 个组件的 `propsSchema` 未逐个改，组件注册表校验仍走同一条 `validateAgainstLowcodeJsonSchema`。
- **运行时** `apps/mini-program/src/v2/lowcode/render/LowcodeNode.vue` 的 `strProp(key)`：
  先读 `props[`${key}I18nKey`]`，命中且 `t()` 返回非原 key 时返回译文；否则回退 `props[key]` 字面值。
  `t()` 读 `locale` ref，切换语言后已挂载节点即时重渲染；缺键不会把 key 显示到界面上。
  分发到各子组件的 `title/description/label/text` 都经 `strProp`，因此一处接入覆盖全部文本 prop；
  数组型 props 的逐项文案（`options[].labelI18nKey` / `options[].hintI18nKey`，覆盖 `radio-group`
  与 `address-picker`）同样由 `localizedText` 解析，条目字面值作兜底。
- **后台编辑器** `page-editor-v3` 属性面板给文本类字段增加一行“语言键”输入（`data-test="prop-i18n-<字段>"`），
  技术字段（颜色/链接/素材/动作 key 后缀）不显示，避免把运维字段当文案配；清空写空串，
  契约层把空串视为“未配置”，发布预检不会因此报红。
- **服务端** `LowcodeSchemaPrecheck` 不校验组件级 props 键白名单（只要求 `props` 是对象、
  `fieldMapping.to` 以 `props.` 开头且符合字段正则），因此新增 `*I18nKey` 不会被发布闸门拒绝；
  真正的白名单只在契约层与编辑器属性面板。
- **验证**：`packages/api-contract` `component-registry.spec.ts` **27 passed**（语言键在 props 放行、
  非法值/`mini..tpl`/`.leading`/末尾点阻断、空串视作未配置、样式对象不放行、非后缀仍阻断）；
  `apps/mini-program` `LowcodeNode.spec.ts` **83 passed**（语言键命中取译文、缺键回退字面值、
  `options[].labelI18nKey` 取译文）；根 `pnpm type-check` 通过；i18n `check-registry-labels` 241 键 × 4 通过。

### 0.21 页面外壳文案多语言（pageMeta / 导航栏 / 分享卡片）

**问题**：`pageMeta.title`、`navigation.title`、`share.title` 不在组件 `props` 里，0.20 的
`*I18nKey` 机制覆盖不到页面标题栏与分享卡片。一个页面即便所有组件都配了语言键，
标题仍是单一语言字面值，“整页模板文案支持多语言”在这里有缺口。

**契约层**：`i18n-key-spec.ts` 是唯一形态源，`page-schema-v3.ts` 与 `component-registry.ts`
引同一正则；`PAGE_META_FIELDS` / `NAVIGATION_FIELDS` / `SHARE_FIELDS` 各加键，
新增 `checkPageI18nKey`：`undefined` 放行，非字符串或非空串且不匹配正则报 `PAGE_META_INVALID`；
空串视作“未配置”。`openapi.yaml` 三个 `LowcodePage*` schema 同步声明 `maxLength: 96` 与新 pattern；
Java `LowcodeSchemaPrecheck` 增 `I18N_KEY` Pattern 与 `checkI18nKey`，三处 `rejectUnknown`
fail-closed 白名单同增同减。正则收紧为
`/^(?=.{1,96}$)[a-zA-Z0-9_][a-zA-Z0-9_-]*(?:\.[a-zA-Z0-9_-]+)*$/`
（禁空段、禁末尾点），因为 `mini..tpl` 这类键进 `t()` 后必然静默回退，属于“配了也没用”的假能力。

**运行时**：宿主 `pages/lowcode/index.vue` 新增 `localizedMetaText(literal, i18nKey)`：
键去空白后命中当前语言且返回值不等于键本身时用译文，否则回退字面值。
导航栏标题走 `navigation.title* → pageMeta.title*` 回退；分享卡片走
`share.title* → pageMeta.title* → pageKey` 回退；`watch` 同时盯 `pageMeta.navigation`、
`pageMeta.title`、`pageMeta.titleI18nKey`，否则自定义导航栏没填 title 时改页面标题不会下发。

**为什么分享描述不配键**：小程序 `useShareAppMessage` 只接受 `{ title, path, imageUrl }`，
平台 API 不接受 share description，H5 侧也无消费者。开放 `share.descriptionI18nKey`
会变成“后台能填、发布能过、端上无任何效果”的假能力，因此全链撤除，只保留真正生效的三处。

**后台编辑器**：页面设置面板提供三个输入框
（`data-test="page-settings-title-i18n"` / `"-navigation-title-i18n"` / `"-share-title-i18n"`），
`clearable`，清空即删字段（`updatePageMeta` 对 `titleI18nKey: null` 走 `delete`），
不留空串占位；`useLowcodeDocument` 的三个 Patch 接口同步加 `titleI18nKey`。

**验证**：`packages/api-contract` `page-schema-v3.spec.ts` **52 passed**（页面外壳三处可配、
非法拒绝、空串视作未配置；`mini..tpl` / `.leading` / 97 字符 / `home#title` 反例；
`share.descriptionI18nKey` 按未登记字段拒绝），契约 8 spec 合计 **149 passed**；
`apps/mini-program` `src/v2/lowcode` **31 文件 / 356 passed**，宿主
`pages/lowcode/index.spec.ts` **11 passed**（分享标题按语言键取词、缺键回退字面值）；
`apps/admin` `page-editor-v3/index.spec.ts` **77 passed**（三处可写、清空即删字段）；
Java `LowcodeSchemaPrecheckTest` **32 passed** + `PagePublisherTest` **19 passed**（合计 **51 passed**）；
根 `pnpm type-check` **9/9 通过**（22.4s）；`check-contract-sync` 通过。

**仍未覆盖**：23 套整页模板的按钮/正文/占位字面值已由 0.24 批量补齐（206 处 / 168 键 × 4 语言），
但 `post-card` 示例帖子正文、`rich-text` 示例 Markdown 仍刻意保持字面值，等接真实内容源后再定；
pageMeta 外壳的导航栏 / 分享标题目前只有机制、未逐套填键。

### 0.22 P2 七页补顶部运营位壳（壳 5 → 12，路由 44 → 51）

**问题**：钱包 / 邀请 / 反馈 / 帮助 / 跑腿订单 / 二手订单 / 骑手入驻七页有真实业务芯，
但后台既选不到、也改不了——`route-registry` 零登记，装修编辑器里没有可应用的模板。

**为什么不给整页模板**：当时（0.22）数据源注册表 21 个里没有 wallet / help / feedback / invite
专用源，整页模板只能做出“后台能填、端上取不到数”的空壳；而这七页的业务芯（余额、账单、邀请码、
工单、FAQ、客服二维码、订单状态机、骑手审核）全部依赖真实契约。按“原生是承重墙、低代码是软装”
的既定口径，这轮只补**顶部运营位壳**，业务芯保持原生。0.25 已补齐其中 4 条数据源，但专用只读
组件与写操作动作仍未就绪，所以壳不动。

**契约层**：`route-registry.ts` 末尾补 7 条 `*-shell` 登记（`wallet-shell` / `invite-shell` /
`feedback-shell` / `help-shell` / `errand-order-shell` / `secondhand-order-shell` /
`rider-onboarding-shell`），一律 `miniProgram` only + `requiresAuth`，订单页各自带
`allowedParams`（`orderNo` / `listingId` + `mode`）。不登记 h5，避免与既有 h5 入口重复。

**模板层**：`templates.ts` 新增 `topNoticeShellSchema()` 工厂（单 region 单 `notice-bar`，
`bgColor: token:surface`、`textColor: token:text-secondary`、`visibleWhen: null`），
用它生成 7 套壳模板（`*-shell-v1`，共 12 套）。每个 `notice-bar` 同时写中文兜底 `text`
与 `textI18nKey`（`mini.lcShell.*`），四语言 `mini.json` 各补 7 键——壳文案改语言即生效，
不是“发布后只显示中文”的假多语言。

**端上**：7 个原生页在根 view 内、`FeigeTopbar`/业务芯之前插入
`<LowcodeShell page-key="…" />`。壳未发布时 `active=false` 渲染空插槽，页面与接线前一致；
发布后即时接管顶部提示位；渲染失败按 `LowcodeShell` 既有策略回落原生，不白屏。

**验证**：`templates.spec.ts` **28 passed**（12 壳精确清单 + 7 套提示文案四语言真实译文，
不是把 key 显示到界面）；`route-registry.spec.ts` **14 passed**（51 条精确清单 + 真实页面存在性）；
`shell-slots.spec.ts` **13 passed**（6 既有 + 7 新增接线与 import）；契约低代码 8 spec **150 passed**；
小程序 `src/v2/lowcode` **32 文件 / 374 passed**；`apps/admin` 编辑器 77 + 发布 19 = **96 passed**；
`apps/mini-program` vue-tsc 与 `packages/api-contract` tsc 均通过；根 `pnpm type-check` **9/9 通过（20.76s，
mini 构建 common.js 1.03 MiB 告警仍在）**；i18n `check-registry-labels` **255 键 × 4 通过**（新增 14 个
模板名/描述键）、`check-translation-placeholders` 通过；`check-ui-tokens` 102、`check-contract-sync`
485/401、`check-docs-index` 138 均通过。整包 `contract.spec.ts` 仍有
10 红，均为在手契约表（路由/金额/写操作/错误码/生成物）与并行在途改动差异，本轮未改在途契约。

**仍未覆盖**：这七页仍无整页模板（数据源缺口是硬前提）；顶部壳只覆盖公告位，页面主体仍原生。

### 0.23 多方案发布收尾 + 整页模板标题多语言（2026-11-10）

**问题一：归档兄弟方案是“静默改库”**。`PagePublisher.markResultInternal` 在发布成功后调用
`pages.archivePublishedSiblings(...)`，但丢弃返回值、且不投任何事件；被归档方案的渲染 worker
收不到“这套方案已下架”的回收通知，只能等下一次拉取或 10s 皮肤 TTL。

**修法**：仓储端口从返回 `int` 改为返回 `List<PageModel.ArchivedSibling>`（模板 ID + 线上
release ID + revision）；`JooqPageTemplateRepository` 先按 `tenant + page_key + PUBLISHED`
查出兄弟方案的线上 release，再按 release id 精确回收状态、归档模板，避免误伤同页其它历史
release。`PagePublisher` 对每一条归档结果投 `PAGE_RELEASE_REQUESTED(offline=true)`，复用
下线事件语义（checksum 允许为 null），渲染侧据此回收旧产物。新增断言：发布方案 B 后，
事件序列为“B 发布 + A offline”，A 的 `templateId` / `revision` 与归档事实一致。

**问题二：复制方案的 slug 冲突没有重试**。复制入口按
`${pageKey.slice(0,48)}-s${Date.now().toString(36).slice(-6)}` 生成 slug，同毫秒并发复制会撞
`uk_page_slug`，运营直接收到 409。修法：后缀加 4 位随机字符，并在 `V2ApiError.httpStatus===409`
时最多重试 3 次；仍冲突才把错误抛给运营。新增管理端用例：第一次 409、第二次成功，断言两次
slug 不同、成功提示与编辑器跳转都发生。

**问题三：23 套整页模板的页面标题仍是单语**。`pageMeta.titleI18nKey` 机制早已可用，但 23 套
模板只有中文 `pageMeta.title`。本轮逐套补键：`mini.lcTpl.<template>.title`，四语言 `mini.json`
各补 23 条真实译文（`zh-CN` / `zh-TW` / `en-US` / `ja-JP`），并新增契约用例逐套校验
“键存在、四语言值不是 key、长度 > 1”。标题取词走 0.20/0.21 同一条链路，改语言即生效。

**验证**：`templates.spec.ts` **29 passed**（新增 23 套标题四语言用例）；低代码 8 spec 合计
**151 passed**；`PagePublisherTest` **19 passed**（新增归档 offline 事件断言）；`PageRelease`
管理端 **20 passed**（新增 slug 冲突重试用例）；`apps/admin` `pnpm build` 通过（vue-tsc + vite）；
`packages/i18n` build + `check-translation-placeholders` 通过；根 `pnpm turbo type-check
--filter=!@feige/api-contract` **8 tasks / 5 packages 全绿（18.316s，mini common.js 1.03 MiB
告警仍在）**。整包 `pnpm type-check` 当前仍被 `contract.spec.ts` 的
`AUDIT_AND_POLICY_EXEMPT_FROM_SIBLING_CURRENCY` 未定义（在手并行改动）挡在 api-contract 一处；
`feige-infrastructure` 单独编译仍受既有 `bannedUntil()` 等 4 条历史错误限制，未做独立验证。

**仍未覆盖**：模板内按钮/正文/占位文案已在 0.24 补齐 206 处 / 168 键 × 4 语言；
七页仍只有顶部壳、无整页模板；归档事件只保证“投出”，渲染 worker 的真实消费未在联调环境验证。

### 0.24 整页模板内可见文案四语言化（2026-11-10）

**问题**：0.20 的 `*I18nKey` 机制在组件层可用、0.21 补了 pageMeta 外壳、0.23 补了 23 套页面标题，
但模板内按钮标签、空态、选项卡、加载更多、设置区块标题/说明、地址选项、价格单位仍是中文单语字面值——
运营在低代码编辑器里只能改中文，切到 en-US / ja-JP 仍是中文。

**盘点方式（这一步决定总量）**：行级正则只认 `label|content|placeholder|emptyText` 仅扫出 13 处，
明显漏；改用 TypeScript AST 扫 `props` 全量得到 516 条字符串，再按 `LowcodeNode.vue` 里 198 处
`strProp(...)` 实际取词点收敛出 39 个 `componentType.key` 白名单，排除示例数据（纯数字、`2026-xx-xx`
日期、`Lv.5`、`时间：...`）与 `post-card.content` / `rich-text.markdown` 示例正文，得到
**206 处 / 168 条去重可见文案**（195 处原有 + 10 处地址选择器选项 + 1 处价格单位）。

**实现**：
- `templates.ts` 在每个可见字面值后插 `<prop>I18nKey`（共 206 条）；四语言 `mini.json` 新增
  `"lcTxt"` 共享词池 **168 条**，键名 `mini.lcTxt.<en-slug>` 由英文译文 slugify（小写、最多 8 段、
  截 48 字符、重名追加 `-2/-3`），页面标题继续用 `mini.lcTpl.<camel>.title`，两套命名空间并列不覆盖。
- `radio-group.options` 是带 `maxProperties` 的嵌套对象，`labelI18nKey` / `hintI18nKey` 会被
  `maxProperties` 先于“`*I18nKey` 后缀放行”命中；`component-registry.ts` 把 options items 从
  `obj(..., 4)` 抬到 `obj(..., 5)`，并在 schema 里显式声明两个 `str(0, 96)` 语言键（不是绕过校验）。
  地址选择器 `options[].labelI18nKey` 同样按既有约定接通。
- 取词链路不变：`LowcodeNode.strProp(key)` → `localizedText(prop, propI18nKey)`，命中当前语言且
  译文非 key 才用译文，否则回退字面值，key 永不上屏。

**验证**：`templates.spec.ts` **30 passed**（新增「23 套整页模板的可见文案都有四语言译文」，
递归覆盖 23 套页面里的 168 个模板键，每个键四语言均非 key、日语单字（如「本」）也允许；
`seenKeys` 只作 ≥160 的下限，不把示例数据/非可见字段钉成硬计数）；低代码 8 spec **152 passed**；
`check-translation-placeholders` 通过（zh-TW「分享平台」顺手修为「分享平臺」）；
`pnpm turbo type-check --filter=!@feige/api-contract` **8/8 成功（1m17.21s，Cached 1；
admin built 3.98s、mini Compiled 31.02s、common.js 1.08 MiB 告警仍在）**；
`apps/mini-program` 低代码 **32 文件 / 375 passed**（新增「切语言后已挂载节点即时换文案」：
zh-CN → en-US → ja-JP → zh-CN 四次切换，同一实例无需重新挂载）、i18n 收尾门禁 **63 passed**
（低代码用户卡片“账号不可用”回退文案改走 `mini.lcTxt.account-unavailable`，注销审计 reason
仍作为数据例外保留）。

**仍未覆盖**：`post-card.content/time/authorName` 与 `rich-text.markdown` 仍是示例数据，等接真实
内容源后再决定是否 key；jsdom 已钉住“切语言 → 已挂载节点重渲染”，真机/发布环境切语言后的整页
重渲染仍未验。

### 0.25 七页整页化的可行性结论：缺的是专用组件与写操作层，不是模板排版（2026-11-11）

**结论**：钱包 / 邀请 / 反馈 / 帮助 / 跑腿订单 / 二手订单 / 骑手入驻七页目前只有顶部运营位壳
（0.22），业务芯仍在原生页。要把它们升级成整页模板，**不是再抄一套 schema 就能完成**：现有
低代码渲染层缺少三类承重能力，硬做只会得到“能配、端上不成业务”的假模板。本轮因此保持壳不动，
把缺口拆成可执行的下一步，而不是先做一套看着像整页的静态稿。

**缺口一：数据源曾未登记（本轮已补齐 4 条，双端同源）**
- `packages/api-contract/src/lowcode/data-source-registry.ts` 原 **21 条**源，不含 wallet /
  invite / feedback 专用源；发布侧 `dataBindings[].sourceId` 未登记会被直接拦掉。
  本轮已登记 **4 条**（总数 **25**）：`ds-wallet`、`ds-wallet-ledger`、`ds-invite-summary`、
  `ds-feedback-list`；`/help` 仍无 FAQ 端点，客服配置源留到帮助页整页化时再登记。
- 新增一条源必须同时改前端 `LOWCODE_DATA_SOURCES` 与 Java
  `LowcodeSchemaPrecheck.java` 的 `DATA_FIELDS`（L215-240），漏一处就出现“前端能保存、服务端
  发布拒绝”或反向的漂移。本轮的 4 条已在两处逐字段对齐。
- 端点本身都已存在（一手记录形状已抄在下面），所以这一层是工程量，不是阻塞：
  - 钱包：`GET /api/v2/wallet`（`WalletView(accountId, currency, availableAmountMinor,
    frozenAmountMinor, updatedAt)`）、`GET /api/v2/wallet/ledger`（`LedgerPage(items, nextCursor,
    hasMore)`，行 `LedgerEntryView(entryId, occurredAt, businessEventId, category, direction,
    amountMinor, currency, balanceAfterMinor, relatedId)`）。
  - 邀请：`GET /api/v2/invites/me`（`InviteSummary(code, invitedCount, pointsEarned, tiers)`，
    tier 行 `InviteTierView(tier, threshold, bonusPoints, achieved, achievedAt)`）、
    `GET /api/v2/invites/leaderboard?window=`、`GET /api/v2/invites/me/invitees`。
  - 反馈：`GET /api/v2/feedback`（`FeedbackListView(items, nextCursor, hasMore)`，行
    `FeedbackView(id, category, content, state, outcome, reply, createdAt, repliedAt)`）。
  - 客服：`GET /api/v2/contact-support`（`serviceQrMediaId` + `announcement`，均可空、匿名可达）。
- 两个硬事实：**`/help` 没有 FAQ 端点**（现有 FAQ 是端上静态词条，运营不可改）；**`feedback_ticket`
  没有 subject 列**，`FeedbackCreateRequest.subject` 非空会被服务端 400 拒。

**缺口二：通用组件表达不了这七页的“业务形状”**
- `data-list` 只认 `title / description / content / priceAmountMinor / conditionLevel / status`
  六类平铺字段（`LowcodeDataList.vue`），没有嵌套行、左右双列、时间线、回复父子关系。用它硬套：
  - 钱包账本会丢 `direction`（收入/支出）与 `balanceAfterMinor`（变动后余额）的语义，只剩一条金额；
  - 邀请阶梯 `tiers[]` 是嵌套数组，通用列表无法展开；
  - 反馈的 `state / outcome / reply / repliedAt` 是四段式会话，平铺会把“管理员回复”降级成第二行正文；
  - 跑腿/二手订单的状态机行、骑手入驻的步骤条同样没有对应组件。
- 因此七页整页化至少还需要 **3 个专用只读组件**（账本行 / 邀请阶梯 / 反馈会话），或把
  `data-list` 扩成可声明 `rowVariant` 的多形状渲染器——后者会牵动既有 23 套模板的回归面，不建议
  在本轮直接改。

**缺口三：写操作层只有“固定操作”，没有这三页需要的写动作**
- `action-registry.ts` 现有 **11 类**动作，真正能写服务端的只有 `settings-save`，而它只接受
  `LOWCODE_SETTINGS_OPERATION_KEYS` 里登记过的隐私设置操作，固定 method/path、不允许自填。
- `native-business-action` 与 `form-submit` 只能把用户带回原生页并预填参数（如
  `feedback` 原生页确实接受 `?category=&body=` 预填），提交动作仍发生在原生页。
- 所以“充值、兑换邀请码、提交反馈”这三类写动作，在当前动作层里**没有**可用的低代码闭环。
  要闭环必须新增一个与 `settings-save` 同构的固定操作动作（如 `lowcode-operation` +
  白名单 operationKey `invite-redeem` / `feedback-submit`），由服务端预检固定接口与字段表；
  绝不做可自填 `method/path` 的通用 API 代理（那是越权与 SSRF 的入口）。

**下一步的收口顺序（按依赖，不按页面）**
1. ~~先补 4 条数据源（wallet / wallet-ledger / invite-summary / feedback-list），双端同源 + 契约测试~~
   **已完成（2026-11-11）**：TS `data-source-registry.spec.ts` **9 passed**、Java
   `LowcodeSchemaPrecheckTest` **33 passed**（含嵌套 `code.state` 放行与未登记字段 fail-closed）；
2. 再做 3 个专用只读组件（账本行 / 邀请阶梯 / 反馈会话），各自带 jsdom 渲染与四语言空态；
3. 再引入固定 operation 写动作（邀请码兑换、反馈提交；钱包充值仍应回原生支付流程，不接
   低代码直达）；
4. 最后逐页出模板、补 i18n 与发布回归。顺序反了就会出现“模板先写完、端上渲染不出业务”的返工。

**本轮实际做到的**：七页壳仍然真实接管顶部运营位（未发布时 `active=false`、渲染空插槽），
没有新增任何假模板；四条数据源已完成 TS + Java 双端登记，并用“真实字段放行 / 未登记字段拒绝”
两组断言钉住。**下一层阻塞已经前移到专用只读组件**：账本行（direction + balanceAfter）、
邀请阶梯（tiers[]）、反馈会话（state/outcome/reply/repliedAt）三者在通用 `data-list` 里仍表达不出来。

### 0.26 钱包 / 邀请 / 反馈：从壳升级为整页低代码（2026-11-11，第 24–26 套模板）

**结论**：0.25 把阻塞定位为“专用只读组件”，这一轮先把组件补齐，再补三套整页模板与三条
`*-lowcode` 路由。三页现在都能在后台逐节点改标题/空态/卡片/金额/阶梯/回复块样式，绑定的是
真实钱包/邀请/反馈端点；提交反馈、兑换邀请码、进入充值仍回原生页，**没有假装低代码已经能写服务端**。

**新增三个专用只读组件（组件 52 → 55，`data` 分层 10 → 13）**
- `wallet-ledger-list`（`LowcodeWalletLedger.vue`）：账本行按 `amountMinor/100` 展示，`IN` / `OUT`
  分别前缀 `+` / `-` 并用 `--feige-success` / `--feige-danger`；`currency` 非 CNY 时保留币种代码，
  不冒充人民币；`balanceAfterMinor` 走 `mini.wallet.balanceAfter`；分类走 `mini.wallet.category.*`
  十项枚举，缺键原样保留；非法时间原样展示；同一组件带“可用余额 / 冻结中”头部，
  `account` 可整体绑定，也可由 `availableAmountMinor` / `frozenAmountMinor` / `currency` 三个字段分别绑定。
- `feedback-thread-list`（`LowcodeFeedbackThread.vue`）：分类枚举与原生反馈页同源，状态三态
  `OPEN/HANDLING/CLOSED` 映射 `accepted/processing/closed`；正文、提交时间、客服回复块、回复时间
  四段分层，无回复显示“暂无回复”而不是空框；未知枚举原样露出。
- `invite-tier-list`（`LowcodeInviteTier.vue`）：`code` 同时支持对象（取 `code.code`）与字符串，
  绝不渲染 `[object Object]`；`tiers[]` 展开“邀请满 N 人 / +X 积分 / 已达成|还差 N 人”，
  差额按 `threshold - invitedCount` 实时算，不硬编码达成；无邀请码走 `mini.invite.noCode`。
- 三者在 `component-registry.ts` 注册、`node-view.ts` 的 `IMPLEMENTED_COMPONENT_TYPES` 登记、
  `LowcodeNode.vue` 加分发分支与 `walletAccount`/`inviteCode`/`inviteTiers` 取值；
  Java `LowcodeSchemaPrecheck.COMPONENT_TYPES` 同步到 55 类。**只加分发分支、漏加 `node-view.ts`
  会让 `computeNodeView` 返回 `not-implemented`，组件永远不渲染**（本轮先踩到再修）。

**三套整页模板（整页 23 → 26，模板合计 35 → 38）**
- `wallet-v1`：页头 → `wallet-ledger-list`（两个数据源分别写 `props.items` 与三个余额字段）
  → 加载更多 → 充值/帮助两个按钮；`open-native-wallet` / `open-help` 都是站内原生路由。
- `invite-v1`：页头 → `invite-tier-list`（`ds-invite-summary` 的 `code` / `invitedCount` /
  `pointsEarned` / `tiers` 四字段分别绑定）→ 兑换按钮回原生邀请页。
- `feedback-v1`：页头 → `feedback-thread-list`（`ds-feedback-list.items`）→ 加载更多 →
  “提交反馈”回原生页（原生页已支持 `?category=&body=` 预填）。
- 三条路由 `wallet-lowcode` / `invite-lowcode` / `feedback-lowcode` 同时登记 TS 与 Java，
  并补进 `config/h5-routes.ts` 的 `H5_LOWCODE_ALIASES`（H5 别名 23 → 26），
  和原生 `wallet` / `invite` / `feedback` 并存；原生入口未动，运营发布后可直接用低代码版，
  回滚仍回原生页。这是“路由不动、外面薄宿主、里面按发布配置渲染”的延续，不是双套页面。
  `route-entry-matrix.spec.ts` 同步加了一条“每个模板登记的 H5 别名必须进
  `H5_LOWCODE_ALIASES`”的断言——只登记路由不补别名，H5 直达会 404 回落首页，
  属于“发布中心说已发布、用户进不去”的假闭环；本轮正是靠这条断言把三页别名补齐。

**文案四语言**
- `mini.lcTpl.wallet/invite/feedback.title` 三套页面标题 × 4 语言；
- `mini.lcTxt` 新增 15 键 × 4 语言（账本标题/空态、充值、帮助与客服、邀请阶梯标题/加载失败/
  兑换、反馈标题/空态/提交/回复/无回复、三页页头标题）；模板侧 `mini.lcTxt.` 现 **225 处 /
  183 条去重键**，locale 词池 **184 键**（多出的一条 `account-unavailable` 供用户卡片回退）。

**实测**
- 契约低代码 8 spec **154 passed**（`component-registry` 27 / `templates` 31 / `templates-valid` 2 /
  `route-registry` 14 / `data-source-registry` 9 / `page-schema-v3` 52 / `action-registry` 15 /
  `settings-operations` 4）；`packages/api-contract` `pnpm type-check` **exit 0**。
- 小程序 `src/v2/lowcode` **34 文件 / 376 passed**（新增钱包账本 5、反馈会话 2、邀请阶梯 4、
  分发器 1）；`LowcodeNode.spec.ts` **85 passed**；`src/v2/i18n` **63 passed**。
- Java `-pl feige-platform -Dtest=LowcodeSchemaPrecheckTest` **33 passed / BUILD SUCCESS**，
  三个新组件与三个新 pageKey 逐项过预检。
- 管理端 `page-editor-v3` 77 + `page-release` 20 = **97 passed**（组件面板全量 52 → 55）。
- `pnpm turbo type-check --filter=!@feige/api-contract` **8/8 成功（37.178s）**；
  `check-ui-tokens` 通过（**106 个样式文件**，裸 hex 未超基线）；`check-contract-sync` 通过
  （491 操作 / 405 路径）；`check-docs-index` **139 份 md 全部登记**。
- `check-translation-placeholders` 仍报 **4 处既有未翻译残留**（`admin.accessPolicy.payoutHoldNote`、
  `mini.riderInvites.emptyHint/lead`，均在本次改动之外），按既定口径未代改。

**仍未做（不冒充）**
- 三个页面都是“只读 + 回原生写”：没有 `feedback:submit` / `invite:redeem` / `wallet:topup`
  这类白名单写动作，低代码不能直接写服务端；要做必须走与 `settings-save` 同构的 operationKey，
  不做可自填 `method/path` 的通用代理。
- 帮助页在 0.27 已升级为整页模板（FAQ 端内同源，未新增 FAQ 后端）；`feedback_ticket` 仍无 `subject` 列。
- 跑腿订单 0.28、二手订单 0.29 已补“只读列表 + 回原生写”的整页模板；骑手入驻的步骤条仍缺专用组件与固定写动作，继续保留顶部壳。

### 0.27 帮助与客服：FAQ 同源 + 整页模板（2026-11-11，第 27 套模板）

**结论**：帮助页没有造一个不存在的 FAQ 后端，也没有在低代码里伪造微信客服二维码。
真正做的是把“12 条 q/a 的键清单”从原生页提升为端内共享模块，让原生页与低代码组件同源：
原生页仍走自己的媒体链路显示客服二维码；低代码模板只负责检索/分类/手风琴/提问的排版与样式。
因此这一页的低代码版**能改的是版式与交互外观，不能改的是它渲染不出来的二维码**——后者明确不做入口。

**为什么不能直接把静态 FAQ 抄进模板**
- 原生 `pages/help/index.vue` 的 FAQ 是端上静态 12 条（`HelpItem[]`，五类 `HelpCategory`），
  `/help` 没有 FAQ 端点；
- 客服二维码走 `getContactSupport()` 拿 `serviceQrMediaId`，再 `getMediaDownloadUrls()` 换签短时效 URL，
  任一步失败都 fail-closed 隐藏；低代码没有媒体/二维码组件，硬放一个按钮只会跳到空图；
- `feedbackCategoryOf` 原是原生页局部函数（`CONTENT→ABUSE`、`PAYMENT→PAYMENT`、其余 `OTHER`）。

**同源改造**
- 新增 `apps/mini-program/src/v2/shared/help-faq.ts`：`HELP_FAQ_ENTRIES`（12 条
  `{ id, category, questionKey, answerKey }`，键为 `mini.help.q1..q12/a1..a12`）、
  `HELP_CATEGORY_CHIPS`（6 个分类胶囊）、`feedbackCategoryOf()`。只存键、不存译文。
- 原生帮助页改为消费共享清单：`CATEGORY_CHIPS` / `FAQ_ITEMS` 由共享常量映射生成，
  `feedbackCategoryOf` 直接复用；`defineExpose` 字段名不变，既有调用方零感知。

**新组件 `help-faq-list`（组件 55 → 56，data 13 → 14）**
- `LowcodeHelpFaq.vue`：标题 → 搜索框（H5 兜底 hint，原因同原生：Taro H5 未聚焦不渲染原生 placeholder）
  → 分类胶囊 → 空态 → 手风琴卡片（问题/箭头/答案/“就这个问题提问”）。
- 文案“键优先、直填兜底”：`localized(key, direct)` 命中词池就用译文，翻译失败退回直填值，
  避免管理员自定义条目时整条变空；默认条目直接读 `mini.help.*`，与原生页同一套词。
- 样式 token 只用已存在的 `--feige-primary / --feige-field-bg / --feige-surface /
  --feige-text-secondary / --feige-text-tertiary / --feige-divider-color / --feige-radius-full`，
  字号统一 `calc(${n}rpx * var(--feige-font-scale, 1))`（jsdom 不认 rpx，直接写 rpx 的单测会量不到）。
- **节点 props 上限 32 的硬约束**：组件本身支持 36 个 prop，但契约 `NODE_STRUCTURE_INVALID`
  只允许 32 个字段（4 个 `*I18nKey` 也占位）。因此模板只暴露 28 个可配项 + 4 个键，
  砍掉的是 `searchBorderColor / searchSize / chipSize / metaSize` 四个次要旋钮（边框仍可配宽度、
  字号走默认），不是假装支持。第一次跑 `templates-valid` 就是因为 36 > 32 被拦下。
- **分发器两层都要登记**：`node-view.ts` 的 `IMPLEMENTED_COMPONENT_TYPES` 加 `help-faq-list`，
  `LowcodeNode.vue` 加 `<lowcode-help-faq>` 分支并补 `helpFaqItems`；只加后者会返回
  `not-implemented`。子组件 action 不带 `nodeId`，由 `onComponentAction` 补齐后上抛。
- **根节点 `@tap.stop` 是必须的**：模板给该节点的 `tap` 绑了 `open-feedback-about`，
  若不阻断冒泡，点搜索框/展开问题都会跳去反馈页。新增的分发器用例正是靠“展开后只应产生 1 个
  action”这条断言抓到的（修前 2 个）。

**整页模板 `help-v1`（整页 26 → 27、模板合计 38 → 39）**
- 页头（返回）→ `help-faq-list`（文案全走 `mini.lcTxt.*`，样式配置搜索高度/圆角/选中分类色/
  问题与答案字号/卡片圆角与内距）→ “提交反馈”按钮。
- `dataBindings: []`：FAQ 不走数据源，模板不伪造 `ds-help-faq`。
- 两个动作：`open-feedback-about` 把条目里的 `question/category` 作为 `?category=&body=`
  预填给原生反馈页；`open-native-feedback` 是普通“提交反馈”入口。
- 路由 `help-lowcode`（H5 `/help-lowcode`、小程序 `/v2/pages/lowcode/index`，`allowedParams: []`、
  匿名可达），并补进 `H5_LOWCODE_ALIASES`（别名 26 → 27）。不补别名 H5 直达会 404 回落首页。
- **`feedback` 路由白名单从 `[]` 改成 `['category','body']`**：原生反馈页的
  `applyQueryPrefill()` 真的消费这两个参数（非法分类忽略、body 截 4000），白名单为空会让
  “就这个问题提问”在 `buildQuery` 阶段被 `NAV_PARAM_NOT_ALLOWED` 拦下。TS 与 Java 预检同步。
- 四语言：`lcTxt` 新增 5 键（帮助页标题/FAQ 标题/搜索占位/空态/提问）× 4，
  `lcTpl.help.title` × 4；`lcTxt` 184 → **189**、`lcTpl` 26 → **27**。

**实测（本轮全部真跑）**
- 契约低代码 8 spec **155 passed**（组件 27 / 模板 **32** / 路由 14 / 数据源 9 /
  `page-schema-v3` 52 / `templates-valid` 2 / 动作 15 / 设置操作 4）；
  `packages/api-contract` `pnpm type-check` **exit 0**。
- 小程序 `src/v2/lowcode` **35 文件 / 381 passed**（`LowcodeNode.spec.ts` **86**，
  新增 help FAQ 4 + 分发器 1）；`src/v2/i18n` **63 passed**；
  `vue-tsc --noEmit` **exit 0**。
- Java `LowcodeSchemaPrecheckTest` **33 passed / BUILD SUCCESS（6.223s）**，
  `help-faq-list` 与 `help-lowcode` 已进预检表。
- 管理端 `page-editor-v3` 77 + `page-release` 20 = **97 passed**（组件面板全量 55 → 56）。

**仍未做（不冒充）**
- 低代码帮助页**没有微信客服二维码入口**，也不应硬造；要做得先有媒体组件与短时效 URL 生命周期。
- FAQ 仍不能在线增删改：编辑器可以整体覆盖 `items`，但没有 FAQ 管理端点/数据源；
  真正运营化需要新端点 + 数据源 + `help-faq` 写动作。
- 原生 `help` 入口未切到 `help-lowcode`；模板未在真实发布环境发布，真机/H5 取词与样式未验收。

### 0.28 跑腿订单：只读列表进低代码，履约写动作留在原生（2026-11-11，第 28 套模板）

**结论**：这一页**没有把 11 态订单状态机搬进低代码**。低代码只做“我发布的 / 我接的”两轴只读列表，
点卡片带着订单 `id` 回原生详情；接单、取货、送达、收货码、取消、争议、转单、定位心跳、
自动完结倒计时、证据墙、联系方式、骑手资格闸门全部留在原生页。后台能配的是版式与样式，
配不出来的写能力明确不放到面板上——不造“看起来能点、端上写不了”的按钮。

**为什么不能整页照搬**
- 原生 `pages-trade/errand-order/index.vue`（约 110 KB / 2000+ 行）的芯是履约：交接收件箱、
  骑手资格闸门、按 stage 分组的证据墙、脱敏联系方式、骑手定位摘要、4 位收货码、
  争议/售后模式、转单、自动完结、30s 定位上报（连续失败 3 次降级徽标）。
- 唯一的订单状态机在服务端 `ErrandOrderState`（11 值，唯一回退边 `ACCEPTED → PAID`，
  `PICKED_UP` 之后无回退）；低代码重做一套只会产生第二个真相。
- 接单广场 `GET /open` 只下发本校 `PAID` 且无骑手的池，且**不下发收件地址**；进入前还有骑手资格闸门。
  低代码没有资格判定，也没有写动作，硬做广场等于给一个点了会失败的列表，故**不登记 `/open`**。
- 服务端 `GET /api/v2/errand/orders` 原生就支持 `role=PUBLISHER|RIDER`、`state`、游标 `cursor/limit`；
  低代码列表直接消费这一条真实端点，不新增聚合层。

**同源展示词表**
- 新增 `apps/mini-program/src/v2/shared/errand-order.ts`：`ERRAND_ORDER_STATE_KEYS`（11）、
  `ERRAND_ORDER_SERVICE_KEYS`（5）、`ERRAND_ORDER_ITEM_KEYS`（9）、`ERRAND_ORDER_SOURCE_KEYS`（1）、
  `errandLabelOf(keys, code, t)`；只存键，不猜中文、不吞空串，未登记码原样显示。
- 原生页原先保留页内四份 `Record` 词表；0.30 已把原生 `pages-trade/errand-order/index.vue`
  的状态/服务/物品/来源四组词表切到同一共享模块，页内不再有文案副本。低代码卡片与原生页现在
  共用 `ERRAND_ORDER_STATE_KEYS` / `SERVICE_KEYS` / `ITEM_KEYS` / `SOURCE_KEYS`。

**新组件 `errand-order-card`（组件 56 → 57，data 14 → 15）**
- `LowcodeErrandOrder.vue`：标题 → 订单卡片（状态胶囊 / 服务类型 / 金额 / 取送点 / 物品 /
  期望时间 / 创建时间 / 双方 handle）→ 空态 → “查看并处理”。
- 30 个字段（27 个可配 prop + 3 个 `*I18nKey`），**低于 32 上限**；覆盖卡片背景、四边边框宽度/颜色、
  圆角、内距、标题/状态/元信息/金额四组字号与颜色、状态胶囊圆角与底色、7 个显隐开关。
- 金额只按最小单位 ÷ 100 换算：非数字返回空，**不补 `¥0.00`**；时间解析失败原样返回，
  不显示 `Invalid Date`；未知状态码原样保留，不映射成“已完成”。
- 只依赖 `vue` + `useMiniI18n` + `shared/errand-order`，**无 Taro 静态 import**
  （否则 jsdom 下 `ENABLE_INNER_HTML is not defined`，整个测试文件 0 例）。
- 根节点 `@tap.stop`：模板节点本身绑了 `tap → open-order-detail`，不阻断冒泡会一次点击产生两个 action。
- 分发器两层都登记：`node-view.ts` 的 `IMPLEMENTED_COMPONENT_TYPES` + `LowcodeNode.vue` 的
  `<lowcode-errand-order>` 分支；只加一层会返回 `not-implemented`。

**数据源 `ds-errand-orders`（25 → 26）**
- `get /api/v2/errand/orders`，`scope: tenant`、`pagination: cursor`、`cacheSeconds: 15`、
  `desensitization: masked`、`failureState: empty`。
- 字段按 `ErrandOrderView` 逐项投影：30 行，含 `state` 的 11 值说明、`publisher.handle` /
  `rider.handle` / `source.kind` / `source.sourceOrderId` 点路径。
- 上下文参数只有 `role`（`^(PUBLISHER|RIDER)$`、走 query、可空），缺省由服务端按 `PUBLISHER` 处理。
- Java `LowcodeSchemaPrecheck.DATA_FIELDS` 同步登记同一组字段。

**整页模板 `errand-order-v1`（整页 27 → 28、模板合计 39 → 40）**
- 三区：页头（返回）→ `errand-order-card`（文案全走 `mini.lcTxt.*`，绑 `ds-errand-orders.items`）
  → `load-more` + “发布跑腿”按钮。
- 两个跳转动作：`open-order-detail` 把行数据 `id` 作为 `?id=` 传给原生详情；
  `open-native-publish` 打开原生发单页。**没有任何 `nativeActionKey`**：接单/取货/送达/收货码等
  白名单里不存在，低代码不假装能写。
- 路由 `errand-order-lowcode`（H5 `/errand-order-lowcode`、小程序 `/v2/pages/lowcode/index`、
  `allowedParams: ['pageKey','role']`、需登录），并补进 `H5_LOWCODE_ALIASES`（27 → 28）。
- **原生 `errand-order` 的 `allowedParams` 从 `['orderNo']` 改为 `['id','role']`**：
  原生页详情读 `?id=`、角色切读 `?role=RIDER`，`orderNo` 从未被消费；不改会让卡片点进详情被
  `NAV_PARAM_NOT_ALLOWED` 拦下（这是“后台配了、端上进不去”的假闭环）。
- **另登记 `errand-publish-native`**（`/v2/pages-trade/errand-publish/index`）：
  既有 `errand-publish` 的 `miniProgram` 指向低代码宿主 `/v2/pages/lowcode/index`，不能改指向；
  不新增这条，模板的“发布跑腿”会直接 `ROUTE_NOT_REGISTERED`。TS 注册表与 Java `PAGE_ROUTES` 同步。
- 四语言：`lcTxt` 新增 4 键（页面标题/空态/查看并处理/发布跑腿）× 4，
  `lcTpl.errandOrder.title` × 4；`lcTxt` 189 → **193**、`lcTpl` 27 → **28**。
  `lcTpl` 键必须是单段驼峰（契约正则不允连字符），所以 locale 键用 `errandOrder` 而不是 `errand-order`。

**实测（本轮全部真跑）**
- 契约 9 spec **159 passed**（组件 27 / 模板 **33** / 路由 14 / 数据源 9 / `page-schema-v3` 52 /
  `templates-valid` 2 / 动作 15 / 设置操作 4 / 契约一致性 3）；`pnpm type-check` **exit 0**。
- 小程序 `src/v2/lowcode` **36 文件 / 386 passed**（`LowcodeNode.spec.ts` **87**，
  新增订单卡片 4 + 分发器 1）；`src/v2/i18n` **63 passed**；`vue-tsc --noEmit` **exit 0**。
- Java `LowcodeSchemaPrecheckTest` **33 passed / BUILD SUCCESS（8.860s）**，
  `errand-order-card`、`errand-order-lowcode`、`errand-publish-native` 已进预检表。
- 管理端 `page-editor-v3` 77 + `page-release` 20 = **97 passed**（组件面板全量 56 → 57）。
- `check-ui-tokens` 通过（**108 个样式文件**）；`check-registry-labels` 通过
  **275 键 × 4 语言**——同时补齐了前几轮积压的 5 个组件、5 个数据源、5 套模板的名称与描述
  （80 处 × 4 语言），并把门禁分母从 52/21/35 校正到 57/26/40，不再靠旧分母“绿着但漏检”。

**仍未做（不冒充）**
- 接单广场 `/open` 不进低代码：缺骑手资格闸门与写动作，进去也只能看不能接。
- 跑腿履约写动作（接单/取货/送达/收货码/取消/争议/转单）没有低代码白名单动作；
  要做必须走与 `settings-save` 同构的 operationKey，不做可自填 `method/path` 的通用代理。
- 原生 `errand-order` 入口未切到 `errand-order-lowcode`；模板未在真实发布环境发布，
  真机/H5 取词与样式未验收。词表已不是缺口：0.30 已把原生页四组词表切到
  `shared/errand-order.ts`。

- 三套新整页模板未在真实发布环境发布，真机/H5 的取词与样式验收未做；原生入口也尚未切到
  `*-lowcode`（是否切换待产品拍板，避免“先切再补”）。


- `apps/mini-program/src/app.config.ts` 注册 **50 个 V2 页面**。
- 全量扫描 `/v2/pages(?:-trade)/xxx/index` 跳转引用，**指向不存在的页面 = 0**。
- 唯一"注册但无内部引用"：`/v2/pages/editor-preview-v3/index`（编辑器预览壳，合理）。

也就是说：用户感知到的"某个入口点进去是空白/报错"不是路由缺失导致的；
真正的问题是**页面视觉各写各的**与**低代码纳管不全**。

### 0.29 二手订单：只读列表进低代码，交易写动作留在原生（2026-11-11，第 29 套模板）

**结论**：这一页同样**没有把交易状态机搬进低代码**。低代码只做“我买的 / 我卖的”两轴只读列表，
点卡片带订单 `id` 回原生详情；支付、发货、确认收货、退款申请/同意/拒绝/撤销、退货、完成放款、
仲裁立案/举证全部留在原生页。后台能配的是订单卡的每一根线、每一个字号与每一个显隐开关，
配不出来的写能力明确不放到面板上——不造“后台能点、端上写不了”的按钮。

**为什么不能整页照搬**
- 原生 `pages-trade/secondhand-order/index.vue` **239213 字节**，`view = 'tabs' | 'listing'`，
  四个 tab `DISCOVER / BUYER / SELLER / MINE`；订单卡上挂着一整套写表单与状态迁移。
- 服务端 `V2SecondhandOrderController`（`/api/v2/secondhand/orders`）只有 `GET`、
  `GET /{id}`、`GET /{id}/timeline` 三条读端点；其余 `POST /pay`、`/ship`、`/confirm`、
  `/return-goods`、`/cancel`、`/refund`、`/refund/approve|reject|withdraw`、`/complete`、
  `/arbitration`、`/arbitration/{caseId}/evidence` 全部是写端点。
- 契约 `state` 是五轴派生值（`CREATED/AWAITING_PAYMENT/PAID/SHIPPED/CONFIRMED/REFUND_REQUESTED/
  REFUNDED/COMPLETED/CLOSED`，**无 CANCELLED 位**）；低代码重做一套只会产生第二个真相。
- 因此只登记 `GET /api/v2/secondhand/orders`，**不登记** `GET /{id}` 与 `/{id}/timeline`：
  详情/时间线是原生交易页的上下文，低代码列表不复制。

**同源展示词表**
- 新增 `apps/mini-program/src/v2/shared/secondhand-order.ts`：
  `SECONDHAND_ORDER_STATE_KEYS`（9）、`SECONDHAND_DELIVERY_KEYS`（4）、
  `SECONDHAND_ARBITRATION_KEYS`（3，`OPEN/RESOLVED/REJECTED`）、
  `secondhandLabelOf(table, code, t)`；未知码返回空串，由调用方决定展示。
- 原生页原先保留页内 `STATE_LABELS` / `DELIVERY_MODE_LABELS` 两份 `Record`；0.30 已把交易状态/商品状态/
  交付方式三组词表切到同一共享模块（原生页只保留成色 `CONDITION_LABELS`，它不在订单契约内）。
  低代码卡片与原生页现在共用 `SECONDHAND_ORDER_STATE_KEYS` / `SECONDHAND_LISTING_STATE_KEYS` /
  `SECONDHAND_DELIVERY_KEYS`，未知码仍由调用方决定展示。

**新组件 `secondhand-order-card`（组件 57 → 58，data 15 → 16）**
- `LowcodeSecondhandOrder.vue`：区标题 → 订单卡（9 值状态胶囊 / 买卖双方 handle / 商品标题 /
  金额 + `#订单号` / 退款额 / 交付方式与运单号 / 自取地点 / 买家留言或发货留言 / 关联跑腿单号 /
  仲裁态 / 担保放款 / 创建-付款-发货-完成时间线）→ 空态 → “查看并处理”。
- **恰好 32 个字段（契约上限，已用满）**：12 个显隐开关 + 16 个样式 + `items/title/emptyText/openLabel`；
  为控字段数主动砍掉 `subjectColor`，商品标题颜色固定走主题。
- 金额只按最小单位 ÷ 100：非数字返回空，**不补 `¥0.00`**；时间解析失败原样返回，
  不显示 `Invalid Date`；未知状态码原样保留（不映射成“已完成”）。
- `remark` / `shipNote` 不带前缀直出：`mini.tpl.remark` / `mini.tpl.shipping-note` /
  `mini.tpl.arbitration` 三个键不存在，`t()` 缺键会返回 key 本身，故刻意规避前缀。
- 只依赖 `vue` + `useMiniI18n` + `shared/secondhand-order`，**无 Taro 静态 import**；
  根节点 `@tap.stop`，模板节点又绑 `tap → open-order-native`，不阻断会一次点击产生两个 action。
- 分发器两层都登记：`node-view.ts` 的 `IMPLEMENTED_COMPONENT_TYPES` + `LowcodeNode.vue` 的
  `<lowcode-secondhand-order>` 分支；只加一层会返回 `not-implemented`。

**数据源 `ds-secondhand-orders`（26 → 27）**
- `get /api/v2/secondhand/orders`，`scope: tenant`、`pagination: cursor`、`cacheSeconds: 15`、
  `desensitization: masked`、`failureState: empty`。
- 字段按 `SecondhandOrderView` 投影 **32 项**：含 9 值 `state` 说明、`refundAmountMinor`、
  `escrowReleased`、`arbitrationState`、`deliveryMode`、`trackingNo`、`remark`、`shipNote`、
  `pickupAddress`、`feeBreakdown.itemAmountMinor` / `buyerTotalMinor` / `sellerNetMinor`、
  `buyer.handle` / `seller.handle`（契约允许缺席）、`errand.orderNo`。
- 上下文参数只放 `role`（`^(BUYER|SELLER)$`、可空，缺省服务端按 `BUYER`）与 `state`
  （9 值白名单、可空）；两键都从路由参数进入，不从表单取。
- Java `LowcodeSchemaPrecheck.DATA_FIELDS` 同步登记同一组字段。

**整页模板 `secondhand-order-v1`（整页 28 → 29、模板合计 40 → 41）**
- 三区四节点：页头（返回）→ `row` 装“我买的 / 我卖的”两个小号 secondary 按钮 →
  `secondhand-order-card`（绑 `ds-secondhand-orders.items`）+ `load-more`。
- 四个动作：`page-back`；`switch-buyer` / `switch-seller` 走
  `navigate internal-page → secondhand-order-lowcode` 并带 `role = BUYER / SELLER` 字面值；
  `open-order-native` 走 `mini-program-route → /v2/pages-trade/secondhand-order/index`，
  参数 `{ type: 'item', value: 'id' }`。**没有任何 `native-business-action`**。
- 路由 `secondhand-order-lowcode`（H5 `/secondhand-order-lowcode`、小程序
  `/v2/pages/lowcode/index`、`allowedParams: ['pageKey','role','state']`、需登录），
  并补进 `H5_LOWCODE_ALIASES`（28 → 29）。
- **原生 `secondhand-order` 的 `allowedParams` 从 `['listingId','mode']` 改为
  `['listingId','mode','id']`**：原生页支持 `?listingId=`（商品视图）与 `?id=`（订单详情兜底），
  低代码卡片点开的是订单详情；不放行 `id` 会被 `NAV_PARAM_NOT_ALLOWED` 拒掉（后台配了、端上进不去）。
- 四语言：`lcTxt` 新增 5 键（页面标题/空态/查看并处理/我买的/我卖的）× 4，
  `lcTpl.secondhandOrder.title` × 4（单段驼峰，满足契约正则）；
  `mini.secondhandOrder` 子树新增 `ordersEmpty` / `openDetail` / `arbitrationOpen` /
  `arbitrationResolved` / `arbitrationRejected` × 4。`lcTxt` 193 → **198**、`lcTpl` 28 → **29**。

**实测（本轮全部真跑）**
- 契约 9 spec **160 passed**（组件 27 / 模板 **34** / 路由 14 / 数据源 9 /
  `page-schema-v3` 52 / `templates-valid` 2 / 动作 15 / 设置操作 4 / 契约一致性 3）。
- 小程序 `src/v2/lowcode` **38 文件 / 454 passed**（新增二手组件 4 + 分发器 1；
  `LowcodeNode.spec.ts` 87 → **88**）；`src/v2/i18n` **63 passed**。
- Java `LowcodeSchemaPrecheckTest` **33 passed / BUILD SUCCESS**；已用 `javap` 确认编译产物含
  `secondhand-order-card`、`secondhand-order-lowcode`、`ds-secondhand-orders`，不是跑旧类。
- 管理端 `page-editor-v3` 77 + `page-release` 20 = **97 passed**（组件面板全量 57 → 58）。
- `check-registry-labels` 通过 **279 键 × 4 语言**（分母 58/27/41 已同步，
  新增组件/数据源/模板的名称与描述已补四语言，zh-CN 与注册表中文逐字相同）。
- `check-docs-index` 通过（**139 份 .md**）；`check-ui-tokens` 通过（**109 个样式文件**，
  本页新增组件计 1）。
- 类型检查：`packages/api-contract` `tsc --noEmit` 通过、`apps/mini-program` `vue-tsc --noEmit` 通过，
  `pnpm turbo type-check --filter=!@feige/api-contract` **8/8 successful（43.492s）**。
- `check-contract-sync` 仍红 **2 项**：`V2AdminSecondhandSettingsController` 的
  `GET/PUT /api/v2/admin/secondhand/risk-reserve` 未在契约声明。该文件在工作区有 **+102 行在途改动**
  （`git diff --stat` 实测），属并行开发中的二手定价能力，本轮不代改、不冒充通过。

**仍未做（不冒充）**
- 二手交易写动作（支付/发货/确认/退款/退货/放款/仲裁/举证）没有低代码白名单动作；
  要做必须走与 `settings-save` 同构的 operationKey，不做可自填 `method/path` 的通用代理。
- 原生 `secondhand-order` 入口未切到 `secondhand-order-lowcode`；模板未在真实发布环境发布，
  真机/H5 取词与样式未验收。词表已不是缺口：0.30 已把原生页的状态/交付词表切到
  `shared/secondhand-order.ts`（成色仍页内）。
- “我买的 / 我卖的”当前通过 `navigate internal-page` 重进同页（会重建页面栈），
  未改成端上不重建的切换——这是本轮自主决策，未与产品确认。

### 0.30 骑手入驻：资格/档案/收益只读进低代码，材料/考试/改档案回原生（2026-11-11，第 30 套模板）

**结论**：骑手入驻是最后一套只有顶部壳、没有整页模板的页面，本轮补成**只读整页**。
低代码展示三个真实 GET 端点的事实：资格评估（可接单/待审核/驳回原因/材料清单/评估时刻）、
我的骑手档案（状态/服务区域/在线接单/已完成/更新时间）、今日·近 7 天·近 30 天收益。
材料上传、规则培训考试、条款勾选、档案保存四条写链路全部留在原生页——低代码面板上**没有任何**
写按钮，避免“后台能配、端上点了没反应”的假能力。

**为什么不能整页照搬**
- 原生 `pages-trade/rider-onboarding/index.vue` **48181 字节**，业务芯四块：资格状态卡、收益看板、
  我的骑手档案、编辑档案（服务区域输入 + 4 个交通工具单选 + 在线接单开关 + 保存）；
  未入驻/驳回时整页切换为“材料上传（4 类文档 + `uploadMediaFile`）→ 规则培训考试（读本→考试→
  `POST /me/training-pass`）→ 条款勾选 → `PUT /me/eligibility`”，另带协议正文弹层。
- 服务端 `V2RiderProfileController`（`/api/v2/errand/riders`）共六端点：`GET /me`、`PUT /me`、
  `GET /me/eligibility`、`PUT /me/eligibility`、`GET /me/earnings`、`POST /me/training-pass`；
  三条写端点都不在低代码动作白名单里（`native-actions.ts` 8 条中没有骑手入驻动作）。
- 控制器类注释明确：`completedCount` / `positiveRateBps` / `requiredDocuments` **省略不答**（无事实源），
  `denialCodes` 是 `ErrorCode` 枚举，`eligible=true` 时整个 `reasons` 键缺席。
  组件与数据源必须容忍这些字段缺席，不能把“没答”补成 `0` / “未通过”。
- 判定沿用 0.28/0.29 口径：**三条读端点进低代码，三条写端点回原生**；
  不搬入驻状态机，不做可自填 `method/path` 的通用代理。

**同源展示词表**
- 新增 `apps/mini-program/src/v2/shared/rider-onboarding.ts`：
  `RIDER_STATE_KEYS`（5，全部复用既有键：`documents-not-submitted` / `pendingReview` /
  `accepting-orders` / `disabled` / `rejected`）、`RIDER_VEHICLE_KEYS`（4）、
  `RIDER_DOCUMENT_KEYS`（4：`STUDENT_CARD` / `ID_CARD` / `HEALTH_CODE` / `VEHICLE_LICENSE`）、
  `riderLabelOf(table, code, t)`；未知码返回空串。
- 原生页已消费同一模块：`RIDER_STATE_LABELS` / `VEHICLE_LABELS` 两份 `Record` 已删除，
  模板改走 `riderStateLabel()` / `riderVehicleLabel()`，材料与车辆选项的 label 也由
  `riderDocumentLabel()` / `riderVehicleLabel()` 生成。页内只保留值域数组（用于 TS 收窄），
  不再保留文案副本。

**跨页词表收口（同一轮）**
- 三套“只读模板 + 原生写页”的展示词表现在各自只有一份：
  骑手入驻 `shared/rider-onboarding.ts`（状态 5 / 车辆 4 / 材料 4）、
  二手订单 `shared/secondhand-order.ts`（订单状态 9 / 商品状态 7 / 交付方式 4）、
  跑腿订单 `shared/errand-order.ts`（状态 11 / 服务 5 / 物品 9 / 来源 1）。
- 原生 `rider-onboarding` / `secondhand-order` / `errand-order` 三页删除页内状态、车辆、服务、
  物品、来源、交付方式等重复 `Record`，改为调用共享 `*LabelOf()`；模板取词路径不变，
  可见文案零改动。
- 仍留在页内的只有非契约枚举或纯 UI 词：二手成色 `CONDITION_LABELS`、跑腿证据阶段/证据状态
  `EVIDENCE_*_LABELS`、退款原因/理赔类型等；它们不是本次低代码卡片的字段来源。

**新组件 `rider-onboarding-card`（组件 58 → 59，data 16 → 17）**
- `LowcodeRiderOnboarding.vue`：区标题 → 资格区（状态胶囊 / 驳回原因与提示 / 多条资格原因 /
  需提交材料 / 已提交材料 / 评估时间）→ 档案区（状态 / 服务区域 / 在线状态 / 已完成单数 / 更新时间）→
  收益区（今日 / 近 7 天 / 近 30 天，桶内 `completedCount` + `incomeMinor`）→ 空态 → “去入驻页处理”。
- **恰好 32 个字段（契约上限，已用满）**：14 个数据字段（`state/online/serviceAreas/completedCount/
  updatedAt/eligible/reasons/requiredDocuments/submittedDocuments/deniedReason/evaluatedAt/today/week/month`）
  + 3 个文案（`title/emptyText/openLabel`）+ 6 个显隐 + 9 个样式；无 `items`、无分页。
- 三段数据全缺席时只显示空态，**不摆“资格未通过 + 0 单”的假卡**；`online`/`eligible` 用 `null`
  表示“字段未下发”，不折叠成 `false`；`completedCount` 非数字不显示“0 单”；
  金额只按最小单位 ÷ 100，非数字返回空、不补 `¥0.00`；时间解析失败原样返回，不显示 `Invalid Date`。
- 材料码走词表（`STUDENT_CARD → 学生证` 等），未知码原样保留；收益三桶按 object 整块绑定，
  不做金额二次折算（契约已是 `incomeMinor` + `currency`）。
- 只依赖 `vue` + `useMiniI18n` + `shared/rider-onboarding`，**无 Taro 静态 import**；
  根节点 `@tap.stop`，卡片自身只抛一个 `{ actionId, event:'tap', item }`，避免双 action。
- 分发器两层都登记：`node-view.ts` 的 `IMPLEMENTED_COMPONENT_TYPES` + `LowcodeNode.vue` 的
  `<lowcode-rider-onboarding>` 分支与 import；`bool`/`object` 两个可选取值 helper 保证缺席不被猜成 false。

**数据源（27 → 30）**
- `ds-rider-profile`：`GET /api/v2/errand/riders/me`，`pagination: 'none'`、`cacheSeconds: 15`、
  `desensitization: 'masked'`、**`failureState: 'empty'`**——404 等于“还没有档案行”，不是错误；
  字段 8 项（`userId/state/online/serviceAreas/vehicleType/completedCount/positiveRateBps/updatedAt`）。
- `ds-rider-eligibility`：`GET .../me/eligibility`，`pagination: 'none'`、`failureState: 'error'`；
  字段 9 项（`eligible/denialCodes/reasons/requiredDocuments/submittedDocuments/
  acceptedTermsVersion/riderTermsVersion/deniedReason/evaluatedAt`）。
- `ds-rider-earnings`：`GET .../me/earnings`，`pagination: 'none'`、`failureState: 'empty'`；
  字段 4 项（`today/week/month/lifetime`，桶内 `completedCount/incomeMinor/currency`）。
- Java `LowcodeSchemaPrecheck.DATA_FIELDS` 同步登记同一组字段；三条数据源插在
  `ds-secondhand-orders` 与 `ds-profile-privacy` 之间。

**整页模板 `rider-onboarding-v1`（整页 29 → 30、模板合计 41 → 42）**
- 两区两节点：页头（返回）→ `rider-onboarding-card`（绑三条数据源，全部指向同一节点）。
- 三个 dataBinding：profile 5 项 / eligibility 6 项 / earnings 3 项；
  同一 `targetNodeId` 允许多条 binding（`wallet-v1` / `settings-v1` 已这么用）。
- 两个动作：`page-back`；`open-onboarding-native` 走
  `mini-program-route → /v2/pages-trade/rider-onboarding/index`。**没有任何 `native-business-action`**。
- 路由 `rider-onboarding-lowcode`（H5 `/rider-onboarding-lowcode`、小程序
  `/v2/pages/lowcode/index`、`allowedParams: ['pageKey']`、需登录），H5 别名 29 → 30。
  **不新增原生 `rider-onboarding` pageKey**：原生页只由 `rider-onboarding-shell` 和
  `mini-program-route` 动作引用，低代码入口独立成 key，避免把壳与整页混成同一个路由。
- 四语言：`lcTxt` 新增 3 键（页面标题/空态/去入驻页处理）× 4，`lcTpl.riderOnboarding.title` × 4
  （单段驼峰，满足正则）；`mini.riderOnboarding` 子树新增 `noProfile` / `openEntry` × 4。
  `lcTxt` 198 → **201**、`lcTpl` 29 → **30**。
- Admin 编辑器四语言补 6 个标签：组件 1、数据源 3、模板名称 1、模板描述 1；
  `check-registry-labels` 分母 59 / 30 / 42，派生键 279 → **285 键 × 4**。

**实测（本轮全部真跑）**
- 契约 9 spec **163 passed**（组件 **28** / 模板 **35** / 路由 14 / 数据源 **10** /
  `page-schema-v3` 52 / `templates-valid` 2 / 动作 15 / 设置操作 4 / 契约一致性 3）。
- 小程序 `src/v2/lowcode` **39 文件 / 460 passed**（新增骑手组件 5 + 分发器 1；
  `LowcodeNode.spec.ts` 88 → **89**）；`src/v2/i18n` **63 passed**；
  新增 `shared/vocabulary-consistency.spec.ts` **5 passed**（三套共享词表的每个键在四语言
  `mini.json` 中真实存在，未知码行为按各自契约断言）；三条路径合跑 **40 文件 / 465 passed**。
- Java `LowcodeSchemaPrecheckTest` **33 passed / BUILD SUCCESS**（7.016s）。
- 管理端 `page-editor-v3` 77 + `page-release` 20 = **97 passed**（组件面板全量 58 → 59）。
- `check-registry-labels` 通过 **285 键 × 4 语言**；`check-docs-index` 通过（**139 份 .md**）；
  `check-ui-tokens` 通过（**110 个样式文件**，新增 `LowcodeRiderOnboarding.vue` 计 1）。
- 类型检查：`packages/api-contract` `tsc --noEmit` 通过；`apps/mini-program` `vue-tsc --noEmit` 通过；
  `pnpm turbo type-check --filter=!@feige/api-contract` **8/8 successful（冷跑 39.059s；
  词表收口后复跑 22.905s，5/8 命中缓存，含 `taro build --type weapp` 编译成功）**。
- `check-contract-sync` **通过**（493 个操作 / 406 条路径，A 侧无断链、B2 无处理器 0 条）：
  0.29 记录的 `risk-reserve` 两处红项已由并行开发的契约声明补齐，本轮实测转绿，不再按“已知红”记账。
- `check-translation-placeholders` 仍红 **7 处**：`zh-TW/admin` 的 `accessPolicy` 4 处、
  `zh-TW/mini` 的 `riderInvites` 2 处、`ja-JP/mini` 的 `riderInvites.emptyHint` 1 处；
  全部是既有/并行文案残留，与本轮新增键无关，未代改。
- `check-modules` 通过（四语言模块 key 一致，仅 `ja-JP` 各模块缺 `@review` 标记）；
  `check-source-keys` 仍红 **100 处**，全部是 `admin.v2.secondhandSettings.*` 与
  `v2/views/secondhand/settings.vue` 的并行改动未落库，不属本轮模板文案。

**仍未做（不冒充）**
- 骑手入驻写动作（材料提交、培训考试、条款接受、档案保存）没有低代码白名单动作；
  要做必须走与 `settings-save` 同构的 operationKey，不做可自填 `method/path` 的通用代理。
- 原生入口未切到 `rider-onboarding-lowcode`；模板未在真实发布环境发布，真机/H5 取词与样式未验收。
- 控制器省略不答的 `completedCount` / `positiveRateBps` / `requiredDocuments` 在低代码侧
  按“缺席不展示”处理；若后续补事实源，需要同步数据源字段与组件展示（当前不造假值）。

### 0.31 路由参数契约校准：白名单必须等于宿主页真实读参（2026-11-11）

**起因**
0.30 收口时记下"壳路由 `allowedParams` 与原生页实际消费不一致"的欠账。逐页核对后确认不是一处：
`allowedParams` 是发布校验的硬白名单，多放一个键是**声明了但端上无效果**，少放一个键是
**动作校验期直接用 `NAV_PARAM_NOT_ALLOWED` 拒掉整次跳转**——两种都不会在编译或发布时报警。

**逐条校准（原生 key 与壳 key 同步）**

| 路由 / pageKey | 旧白名单 | 新白名单 | 宿主页真实行为 |
|---|---|---|---|
| `auth` | `[]` | `invite` | 登录页读 `?invite=` 落 pending 再兑换（二维码/分享卡片） |
| `publish` / `publish-shell` | `[]` | `threadRootId, replyTo, replyToHandle, replyToExcerpt, kind` | 楼中楼根、回复预填、`PARTY/POST` 类型预选 |
| `chat` / `chat-shell` | `targetUserId` | `id, targetUserId, listingId, listingTitle` | 已有会话 `?id=`、新建会话 `?targetUserId=`、二手商品上下文 |
| `content-detail` / `content-detail-shell` | `articleId` | `id` | 原生详情页只读 `?id=`；`articleId` 从未被读取 |
| `topic-feed` | `topicId, page` | `id, name` | 话题页读 `?id=` 与 `?name=`（分享标题） |
| `listing-publish` | `[]` | `listingId` | 编辑已有商品进入编辑态 |
| `errand-publish-native` | `[]` | `sourceOrderId, listingId, pickupPoint, deliverToPoint, itemType, itemDescription, itemValueYuanText, tipYuanText` | 来源订单/商品 ID + 表单预填六键；0.32 用 `prefill(key)` 读取器补齐后 8 键全量 |
| `address-book` | `mode` | `[]` | 页面从不读 `mode`，属假能力，删除 |
| `user-profile` / `user-profile-shell` | `userId, from` | `userId` | `from` 从未被读取，删除 |
| `secondhand-order` | `listingId, mode, id` | `listingId, id, tab` | `mode` 未读；列表轴真实读 `?tab=BUYER\|SELLER\|DISCOVER\|MINE` |
| `secondhand-order-shell` | `listingId, mode` | `listingId, id, tab` | 与宿主页对齐 |
| `errand-order` / `errand-order-shell` | `orderNo`（壳） | `id, role` | 详情 `?id=`、列表角色 `?role=`；`orderNo` 从未被消费 |
| `feedback-shell` | `[]` | `category, body` | 帮助中心“就这个问题提问”的预填（原生 key 早已放行，壳漏了） |

**两处端上补齐，不是只改声明**
- `pages-trade/search/index.vue`：`allowedParams: ['scope']` 此前页面根本没读，属于典型“配了没用”。
  现在 `onMounted` 读 `Taro.useRouter().params.scope`，只接受 `goods / user / errand`，
  非法值保持默认 `content`（不猜、不折叠）。原生 `search` 与 `search-shell` 的 `scope` 从此真实生效。
- `templates.ts` 的搜索整页模板 `go-goods` 动作删掉 `mode: 'detail'` 字面参数：
  二手页从未读取它，保留只会让模板看起来“传了视图模式”，实际没有任何效果。

**新增源码级契约测试 `apps/mini-program/src/v2/lowcode/native-route-param-contract.spec.ts`**
- 自动遍历 `LOWCODE_PAGE_ROUTES` 中所有非低代码宿主路由，按 `miniProgram` 路径定位宿主 `.vue`；
- 同一路径的所有登记（原生 key + `*-shell`）必须共用同一份白名单；
- **双向相等**：白名单每个键源码必须真的读过；源码读过的每个键白名单必须放行；
- 读取器识别四类主干写法：`const params = ...router?.params`、`function routeParams()`、
  箭头 `routerParams`、`const router = useRouter()`（0.32 再补 `params['key']`、解构、
  `prefill(key)` 助手三类），并含一条“读取器自检”用例防止正则退化后空跑。
- 首跑即揪出契约表之外的 `auth.invite`、`errand-publish-native.sourceOrderId/listingId`、
  `campus.activityId`（`useRouter()` 实例写法）与 `secondhand` 二次绑定变量；
  这些不是测试噪音，是同一类真实漏登记。

**实测（本轮全部真跑）**
- 契约 9 spec **163 passed / 9 files**（路由 14、模板 35 保持原用例数，断言随白名单更新）。
- 小程序 `src/v2/lowcode` + `i18n` + 共享词表合跑 **41 文件 / 468 passed**
  （新增路由契约 3；`LowcodeNode` 89、骑手组件 5、词表一致性 5 不变）。
- `apps/mini-program` `vue-tsc --noEmit` 通过；`packages/api-contract` `tsc --noEmit` 通过；
  `pnpm turbo type-check --filter=!@feige/api-contract` **8/8 successful，16.003s**
  （6/8 命中缓存，含 `taro build --type weapp` 编译成功）。
- `check-docs-index` 通过（139 份）；`check-contract-sync` 通过（493 操作 / 406 路径，
  A 侧无断链、未登记差异 0，B2 无处理器 0 条）。
- 计数：路由 **65**（0.31 当时误记为 59，0.32 已按实测纠正）、整页模板 **30** + 壳 **12**、组件 **59**、数据源 **30**、`lcTxt` **201**、`lcTpl` **30**（0.35 后为 42）。

**仍未做（不冒充）**
- 本测试只能证明“注册表与源码读参一致”，不能证明真实跳转后的参数值正确；真机仍需逐入口点一遍。
- `address-book` 若未来要支持选择模式，必须先在页面实现 `mode` 语义，再回到白名单登记；
  当前删除白名单是纠正假能力，不是取消该功能需求。

### 0.32 路由白名单三处真相合一：TS 注册表 / Java 发布预检 / 原生动作（2026-11-12）

**起因**
0.31 只校对了 `packages/api-contract/src/lowcode/route-registry.ts` 与宿主页源码，继续追
“发布时到底谁说了算”后发现白名单实际有**三份独立硬编码**：

1. TS `route-registry.ts`：编辑器下拉、动作执行器、`NAV_PARAM_NOT_ALLOWED` 校验；
2. Java `LowcodeSchemaPrecheck.PAGE_ROUTES`：`PagePublisher` 发布前最后一次服务端预检；
3. `native-actions.ts` 的 `allowedParams` + Java `NATIVE_ACTIONS`：原生业务动作的第二套参数白名单。

三份表任意一份漂移，都不会在编译期报错，只会在某个入口“发布被拒”或“配了没效果”。

**本轮发现的五处真问题**
1. **跑腿预填六键被读取器漏掉**：`errand-publish/index.vue` 用 `prefill('pickupPoint')` 这种
   “键名作为参数传入、函数体内 `params[key]`”的写法取 6 个字段，0.31 的正则只认 `params.foo`，
   于是 `errand-publish-native` 白名单只登记了 `sourceOrderId, listingId`，真实读参是 8 个。
2. **二手原生动作还在放行 `mode`**：`trade:secondhand:order-create` 白名单为 `listingId, mode`，
   而二手订单页 0.31 已确认从不读 `mode`——动作能配、端上无效果。
3. **Java `PAGE_ROUTES` 只有 30 条，是旧版第二真相**：相对 TS 注册表缺 **35 条登记**
   （21 个 `*-lowcode`、`errand-publish-native`、13 个壳），且已登记的 30 条里有 **11 条参数还是旧值**
   （`auth` / `publish` / `chat` / `secondhand-order` / `listing-publish` / `address-book` /
   `topic-feed` / `content-detail` / `user-profile` / `errand-order` / `feedback`）。
   对应整页模板发布时会被服务端直接判“pageKey 未注册 / 参数不允许”。
4. **Java `routeTextMatches` 把“注册表无 h5”判成失败**：`value == null` 时无条件返回 `false`，
   导致聊天页（无 H5）与所有只声明小程序路由的壳，发布时必报 `pageMeta.route.h5 未注册`。
5. **5 套早期壳声明了不存在的 H5 地址**：`content-detail-shell / dm-list-shell / chat-shell /
   search-shell / user-profile-shell` 的 schema 带 `h5: '/xxx-shell'`，但 `H5_LOWCODE_ALIASES`
   与真实 H5 路由都没有这些路径——属于“写了一个导航不到的路由”。

**修复**
- 读取器新增三类识别：`params['literal']`、`const { a, b: c } = params` 解构、
  以及“以参数名为键的提取助手”（`prefill('pickupPoint')` → 助手体内 `params[key]`）。
  自检样例同步加入这三类，防止正则退化后空跑。
- `errand-publish-native` 白名单补齐至 8 键；`trade:secondhand:order-create` 删除 `mode`。
- Java `PAGE_ROUTES` **从 TS 注册表直接导出并整块重写**，不再手抄：65 条 pageKey 的
  h5 / miniProgram / allowedParams 与 TS 逐字一致；块首注释写明“改一边必须同轮改另一边”。
- Java `NATIVE_ACTIONS` 同步删除 `secondhand` 的 `mode`。
- Java `routeTextMatches` 改为“注册表无该端路由时，schema 也不得声明；两边都缺席才算一致”，
  并补两条用例：聊天页无 h5 必须通过、壳伪造 h5 必须拒绝。
- 5 套早期壳模板去掉 `h5` 与 `h5` target，统一为 `target: ['mini-program']`、
  `supportedTargets: ['mini-program']`：壳只嵌在原生页里，不冒充独立 H5 页面。
- 新增 `packages/api-contract/tests/route-registry-java-parity.spec.ts`：直接从 Java 源码解析
  `Map.entry(... new PageRoute(...))`，按 key / h5 / miniProgram / allowedParams 四项与 TS
  双向比较；任何一边多、少、改值都判红。Java 表解析结果必须 > 60 条，防止正则失效后空跑。

**实测（本轮全部真跑）**
- 契约 **10 spec / 164 passed**（新增 Java 对账 1；路由 14、模板 35、schema 52 等原用例数不变）。
- 小程序 `src/v2/lowcode` + `i18n` + 共享词表 **41 文件 / 469 passed**
  （路由参数契约 3 → 4，新增“原生动作白名单也必须被目标页真实读取”）。
- Java `LowcodeSchemaPrecheckTest` **33 passed / 0 failed**（含新增的 null 语义正反两例）。
- `pnpm turbo type-check --filter=!@feige/api-contract` **8/8，17.286s**；
  Taro `Compiled successfully in 2.61s`（`common.js 1.2 MiB` 体积告警为既有）。
- `check-docs-index` 通过（139 份 .md）；`check-contract-sync` 通过（493 操作 / 406 路径，
  B2 无处理器 0、E 漂移 0/0）；本轮触碰文件 `git diff --check` 干净
  （全仓仍有若干既有无关文件的空白告警，未代改）。
- `check-ui-tokens` 通过（110 个样式文件）；`check-registry-labels` 通过（285 键 × 4 语言）；
  `check-modules` key 一致（仅 `ja-JP` 各模块缺 `@review` 的既有警告，不算失败）。
- 计数纠正：`LOWCODE_PAGE_ROUTES` 实际 **65 条**（此前报告多处写 59，是 0.30 前的旧数）；
  整页模板 **30** + 壳 **12**、H5 别名 **30**、组件 **59**、数据源 **30**、动作 **11 类**、
  原生动作 **8**、`lcTxt` **201**、`lcTpl` **30** 均未变（0.35 后 `lcTpl` 为 42）。

**仍未做（不冒充）**
- 对账测试证明三份表“字面一致”，不证明每个路由在真实发布环境可达；真机逐入口点验仍需做。
- `trade:errand:order-create` 的动作参数在 0.32 时仍未放行 `sourceOrderId/listingId`；
  0.33 已把这两键补进 TS/Java 两侧（原生页与路由本来就真实读取），并加了对账测试。

### 0.33 原生动作表也做双向对账，并补齐“二手订单→跑腿发单”来源两键（2026-11-12）

**起因**
0.32 只把**页面路由表**的 TS/Java 两份真相钉住了，原生动作表仍是两张人工维护的独立表：
TS `native-actions.ts` 决定编辑器能配什么，Java `LowcodeSchemaPrecheck.NATIVE_ACTIONS`
决定发布时服务端放不放行。两边没有任何对账测试，漂移同样静默。

**发现**
- `trade:errand:order-create` 在 TS/Java 两侧都只放行 6 个表单键
  （`pickupPoint / deliverToPoint / itemType / itemDescription / itemValueYuanText / tipYuanText`），
  但目标原生页 `errand-publish/index.vue` 0.32 已确认真实读 8 键，页面路由也已放行
  `sourceOrderId / listingId`。结果是“二手订单 → 跑腿代取”这条真实入口在动作层被拒，
  端上页面明明支持、动作白名单却不给配。
- 两张原生动作表没有任何一致性门禁；任一侧新增/删除参数都不会被测试发现。

**修复**
- TS `native-actions.ts` 与 Java `NATIVE_ACTIONS` 同轮把 `trade:errand:order-create` 补齐为 8 键，
  与目标页真实读参、页面路由白名单三者一致。
- 新增 `packages/api-contract/tests/native-actions-java-parity.spec.ts`：从 Java 源码解析
  `NATIVE_ACTIONS`，按 key + allowedParams 与 TS 双向比较；解析条数下限 8，防正则失效空跑。
- Java 单测新增 `native-business-action` 用例：`sourceOrderId/listingId` 经 `route` 取值必须通过；
  把 `sourceOrderId` 换成租户字段 `schoolId` 必须 `VALIDATION_FAILED`。

**实测（本轮全部真跑）**
- 契约 **11 spec / 165 passed**（新增原生动作对账 1）。
- 小程序原生路由参数契约 **4/4 passed**（新增两键都在目标页真实读参范围内）。
- Java `LowcodeSchemaPrecheckTest` **34 passed / 0 failed**（新增 1 例）。
- `pnpm turbo type-check --filter=!@feige/api-contract` **8/8，17.433s**（TS 改动后复跑）。
- `check-docs-index` 139 份通过；`check-contract-sync` 493 操作 / 406 路径通过
  （本轮只改低代码白名单，不触碰 OpenAPI）。
- 计数未变：路由 **65**、整页模板 **30** + 壳 **12**、组件 **59**、数据源 **30**、原生动作 **8**。

**边界（不冒充）**
- 目前没有内置模板直接使用这两个来源键：`errand-publish-v1` 仍是通用表单。
  后台现在可以为“从二手订单发起代取”配置 `sourceOrderId/listingId`，端上页面真实消费，
  不是“配了没效果”；但没有真机走一遍这条链路，不能宣称已验收。
- 对账测试只能保证两张表字面一致，不能证明参数值在真实订单上下文中正确。

**附带判断（本轮明确不做）**
- 页面级 `fallback.message` 不追加 `messageKey`。实读三处消费点：`page-schema-v3.ts` 只校验长度；
  `pages/lowcode/index.vue` 的 fallback-safe 三态走 `mini.lowcodePage.errorTitle/errorCopy/staleNotice`；
  `LowcodeNode.vue` 渲染的是**组件 manifest** 的 `fallback`，与页面 schema 无关。
  页面级 `fallback.message` 在端上没有消费点，加键就是“后台能配、端上无渲染”的假能力；
  直接删字段又会让已发布草稿在运行时被判非法。故保留为单语发布元数据，不冒充多语言能力。

### 0.34 编辑器预览页头接入 `pageMeta.titleI18nKey`（2026-11-12）

**问题**
30 套整页模板都已声明 `pageMeta.titleI18nKey`，运行时 `pages/lowcode/index.vue` 也已按 key 取词；
但编辑器预览页头只渲染 `schema.pageMeta.title` 中文单语。结果是运营在英文/繁中/日文后台里
打开预览，页头仍是中文——`titleI18nKey` 在预览链路里是死字段，只有发布后的端上才生效。

**修复**
`apps/mini-program/src/v2/pages/editor-preview-v3/index.vue` 新增 `pageTitle` computed：
`titleI18nKey` → `t(key)`；key 缺词时回退单语 `title`；再无则回退 `pageKey`。
12 个壳模板本来就没有 titleI18nKey，继续走单语标题，不伪造翻译。

**测试**
`index.spec.ts` 新增 1 例：`campus-home-v1` 预览页头必须显示「校园首页」；
删除 `titleI18nKey`、把 `title` 改成「单语标题」后，页头必须显示「单语标题」。
既证明 key 生效，也证明无 key 的回退不被破坏。

**实测**
- `editor-preview-v3/index.spec.ts` **15 passed**（新增 1）。
- 小程序全量（含 `editor-preview-v3`）**43 files / 488 passed**。
- `pnpm turbo type-check --filter=!@feige/api-contract` **8/8 passed，17.197s**。

### 0.35 12 个壳模板的页面标题接入四语言（2026-11-12）

**问题**
0.34 让预览页头开始消费 `pageMeta.titleI18nKey`，但 12 个壳模板（5 个早期壳 + 7 个顶部运营位壳）
的 `pageMeta.title` 仍是中文单语，没有 key。运营在英文/繁中/日文后台打开壳预览，页头仍显示
「帖子详情运营位」「钱包·顶部提示位」这类中文标签。

**修复**
- `templates.ts`：5 个早期壳逐条补 `titleI18nKey`；`topNoticeShellSchema` 的 opts 增加
  `titleI18nKey` 必填项，7 个顶部壳调用点逐条传入。
- 四语言 `mini.json` 的 `lcTpl` 各补 12 个单段驼峰键（`contentDetailShell` / `dmListShell` /
  `chatShell` / `searchShell` / `userProfileShell` / `walletShell` / `inviteShell` /
  `feedbackShell` / `helpShell` / `errandOrderShell` / `secondhandOrderShell` /
  `riderOnboardingShell`），`lcTpl` **30 → 42**。
- `templates.spec.ts` 新增 1 例：12 个壳模板的 `titleI18nKey` 必须唯一、符合契约正则，
  且四个语言都能解析到非 key 本身的非空字符串。

**实测**
- 契约模板/校验器 3 spec **90 passed**（`templates.spec.ts` 36、`templates-valid.spec.ts` 2、
  `page-schema-v3.spec.ts` 52）。
- 四语言 `lcTpl` 实测各 **42** 键。

**0.35 复跑**
- 契约 **11 spec / 166 passed**（`templates.spec.ts` 新增 1 例后 36）。
- 小程序全量（含 `editor-preview-v3`）**43 files / 488 passed**。
- `packages/i18n` `check-modules`：四语言 key 一致、无缺失；`check-registry-labels`
  285 键 × 4 语言通过（`ja-JP` 各模块缺 `@review` 为既有警告）。
- `check-docs-index` 139 份通过；`check-contract-sync` 493 操作 / 406 路径通过。
- `check-translation-placeholders` 仍有 **8 处既有红**（zh-TW admin 5、zh-TW mini 2、ja-JP mini 1），
  与 0.35 新增键无关，按既定口径未代改（0.38 已清零）。
- `pnpm turbo type-check --filter=!@feige/api-contract` **8/8 passed，17.405s**。

**边界（不冒充）**
- 壳标题只是运营位标签，不是终端用户看到的页面标题；这次修的是后台预览/标题键的多语言。
- 页面设置里的 `title` 输入框仍显示中文单语字面值（它是 key 缺词时的兜底），
  编辑器不会把 key 的译文反填进输入框；要让输入框也显示本地化，需要另做 UI，未做。

### 0.36 同页多方案归档 SQL 与运行时应用方案读取补单测（2026-11-12）

**问题**
“同页多方案、同一时刻只应用一套”的落地有两条 SQL：发布新方案时
`JooqPageTemplateRepository.archivePublishedSiblings` 把同 `page_key` 下其它 `PUBLISHED` 模板的
线上 release 标 `ROLLED_BACK`、模板标 `ARCHIVED`；运行时
`findAppliedByPageKey` 再从同页里挑唯一一套线上方案。这两段此前都没有单测，只有发布器用假仓储
验证调用顺序；真 SQL 一旦把“按 release id 收回”写成“按 template id 收回”，同页历史 release
会被误伤；运行时筛选一旦漏掉 `state/published_revision`，草稿或已归档方案就会被当成线上页。

**修复**
- `JooqPageTemplateRepositoryTest` 新增 3 例：
  - 有 2 个兄弟方案：断言返回两条 `ArchivedSibling`（templateId / releaseId / revision 全对），
    先 SELECT 再两条 UPDATE；第一条 UPDATE 的 `SET` 只有 `state`、`WHERE` 是 `id in (...)`，
    绑定值含两条 release id 与 `ROLLED_BACK`；第二条 UPDATE 绑定 `ARCHIVED`、`page_key`、
    `exceptTemplateId`，且 `version` 走 `(version + ?)`。
  - 没有兄弟方案：只执行 1 条 SELECT，不产生任何状态写入。
  - 运行时应用方案读取：`findAppliedByPageKey` 的 WHERE 必须包含 `state = PUBLISHED` 与
    `published_revision is not null`，空结果返回 `Optional.empty()`；归档方案不会被当成线上方案。
- `RecordingDatabase.Executed` 补 `setPart()`，让“写入列落在 SET 而不是 WHERE”可按语句断言。

**实测**
- `JooqPageTemplateRepositoryTest` **8 passed**（原 5 + 新增 3）。
- `PagePublisherTest` **19 passed**（发布→归档兄弟→回滚链路复核；0.37 后为 23）。
- `feige-infrastructure` `mvn -DskipTests compile` **BUILD SUCCESS**（历史上记录的 4 条
  `JooqAccountRepository` 编译错误在当前工作区已不再复现）。

**边界（不冒充）**
- 这是 jOOQ `MockConnection` 的语句形状/绑定值断言，不接 MySQL；不验证外键、唯一键真实冲突、
  真实并发下的锁行为与事务回滚。
- 仍没有在真实发布环境发布过一次；本单测只证明“归档 SQL 的形状与绑定值正确”，
  不等于 staging/生产可用。

### 0.37 下线用例补齐：offline 的终态、拒绝分支与“归档可重新发布”口径（2026-11-12）

**问题**
`PagePublisher` 原 19 例覆盖发布、回滚、兄弟归档与运行时读取，但 **`offline` 零覆盖**：
紧急下线是“发布出事故时唯一能立刻止损的按钮”，它是否真的把线上 release 标 `ROLLED_BACK`、
是否真的让运行时 404、事件是否带 `offline=true`，此前只有管理端 UI 测试，没有服务层断言。

同时发现一处口径冲突：`PageModel.Template.archived` 的 javadoc 写“ARCHIVED 是终态、没有再发布
路径”，但 `PagePublisher.markResult` 的注释写“重新发布该方案仍可回到线上”，`repointPublished`
也确实会把 `ARCHIVED` 直接置回 `PUBLISHED`，管理端 `page-release` 的发布按钮对归档行同样可用。
实现与 UI 是“软下线、可重新发布”，只有注释在说“不可逆”。

**修复**
- `PagePublisherTest` 新增 4 例：
  - 下线成功：原 release 标 `ROLLED_BACK`、模板转 `ARCHIVED`、`publishedRuntimePage` 按 404 拒绝、
    投一条 `PAGE_RELEASE_REQUESTED` 且 `offline=true`。
  - 草稿模板下线：`CONTENT_STATE_TRANSITION_DENIED`；已归档模板再次下线：同样拒绝。
  - 模板版本不是期望值：`OPTIMISTIC_LOCK_CONFLICT`。
  - 归档后重新发布历史 revision：模板回到 `PUBLISHED`，运行时重新读到 revision 1——把“可逆”
    这一实际行为锁进测试，而不是只留在注释里。
- 修正 `PageModel.Template.archived` javadoc：`ARCHIVED` = 当前不对外提供，不是不可逆终态；
  发布历史 revision 可回到线上，真正不可逆的是删除模板/修订（模型不提供）。

**实测**
- `PagePublisherTest` **23 passed**（原 19 + 新增 4）。
- `JooqPageTemplateRepositoryTest` **8 passed**（0.36 的归档/运行时读取用例不受影响）。

**边界（不冒充）**
- 仍是假仓储单测，不接 MySQL；不验证真实事务回滚、并发发布竞争与 outbox 实际投递。
- 真实发布环境仍未发布过一次。
- 本段确认的是**当前实现语义**：`ARCHIVED` 可重新发布。若产品要“下线即不可逆”，需要把
  “人工下线”和“兄弟方案让位”拆成两个状态（如 `OFFLINE` / `PARKED`）并配迁移与前端筛选，
  这是另一件事，未做。

### 0.38 翻译占位门禁清零：10 处残留 + `riskReserveTitle` 四语言重复标题（2026-11-12）

**问题**
`check-translation-placeholders` 长期红 8 处：`zh-TW/admin` 的 `accessPolicy` 5 处、
`zh-TW/mini` 的 `riderInvites` 2 处、`ja-JP/mini` 的 `riderInvites.emptyHint` 1 处。
修完第一轮后又暴露 2 处同源残留（`ja-JP/admin` 的 `navConfig.addSlotHint` 夹带「跑腿」、
`zh-TW/admin` 的 `courses.batchKeyHint` 仍写「幂等」）。
同时 `admin.accessPolicy.riskReserveTitle` 在四种语言里都是重复标题：
中文「平台平台风险准备金（历史售后欠款兜底）（售后回冲兜底）」、英文/日文各有一份不一致的
“after-sales back-charge”版本，和同区块的 `riskReserveSaved` / `riskReserveLoadFailed` 口径对不上。

**修复**
- `zh-TW/admin`：13 处 `平台` 统一为 `平臺`；`只影響` → `僅影響`；`幂` → `冪`。
- `zh-TW/mini`：`riderInvites.emptyHint` / `lead` 的 `後台` → `後臺`。
- `ja-JP/mini`：`riderInvites.emptyHint` 的「跑腿ホール」→「配達代行の一覧」。
- `ja-JP/admin`：`navConfig.addSlotHint` 的「跑腿」→「配達代行」。
- 四语言统一 `riskReserveTitle` 为「平台风险准备金（历史售后欠款兜底）」：
  `zh-CN` 去掉重复前缀与第二个括注、`zh-TW` 用「平臺風險準備金（歷史售後欠款兜底）」、
  `en-US` 改 `Platform risk reserve (legacy debt cover)`、
  `ja-JP` 改「プラットフォームリスク準備金（旧欠款の補填）」。
- 全部用一次性脚本按精确字符串替换，替换后 `JSON.parse` 自检、保留 CRLF。

**实测**
- `check-translation-placeholders` **✅ 0 处**（en-US 无 CJK、ja-JP 无整句中文残留、zh-TW 无简体字残留）。
- `check-modules` **✅ 四语言 key 一致**（`ja-JP` 各模块缺 `@review` 仍是既有警告）。
- `check-registry-labels` **✅ 285 键 × 4 语言**。
- `check-v2-migrations` **✅**：工作树 V1..V180 连续、180 份回滚一对一、无游离行、无 BOM；链上 HEAD 为 V1..V152。
- `check-schema-catalog` **✅**：迁移建表 172 张、catalog 登记 171 行、孤儿表 0；租户归属分类无问题。
- 六份被改 JSON 全部解析通过。

**边界（不冒充）**
- 只改文案，不改任何页面布局、组件或发布逻辑；运行时能取到的是更正的译文，不是新能力。
- `check-source-keys` 已 **✅ 3591 个唯一键/前缀 × 4 语言**（0.33–0.38 期间转绿），不存在“删废弃键 / 补 UI”二选一。
- 0.38 当时尚未真实发布；0.39 已补 `settings-lowcode` 的 staging 发布与 runtime 回读，其余模板仍未发。

### 0.39 staging 真实发布：旧镜像退场、样式预检对齐、七个整页宿主（2026-11-12）

**问题**
0.38 交付后第一次用 `settings-v1` 建草稿，staging 的 backend 镜像仍是 2026-11-08 构建的旧产物，
不认当前 `settings-lowcode` 的 pageKey、`titleI18nKey` 与 7 个新组件，预检一次拒绝 30 项，草稿未创建。
用当前工作树重建镜像后，预检又只剩一项：`regions[2].nodes[6].style.marginTop` 未知字段。
根因不是模板写错，而是 `style-spec.ts` 已登记的逐边间距/行高/字距/字体族/四角圆角，
Java `LowcodeSchemaPrecheck.STYLE_FIELDS` 没跟上——编辑器能配、发布口拒收。

**修复**
- 用工作树 `mvn -B -ntp -pl feige-bootstrap -am clean package -DskipTests` 产物
  （`server-v2/feige-bootstrap/target/feige-campus-v2.jar`）重建 `feige-campus-v2-backend:local`；
  旧镜像先打 `feige-campus-v2-backend:pre-lc-20261112` 回滚标签。
- `LowcodeSchemaPrecheck` 的 `STYLE_FIELDS` 与 `style-spec.ts` 全量对齐：补
  `padding/margin` 四向、`lineHeight` / `letterSpacing` / `fontFamily`、四角圆角；
  `fontFamily` / `boxShadow` / `width` / `height` / `left` / `top` 增加受限串校验，
  `overflow` 只收 `visible|hidden`，数值键补齐类型校验。
- 新增 `tests/style-spec-java-parity.spec.ts`：直接读 Java 源文件的 `STYLE_FIELDS`，
  与 `LOWCODE_STYLE_KEYS` 双向逐键对账，防止再出现“TS 能配、Java 拒收”。
- 七个原生页（钱包/邀请/反馈/帮助/跑腿订单/二手订单/骑手入驻）在外层增加
  `<LowcodeShell page-key="*-lowcode">`，内部保留既有 `*-shell` 顶部壳；
  已发布 → 整页低代码接管，未发布/失败 → 原生页原样渲染。
- 同步清掉 0.38 后回流的 2 处繁中残留：`admin.v2.pageEditor.propFieldDescs.rider-onboarding-card`
  的 `requiredDocuments` / `deniedReason`「平台」→「平臺」。

**实测**
- 镜像重建后 backend `healthy`，Flyway 链上 HEAD V1..V152、工作树 V1..V180 不变。
- `POST /api/v2/admin/pages/drafts` **201**：`pageId=01a1cc7b-2da0-7000-af6c-74dcd2ac2b9d`，
  `revision=1`、`version=2`，state DRAFT。
- `POST /api/v2/admin/pages`（PUBLISH，target 1 / expected 2）**202**：
  `releaseId=01a1cc7b-537c-7000-b834-779655d86004`，state PUBLISHED，publishedBy 为 staging 运营账号。
- `GET /api/v2/admin/pages` 由 4 个页面变为 5 个（发布后）；再加一份备选草稿后为 6 条记录。
  `settings-lowcode` 主方案 headRevision=1、publishedRevision=1、PUBLISHED。
- 同页第二套方案：以 `slug=settings-alt-20261112`、同一 `pageKey=settings-lowcode` 再建一份草稿，
  **201**、`pageId=01a1cc80-7003-7000-b1e3-818c54fc35c4`、state DRAFT；直接查库：
  `settings-lowcode` → PUBLISHED / head 1 / published 1 / version 3，
  `settings-alt-20261112` → DRAFT / head 1 / published NULL / version 2。
  runtime 仍返回 `releaseId=01a1cc7b-537c…` / revision 1，证明“多方案并存、同一时刻只应用一套”
  在真实库上成立。
- `GET /api/v2/lowcode/pages/settings-lowcode/runtime` 返回同一 `releaseId`、`revision=1`、
  schema 9572 字符且 `pageKey=settings-lowcode`——线上读取的确实是这次发布的不可变快照。
- `LowcodeSchemaPrecheckTest` 34 → **35 passed**（新增全量样式键通过、逗号字体族拒绝、未知键仍拒绝）。
- `style-spec-java-parity.spec.ts` **1 passed**；`shell-slots.spec.ts` 13 → **20 passed**；
  `apps/mini-program` 的 `vue-tsc --noEmit` **通过**；低代码小程序测试 43 files / **497 passed**；
  契约低代码 8 spec **136 passed**。
- `check-translation-placeholders` 再次 **✅ 0**（含 0.38 后回流的 2 处繁中「平台」）；
  `check-source-keys` **✅ 3591 键/前缀 × 4 语言**；`check-docs-index` **✅ 139 份**。

**边界（不冒充）**
- staging 是单副本 Compose 基线，不等于生产 HA；真机/微信开发者工具未验收，H5 与小程序都未做视觉回归。
- 0.39 当时七个 `*-lowcode` 模板都**没有发布**，七页线上仍是原生页；0.40 已发布帮助与反馈两页，
  其余五页仍保持未发布。
- 七页的写动作（充值/兑换/反馈提交/跑腿履约/二手交易/骑手材料与考试）仍只在原生页执行，
  低代码侧是只读 + 回原生写，不假装已闭环。
- staging 测试账号 `LC Publisher`、`tenant_membership` 提权、两份协议 PUBLISHED 未回收；
  另有 DRAFT 兄弟方案 `settings-alt-20261112` 留在库中（未发布，不参与 runtime）；
  均为本地 staging 验证数据。

### 0.40 整页低代码“回原生写”旁路 + 帮助/反馈正式发布（2026-11-12）

**问题**
0.39 把七个 P2 原生页的外层都包进了 `<LowcodeShell page-key="*-lowcode">`，同时七套整页模板
都是“只读列表 + 回原生写”。这两件事单独看都成立，合在一起却有一个死循环：
反馈页的“提交反馈”、帮助页的“就这个问题提问”都跳 `/v2/pages/feedback/index`；
一旦 `feedback-lowcode` 发布，这个原生路由又会被整页宿主接管，用户从低代码点“提交”
只会回到低代码列表，永远到不了原生提交表单。钱包充值、邀请兑换、跑腿/二手详情同理。
这不是“以后再说”的体验问题，是发布前必须堵住的功能回路。

**修复**
- 新增 `lowcode/native-bypass.ts` 与 `LowcodeShell` 旁路：路由参数 `__lc=native` 时
  只渲染默认插槽，不拉取、不渲染低代码；未带该参数时行为不变。
- 动作执行器只在“当前方案 pageKey 以 `-lowcode` 结尾、且目标是已登记的原生宿主页”时
  追加 `__lc=native`；业务参数仍走原白名单，旁路参数不进入 `allowedParams`，不是权限绕过。
  普通低代码页/顶部壳跳原生页不加该参数，正常入口仍可被已发布方案接管。
- `help-v1` 增加“联系客服”真实入口：`open-native-help` → `/v2/pages/help/index`，
  由旁路打开原生帮助页的微信客服二维码、我的反馈/举报入口；不在低代码里造渲染不出图的空二维码。

**实测**
- 帮助页：`POST /admin/pages/drafts` **201**，`pageId=01a1cc8a-201c-7000-bb38-d59570985c7c`；
  发布 **202**，`releaseId=01a1cc8a-3fea-7000-86f4-c896c44087d6`；runtime 回读
  `pageKey=help-lowcode`、`templateKey=help-v1`、3 个 region、4 个 action
  （`open-native-help` 在内）。
- 反馈页：`pageId=01a1cc8a-a2e2-7000-baef-787035f79a9a`，发布
  `releaseId=01a1cc8a-c4ec-7000-b825-6cc319932bcb`；runtime 回读
  `pageKey=feedback-lowcode`、`templateKey=feedback-v1`、3 个 region、2 个 action。
- DB 两行均为 `PUBLISHED / head_revision=1 / published_revision=1 / version=3`。
- `action-executor.spec.ts` 28 → **30 passed**（整页方案回原生带 `__lc=native`；
  非整页方案同路由不加）；`native-bypass.spec.ts` **1 passed**；
  小程序低代码全量 43 → **44 files / 500 passed**；`vue-tsc --noEmit` 通过；
  契约 templates/page-schema/component-registry **116 passed**。

**边界（不冒充）**
- 反馈页低代码只承担“看历史 + 去原生提交”；提交成功后停留在原生页，低代码历史是否即时刷新
  未做端上实测（runtime store 缓存策略未改）。
- 帮助页低代码保留 FAQ 与“联系客服/提交反馈”入口，但微信客服二维码本身仍只在原生页渲染。
- 钱包/邀请/跑腿订单/二手订单/骑手入驻五页仍未发布：旁路已具备，但还需逐页核对
  “低代码列表是否覆盖原生页所有只读入口”，不做“发完少一半功能”的切换。
- 仍无真机/微信开发者工具/H5 视觉回归；staging 单副本不构成生产 HA。

### 0.41 剩余五页只读入口补齐后全部实发（2026-11-12）

**问题**
0.40 只发布了帮助与反馈，剩余五页（钱包/邀请/跑腿订单/二手订单/骑手入驻）仍挂着一套
“可发布但没核对完”的整页模板。逐页对照原生页后发现两处会“发完少一半功能”的真实缺口：
- 跑腿原生页有“我发布的 / 我接的 / 接单广场”三个 tab，低代码模板只有一条订单列表和发布按钮；
  直接发布后，“我接的”和接单广场入口会消失。
- 二手原生页有“发现 / 我买的 / 我卖的 / 我的在售”四个入口，低代码模板只有“我买的 / 我卖的”；
  直接发布后，闲置市场与卖家管理入口会消失。
另外跑腿原生页支持 `?tab=` 直达，但 `errand-order` / `errand-order-shell` 的服务端与 TS 路由白名单
都还停在 `id|role`，新增的低代码跳转会先被 `NAV_PARAM_NOT_ALLOWED` 拒掉。

**修复**
- `errand-order-v1` 新增 `errand-order-role-region`：
  - “我发布的 / 我接的”两个按钮，`switch-publisher` / `switch-rider` 走 `internal-page`
    回 `errand-order-lowcode`，`role` 分别传 `PUBLISHER` / `RIDER`；
  - 动作区新增 `errand-open-board`，`open-native-board` 直达原生
    `/v2/pages-trade/errand-order/index?tab=OPEN`。
- `secondhand-order-v1` 新增 `secondhand-order-entry-region`：
  - “闲置市场 / 我的在售”两个按钮，`open-native-discover` / `open-native-mine` 分别带
    `tab=DISCOVER` / `tab=MINE` 回原生页。
- 5 个新文案键补进真正生效的 `packages/i18n/src/locales/{locale}/mini.json` 的 `mini.lcTxt`
  （不是根目录聚合副本）：`secondhand-order-discover`、`secondhand-order-mine`、
  `errand-order-published`、`errand-order-accepted`、`errand-order-board`，四语言齐。
  新增按钮的 `labelI18nKey` 也从 `mini.enums.*` / `mini.tpl.*` 改成 `mini.lcTxt.*`，
  避免被 `templates.spec.ts` 的“语言键形态非法”直接拒。
- `route-registry.ts` 与 Java `LowcodeSchemaPrecheck.PAGE_ROUTES` 同步把
  `errand-order` / `errand-order-shell` 的 `allowedParams` 扩为 `['id','role','tab']`；
  原生 `errand-order/index.vue` 新增 `tabParam()`，`load()` 应用 `?tab=PUBLISHER|RIDER|OPEN`，
  `role` 仍只用于详情视角。
- 测试口径同步：二手模板精确节点结构从 4 个改为 5 个（新增入口区 `row`）；
  跑腿/二手新增动作与 `tab` 参数进 `templates.spec.ts`；`route-registry` 断言更新为三键；
  `board/index.spec.ts` 与 `dm-list/index.spec.ts` 的 TS 桩类型做最小修复，不改业务逻辑。

**实测**
- 五页均先建草稿再发布，`POST /api/v2/admin/pages/drafts` 全部 **201**，
  `POST /api/v2/admin/pages`（PUBLISH）全部 **202**：
  - `errand-order-lowcode`：pageId `01a1cc9d-2929-7000-8f2a-ffcd8862bb1f`，
    releaseId `01a1cc9d-4a1c-7000-86cb-6dfbdc518c1e`，publishedAt `2026-11-11T21:57:02.625703144Z`；
    runtime 4 regions / 6 actions，含 `switch-publisher,switch-rider,open-native-board`。
  - `secondhand-order-lowcode`：pageId `01a1cc9d-8cf6-7000-9e75-6bd065458919`，
    releaseId `01a1cc9d-ae97-7000-841b-a1d7a94a312b`，publishedAt `2026-11-11T21:57:28.346556976Z`；
    runtime 4 regions / 6 actions，含 `open-native-discover,open-native-mine`。
  - `wallet-lowcode`：pageId `01a1cc9d-e84d-7000-856c-a480b501c193`，
    releaseId `01a1cc9e-0366-7000-b223-c4f9a0272ed4`，publishedAt `2026-11-11T21:57:50.056514357Z`；
    runtime 3 regions / 3 actions。
  - `invite-lowcode`：pageId `01a1cc9e-22cb-7000-8a10-83a09a338552`，
    releaseId `01a1cc9e-3ec8-7000-a414-25a1cef03db4`，publishedAt `2026-11-11T21:58:05.258548735Z`；
    runtime 3 regions / 2 actions。
  - `rider-onboarding-lowcode`：pageId `01a1cc9e-5ad7-7000-8758-91a9f93ce960`，
    releaseId `01a1cc9e-7651-7000-9d62-0a0f8bc08099`，publishedAt `2026-11-11T21:58:19.475440041Z`；
    runtime 2 regions / 2 actions。
- `GET /api/v2/admin/pages` 五条均为 `PUBLISHED / headRevision=1 / publishedRevision=1 / version=3`；
  `GET /api/v2/lowcode/pages/{pageKey}/runtime` 逐页回读到上述 releaseId、revision=1、pageKey 一致，
  证明发布写的是不可变修订快照，端上下次进入页面拉到的就是这一版（store 每次生命周期重新拉取，
  不做旧 schema 常驻缓存）。
- 旁路参数与业务参数共存已补单测：`open-native-board` 跳转结果为
  `/v2/pages-trade/errand-order/index?tab=OPEN&__lc=native`，业务参数不被旁路顶掉。
- 门禁：契约 10 spec **161 passed**；小程序低代码全量 **48 files / 523 passed**；
  Java `LowcodeSchemaPrecheckTest` **35 passed**；`vue-tsc --noEmit` **通过**；
  `check-source-keys` **✅ 3593 个唯一键/前缀 × 4 语言**；
  `check-translation-placeholders` **✅ 0**。

**边界（不冒充）**
- 七页现在都已真实发布，原生入口会整页进入低代码；写动作仍只在原生页执行
  （充值/兑换/反馈提交/跑腿履约/二手交易/骑手材料与考试），低代码没有复制第二套写状态机。
- 跑腿“我发布的 / 我接的”用 `internal-page` 重进同页并带 `role`，会重建页面栈；
  `?tab=OPEN` 直达与角色切换尚未做真机/微信开发者工具实测。
- 钱包低代码只有一条“充值”整页入口，提现/提现记录/支付记录要进原生钱包后再点；
  没有在低代码里造“提现”按钮，因为 D1 提现渠道未开时原生页会隐藏入口，低代码无法按能力开关
  条件隐藏，硬加就是假入口。
- staging 单副本不构成生产 HA；H5/小程序视觉回归、反馈提交后低代码历史即时刷新均未实测。
- staging 测试账号、提权、两份协议 PUBLISHED 与 `settings-alt` DRAFT 仍未回收。

### 0.42 低代码入口跟随原生能力开关（钱包提现先落地）

**问题**：0.41 的钱包低代码只有“充值”与“帮助”，提现/提现记录/支付记录要先进原生钱包再点。
之前不硬加提现按钮，是因为 D1 自助提现首发关闭、原生钱包会按 `getWithdrawalCapability` 隐藏入口，
而低代码侧 `visibleWhen` 在“无 overlay”时 fail-open，单独用它做能力开关会出现“能力未开仍显示”的假入口。
这不是文案问题，是入口能否被用户点到的业务事实问题。

**实现（按“原生能力不开，低代码也不显示”的口径）**
- `WithdrawalCapability` 增加 `disabled`（`enabled` 的反面；旧客户端可忽略），
  `V2WithdrawalController.capability()` 返回 `enabled=false / disabled=true / reason=SELF_WITHDRAWAL_DISABLED`。
  D1 口径不变，仍是首发关闭；新增字段只服务条件显隐，不改变提现写端点 fail-closed 503。
- 低代码数据源新增 `ds-withdrawal-capability`
  （`GET /api/v2/withdrawals/capability`，字段 `enabled / disabled / reason`），
  Java `LowcodeSchemaPrecheck` 的 `DATA_FIELDS` 同步登记，TS 与 Java 不会一边放行一边拒绝。
- `button` 组件补 `dataBindingSchema`（`props.disabled`），让能力位可以绑定到按钮禁用态；
  `LowcodeCondition` 增加可选 `onMissing: show|hide`（缺省 `show`，普通节点 fail-open 不变），
  钱包模板新增 `wallet-withdraw`：
  - `visibleWhen: disabled eq false, onMissing: hide` —— 能力接口返回 `disabled=true`，或取数失败/未返回，
    整个按钮都不渲染；与原生钱包 catch 分支“隐藏入口”同口径；
  - 静态 `disabled: true` 作为二次兜底，防绑定值异常时出现可点假入口；
  - 数据绑定 `ds-withdrawal-capability.disabled → props.disabled` —— 能力打开时显形并解除禁用；
  - 动作 `open-native-withdraw` 直达原生 `/v2/pages-trade/wallet-withdraw/index`。
- 同时补 `wallet-withdrawals` / `wallet-payments` 两个始终可见的原生记录入口，
  对应动作 `open-native-withdrawals` / `open-native-payments`；
  三条原生子页登记进 TS `route-registry` 与 Java `PAGE_ROUTES`（`wallet-withdraw / wallet-withdrawals /
  wallet-payments`），否则导航白名单会先把它们拒掉。
  这三条的 `h5` 字段只服务路由登记与原生旁路识别，**不加入 `H5_LOWCODE_ALIASES`**：
  该表映射的是低代码宿主，原生页别名进去会以空 `pageKey` 落错页面；
  `route-entry-matrix` 已加守卫，别名命中非低代码宿主即失败。
- 新增 3 个 `mini.lcTxt` 键（四语言）：`wallet-withdraw` / `wallet-withdrawals` / `wallet-payments`。

**实测**
- `GET /api/v2/withdrawals/capability` 实测 `{"enabled":false,"disabled":true,"reason":"SELF_WITHDRAWAL_DISABLED"}`。
- 钱包页追加草稿 revision=3 并 PUBLISH：pageId `01a1cc9d-e84d-7000-856c-a480b501c193`，
  releaseId `01a1ce9f-b059-7000-b694-ca2439af9f43`，publishedAt
  `2026-11-12T07:18:54.304130178Z`，发布后 `version=7 / headRevision=3 / publishedRevision=3`；
  runtime 回读 revision=3、3 regions / 6 actions /
  8 nodes（`wallet-withdraw` 在内），`visibleWhen` 为
  `{"fieldPath":"disabled","operator":"eq","value":false,"onMissing":"hide"}`，绑定为
  `ds-withdrawal-capability.disabled → props.disabled`。
- 渲染层语义用单测钉死：普通节点无 overlay 仍保留（fail-open 不变）；声明 `onMissing:'hide'` 的节点
  无 overlay、overlay `disabled=true` 时都被剔除；overlay `disabled=false` 时显示且解除禁用；
  另加一条直接跑真实 `wallet-v1` schema 的回归，断言能力取数失败/关闭时 `wallet-withdraw`
  确实从渲染节点数组中消失、开启时保留并解除禁用。
- 门禁：契约 10 spec **162 passed**；小程序低代码全量 **48 files / 527 passed**；
  Java `LowcodeSchemaPrecheckTest` **35 passed**、`V2WithdrawalControllerTest` **12 passed**；
  `vue-tsc --noEmit` 通过；`check-source-keys` **3606 个唯一键/前缀 × 4 语言**；
  `check-translation-placeholders` **0**；`check-modules` 通过（ja-JP 缺 `@review` 的既有警告仍在）；
  `check-docs-index` **139 份**；`check-contract-sync` 通过（A 侧无断链、未登记差异 0）；
  本轮触碰文件 `git diff --check` 干净。

**边界（不冒充）**
- 能力接口**失败**时已改成严格隐藏：`onMissing: hide` 只在“完全没有 overlay”时生效，
  普通节点仍保持 fail-open；这不是通用隐藏开关，页面作者要显式声明才进入 fail-closed。
- 本轮只落了钱包提现这一个能力开关；邀请兑换、充值等其它写入口仍回原生页，
  这些入口也没有对应的 capability 端点，未统一改造成通用能力门。
- 原生子页仍只在原生页执行写动作；低代码不复制提现/记录状态机。
- H5 `pnpm dev:h5` 已编译成功（对 staging 代理 8082），但本轮没有注入登录态，
  H5 页面视觉/点击链路未实测；真机/微信开发者工具同样未做；staging 单副本不构成生产 HA。
- 全量并行跑时 `LowcodeSecondhandOrder.spec` 的“举证截止”断言出现过一次时区偏移
  （当次期望 `10:00`、实收 `02:00`）；当前工作树该断言只校验 `11-13`，单跑与全量复跑均通过，
  本轮未改该既有用例。

## 3. 低代码纳管现状

- `packages/api-contract/src/lowcode/route-registry.ts`：登记 **68 个 pageKey**（含仅用于站内跳转校验的原生页），
  `home / activity-detail / product-detail / secondhand-list / forum-home / errand-publish / profile / activity-list / article`
  等全部指向通用渲染页 `/v2/pages/lowcode/index`；第四轮新增
  `feed-lowcode / publish-lowcode / content-detail-lowcode / dm-list-lowcode / chat-lowcode`，
  第六轮新增 `notifications-lowcode / favorites-lowcode / address-book-lowcode / topics-lowcode / topic-feed-lowcode`，
  0.26 新增 `wallet-lowcode / invite-lowcode / feedback-lowcode`，0.27 新增 `help-lowcode`，
  0.28 新增 `errand-order-lowcode` 与原生发单页 `errand-publish-native`，
  0.29 新增 `secondhand-order-lowcode`（原生 `secondhand-order` 同步放行 `?id=`），
  0.30 新增 `rider-onboarding-lowcode`（原生页仍走 `rider-onboarding-shell` + `mini-program-route`）；
  0.31–0.35 未新增路由，只把原生页与 `*-shell` 的 `allowedParams` 校准为宿主页真实读参，
  并用服务端预检对账守住 TS 与 Java 两份表（详见 0.31 / 0.32 / 0.33 / 0.34 / 0.35 对照表）；
  0.42 新增钱包三条原生子页 `wallet-withdraw / wallet-withdrawals / wallet-payments`。
- `templates.ts` 共 **30 套整页模板 + 12 套壳模板**：0.17 新增 `settings-v1`（隐私区整页可装修 +
  `settings-save` 受控写回），0.18 升级为整页 11 块（新增外观/通知/协议/账号四个语义区块），
  并删除无消费者的 `settings-shell-v1`（设置页已是整页宿主，旧壳只会在后台多一个假入口），
  0.26 新增 `wallet-v1` / `invite-v1` / `feedback-v1`，0.27 新增 `help-v1`，
  0.28 新增 `errand-order-v1`，0.29 新增 `secondhand-order-v1`，0.30 新增 `rider-onboarding-v1`。
- `data-source-registry.ts` 共 **31 个数据源**：0.17 新增 `ds-profile-privacy`（单对象响应，
  6 个隐私字段逐字段投影），0.25 新增 `ds-wallet` / `ds-wallet-ledger` / `ds-invite-summary` /
  `ds-feedback-list` 四条（0.26 已用于钱包/邀请/反馈三套整页模板），0.28 新增 `ds-errand-orders`，
  0.29 新增 `ds-secondhand-orders`，0.30 新增 `ds-rider-profile` / `ds-rider-eligibility` /
  `ds-rider-earnings`，0.42 新增 `ds-withdrawal-capability`（提现能力开关，供钱包按钮条件显隐）。
- `route-registry.ts` 共 **68 条登记路由**、H5 别名 **30 条**；动作 **11 类**、组件 **59 个**、模板 **42 套**（30 整页 + 12 壳）。
- 高频页模板的列表/标题/正文/评论/会话/消息全部通过 `dataBindings` 绑真实数据，不再使用静态示例文案；
  行点击参数从行数据取（`{ type: 'item', value: 'id' }`），发布/私信/回复走原生动作
  `content:post:create` / `social:dm:new` / `social:dm:open`。

**有模板 = 可在装修编辑器里逐节点改按钮/边框；无模板 = 只有原生 Vue，改不动。**

### 3.1 已纳管 / 未纳管页面（2026-11-12 第二十二轮更新）

| 优先级 | 页面（pageKey） | 现状 | 说明 |
| --- | --- | --- | --- |
| P0 | `feed`（`feed-v1` / `feed-lowcode`） | **已纳管** | 绑定 `ds-content-feed`，行点击跳帖子详情，发布走原生发布器 |
| P0 | `publish`（`publish-v1` / `publish-lowcode`） | **已纳管** | 发布引导页；真实发布仍走原生发布器（草稿、图片、话题不重复实现） |
| P0 | `content-detail`（`content-detail-v1` / `content-detail-lowcode`） | **已纳管** | 标题/正文/评论三段真实绑定，正文 Markdown 可配字号/行高/颜色 |
| P0 | `dm-list`（`dm-list-v1` / `dm-list-lowcode`） | **已纳管** | 会话列表绑定 `ds-dm-conversations`，发起私信走 `social:dm:new` |
| P0 | `chat`（`chat-v1` / `chat-lowcode`） | **已纳管** | 消息记录绑定 `ds-dm-messages`，回复回原生聊天页 `social:dm:open` |
| P0 | 板块详情/板块内信息流 | 已由 `board` 原生页覆盖 | 内容流可用 `feed-v1` 改 `boardId` 复用 |
| P1 | `user-profile` | 原生 + 顶部壳 `user-profile-shell` + 整页模板 `user-profile-public-v1` | 公开资料走新端点 `getPublicUserProfile`；帖子/闲置两段独立翻页；头像/简介不在契约内，用昵称首字 |
| P1 | `settings` | 原生兜底 + 整页模板 `settings-v1`（0.17/0.18，0.39 staging 实发） | 11 块 1:1：通知入口与按类型退订、私信四档、5 个展示开关、语言/主题/字号、协议同意记录、协议/注销/退出、保存写回；入口 `<LowcodeShell page-key="settings-lowcode">`，未发布回退原生；`settings-save` 按 `PUT /api/v2/profile-privacy` 真实写回 |
| P1 | `notifications`（`notifications-v1` / `notifications-lowcode`） | **已纳管** | 绑定 `ds-notifications`；已读/置读回原生通知中心 |
| P1 | `favorites`（`favorites-v1` / `favorites-lowcode`） | **已纳管** | 绑定 `ds-favorite-folders`；新建/改名/条目管理回原生收藏页 |
| P1 | `address-book`（`address-book-v1` / `address-book-lowcode`） | **已纳管** | 绑定 `ds-address-book`；新增/置顶/删除回原生地址簿 |
| P1 | `search`（`search-v1` / `search-lowcode`） | **已纳管** | 表单 `q` 经 `source:'form', in:'query'` 进数据源，300ms 防抖 + 代际丢弃；空关键词不发请求 |
| P1 | `search-all`（`search-all-v1` / `search-all-lowcode`） | **已纳管** | 一个 `q` 表单 + 帖子/同学/闲置三段 `data-list`，各带独立 `load-more`；用户域 `query`、商品域 `keyword` 由 `contextParam.queryParam` 映射 |
| P1 | `topics`（`topics-v1` / `topics-lowcode`） | **已纳管** | 绑定 `ds-topics`；行点击带 `topicId` 进话题内容流 |
| P1 | `topic-feed`（`topic-feed-v1` / `topic-feed-lowcode`） | **已纳管** | 绑定 `ds-topic-feed`；行点击进帖子详情 |
| P2 | `wallet`、`invite` | 原生入口 + 整页模板 `wallet-v1` / `invite-v1`（0.26，0.41 staging 实发；钱包 0.42 再发） | 只读整页可装修；充值/兑换仍回原生页。0.42 钱包补提现（跟随 `ds-withdrawal-capability` 条件显隐）、提现记录、支付记录入口，提现入口在能力关闭/取数失败时与原生页同步隐藏 |
| P2 | `feedback` | 原生兜底 + 整页模板 `feedback-v1`（0.26，0.40 staging 实发） | 低代码看历史；“提交反馈”带 `__lc=native` 回原生表单；提交成功后停留原生页 |
| P2 | `help` | 原生兜底 + 整页模板 `help-v1`（0.27，0.40 staging 实发） | FAQ 与原生同源、检索/分类/手风琴可装修；“联系客服”带 `__lc=native` 回原生帮助页看二维码与举报入口 |
| P2 | `errand-order` | 原生入口 + 整页模板 `errand-order-v1`（0.28，0.41 staging 实发） | 只读订单列表可装修；0.41 补“我发布的/我接的/接单广场”三个入口；履约写仍回原生页 |
| P2 | `secondhand-order` | 原生入口 + 整页模板 `secondhand-order-v1`（0.29，0.41 staging 实发） | “我买的/我卖的”只读列表可装修；0.41 补“闲置市场/我的在售”；交易写仍回原生页 |
| P2 | `rider-onboarding` | 原生入口 + 整页模板 `rider-onboarding-v1`（0.30，0.41 staging 实发） | 资格/档案/收益只读可装修；材料上传/规则考试/条款勾选/档案保存仍回原生页 |

> 0.39 起上表 P2 七页（钱包/邀请/反馈/帮助/跑腿订单/二手订单/骑手入驻）的外层已加
> `<LowcodeShell page-key="*-lowcode">`，与原有 `*-shell` 顶部壳并存。未发布 `*-lowcode` 时
> 页面与接线前逐像素一致；只有运营在后台发布整页方案后才会由低代码接管。
> 0.40 已发布 `help-lowcode` / `feedback-lowcode`；0.41 再发布钱包/邀请/跑腿订单/二手订单/骑手入驻五页，
> 至此七套整页方案全部 staging 实发。0.42 又把钱包提现入口接到提现能力开关（revision 3），
> 能力关闭或取数失败都隐藏入口，与原生钱包同口径。
> 整页模板回原生写统一带 `__lc=native`，避免“低代码 → 原生 → 低代码”的死循环。

> 注：第四轮把论坛/内容/私信主链路从"只有原生 Vue"推进到"有低代码模板 + 真实数据源"。
> 原生页仍是默认入口，运营可在发布后把入口切到对应的 `*-lowcode` 路由；
> 第五轮把原生页的顶部壳槽位补齐——`content-detail-shell`、`dm-list-shell`、`chat-shell`
> 三处均可发布即生效。

### 3.2 底部导航的"线"（第二轮已补）

`NavConfigPayload / NavConfigClient / AdminNavConfig / AdminNavConfigUpdateRequest` 已增加
`borderWidth`（0–16rpx）、`borderColor`（`#rrggbb`）、`borderLineStyle`
（solid/dashed/dotted）；后台「底部导航」面板出粗细/线型/颜色控件；`custom-tab-bar/index.js`
按 `navBorderCss()` 消费。当前仍是"上边框一条线"（底栏与页面内容的分界），
**未做逐边**——视觉上没有左边/右边可言；若后续要做悬浮胶囊式底栏，再扩逐边键。

## 4. 有后端能力、但没有页面/入口的项（第二轮复核版）

扫描口径更新：`services/api/*.ts` 共 **320 个导出函数**，其中 **53 个未被页面直接引用**。
53 个里大部分是基础设施（token 存储、设备指纹、刷新租约、媒体上传底层、分页器工厂、
`getNavConfig` / `getPageSkins` 被 shared 间接消费），真正可对应用户感知缺口的如下。

### 4.1 第三轮复核后的缺口状态（0 项未闭环）

| 能力 | 服务函数 | 第三轮结论 | 落点 |
| --- | --- | --- | --- |
| MFA 二次验证 | `identity.enrollMfa / verifyMfa / mfaStatus` | **已补** | `security` 页「两步验证」区块（TOTP 绑定状态机）；契约补 5 个 schema + `/auth/mfa/status` |
| 二手订单退款 | `trade.requestSecondhandRefund / reject / withdraw / arbitration` | **旧结论不成立** | `secondhand-order` 页已有完整退款/协商/仲裁 UI，无需另起页面 |
| 单笔支付/退款详情 | `money.getPayment / refundPayment / getRefund` | **已补** | 新增 `payments` 列表 + `payments-detail` 详情（仅非担保支付可自助退款） |
| 跑腿评分汇总 | `trade.getErrandOrderRating / getErrandRatingSummary` | **已补** | `errand-order` 详情页「评分与评价」卡（平均星级/条数/双方评价） |
| 内容审核（管理端） | `admin.moderateContent` | **旧结论不成立** | `apps/admin` 的 `content-review` 已注册路由并在行内审核动作真实调用 |
| 搜索聚合 | `content.aggregateSearch` | **已补低代码页（0.15）** | `/api/v2/search` 仍是后端单响应分组入口；低代码页用三域独立端点并发，页面级一个输入框、三段独立游标 |
| 权限自查 | `identity.myPermissions` | **已补** | `security` 页「我的权限」只读卡（source / roleName / label+key） |

### 4.2 已在本轮补掉 / 复核后不成立的项

- **学生认证进度**：已新增 `pages-trade/verification`，消费 `myVerification + listMyVerifications`。
- **板块内信息流**：已新增 `pages-trade/board`，消费 `listContents({ boardId })`；校园页板块卡片可点入。
- **校园公告/活动/课程/板块列表**：`campus/index.vue` 已有公告/活动/课程/板块四个 tab，
  分别消费 `announcementsPager / activitiesPager / coursesPager / boardsPager`；
  上一轮"四个列表页无页面"的结论作废。
- **钱包账单流水 / 提现记录**：`wallet` 页有账单流水与分类筛选，`withdrawals` 是独立提现记录页；
  上一轮"钱包只有概览/充值"的结论作废；单笔支付/退款详情已在第三轮补为 `payments` + `payments-detail`。
- **`feedbackPager`、`listingsPager`、`secondhandOrdersPager`、`openErrandOrdersPager`**：
  均被页面以 pager 形式间接消费，不是缺口。

### 4.3 结论

"有功能没页面"的清单已在第三轮清零：4 项确认落地，2 项复核后不成立。新增页面必须同时登记
`page-catalog.ts`，否则 `check:page-skin` 会直接失败（当前 54/54）。

第四轮把"原生页缺节点级低代码自定义"的主链路推进了一大步：信息流/发布/帖子详情/私信列表/会话
五个高频页已有可节点级编辑的低代码模板；第六轮再补通知/收藏/地址簿/话题/话题流五页；
0.17 再补 `settings` 隐私区整页模板与真实写回，0.18 升级为整页 11 块并把入口切到整页宿主；
0.24–0.30 依次补齐通知/收藏/地址簿/话题/话题流、钱包/邀请/反馈/帮助、跑腿订单、二手订单与骑手入驻的
只读整页模板（写动作全部回原生页）；0.31 把全部原生页与壳页的路由参数白名单校准为宿主页真实读参；
0.32 把服务端发布预检表从 TS 注册表重新生成，并用双向对账测试锁住两份表不再漂移；
0.33 给原生动作表也加 TS⇄Java 双向对账，并补齐二手订单→跑腿发单的来源两键；
0.34 让编辑器预览页头真正消费 `pageMeta.titleI18nKey`，不再只显示中文单语 title；
0.35 给 12 个壳模板补齐四语言页面标题，`lcTpl` 30 → 42。
0.36 给“发布新方案时归档同页兄弟方案”和“运行时读取唯一线上方案”两段 SQL 补三条语句形状单测：
兄弟 release 只按自己的 id 收回，无兄弟时不写状态，归档方案不参与运行时；`JooqPageTemplateRepositoryTest` 5 → 8。
0.37 补齐 `offline` 的 4 条服务层用例：成功下线→release `ROLLED_BACK` + 模板 `ARCHIVED` + 运行时 404 +
`offline=true` 事件；草稿/已归档/陈旧版本分别拒绝；归档后可重新发布历史 revision，`PagePublisherTest` 19 → 23。
0.38 清零 `check-translation-placeholders`：修 10 处繁中/日文残留，并把四语言的 `riskReserveTitle` 重复标题
统一为「平台风险准备金（历史售后欠款兜底）」；门禁从 8 处红变为 ✅ 0 处。
0.39 把 staging 旧镜像换成当前工作树产物，首次真实发布 `settings-lowcode` 并用 runtime 端点回读同一 release；
同时补齐 Java 样式预检与 `style-spec` 的 12 类键差（逐边间距/行高字距/字体族/四角圆角），加 TS⇄Java parity；
七个 P2 原生页外层挂整页宿主，未发布仍走原生，不硬切白屏。
0.40 补上整页低代码“回原生写”的 `__lc=native` 旁路，发布 `help-lowcode` 与 `feedback-lowcode` 两页；
帮助页“联系客服”回原生看二维码，反馈页“提交反馈”回原生表单，不再形成低代码↔原生死循环；
0.41 核对并补齐跑腿“我接的/接单广场”、二手“发现/我的在售”后，把剩余五页一并 staging 实发，
七套整页方案全部在线，runtime 逐页回读到同一 release；整页低代码从“可发布”走到“已发布可回读”。
当前为 **31 个数据源、68 条登记路由、30 套整页模板 + 12 套壳模板、30 条 H5 别名、59 个组件、11 类动作、8 条原生动作、`lcTpl` 42**。
剩余欠账精确表述为三点：

1. `settings` 与七个 P2 页（钱包/邀请/反馈/帮助/跑腿订单/二手订单/骑手入驻）已把整页包进
   `LowcodeShell`：原生入口保留，发布即整页低代码、未发布即原生兜底（0.18 / 0.39 / 0.40 / 0.41）；
   尚未挂整页宿主的页面，仍需运营把入口切到对应的 `*-lowcode` 路由才能看到整页装修效果；
2. `content-detail` / `chat` 的壳槽位是"顶部运营位"，正文/聊天主体仍是原生业务芯；
   `dm-list` 页头可整体替换，但列表主体不在壳内；`search` / `user-profile` 只接了顶部壳；
   —— 即：**顶部壳已可配，部分页面主体尚未模板化**；
3. `user-profile` / `search` 两页的整页模板阻塞点不在模板数量，而在数据面：
   `user-profile` 缺单一聚合数据源，`search` 缺"表单值 → 数据源入参"。
   这两页不做"只有壳、点了没反应"的假模板，等能力补齐后再进阶段 C；
   `settings` 已用 0.17 的受控写面解决"模板只能看不能写"，不再属于此列。

## 5. 后续改造清单（要让"每个页面每根线"都能改）

### 阶段 A（已完成，本轮）

- [x] 输入面令牌化（29 处）+ 低代码渲染层去硬编码
- [x] 四边独立边框/线型：契约 → 校验 → 运行时 → 画布
- [x] UI 令牌门禁（输入底色 + 低代码遗留色 + 裸 hex 棘轮）
- [x] 新增契约键的断言同步（76 项通过）

### 阶段 B（P0，第四轮已完成）

1. [x] **补齐 3 套高频模板**：`feed-v1`、`publish-v1`、`content-detail-v1`（信息流/发布/看帖主链路），
   全部走 `/v2/pages/lowcode/index` 宿主。
2. [x] **`dm-list` / `chat` 模板**（`dm-list-v1`、`chat-v1`）：会话/消息列表节点化，发私信与回复交回原生页。
3. [x] **5 个真实数据源**：内容流、帖子详情、评论、会话、消息；字段按 openapi DTO 白名单投影。
4. [x] **组件绑定能力**：`text` / `rich-text` 放开 `dataBindingSchema`，帖子标题与正文可灌真实值。
5. [x] **原生页壳槽位接线**：首批 `content-detail` / `dm-list` / `chat` 已接 `LowcodeShell`
   （`content-detail-shell` / `dm-list-shell` / `chat-shell`）；第六轮再补
   `settings-shell` / `search-shell` / `user-profile-shell`，壳模板合计 6 套，后台模板目录可见。
6. [x] ~~底栏边框扩契约~~：第二轮已完成（宽度/线型/颜色 + 后台控件 + 端上消费）。
7. [x] ~~页面级令牌覆盖~~：第二轮已完成基础令牌；第六轮补齐按钮变体后为 49 token × 54 页面。

### 阶段 C（P1）

5. [x] **批次一（第六轮）**：`notifications-v1`、`favorites-v1`、`address-book-v1`、`topics-v1`、
   `topic-feed-v1` 五套模板 + 五个真实数据源 + 五条 `*-lowcode` 路由 + 五条 H5 别名；
   Java `PAGE_ROUTES`/`DATA_FIELDS` 同步，14 个数据源字段表对齐。
6. [x] **批次一补壳（第六轮）**：`user-profile` / `settings` / `search` 三页接顶部壳槽位
   （`user-profile-shell` / `settings-shell` / `search-shell`），壳模板 + 服务端 `PAGE_ROUTES` +
   `shell-slots.spec.ts` 同步从 3 页扩到 6 页。
7. [x] **批次二（完成）**：`search-v1` 已打通"表单值 → 数据源入参"（0.13）；
   `user-profile-public-v1` 已补公开资料只读端点并完成模板（0.14）；
   `settings-v1` 已补 `ds-profile-privacy` 读源、6 个真实控件、`settings-save` 受控写回、
   服务端操作注册表与 Java 预检（0.17）。设置页不再是"缺聚合数据源与状态机"的欠账。
8. [x] ~~补 4.1 的缺失页~~：第三轮已清零（MFA / 权限 / 支付退款 / 评分；2 项旧结论不成立）。
9. [x] ~~i18n 后台面板补键~~：`admin.v2.pageSkin` 37 键与 `admin.menu.pageSkin` 已在
   en-US / zh-TW / ja-JP 补齐；`pnpm --filter @feige/i18n verify-all` 全绿。

### 阶段 D（P2）

10. [x] 钱包/邀请/反馈/帮助/跑腿订单/二手订单/骑手入驻模板化（30 套整页 + 12 壳，全部页面已有整页模板）；
    骑手入驻的写动作（材料/考试/条款/档案）仍只在原生页，未做低代码白名单动作。
11. [x] **发布同步验收文档**：已补 `docs/operations/V2-LOWCODE-PUBLISH-SYNC.md`，区分
    runtime 直查库无缓存 vs 页面皮肤/导航 10s TTL，给出发布前后 `releaseId` 对照、端上
    `didShow` 判据与失败分诊；明确"不承诺已打开页面自动刷新"的边界。
12. [x] **按钮变体页面级令牌**：软底/朴素/描边/危险/描边危险五类按钮补 11 色 + 3 长度令牌，
    契约、服务端白名单、管理端面板、端上消费四层对齐，并加回归门禁。

## 6. 改哪里（文件级索引）

| 目标 | 文件 |
| --- | --- |
| 改全站输入框/边框颜色 | `apps/mini-program/src/v2/shared/design-tokens.scss`（`--feige-field-*`） |
| 加低代码样式键 | `packages/api-contract/src/lowcode/style-spec.ts` + `component-registry.ts` + `openapi.yaml`，然后 `pnpm api:generate` |
| 改运行时样式映射 | `apps/mini-program/src/v2/lowcode/render/normalize-style.ts` |
| 改画布预览映射 | `apps/admin/src/v2/views/page-editor-v3/fallback-canvas.ts` |
| 加页面模板 | `packages/api-contract/src/lowcode/templates.ts` + `route-registry.ts` + `apps/mini-program/config/h5-routes.ts` + 服务端 `LowcodeSchemaPrecheck.PAGE_ROUTES`（四处 pageKey/路由必须一致） |
| 加原生页壳模板 | `templates.ts` 的 `LOWCODE_SHELL_TEMPLATES` + 宿主页 `<LowcodeShell page-key>` + 服务端 `LowcodeSchemaPrecheck.PAGE_ROUTES` |
| 加动作类型 | `page-schema-v3.ts`（`ACTION_TYPES`/`ACTION_RULES`）+ `action-registry.ts` + 执行器/适配器 + `openapi.yaml` + Java `ACTION_TYPES`/`ACTION_CONFIG_KEYS`（`Map.of` 已满 10 对，第 11 类须换 `Map.ofEntries`） |
| 加数据源 | `packages/api-contract/src/lowcode/data-source-registry.ts`（字段白名单必须对齐 openapi DTO）+ 服务端 `LowcodeSchemaPrecheck.DATA_FIELDS`（否则发布预检报"sourceId 未注册"） |
| 加受控写操作 | `packages/api-contract/src/lowcode/settings-operations.ts`（operationKey / 接口 / 字段表）+ `action-registry.ts` 的 `settings-save` 字段 + `page-schema-v3.ts` 校验分支 + 执行器/传输层 + Java `SETTINGS_OPERATIONS`/`checkSettingsSave`（页面只能引用操作，不能带 method/path） |
| 加原生动作 | `packages/api-contract/src/lowcode/native-actions.ts` + 服务端 `LowcodeSchemaPrecheck.java` 的 `NATIVE_ACTIONS`（两处必须同时改） |
| 页面注册 | `apps/mini-program/src/app.config.ts` |
| 后台菜单 | `apps/admin/src/layout/menu.ts` |
| 底栏 | `apps/mini-program/src/v2/shared/nav-config.ts`、`services/api/nav.ts`、`apps/mini-program/src/custom-tab-bar/index.js` |
| UI 门禁 | `scripts/v2/check-ui-tokens.mjs`、`scripts/v2/ui-color-literal-baseline.json` |
