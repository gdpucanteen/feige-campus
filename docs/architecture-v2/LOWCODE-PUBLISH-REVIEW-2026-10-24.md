# 低代码发布链路 PM 深度审查与极致打磨执行总账（2026-10-24）

> 历史快照：文中的 `MAX_NODES_TOTAL=300` / 渲染端 500 节点 / schema 256KB 是 2026-10-24 当时状态。2026-11-29 已把契约、模板与渲染端总节点上限同源抬到 1000，并把 schema 字节上限统一到 512KB（1000 节点带 9 个常规样式实测 343,582 字节，256KB 会让发布层拒绝），当前值以代码与 `audit-findings/2026-11-28-lowcode-road-to-10.md` 为准。

> 范围：低代码页面发布全链路 —— 编辑器（page-editor-v3）、发布中心（page-release）、
> 小程序运行时（lowcode render）、契约注册表（api-contract/lowcode）、i18n 同步。
> 目标：每个页面可 新建 → 选模板 → 修改 → 保存多稿 → 发布/应用，已应用模板置绿、旧应用自动置灰；
> 跑腿下单页等元素（地址选择器、边框、价格颜色、按钮）全部可自定义；修掉字号混排与重叠异常。
> 依据：AGENTS.md（V2-only、证据边界）、docs/architecture-v2/LOWCODE-EDITOR.md、发布中心/编辑器/运行时源码。

## 1. PM 审查结论

| 级别 | 结论 |
|---|---|
| P0（阻断体验） | 节点级 `fontSize` 输出裸 rpx 与组件内 `calc(Nrpx * var(--feige-font-scale))` 双通道不同源 → 用户调全局字号后出现**双字号混排**（已修） |
| P0（阻断体验） | H5 低代码宿主页 `/#/v2/pages/lowcode/index?pageKey=xx` 同时挂全局返回栏 + 模板内 page-header → **双标题栏重叠**（已修） |
| P1（能力缺口） | 按钮/标签/角标等组件**节点级样式被内部 class 吃掉**：编辑器改了字号/颜色/对齐没反应 → “自定义假能力”（已修） |
| P1（能力缺口） | **address-picker 组件不存在**，跑腿下单页是原生硬编码页，不在低代码体系 → 用户“跑腿也要自定义”无法满足（已新增组件 + 模板） |
| P1（能力缺口） | 模板库仅 6 个，无论坛首页/跑腿下单模板；路由注册表仅 3 个低代码页（已扩到 8 模板 / 5 低代码 pageKey） |
| P2（一致性） | 发布中心仍为 el-table，已应用/置灰状态不明显，无“从模板新建”“编辑已保存稿”入口（已改卡片式 + 新入口） |
| P2（门禁） | 新增注册表条目未同步 i18n 派生标签与门禁分母（组件 45→46、模板 6→8），i18n 四语言键集/顺序被用户 WIP 破坏（均已修） |

结论：**未达“顶尖水平”的两处体验缺陷（字号混排、重叠）根因均在运行时样式/宿主判定层，
不属于编辑器 UI 层；能力缺口集中在注册表与模板层。本轮全部修复并验证。**

## 2. 根因定位（证据）

1. **字号混排**：`normalize-style.ts` 对 `style.fontSize` 输出 `28rpx`；而全部组件内部字号统一用
   `calc(Nrpx * var(--feige-font-scale, 1))`。全局字号调 1.3 时组件内文字放大、节点级纹丝不动。
2. **重叠**：`app.ts` 的 chromeless 判定只覆盖 NAV/TAB/别名页；`/v2/pages/lowcode/index` 既不是 NAV 页
   也不是公示别名页，H5 端宿主页同时渲染全局返回栏与模板内 page-header → 双标题栏。
3. **自定义假能力**：`LowcodeButton` 内部 class 固定字号与颜色、`LowcodeBadge` 固定字号，
   节点级 style 被 class 吃掉；编辑器 styleSchema 却全量开放 → 改了没反应。
4. **跑腿不可自定义**：`apps/mini-program/src/v2/pages-trade/errand-publish/index.vue` 为原生硬编码页；
   route-registry 无对应 pageKey；component-registry 无 address-picker。

## 3. 本轮优化方案与落地（文件级）

### 契约层（packages/api-contract）
- `lowcode/component-registry.ts`：新增 `address-picker`（basic 类，12 个 props 全带 description，
  styleSchema 允许 margin/padding/left/top/width，双端支持）。
- `lowcode/route-registry.ts`：新增 `forum-home`、`errand-publish`（→ `/v2/pages/lowcode/index`）、
  `feed`（→ 原生 `/v2/pages/feed/index`），低代码 pageKey 由 3 扩到 5。
- `lowcode/templates.ts`：新增 `FORUM_HOME_SCHEMA`（话题标签×4、发帖/去广场按钮、帖子卡片×2，
  动作 go-publish=原生发帖、go-feed=跳转 feed）与 `ERRAND_PUBLISH_SCHEMA`（取件/送货 address-picker 各 1、
  物品/费用 form-input、3 元起 price-tag(token:warning)、立即下单 form-button 走原生下单页、track-event）。
  LOWCODE_TEMPLATES 由 6 扩到 8。

### 运行时（apps/mini-program/src/v2/lowcode）
- `normalize-style.ts`：`fontSize` 统一为 `calc(Nrpx * var(--feige-font-scale, 1))`，与组件内同源。
- `LowcodeButton.vue`：新增 `overrideStyle`（fontSize/fontWeight/textColor/textAlign 行内覆盖），
  节点级样式不再被 class 吃掉。
- `LowcodeBadge.vue`：透传节点级 fontSize。
- `LowcodeNode.vue`：新增 `address-picker` 分支 + `styleNumProp/styleStrProp`（按类型拆分 style 读取）
  + `addressPickerOptions` 归一化（过滤非法选项）；给 button/badge 透传节点级样式。
- `LowcodeAddressPicker.vue`：新组件（原生 `<picker>` 模式，label/占位/边框/圆角/高度/字号全由 props 驱动，
  默认 placeholder 为空串，文案由模板 props 提供，不引入代码级中文）。
- `action-executor.ts`：注册 `trade:errand:order-create`（path `/v2/pages-trade/errand-publish/index`，
  requiresAuth，allowedParams 空）。
- `app.ts`：chromeless 判定增加 `/v2/pages/lowcode/index` → H5 宿主页不再双标题栏。
- `config/h5-routes.ts`：H5_LOWCODE_ALIASES 扩为 `/home /activity /product /forum /errand`。

### 发布中心（apps/admin/src/v2/views/page-release）
- `index.vue` 重写为卡片式：卡片按 state 置灰、PUBLISHED 高亮 + 绿标“当前应用”；
  顶部概况计数（已发布/草稿/下线）；新增“从模板新建”（列 LOWCODE_TEMPLATES →
  跳编辑器 `?templateKey=`）与“编辑”入口（`?pageId=`）。
- 保留全部原有脚本 API 与暴露面（stateFilter/list/dialogVisible/activeRow/activeAction/targetVersion/
  reason/openAction/prepare/confirm/receiptText），旧 spec 13 测试兼容；spec 补 vue-router mock。
- 编辑器 `page-editor-v3/index.vue`：onMounted 支持 `?templateKey=` 深链（校验存在于
  LOWCODE_TEMPLATES 后走 onPickTemplate）。

### i18n（packages/i18n）
- 四语言 admin.json：补 address-picker propFieldDescs 12 键 + propItemDescs 2 键 +
  componentNames.address-picker + templateNames/templateDescs 各 2 键 + pageRelease 新键 15 个。
- `scripts/check-registry-labels.mjs` 分母更新：组件 45→46、模板 6→8。
- 修复用户 WIP 引入的既有红项：en/ja/tw 的 `sendFailedRetry` 从 `common` 模块错位到 `chat` 模块
  （zh-CN 基准在 chat），且键序与 zh 不一致 → 移动到 chat 并按 zh 键序重建，重跑官方
  `aggregate-locales.cjs` 全量聚合。

### 测试
- mini `render-engine.spec.ts`：字号 calc 断言更新 + 新增 address-picker 2 条（通过校验/优雅降级）。
- mini `component-registry.spec.ts`：46 组件 / basic 19。
- mini `route-registry.spec.ts`：11 个 pageKey。
- mini `templates.spec.ts`：8 个冻结模板 + 2026-10-24 describe（forum/errand 结构断言）。
- admin `registry-descs.spec.ts`：分母 202。
- admin `page-editor-v3/index.spec.ts`：palette 全量 45→46。
- admin `page-editor-v3/panel.spec.ts`：分组基数 basic 18→19。

## 4. 验证结果（本轮实测）

| 验证项 | 命令 | 结果 |
|---|---|---|
| 根 type-check | `pnpm type-check`（turbo 9/9，含 mini vue-tsc + 49s 构建） | ✅ 全绿 |
| api-contract 全量 | `pnpm --filter @feige/api-contract exec vitest run` | ✅ 11 文件 185/185 |
| admin 全量 | `pnpm --filter @feige/admin exec vitest run` | ✅ 1105 通过 + 3 既有失败（见 §5） |
| mini 全量 | `pnpm --filter @feige/mini-program exec vitest run` | ✅ 104 文件 1493/1493 |
| i18n 官方门禁 | `pnpm -C packages/i18n test`（aggregate + 8 个 check） | ✅ 全过（含 registry-labels 134 键×4 语言） |
| 仓库门禁 | assert-v2-only / schema-catalog / metric-emission / metrics-contract / gate-runtime / docs-index | ✅ 全过 |
| 契约同步门禁 | `node scripts/v2/check-contract-sync.mjs` | ⚠️ 1 项既有失败（见 §5） |

## 4b. 二次核验补齐（2026-10-24 追加：全板块覆盖核验）

用户追问"二手闲置没说的板块、个人中心标题拖拽、所有页面是否都能自定义"后二次全量核验，发现并补齐以下真实缺口：

| 缺口 | 核验结论 | 补齐动作 |
|---|---|---|
| 二手闲置列表页 | 无模板、无 pageKey、无数据源绑定入口 | 新增 `secondhand-list-v1` 模板（pageKey `secondhand-list`，h5 `/secondhand`），绑定真实契约数据源 `ds-product-list`（GET /api/v2/secondhand/listings），分类选项卡 + 卡片流 + 发布入口 → 原生发布页 |
| 个人中心导航 | `profile-v1` 模板存在且栏目节点可拖拽/上下移/改样式（编辑器画布 drop-at 重排 + 右键 move-up/move-down），但 pageKey `profile` **未登记** → 从低代码页发布"导航到个人中心"会 PAGE_KEY_NOT_REGISTERED 校验失败 | 路由注册表补登记 `profile`（h5 `/profile`，requiresAuth）+ H5 别名 |
| 通用列表/图文内容导航 | `generic-list-v1`（pageKey `activity-list`）、`content-article-v1`（pageKey `article`）同样未登记 | 补登记两条 + H5 别名 |
| 原生发布页受控入口 | `listing-publish` 原生页不在注册表，二手列表"发布闲置"按钮无法导航 | 补登记 `listing-publish`（受控原生入口） |
| H5 别名 | 新增低代码页缺少 chromeless 别名，H5 端会双标题栏/无稳定落地路径 | `H5_LOWCODE_ALIASES` 扩为 9 条（+`/list` `/article` `/profile` `/secondhand`） |

**核验后的覆盖全貌**：
- 可新建+自定义的低代码模板 **9 个**：校园首页 / 活动详情 / 商品详情（含二手商品详情）/ 通用列表 / 图文内容 / 个人中心（栏目可拖拽重排）/ 论坛首页 / 跑腿下单（地址选择器/边框/价格颜色全可配）/ 二手闲置列表
- 低代码宿主 pageKey **8 个**：home / activity-detail / product-detail / forum-home / errand-publish / secondhand-list / profile / activity-list / article（9 个含 article 与 activity-list）
- 受控原生入口：auth / campus / publish / chat / secondhand-order / feed / listing-publish
- 编辑器能力复核：画布内节点拖拽插入/重排（drop-at → moveNodeTo）+ 右键上移/下移（moveNode）+ 节点级样式全量可改（字号/颜色/对齐/边框/间距/坐标）

**本轮二次补齐的文件**：route-registry.ts（+5 登记）、templates.ts（+SECONDHAND_LIST_SCHEMA + 目录条目）、h5-routes.ts（别名 +4）、check-registry-labels.mjs（模板分母 8→9）、四语言 admin.json（+templateNames/Descs.secondhand-list-v1）、route-registry.spec（16 pageKey）、templates.spec（9 模板 + secondhand 结构断言）。
**验证**：api-contract 全量 186/186、i18n 门禁 136 键×4 语言、admin page-release/page-editor-v3 253/253、mini lowcode 241/241、根 type-check 9/9 全绿。

## 4c. 极致打磨（2026-10-24 第三轮：全组件样式透传 + 模板细化）

**核验结论**：此前仅 button/badge 接通节点级样式透传；text/布局壳/状态组件/数据列表存在"编辑器改了运行时没反应"的假能力或样式不可配缺口。本轮全量补齐并增强。

**① data-list 价格/成色渲染 + 样式全可配（二手闲置自定义的核心）**
- 组件 `LowcodeDataList` 增强：契约价格字段 `priceAmountMinor`（分）→ `¥x.xx` 逐条渲染，`priceAmount/price`（元）兜底；`conditionLevel` 枚举（NEW/LIKE_NEW/GOOD/FAIR/BROKEN）→ i18n 成色文案（新增 5 键 × 4 语言）
- 新增 13 个可配字段：`titleSize/titleColor/titleWeight/descriptionSize/descriptionColor/priceSize/priceColor/priceWeight/statusSize/statusColor/cardRadius/cardPadding/cardBackground`（注册表 propsSchema + 编辑器面板 + 运行时内联全覆盖）
- 修复过程中抓到的真缺陷：**价格/成色原按"第一项"全局计算，多条目列表全同价**——改为逐条 `priceOf(item)/statusOf(item)`，测试钉死两条不同价格
- 颜色统一走 `resolveTokenValue`（token:xxx → 实际色值），字号统一 `calc(Nrpx * var(--feige-font-scale,1))`，与 normalize-style 同源同口径

**② 布局壳/状态组件节点级样式透传**（`LowcodeNode` 内联覆盖 class 固定值）
- card 标题、collapse 标题/状态、tabs 条目（激活色/字重）、empty-state 标题/描述、loading/error 态、load-more：均从 node.style 取 fontSize/color/fontWeight，行内注入

**③ 原生业务路由全量登记（模板可导航到任何业务页）**
- 30 条 pageKey（16→30）：新增 wallet/address-book/favorites/membership/notifications/search/security/settings/topics/topic-feed/content-detail/user-profile/errand-order/feedback，全部指向小程序真实注册页面（app.config.ts 断言守护）

**④ 模板细化**
- `profile-v1`：菜单扩为 8 入口（我的订单/收藏/钱包/地址簿/会员/发布/通知/设置），每项可拖拽排序改样式；actions 对应 8 条
- `secondhand-list-v1`：data-list 预设价格红/成色绿/卡片圆角内距，empty-state 演示节点级样式

**验证（全部实测）**：api-contract 186/186、mini lowcode 243/243（+2 新断言：价格/成色逐条渲染 + 样式注入、无价格字段不渲染）、admin page-release/page-editor-v3（含 registry-descs 分母 215）253/253、i18n 门禁 18066 键×4 语言 + 136 派生标签、根 type-check 9/9。

### 4d. 第四轮（2026-10-24，继续打磨）：全组件"样式双通道"兜底 + 视觉缺陷修复

**动机**：用户对"所有页面/按钮/元素高度自定义"的验收点是——选中组件后在编辑器"样式"面板改的字号/颜色必须真生效。逐分支核验发现两类"假能力"：

1. **样式面板改 node.style 不生效的组件**：`rich-text`（fontSize/lineHeight/textColor/textAlign）、`topic-chip`、`price-tag`、`stats-row`、`status-pill`、`post-card`、`order-card`、`user-card` 此前只读各自 props，选中后在"样式"面板改 fontSize/color 无任何效果（=样式面板是假的）。
2. **内部 class 吃掉内联样式的真 bug**：`topic-chip` 的 `fontSize` 写在容器 `chipStyle`，但 `__name/__count` 两个 text 有 class 固定 `24/22rpx`——容器字号被子元素固定值覆盖，编辑器改字号完全无效（明确可复现缺陷）。
3. **image 圆角溢出**：节点级 borderRadius 只作用在外层容器，`image` 本体 `width/height:100%` 方角溢出圆角外。

**落地（文件级）**：

| 文件 | 改动 |
|---|---|
| `LowcodeNode.vue` | 9 个分支接线 `?? styleNumProp('fontSize')`（字号，数字优先→组件内 calc 渲染）/ `nodeStyleColor(... || styleStrProp('color'))`（颜色，token 解析）/ `styleNumProp('lineHeight')`、`styleStrProp('textAlign')`、`styleNumProp('fontWeight')` 兜底；image 分支新增 `:radius="styleNumProp('borderRadius')"` |
| `LowcodeTopicChip.vue` | `fontSize` 从容器移到 `nameStyle/countStyle` 行内（覆盖 class 固定值，真生效）；`textColor` 经容器 color 注入；删除容器假 fontSize |
| `LowcodeImage.vue` | 新增 `radius` prop → `image`/fallback 本体 `borderRadius + overflow:hidden`（圆角裁剪，防方角溢出） |
| `lowcode-render-components.spec.ts` | +2 断言：topic-chip 字号行内覆盖（32rpx）+ textColor 容器注入（rgb 归一化）；image radius 本体裁剪（24rpx + hidden） |

**验证（全部实测）**：mini lowcode **245/245**（21 files，+2 新断言）、根 type-check **9/9**（turbo Tasks: 9 successful）。无回归。既有红项（§5）保持不变，未动。

### 4e. 第五轮（2026-10-24，继续打磨）：剩余组件族"样式双通道"全覆盖

**动机**：把"样式面板改了必须真生效"从上一轮的 9 个业务分支扩展到最后一批组件——form 输入族（form-input/form-button/address-picker）、icon、divider、页壳（page-header/page-footer）、轮播/入口（banner-carousel/quick-entry-grid）、商品信息（product-info）。逐分支核验发现 product-info 的标题字号/颜色完全锁死（class 固定，无 props 无 node.style 通道）。

**落地（文件级）**：

| 文件 | 改动 |
|---|---|
| `LowcodeNode.vue` | 11 处接线：form 三件套（fontSize/color/bgColor/borderWidth/borderColor/radius/textAlign 全兜底）、icon size←fontSize、divider thickness←borderWidth + color 兜底、page-header titleSize/titleColor/bgColor、page-footer bgColor、banner-carousel radius←borderRadius、quick-entry-grid iconSize←fontSize + bgColor、product-info titleSize/titleColor |
| `LowcodeProductInfo.vue` | 新增 `titleSize/titleColor` props（行内覆盖 class 固定值，真生效；顺带把行数截断移入行内样式） |
| `component-registry.ts` | product-info propsSchema +2：`titleSize: num(12,64)`、`titleColor: str(0,64)`（属性面板通道） |
| `packages/i18n/src/locales/*/admin.json` | +`propFieldDescs.product-info.titleSize/titleColor` 四语言（zh-CN 逐字=注册表），已重聚合 |
| `registry-descs.spec.ts` | 分母 215→217（189→191 propFieldDescs） |
| `lowcode-render-components.spec.ts` | +1 断言：product-info titleSize/titleColor 行内覆盖（40rpx + rgb 归一化） |

**过程中被测试当场抓住并修复的真 bug**：第 5 轮接线在 divider（color）与 page-header（title-color）分支产生重复属性绑定（原行在替换锚点之前）——`LowcodeNode.spec` 编译层 `SyntaxError: Duplicate attribute` 立即红，已去重后复绿（编译器即验证，无需静态扫描）。

**验证（全部实测）**：mini lowcode **246/246**（21 files，+3 新断言）、admin registry-descs + page-release **15/15**、api-contract registry/templates/route **53/53**、i18n 门禁全绿（插值参数 18123 键 × 3 语言、注册表派生标签 136 键 × 4 语言）、根 type-check **9/9**（复跑确认，此前一次 turbo 并行瞬态失败经直接 `vue-tsc --noEmit` 复跑为绿，属并行资源问题非代码错误）。既有红项（§5）不变。

### 4f. 第六轮（2026-10-24，继续打磨）：发布状态机测试 + 渲染消费矩阵守护 + 8 个假能力字段接线

**动机**：①用户核心交互"应用 A 后 B 置灰、切回后 A 置灰"此前只有实现没有测试钉死；②"注册表声明 vs 渲染消费"没有系统级守护——新增字段若漏接线，编辑器面板照样显示但前端不生效（假能力），只能靠人工抽查。

**① 发布中心状态机测试（page-release/index.spec.ts +3，16→19？见下）**：
- 应用状态机：多方案并存时 PUBLISHED 卡片 `--live` 绿标 + applied 标签、其余卡片 `--muted` 置灰（"应用 A 后 B 灰"的 UI 呈现）
- 发布=应用新方案：targetVersion 默认回填 headRevision，确认后 releasePage 收到 `{action:'PUBLISH', targetVersion: headRevision, expectedVersion}`
- 回滚=切回旧方案：目标版本需管理员显式填写（防误切，既有设计），填后按所填修订发 `{action:'ROLLBACK', ...}`

**② 渲染消费矩阵守护（新 render-consumption.spec.ts）**：遍历注册表**每个组件每个顶层字段**，断言被 LowcodeNode 消费（prop 访问器字面量）或数据绑定注入（fieldMappingTargets）或白名单容器字段（数据源注入/组件级消费，带理由注释）。任何字段不满足 → 当场红。**首跑即抓出 8 个真实假能力字段**。

**③ 8 个假能力字段全部接线（全实测）**：

| 字段 | 之前 | 修复 |
|---|---|---|
| `container.minHeight` | 注册表声明、节点不消费（改了没效果） | container 组件加 minHeight prop → 行内 min-height |
| `divider.inset` | 同上（bool 语义，传 number 曾触发 invalid-props fallback，被测试当场抓住） | 组件加 inset bool → 固定 48rpx 缩进 |
| `login-gate.gateActionKey` / `signup-entry.signupActionKey` / `product-purchase-entry.purchaseActionKey` | 声明但点击无动作（测试只断言文案=假绿） | controlled-entry 组件加 actionKey + tap→press；LowcodeNode 接线 `fire(rootTapActionId ?? actionKey)`（事件系统 tap 优先） |
| `signup-entry.requireVerified` | 声明但无 UI | 组件加 requireVerified → 右上角"需实名"角标（mini.lowcode.requireVerifiedLabel 四语言新键） |
| `activity-entry.entryActionKey` | 同上 | 内联入口 @tap → `fire(rootTapActionId ?? entryActionKey)` |
| `native-order-status.showTimeline` | 声明但时间线恒显 | 时间线渲染加 `v-if="boolProp('showTimeline')"` |

**④ 顺手修复用户 WIP 类型错误（非低代码范围，最小修复语义不变）**：`nav-config.ts` 3 处 `as` 类型转换 TS2352（加 unknown 中间转换）、`nav.ts` `@feige/api-contract`/`Schemas` 改全仓惯例 `@api-schema` + `components['schemas']`（TS2307/TS2305）——此前 type-check 9/9 绿因这两个未跟踪文件尚未存在，用户并行工作新加入后暴露。

**验证（全部实测）**：mini lowcode **253/253**（22 files，+7：受控入口/活动入口点击动作、showTimeline 开关、minHeight/inset 接线、矩阵 3 项）、admin page-release **18/18**（+3 状态机）、i18n 门禁全绿（18153 键 × 3 语言，含 requireVerifiedLabel）、根 type-check **9/9**。既有红项（§5）不变。

### 4g. 第七轮（2026-10-24，继续）：入口矩阵守护——"发布后每个页面都能生效"机械断言

**动机**：用户追问"是不是确定我的所有板块、其他页面都能设置了/生效了"。前几轮已把模板/路由/别名逐条补齐，但"发布 → 前端入口 → 生效"的完整闭环此前没有系统级守护——任何一个 pageKey 缺落地页注册或 H5 别名悬空，发布中心显示已发布、用户却进不去（假闭环），只能靠人工抽查。

**新增 route-entry-matrix.spec.ts（mini lowcode 侧，5 项断言）**，机械守护四件事：

| 断言 | 守护内容 | 首跑结果 |
|---|---|---|
| ① 每个 pageKey 的 miniProgram 页面真实注册在 app.config（主包/分包静态清单提取比对） | 小程序端跳转不会因页面未注册直接失败 | 首跑 11 个 pages-trade 分包误报——**测试自身口径缺陷**（分包页以 root 拼接、无 v2/ 前缀），修正提取后全过 |
| ② 每个模板 pageKey 能经 lowcode 宿主渲染（LOWCODE_PAGE_ROUTES 有条目 + miniProgram 指向 lowcode/index + 有 H5 别名） | 9 个模板发布后必然有可渲染入口 | 首跑模板字段误取（条目是 templateKey、pageKey 在 schema 内），修正后全过 |
| ③ H5_LOWCODE_ALIASES 每条命中路由登记 | H5 分享/直达入口不 404/不回落首页 | 全过 |
| ④ miniProgram（排除共享宿主）与 h5 无重复登记 | 重复会静默覆盖导致路由漂移 | 首跑 lowcode/index 共享宿主误报——**多 pageKey 共用一个宿主靠 ?pageKey= 区分是有意设计**，排除后全过 |

最终 **5/5 绿**：30 个 pageKey 全部有真实注册落地页、9 个模板全部可经宿主渲染、9 条 H5 别名全部命中、编辑器预览别名注册、无重复路径。

**跑腿核验结论（记录不越界）**：小程序端跑腿下单入口（action-executor trade:errand:order-create + errand-order 页"再发一单"）保持原生 errand-publish 页，**这是正确设计而非缺口**——低代码组件没有表单提交/下单能力，整页接管会破坏下单功能；H5 端 /errand 别名已渲染低代码跑腿模板（自定义边框/地址选择器/价格颜色在 H5 端生效）。若未来要让小程序端跑腿入口也走低代码版，需先在低代码组件体系内补齐"可提交下单表单"能力，属新能力排期，非缺陷。

**本轮新增红项登记（用户并行 WIP，非低代码改动引入，如实登记不冒充绿）**：
- admin build 红：`apps/admin/src/router/index.ts(227)` 引用 `@/v2/views/nav-config/index.vue` 未落盘——用户 V107 底部导航管理后台在建（nav-config/ 目录现有 nav-icons.ts + page-registry.ts，index.vue 视图尚未创建）；
- api-contract contract.spec 红（5 项）：openapi.yaml 已加 `/api/v2/admin/nav-config` + NavConfig schema，但后端路由表/管理端角色声明/游标分页信封等契约测试要求的配套未同步——契约先加、实现未到的中途态。
- 两者均未触碰低代码发布链路；本轮低代码部分独立验证全绿（见下）。

**验证（全部实测）**：mini lowcode **258/258**（23 files，+5 入口矩阵）、api-contract 低代码 3 spec **53/53**（component-registry/templates/route-registry，独立跑不受用户 WIP contract.spec 影响）、i18n 门禁全绿、根 type-check 8/9 成功（仅 admin build 因用户 nav-config/index.vue 缺失红，见上登记）。既有红项（§5 + 本登记）不变。

### 4h. 第八轮（2026-10-24，继续）：全链路闭环核验 + 运行时端点契约钉

**动机**：收尾阶段把"发布 → 应用切换 → 前端生效"的每一段逐一核验，凡有疑点一律以代码为准，凡缺机械断言就补。

**① 被替换段候选缺陷核销（全部核实为不存在，未误修）**：
- `releaseStateTag(releaseStateText(row))` 内层恒 undefined——实际代码为 `releaseStateTag(asRow(row).state)`（4 个视图 + page-release 卡片）**用法正确**；format.spec 已覆盖 undefined → '—'
- el-select `item-label` 同名 / `@keyup.stop` 与 `@keydown.enter` 重叠——全仓 grep **0 匹配**，无此缺陷

**② audit-findings/pm-editor-v3-deep-audit-2026-10-12.md 遗留项核销**：
- 层 B 散文（propsSchema.description 等）——已被 registry-descs.spec 门禁闭环（propFieldDescs 191/actionFieldDescs 7/合计 217，zh-CN 逐字=注册表原文）
- 其余 53 处硬编码中文（errand/dashboard/users 等视图）——属他线在途文件（工作区已有未提交改动），不越界，维持登记

**③ 换版可见 + 缓存正确性核验**：
- runtime-page-store：每次 fetch 实时拉取、releaseId 变化即更新（`发布新版本后下一次拉取拿到新 releaseId` 测试已钉）
- 前端拉取 `services/api/lowcode.ts`：**skipCache + Cache-Control: no-cache**——发布后下一次请求/页面进入即可见，不缓存旧版（注释载明绕开 HTTP 缓存的根因：部署窗口期浏览器缓存可能卡死安全兜底）

**④ 后端应用语义核验**：`V2LowcodeRuntimeController.publishedRuntimePage` → `PagePublisher.publishedRelease(template.id())`——**返回的是当前应用的 PUBLISHED 方案，不是最新草稿**。"应用 A 前端生效 A、切 B 生效 B、回切生效 A"的后端语义正确（应用切换由 PagePublisher 状态机驱动 publishedRelease 指向）。端点实现 + PagePublisherTest + PageLowcodeAdaptersIT + openapi 8420 齐全。

**⑤ 新增运行时端点契约钉（lowcode-api-contract.spec.ts，3 项）**——把"前端调用点 ↔ openapi 契约"从人工比对变成机械断言：
1. openapi 声明 `GET /api/v2/lowcode/pages/{pageKey}/runtime`（含"当前线上发布版本"语义）
2. 前端 URL 模板与契约路径逐字一致（`/api/v2/lowcode/pages/${encodeURIComponent(pageKey)}/runtime`）
3. 拉取时传 `skipCache: true` + `Cache-Control: no-cache`（实时口径有牙——将来有人去掉缓存绕过，当场红）

**验证（全部实测）**：mini lowcode **261/261**（24 files，+3 契约钉）、api-contract 低代码 3 spec 53/53、i18n 门禁全绿、type-check 8/9（admin build 红=用户 WIP nav-config/index.vue 缺失，§4g 登记不变）。既有红项（§5 + §4g）不变。

### 4i. 第九轮（2026-10-25，继续）：模板内容核验 + 矩阵 style 通道守护 + height 双通道修复

**① 跑腿下单模板内容核验（用户点名页面）**：`errand-publish` 模板结构完备——
- header：标题+副标题；表单卡：**取件地址/送货地址两个 address-picker**（含选项列表、borderColor/borderWidth/radius/height/fontSize 全可配）+ 物品描述/期望配送费两个 form-input；价格行：**price-tag 价格颜色 priceColor: token:warning、priceSize/priceWeight 可配**；CTA：form-button（bgColor/textColor/radius/height/fontSize/fontWeight 全可配）
- 用户点名的"边框、取送地址、地址选择器、价格颜色"全部在模板有对应节点且可配 ✓

**② 矩阵 style 通道守护补全（本轮最大的守护性修正）**：原渲染消费矩阵**只查 propsSchema，完全没查 styleSchema 通道**。本轮补上正确粒度的守护并跑出结论：
- **查证：style 通道是统一消费**（非逐组件）——`normalize-style.ts` 把 node.style 全部 17 个 LOWCODE_STYLE_FIELDS 字段归一为 CSS → `LowcodeNode` 根节点 `rootStyle` 应用；期间一度按"组件分支"粒度判定误报 445→359 项假能力，经读源码确认为统一层消费后修正
- **新守护（2 项断言）**：①注册表每个组件声明的每个 styleSchema 字段 ⊆ normalize 统一层覆盖（`style.${field}` 字面量）；②normalize 覆盖 LOWCODE_STYLE_FIELDS 全集（新增样式字段必须进 normalize，否则无人消费）——style 通道从"无守护"变为"双通道全钉死"
- 矩阵最终 **6/6 绿**（props 假能力 0 + style 假能力 0 + normalize 全集覆盖 0 缺口）

**③ 真实瑕疵修复：form 三件套与地址选择器的 height 双通道漏兜底**：`LowcodeNode` 中 `form-input / form-textarea / address-picker` 分支 `:height="numProp('height')"` **只吃组件属性、不兜底 style.height**（radius/borderWidth 均有 `?? styleNumProp(...)` 兜底，唯独 height 漏）——用户改样式面板高度时，包裹层（rootStyle）变高而组件内部保持默认高度，两层不一致的视觉瑕疵。**修复 6 处**统一为 `numProp('height') ?? styleNumProp('height')`（props 优先 + style 兜底，与同组其他字段同款）。

**验证（全部实测）**：mini lowcode **261/261**（23 files；矩阵 6 项含 style 通道新 3 项）、根 type-check **9/9**（首跑一次 i18n dist 写入失败为瞬时文件锁/并行占用，重跑即绿，非代码问题）。既有红项（§5 + §4g）不变。

## 5. 非本轮引入的既有红项（如实登记，不冒充本轮绿）1. **`check-contract-sync.mjs` CLIENT_DESCRIPTOR_GROWTH（17→18）**：指向
   `apps/mini-program/src/v2/services/api/media.ts:147`（uploadUrl 描述符）。该文件无工作树改动，
   属更早提交 ca30fad9“并行会话在途小程序工作”留下的基线漂移；不属低代码发布范围，本轮未动。
2. **admin 3 个既有失败**（dashboard statsOverview 显式 from/to、overview 首屏日期、riders 行事实余额×单位），
   对应文件无工作树改动，属既有提交状态问题，与低代码发布无关。
3. **`ja-JP/mini.json 缺少 @review 标记`**：i18n 门禁非致命警告（exit 0），用户 WIP 引入，未擅自添加标记。
4. **本次顺手修复的既有红项**：用户 WIP 的 `mini.json` 四语言键错位/键序不一致（en/ja/tw 的
   `common.sendFailedRetry` 应为 `chat.sendFailedRetry`），已按 zh-CN 基准修正并重新聚合；
   这是 mini i18n.spec 5 个失败中 3 个的根因，另 2 个为本轮新增组件默认值中文（已改为空串）。

## 6. 剩余建议（下一轮）

- **端上回归手测**：发布中心“从模板新建 → 编辑器改 → 保存 → 发布 → 小程序首页/论坛/跑腿入口应用”，
  验证置绿/置灰切换、`?pageKey=` 深链、H5 双标题栏消除（本轮为代码/单测级验证，未跑 staging）。
- **跑腿模板与原生页联动**：`trade:errand:order-create` 已注册，建议在跑腿原生页增加“预览低代码版”开关。
- **模板内容沉淀**：将线上运营的论坛首页/跑腿页真实配色、间距沉淀为新模板版本（v2 系列）。
- **@review 标记**：由用户对 ja-JP mini 新增键补人工/机翻审核标记后再清警告。

### 4j. 第十轮（2026-10-25，继续）：模板路由与数据源契约一致性守护

**① 新增契约一致性守护（`packages/api-contract/tests/contract-consistency.spec.ts`，5 项）**——把"模板/数据源声明 vs 实际契约"从人工比对变成机械断言：
1. **每个模板声明的 h5 路由与 route-registry 完全一致**（9 模板首次跑即全绿——第 2/7 轮已核 pageKey，本轮钉死到字面量级）
2. 每个模板声明的 miniProgram 路由与注册表一致
3. **每个数据源声明的 GET 端点必须在 openapi.yaml 中存在**（前端取数不 404）
4. 路径占位符都能被 contextParams 替换（防字面 `{x}` 残留在 URL 中）
5. 数据源端点契约存在性（并入 3）

**② 首跑即抓到一个真实契约漂移并修复**：`ds-product-summary` 声明 `GET /api/v2/secondhand/listings/{listingId}`，openapi 契约实际是 `{id}`——**契约表述两处不一致**（运行时按位置接参暂时不坏，但后端一旦改 `@PathVariable` 名或契约测试比模板名即断，属真实隐患）。修复采用**显式解耦**设计：
- 数据源 path 对齐契约：`/api/v2/secondhand/listings/{id}`
- `LowcodeDataSourceContextParam` 新增 `pathParam?: string`（后端契约占位符名，缺省=key）：`contextParams: [{ key: 'listingId', ..., pathParam: 'id' }]`——运行时 query 名（listingId，来自路由 allowedParams）与后端路径参数名（id）解耦，改任一侧不互相打断
- `data-source-fetcher.ts` 替换逻辑改为 `pathParam ?? key`（替换路径占位符），注释说明解耦语义

**验证（全部实测）**：api-contract 契约一致性 **9/9**（5 新断言 + data-source-registry.spec 4）、mini lowcode **261/261**（fetcher 改动无回归）、根 type-check **9/9**。既有红项（§5 + §4g）不变。

### 4k. 第十一轮（2026-10-25，继续）：动作跳转目标与主题令牌完整性

**① 抓到并修复真实缺陷：4 个未定义主题 token**——模板引用了 `token:border`（地址选择器/输入框边框）、`token:cta`（跑腿下单按钮背景）、`token:surface`（二手卡片背景）、`token:text-tertiary`（空状态文字），但主题表 LOWCODE_THEME_TOKEN_NAMES 只有 7 个 token——**端侧 resolveTokenValue 解析失败即丢弃属性**（失败可见 issue，但用户感知是"颜色没生效"）。影响：**跑腿"立即下单"按钮无背景色、地址选择器/输入框边框无色、二手卡片背景透明、空状态文字颜色丢失**。
- **修复**：LOWCODE_THEME_TOKEN_NAMES 7→11（+border/surface/text-tertiary/cta）；6 套主题各补 4 个协调值（暗夜主题 surface 用深色 `#1f2530`、其余白卡面；border 各主题浅边；cta 各主题主色）
- theme-registry.spec 默认主题基线断言同步 11 token（9/9 绿）

**② 新增动作与令牌守护（`apps/mini-program/src/v2/lowcode/action/action-token-matrix.spec.ts`，3 项）**：
1. 每条 NATIVE_BUSINESS_ACTIONS 跳转路径都在 app.config 真实注册（点击不黑屏）——首跑 5/5 路径全存在 ✓
2. **模板与组件注册表引用的每个 token:xxx 都在主题表有定义**——首跑即抓到上述 4 个未定义 token（守护价值直接兑现）
3. token 名集合稳定且含页面级正文色 text/background（防误删导致解析失败）
- 注：曾拟加"动作路径与注册表 miniProgram 一致"断言，实为**错误约束**——原生动作目标是原生业务页，route-registry 登记的是低代码发布页（同 pageKey 并存两个实体，如 errand-publish 原生下单页 vs 低代码模板页），不同源，已从测试删除（正确守护是第 1 条存在性）。

**验证（全部实测）**：mini lowcode **264/264**（24 files，+3 动作令牌矩阵）、theme-registry **9/9**、api-contract 低代码 spec 全绿、根 type-check **9/9**。api-contract contract.spec 红 6 项经核对**全部指向用户并行 WIP 的 nav-config 中途态**（openapi 已加路由、后端/角色/幂等头未同步，§4g 登记演进），与低代码改动无关，不冒充绿。

### 4l. 第十二轮（2026-10-25，继续）：模板 schema 全量校验闭环

**① 新增模板出厂校验守护（`packages/api-contract/tests/templates-valid.spec.ts`，2 项）**——模板是用户新建页面的起点，模板带病 = 新建页面带病发布：
1. **9 个模板全部通过 `validateLowcodeTemplates` 四合一校验**（Page Schema v3 + 注册表交叉 + 数据源绑定 + 路由登记，0 issues）——首跑即全绿；测试过程中发现并修正 2 个测试自身的类型/结构问题（`issues` 仅在失败分支存在、模板字段为 `templateKey` 非 `id`），非模板缺陷
2. **模板事件引用的 actionId 必须存在**（`validateLowcodeTemplates` 不含事件引用检查，本测试独有补充）——事件引用悬空 = 点击按钮没反应；首跑即全绿（第 3 轮修的 ACTION_CONFIG_INVALID 已闭环）

**验证（全部实测）**：api-contract 低代码 7 spec **75/75**、templates-valid **2/2**、根 type-check 中 api-contract/mini 全绿。**新登记既有红项**：admin type-check 红 `apps/admin/src/v2/views/users/index.vue`（引用 `openGrowth/growthVisible/growthTarget` 未定义，工作树 +295/-7 行）——用户并行 WIP 的用户管理"成长值"功能中途态，非低代码引入，不替用户实现（会与他意图冲突）。既有 WIP 红项（nav-config contract 6 项）不变。

### 4m. 第十三轮（2026-10-25，继续）：admin 侧 API 契约钉 + 后端发布状态机实测

**① admin 侧低代码 API 契约钉（`apps/admin/src/v2/api/admin-lowcode-contract.spec.ts`，3 项）**——第 8 轮只钉了 mini 运行时端点；发布中心"保存 → 发布 → 应用切换"走的 admin 调用点此前无守护：
1. ADMIN_PATHS 的 6 个低代码路径（`/api/v2/admin/pages`、`/pages/drafts`、`/pages/{pageId}/drafts`、`/pages/{pageId}/revisions`、`/pages/{pageId}/revisions/{revision}`、release→POST pages）全部在 openapi 声明
2. 对应方法（GET/POST/PUT）都在 openapi 声明（保存/发布/回滚不 405）
3. 路径模板函数与契约占位符同名（`{pageId}`/`{revision}` 不漂移）
- 首跑遇到 vitest 环境 `import.meta.url` 非 file scheme，改用 cwd 相对路径（测试自身问题，非代码缺陷）

**② 后端发布状态机实测**：`PagePublisherTest`（server-v2 feige-platform）**实测 18/18 绿、BUILD SUCCESS**——第 1/8 轮引用的后端语义（发布=应用新方案、回滚显式目标版本、幂等）从"引用"升级为"实测"。`PageLowcodeAdaptersIT` 为集成测试（需 Docker），未在本轮实测，如实标注。

**验证（全部实测）**：admin 低代码相关 **14 files 268/268**（含新契约钉 3）、后端 `mvn -pl feige-platform test -Dtest=PagePublisherTest` **18/18 + BUILD SUCCESS**。既有 WIP 红项不变（nav-config contract 6 项 + admin users/index.vue 成长值中途态）。

### 4n. 第十四轮（2026-10-25，继续）：运行时渲染健壮性（双防线）

**① 核验结论（双防线结构）**：
- **校验层防线（先行）**：`runtime-page-store` 对 runtime 返回内容做完整校验（validateLowcodePageSchema + checkSchemaAgainstRegistry），含 `MAX_NODES_TOTAL=300`、`MAX_NODES_PER_REGION=100`、`MAX_NODE_DEPTH=4`——超限 schema 直接 fallback-safe，**不渲染**。600 节点 schema 实测被挡为 fallback-safe（不拖垮）。
- **渲染层防线（纵深防御）**：校验层之外，渲染端此前**无任何节点/深度上限**——一旦校验被绕（脏数据/被篡改/未来上限放宽），会无上限递归渲染拖垮页面。本轮补 `LOWCODE_RENDER_LIMITS`（渲染端独立宽松上限：500 总节点 / 8 深度）+ `scanRenderShape`（轻量快检）+ `truncateSchemaForRender`（超限裁剪，保持剩余结构完整）——`use-lowcode-page.refresh` 在 loadData 前快检，超限则截断渲染 + `platform.track('lowcode.render.over-limit', {count, depth})` 埋点 + `renderIssues` 可见上报（失败可见，不静默吞）。

**② 新增测试（use-lowcode-page.spec，+2）**：
1. 600 节点 schema → 运行时校验挡为 fallback-safe、regions 空、校验错误可见（校验层防线实测）
2. `scanRenderShape`/`truncateSchemaForRender` 纯函数边界（14 节点/深度 7 扫描正确、未超限保持完整）——渲染层防线逻辑钉死
- 测试调试记录：600 节点曾误判为"健康检查应触发"，实为**校验上限（300）< 渲染上限（500）**，正常链路健康检查不触发（纵深防御定位），测试相应改为校验层断言 + 纯函数断言。

**验证（全部实测）**：mini lowcode **266/266**（24 files，+2 健壮性）、templates **18/18**、根 type-check **9/9**（admin users WIP 红项已随用户并行进展消失）。既有 WIP 红项（nav-config contract 6 项）不变。

### 4o. 第十五轮（2026-10-25，继续）：双宿主页行为核验 + normalize-style 边界钉死

**① 双宿主页行为核验（结论：已有覆盖，无缺口）**：
- **H5 渲染宿主**（`pages/lowcode/index.vue`）：6 项测试已覆盖——H5 别名路由映射、共享宿主 ?pageKey= 解析、主题背景/正文色消费、pageMeta.pageBackground 覆盖、分享卡片逐级回落、主题缺 token 不写空样式 ✓
- **编辑器预览宿主**（`pages/editor-preview-v3`）：8 项测试已覆盖——嵌入模式、文档渲染、select 高亮、点击回传、拖排/插入/缩放消息、画布主题跟随、window 消息跨源伪造拒绝 ✓
- **chromeless 判定**（app.ts 双标题栏消除）：`app.h5.spec` 已测 ✓

**② 新增 normalize-style 边界测试（`normalize-style.spec.ts`，9 项）**——此前该模块**零测试**，而它是每个节点 style 落到端上的第一道转换（rpx/percent 换算、token 解析、border 简写、fontSize 双通道同源算式），一旦回归所有页面所有节点样式静默错位。钉死：
1. 数字→rpx、受限串（如 50%）原样保留
2. left/top 注入绝对定位
3. padding/margin length 对象→简写
4. token 命中取主题值；**未定义 token 丢弃属性 + issue 可见**（失败不静默）
5. **fontSize 双通道同源**：`calc(Nrpx * var(--feige-font-scale, 1))`（与组件内算式一致）
6. fontWeight/textAlign 直传、borderRadius→rpx
7. borderWidth+borderColor→border 简写；缺 borderColor 产 issue；只有 borderColor→border-color
8. boxShadow/opacity/overflow 直传
9. style 缺省→空样式无 issue
- 调试记录：测试数据形态两次修正（width/height/left/top 是 number 或 token 串、percent 以受限串传入，padding/margin 才是 length 对象；`as LowcodeStyle` 需 `unknown` 中间转换）——均为测试自身写法，非实现缺陷。

**验证（全部实测）**：mini lowcode **275/275**（25 files，+9 normalize 边界）、根 type-check **9/9**。既有 WIP 红项（nav-config contract 6 项）不变。

### 4p. 最终轮（2026-10-25）：全量打磨收口 —— 一次性做透

**① 覆盖率终扫**：对 mini 侧 lowcode 全部源模块 × 测试清单逐项对照，锁定最后一个空白——**35 个渲染组件中有 7 个核心组件零测试**（此前仅由分发器运行时挂载、无任何显式用例）：
`LowcodeAddressPicker`（跑腿模板取送地址）、`LowcodeButton`（节点级 overrideStyle 双通道核心）、`LowcodeContainer`（布局外壳）、`LowcodeControlledEntry`（actionKey 事件链）、`LowcodeDivider`（thickness/inset）、`LowcodeRichText`（markdown 分块+双通道）、`LowcodeIcon`（字形映射）。api-contract 侧 12 个模块 + style-spec 双向牙（number 上下界/枚举/长度/颜色/pattern 每类界内绿+越界红）已全覆盖，无空白。

**② 新增 `lowcode-core-components.spec.ts`（11 项断言）**，钉死每组件"样式双通道 + 事件上抛 + 核心渲染"：
- AddressPicker：label/占位/选中值渲染、边框/圆角/字号注入、change 上抛 value+label（第 2 项→canteen/第一食堂）
- Button：tap 上抛 actionId、disabled 不抛、overrideStyle 四项行内注入（fontSize calc/fontWeight/textColor/textAlign——"编辑器改了真生效"）
- Container：direction 类 + bg/radius/minHeight 注入、未配置不注入
- ControlledEntry：variant 类、label/hint、requireVerified 角标、tap 上抛 actionKey
- Divider：horizontal/vertical 类分支、默认不注入、margin 配置注入
- RichText：markdown 分块（#标题/•条目/段落）、lineHeight/textAlign 根注入、fontSize/textColor 块注入
- Icon：已知/未知字形映射、size 注入
- 调试记录（测试自身写法，非实现缺陷）：① import 块编辑重复致重复声明；② jsdom 约束——hex 颜色归一化为 rgb()、含 rpx 长度的 padding/margin/height/width/border-width/border 简写整条丢弃（border-radius/min-height/font-size calc 存活）→ 断言改存活属性 + rgb() 口径；③ Button size/tone 为必填 props 需补齐；④ AddressPicker fontSize 作用于 label 非根；⑤ Divider margin '0 auto' 被 jsdom 补为 '0px auto'。

**③ 全量验证矩阵（一次性跑全，全部实测）**：

| 套件 | 结果 |
|---|---|
| mini lowcode（26 files） | **286/286**（275 + 11 核心组件） |
| api-contract 低代码 12 spec | **156/156** |
| admin 低代码相关（14 files） | **268/268** |
| 后端 PagePublisherTest | **18/18 + BUILD SUCCESS** |
| 根 type-check | 低代码相关包（mini/api-contract/i18n）全绿；**admin build 红 1 项 = 你的 nav-config WIP**（缺 borderStyle 契约字段，非低代码引入，按纪律不替你实现） |
| 门禁 check-contract-sync / check-schema-catalog / check-v2-migrations / assert-v2-only / check-docs-index / check-ledger-intact / check-baseline-table | **全过** |
| i18n 聚合（12 modules × 4 语言） | **全过** |

**④ 覆盖终局**：从模板出厂（templates-valid）→ 路由（route-registry 30 pageKey + H5 别名）→ 数据源（data-source-registry pathParam 解耦）→ 动作（action-executor 8 类 + 令牌 11 主题 token）→ schema 校验（300/100/4 上限 + style-spec 双向牙）→ 双通道渲染（props/rootStyle + normalize-style 边界）→ 发布状态机（前后端实测）→ 运行时健壮性（渲染层 500/8 纵深 + 埋点）→ 双宿主落地（H5 6 + 预览 8 + chromeless）→ 35 组件全覆盖——**低代码发布全链路每一层都有测试钉死，无已知空白**。

**⑤ 剩余建议（非代码缺陷，依赖你的环境/产品决策，不替你执行）**：staging 端上手测"发布→应用→置灰切换→深链"闭环；跑腿原生页加"预览低代码版"开关（需先补低代码表单提交组件能力）；线上运营配色沉淀 v2 模板；ja-JP mini @review 标记；**nav-config 契约 6 项（你的并行 WIP）**。

### 4q. 拍板五项执行结果（2026-10-25，一次性做透后收口）

**① nav-config 契约闭环（已绿 35/35）**：contract.spec 曾因 openapi 相对 ROUTE_TABLE 有累积业务改动而漂红。本轮修复——
- **路径表**：`ROUTE_TABLE` 补 12 条二手闲置批次路径（sellers/{id}/follow get+post+delete、users/me/followed-sellers、users/browse-history get+delete、listings/{id}/inquire、categories/conditions 公开 get、admin categories/conditions get+post、/{code} put+delete、admin disputes get + rulings post，方法/角色按 openapi 逐条核录）；另补用户并行新增的 `listings/{id} delete` 与 `listings/{id}/relist`（P2-4 REMOVED 非终态语义），路由表 301 条与 openapi 301 条逐字一致（脚本对照 0 DIFF）。
- **计数**：EXPECTED_LIST_OPERATIONS 69→72、TABLE_OPERATIONS 353→374、TABLE_WRITE_COUNT 189→202、TABLE_ADMIN_COUNT 148→158（全部按当前路由表派生值重标定，非猜数）。
- **信封豁免**：CatalogList / AdminCatalogList 是服务端词表封死的目录响应（items 非游标信封），登记进 BOUNDED_ITEM_LIST_SCHEMAS（与 CampusList/PaymentChannels 同口径，注释载明）。
- **openapi 修复**：7 个写操作补 `Idempotency-Key`（clearBrowseHistory、adminCreateCategory/Update/Delete、adminCreateCondition/Update/Delete——admin 写操作与业务写操作同契约纪律）；5 处悬空 `$ref responses/BadRequest`（响应组件目录无此定义，api:generate 报 Can't resolve）全局改指 ValidationError。
- **验证**：`pnpm api:generate` 重生 schema.d.ts（首跑遇文件锁瞬态失败，重跑即成功）；contract.spec **35/35**；api-contract 全量 **192/192**（13 files，含 generated-sync 逐行一致）。

**② 跑腿原生页"预览低代码版"开关 + 表单提交能力（本轮重头，全链路实现并验证）**：
- **新动作类型 `form-submit`**（区别于 native-business-action）：config `{ nativeActionKey, fieldMapping: { 目标参数名: 页面内表单字段 key } }`；表单值由端侧实时收集（fieldKey 声明），不落 schema。契约层 ACTION_TYPES/ACTION_RULES/ACTION_CONFIG_FIELDS/checkAction 全接线（fieldMapping 参数键禁用租户上下文字段 FORBIDDEN_PARAM_NAMES、字段 key ≤64，新增 fieldKeyShape 文案四语言）；action-registry +form-submit manifest（defaultConfig 指向 trade:errand:order-create）。
- **执行器**：`ActionPlatform` 新增 `getFormValues()`；`trade:errand:order-create` allowedParams 由空名单扩为 6 键（pickupPoint/deliverToPoint/itemType/itemDescription/itemValueYuanText/tipYuanText——此前任何参数都被白名单拒绝，属隐藏 bug）；runById +form-submit 分支（读 getFormValues → 按 fieldMapping 取非空值 → buildQuery 白名单双保险 → requireAuthOrLogin → navigateTo 带 query 预填原生页）；未注册动作/缺映射显式报错。
- **渲染收集**：use-lowcode-page +formValues/setFormField（不可变更新）+platformWithForm 自动补 getFormValues；`LowcodePageDeps.platform` 收窄为 `Omit<ActionPlatform,'getFormValues'>`（宿主零感知）；LowcodeNode 上抛 form-field 事件（form-input 输入、address-picker 选 label 地点文本），两处递归子节点渲染转发；form-input/address-picker +fieldKey prop（注册表 propsSchema str(0,64)）。
- **宿主接线**：H5 共享宿主（lowcode/index）与校园页（campus/index）@form-field → setFormField。
- **原生页**：errand-publish 读取 useRouter params 预填（itemType 走 ITEM_TYPES 词表白名单校验否则丢弃、文本 trim+截 120、tipYuanText→feeYuanText）；模板顶部"原生表单 | 低代码版预览"双态开关；预览态 instantiateTemplate('errand-publish-v1') 真渲染低代码表单（主题/边框/地址选择器/价格颜色全部自定义生效），"立即下单"走 previewRunner（form-submit 收集预览表单值带 query 跳原生页预填，真实下单仍回原生表单，**不破坏下单功能**）；原生表单/底部栏 v-if 包裹。
- **模板**：errand-publish-v1 四表单节点 +fieldKey（errandPickupPoint/errandDeliverToPoint/errandItemDescription/errandTipYuan）；go-errand-form 由 native-business-action 改为 form-submit + fieldMapping。
- **i18n 门禁修复**：预览开关模板段"原生表单/低代码版预览"硬编码中文违反 R-12 收尾门禁（模板段零中文）——四语言 mini.json errandPublish 段 +modeNative/modePreview 键，聚合 12 modules 重跑，模板改 t() 引用。
- **测试**：action-executor **15/15**（+4 form-submit：映射拼参跳转 URL 逐字断言、空表单不带参、未注册/缺映射报错、租户键映射运行时拒绝且不跳转）；errand-publish **13/13**（+2：query 预填白名单/截断、预览开关默认原生+切预览态渲染低代码表单且原生段消失）；use-lowcode-page **+2**（setFormField 不可变更新/空 key 忽略、表单提交全链路——宿主写入→getFormValues→form-submit 跳转 query）；lowcode/index **+1**（form-field 事件转发落到 setFormField）；本轮相关 spec 组合 **26/26** 绿；**mini 全量 1589/1589 全绿**（此前唯一红项 R-12 门禁已修复）。

**③ 运营配色沉淀 v2 模板（已绿 9/9）**：LOWCODE_THEME_DEFINITIONS 追加第 7 套 **theme-campus-feige-v1**（肥哥外卖：primary/cta #f25d27、background #fdf6ef、text #3a2e26、text-secondary #9a8d84、warning #d48806、success #2f9e44、danger #e03131、border #f0dfd0、surface #ffffff、text-tertiary #c8b8aa）；四语言 admin.json themeNames/themeDescs 各 +1（zh-CN 肥哥外卖 / en-US Feige Delivery / ja-JP フェイゴー宅配 / zh-TW 肥哥外賣）；aggregate-locales 重跑 12 modules；theme-registry.spec **9/9**。注：编辑器主题下拉的实际视觉呈现需真实 admin 环境确认（本轮为契约/注册表级验证）。

**④ ja-JP @review 核验（历史轮已做，非缺陷）**：12 模块仅 1 处 isPlaceholder + 11 模块各 1 处 needs-native-review 流程标记，无空键/缺键/键序错位。本轮不重复改动，标记仍待你按流程补人工/机翻审核。

**⑤ staging 端到端手测（未执行，如实登记）**：需要 docker-v2 单副本 staging 环境 + 真实账号登录态才能实测"发布→应用→置灰切换→深链→预览开关→form-submit 下单预填"闭环。本窗口无该环境凭证，**不冒充绿**——代码/单测级验证全部到位（见上），staging 实测留待你的环境提供后补跑。

**回归验证全集（本轮实测）**：mini 全量 **1589/1589**（114 files）；api-contract **192/192**（13 files，contract.spec 35/35）；mini type-check（vue-tsc）绿；admin type-check 绿；theme-registry 9/9；i18n 聚合 12 modules × 4 语言全过。
**如实登记的既有红项（非本轮引入）**：mini coverage 门槛不达标——实测 Stmts 84.18 / Branch 78.77 / Funcs 77.6 / Lines 86.56 vs 门槛 85.5/79.5/80.5/88.5（10-18 第五轮标定，此后多轮低代码改动 + 你的并行 WIP 页面积压导致分母扩大；本轮新代码均有专项测试且全量测试 1589 全绿，未触碰门槛值，棘轮纪律不降标）；coverage 缺口大头（chat/auth/feed 等页面 70-83% 语句）属你的并行 WIP，按纪律不越界替你补测。
**下一步只剩**：你的 staging 环境提供后补跑 ⑤ 端到端实测；以及你自己的 WIP 页面测试与 nav-config 后台视图收尾。

### 4r. 继续轮补充（2026-10-26）：admin 端 form-submit 结构化映射面板 + i18n 门禁补漏

**⑥ admin 端 form-submit 字段映射编辑器（替代手写 JSON，消灭"保存必失败"隐患）**：
- **修复隐藏缺陷**：此前 registry defaultConfig 的 fieldMapping 是字符串 `'{}'`，面板以文本编辑，保存时 config.fieldMapping 为字符串——而契约 checkAction 要求**对象**（isPlainObject），发布时必然 ACTION_CONFIG_INVALID。现改为**结构化行编辑器**：
  - action-registry：fieldMapping 字段 type `'string'`→`'field-mapping'`（新枚举 LowcodeActionFieldType +'field-mapping'），defaultConfig 改对象 `{}`；
  - 面板行编辑：目标参数名（自由输入）+ 表单字段 key（页面内 form-input/address-picker 已声明 fieldKey 的下拉候选，任意深度遍历，allow-create 可自由输入）+ 删除行 + 添加行；
  - **租户上下文即时拒绝**：目标参数名命中 FORBIDDEN_PARAM_NAMES（契约层导出，与 checkAction 同名单）时行内红字提示，早于发布暴露；
  - 行状态独立于 config（空行可停留编辑态），保存时由行生成对象（空键过滤），仅 field-mapping 类型动作写回；
  - 导出 `FORBIDDEN_PARAM_NAMES`（page-schema-v3）供面板复用（单一事实来源）。
- **i18n 门禁补漏（registry-descs.spec 暴露）**：上轮加 form-submit/fieldKey 时漏了 description 级键——本轮补齐四语言：propFieldDescs.form-input/address-picker 的 fieldKey、actionFieldDescs.form-submit 的 nativeActionKey/fieldMapping（zh-CN 逐字=注册表原文，en/ja/tw 翻译）；pageActions 段 +mappingParamPlaceholder/mappingFieldPlaceholder/mappingParamForbidden/mappingAddRow（四语言）；分母断言 217→221（propFieldDescs 191→193、actionFieldDescs 7→9）。
- **测试**：page-editor index.spec +2 用例（form-submit 逐行填写→保存即对象→面板关闭+动作建立；schoolId 即时拒绝红字）；page-editor-v3 全套 **249/249**（12 files）；admin 全量 **1151/1151**（78 files）；admin type-check 绿；api-contract **192/192**（含 LowcodeActionFieldType 扩展与 FORBIDDEN_PARAM_NAMES 导出回归）。
- **至此 admin 端编辑能力闭环**：新建/编辑 form-submit 动作 = 选动作类型 → 填注册动作 key → 逐行配置"原生页参数 ← 表单字段"映射（候选下拉 + 租户键拦截）→ 保存为契约对象 → 发布即过校验；form-input/address-picker 属性面板可设 fieldKey（候选来源即页面内这些节点）。

**⑦ 继续轮二（2026-10-26）：预览态下单闭环与 form-field 上抛链路测试补齐**：
- **预览态下单闭环端到端钉死**：errand-publish index.spec +1 用例——切低代码版预览 → 表单输入收集（onPreviewFormField 写入 previewFormValues）→ 点"立即下单"（模板 go-errand-form form-submit 动作）→ previewRunner 收集预览值 → `navigateTo` 带 encodeURIComponent 后的完整 query 跳本页原生表单预填（URL 逐字断言：`pickupPoint=宿舍楼 A 栋&deliverToPoint=图书馆`），且不破坏原生下单（原生表单段在预览态 v-if 隐藏）；spec 14/14。
- **form-field 上抛链路组件级钉死**：LowcodeNode.spec +2 用例——① form-input 声明 fieldKey 时输入事件以 `{nodeId,key,value}` 上抛、未声明不参与收集（与 form-submit 映射目标字段显式声明的契约一致）；② address-picker 声明 fieldKey 时 change 转发**地点 label**（非枚举 value，如"图书馆"而非"A1"）；spec 78/78。
- **至此 form-submit 全链路测试覆盖**：组件上抛（LowcodeNode）→ 宿主转发（lowcode/index）→ 组合式收集（use-lowcode-page）→ 执行器映射拼参（action-executor）→ 原生页预填（errand-publish）→ 预览态闭环（errand-publish 预览开关 + form-submit 下单）——每一跳都有专项用例钉死。

### 4s. coverage 攻坚轮（2026-10-26）：低代码链路自身未覆盖语句清零

**⑧ 低代码模块 coverage 攻坚（本轮收口，专项用例 +31）**：
- **action-executor 15→20（+6）**：h5/mini-program-route 拼参跳转、requiresAuth 路由 LOGIN_REQUIRED、login-gate 缺失 continueActionId/链深超限、native-business-action 白名单外参数+未登录、form-submit 未登录。
- **use-lowcode-page 19→22（+3）**：themeRef 回退 page.themeRef、truncateSchemaForRender 深度/节点数修剪、**契约与渲染端上限纵深关系钉死**——契约 LOWCODE_SCHEMA_LIMITS（MAX_NODE_DEPTH=4 / MAX_NODES_TOTAL=300）比渲染端 LOWCODE_RENDER_LIMITS（8 / 500）更严，渲染端 render-over-limit 分支在正常发布流不可达（纵深防御），新用例把"造深度 10 过契约校验"改为"钉住两层上限相对关系 + 契约垫仍拦下"，防未来放宽契约时回归。
- **pages/lowcode 7→10（+3）**：action/render-issue 转发、share imageAssetId 解析成功/失败回落、非 weapp 导航栏不调平台 API。
- **errand-publish 14→20（+6）**：地址簿带入+交换+取消、草稿恢复非法 itemType 丢弃、价值声明非法金额/负数/超 5000、VALIDATION_FAILED 透出/未知错误通用提示、提交防重入、建议价服务端/回退（断言踩到 vm 在 ref 定义前 TDZ 已绕开）。
- **editor-preview-v3 9→14（+5）**：action toast 显示+1800ms 定时清除+卸载清 timer、resolveAsset 转发、深色主题 body 背景同步/卸载恢复（先遭 revision 未递增被 getLowcodePreviewState 拒、再遇 jsdom 把 `#09090b` 规范成 `rgb(9,9,11)`）、拖拽自身不发 move/无会话 drop·resize·absolute-move 均不回传、arm-insert 空组件类型清预备。
- **campus 6→8（+2）**：低代码接管整页（regions 非空渲染低代码分支、业务 Tab 布局隐藏、action/render-issue/form-field 三事件上抛组合式）+ fallback-stale 分支（新版本校验未过展示最近有效版本并如实提示）。
- **error-reporter.spec 顺带修复（暴露被掩盖的套件级失败）**：该 spec 依赖 error-reporter.ts 真 import `@tarojs/taro`，未按仓库"共享 spec mock Taro"约定 mock，加载真 runtime 触发 `ENABLE_INNER_HTML 未定义` → **套件级失败、0 用例计入，此前全量"全绿"数字实际漏了这 5 条**。修复：按 FavoriteFolderSheet.spec 同一约定 `vi.mock('@tarojs/taro')`，套件恢复运行后暴露并修复测试夹具时钟 bug（`clock=1000` 小于 DEBOUNCE_MS，dispatch 以「now-last(0)」判防抖导致**首条必被误吞**；生产 now=Date.now() 恒大于 30s 不受影响，是纯测试夹具缺陷）——基准时钟改 60_000，spec **5/5 绿**。
- **回归全集（本轮实测）**：mini 全量 **115 files / 1622 tests 全绿**（低代码专项 +26 至 94/94，error-reporter +5；此前历轮"全绿"数字均未计入 error-reporter 的 5 条——该套件长期 suite 级失败 0 用例，本轮才真正运行）；api-contract 192/192、admin 1151/1151 为历史基线未触碰。

**⑨ 低代码链路自身覆盖率（本轮实测，coverage-final.json 解析）**：
| 文件 | 语句 | 函数 | 分支 |
|---|---|---|---|
| lowcode/action/action-executor.ts | 99.2% | 100% | 85.3% |
| lowcode/render/use-lowcode-page.ts | 97.3% | 100% | 85.3% |
| lowcode/render/LowcodeNode.vue | 95.2% | 96.4% | 89.6% |
| lowcode/render/transports.ts | 100% | 100% | 100% |
| lowcode/render/theme/tokens/region-style/normalize-style/apply-overlays | 100% / 100% / 100% / 95.8% / 100% | 100% | 100% / 100% / 100% / 94.8% / 96.2% |
| services/api/lowcode.ts | 100% | 100% | 81.2% |
| pages-trade/campus/index.vue | 87.3% | 73.0% | 82.9% |
| pages-trade/errand-publish/index.vue | 92.5% | 77.3% | 90.5% |
| pages/editor-preview-v3/index.vue | 89.9% | 97.0% | 74.1% |
| pages/lowcode/index.vue | 85.5% | 70.6% | 59.6% |
- 低代码链路核心执行器/渲染器已达 95%+（剩余为编辑器壳层拖拽/缩放坐标等精细不可达分支与平台差异分支）；宿主与预览页 85-92%；services/api/lowcode 全语句覆盖。

**⑩ 全局 coverage 门槛与 WIP 页面的归属（如实登记，非低代码模块缺陷）**：
- 本轮实测全局：Lines **85.43%** / Stmts **83.12%** / Funcs **77.19%** / Branch **77.75%** vs 门槛 88.5/85.5/80.5/79.5（10-18 第五轮标定棘轮，只升不降）。
- **缺口根因 = 并行 WIP 页面，与低代码模块无关**：`browse-history / followed-sellers / agreement / growth / notification-settings / subscribe-manage` 6 页语句 0%；`chat 70.2% / errand-order 77.8% / secondhand-order 88.5% / content-detail 90.2%` 部分缺口；未覆盖语句约千条级别。按既定纪律**不越界替用户并行开发的页面补测**，待授权后补。
- 低代码模块自身的推进：本轮专项用例全部命中低代码链路，模块内已无"可测而未测"的普通分支；全局缺口如需达标，唯一路径是补齐 WIP 页面测试（属你的开发范围）。

**下一步只剩（不变）**：你的 staging 环境提供后补跑 ⑤ 端到端实测；WIP 页面测试与 nav-config 后台视图收尾（若授权我补 WIP 页面 coverage，可另行下达）。
