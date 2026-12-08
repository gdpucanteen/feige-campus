# 低代码页面覆盖 · 第二、三批（页面控制 / 性能 / 表达力）

日期：2026-11-28　对象：`feige-campus` 页面装修平台 v3
性质：在 `2026-11-28-lowcode-deep-slice-review.md`（18 项修复）之后落的**第二、三批改动**，全部在工作树，未提交 git。
口径：所有数字来自本机命令输出；没有真机/真实浏览器验证的项单独标注"未验证"。

## 1. 结论先说

- **页面控制从 43/68 提到 51/75 个挂载点**，但这不是"每个页面都能低代码"：30 个整页 + 1 个自绘整页（campus）+ 13 个壳 + 7 个顶部运营位槽，仍有 24 个 pageKey 的业务芯是原生代码。
- **新增 7 个"顶部运营位槽"**，只接管原生页顶部一条可配区；未发布时槽位渲染为空，页面与改动前完全一致。这是"尽量控制"里成本最低、回滚最快的一步。
- **性能做了一处可感知优化**：发布中心空闲时预取编辑器路由（189KB / gzip 50KB），点"新建/编辑"不再等 chunk；运行时的 ETag + 304、服务端明文 LRU 是上一批已落的。
- **表达力补在按钮、容器和自带卡面组件上**：按钮新增受限图标、通栏、success、二次确认；容器新增 gap / align / justify / wrap；6 类内层卡面组件的背景/边框/圆角真正落到卡面。没有做任意 SVG、任意图标上传、任意 JS。
- **三个判断没有变**：暗色仍下架；表单/支付/聊天等写路径仍不低代码化；Repeater 与"逐组件样式语义矩阵"仍是主要缺口。
- 综合评分从 5.8 调到 **6.0/10**：覆盖和按钮有实打实增量，但没有质变，治理仍是 A、表达力仍是 C+。

## 2. 覆盖口径（按 pageKey 类型，不按"页面数"）

`route-registry.ts` 现在 75 条登记：

| 类型 | 数量 | 渲染方式 | 说明 |
| --- | --- | --- | --- |
| 整页低代码 | 30 | `miniProgram=/v2/pages/lowcode/index` | 发布后整页由 Schema 渲染；未发布/校验失败走宿主 fallback |
| 自绘整页 | 1 | `campus` 页内 `useLowcodePage('campus')` | 校园页自己的整页低代码分支，整页接管或原生 fallback |
| 壳（shell） | 13 | 原生页内 `<LowcodeShell page-key="*-shell">` | 只接管顶部/局部，业务芯硬编码 |
| 槽（slot，本批新增） | 7 | 原生页内 `<LowcodeShell page-key="*-slot">` | 只接管顶部运营位；未发布为空，无 fallback |
| 原生业务芯 | 24 | 原生代码 | 其中 15 个已有 shell/slot 覆盖局部；9 个没有新增挂点 |

合计 **51/75 有低代码挂载点（68%）**，24/75 业务芯仍原生。上一批口径是 43/68（30 整页 + 13 壳），本批多了 7 个槽，并救活 1 个此前永远发布不了的整页试点。

> 不要把 51/75 理解成"51 个页面都能装修"。7 个槽只覆盖一条顶部区；真正"整页可装修"是 30 + 1 个自绘整页。

### 2.1 新增的 7 个槽

| pageKey | 宿主页与行号 | 接管的区域 | 未发布时 |
| --- | --- | --- | --- |
| `favorites-slot` | `apps/mini-program/src/v2/pages-trade/favorites/index.vue:7` | 收藏页顶部公告/提示 | 空，原页面不变 |
| `notifications-slot` | `.../pages-trade/notifications/index.vue:8` | 通知页顶部运营条 | 空 |
| `membership-slot` | `.../pages-trade/membership/index.vue:7` | 会员页顶部权益提示 | 空 |
| `topics-slot` | `.../pages/topics/index.vue:7` | 话题广场顶部公告 | 空 |
| `topic-feed-slot` | `.../pages/topic-feed/index.vue:13` | 话题详情顶部活动条 | 空 |
| `listing-publish-slot` | `.../pages-trade/listing-publish/index.vue:15` | 二手发布页规则/公告 | 空 |
| `errand-publish-slot` | `.../pages-trade/errand-publish/index.vue:12` | 跑腿发布页计价说明 | 空 |

登记在 `packages/api-contract/src/lowcode/route-registry.ts:192-198`，挂载白名单在 `:213-237`；Java 侧 `LowcodeSchemaPrecheck.PAGE_ROUTES` 同步了 7 条（`:258` 之后），TS/Java 逐条 parity 测试通过。

**槽的语义约束**：`*-slot` 随宿主页同路径，但不是导航目标、不消费路由参数。`native-route-param-contract.spec.ts` 显式把 `*-slot` 排除出参数白名单比对；否则会出现"白名单为空 vs 宿主页读了 `notifyLayout`"的假冲突。

### 2.2 顺手挖出并修掉的 P1：校园页整页试点永远发不出去

`apps/mini-program/src/v2/pages-trade/campus/index.vue` 的低代码分支读的是 `useLowcodePage('campus-index')`，但 `route-registry.ts` 里只有 `campus`，没有 `campus-index`。后果是：

- 编辑器下拉选不到 `campus-index`；
- 就算绕过前端直接提交，Java `LowcodeSchemaPrecheck` 的 `PAGE_ROUTES` 也不含它，发布会以 `pageKey 必须是已注册页面` 拒绝；
- 这段整页低代码分支**从上线起就没有一条可发布的 Schema**，等于死代码。

修法：改用已登记的 `campus`（`campus/index.vue:5,197,200`），并把 `campus` 纳入 `MOUNTED_LOWCODE_PAGE_KEYS`（`route-registry.ts:213` 之后），编辑器才把它列为可渲染。契约测试新增 `isRenderablePageKey('campus') === true`。这是"页面控制"里最典型的假覆盖：代码看着支持，运营实际永远配不上。

## 3. "控制每个页面"到底能做到哪一步

用户问的是"每个页面能不能控制"。诚实的答案是：**不能，也不该现在硬做**。

- 30 个整页 + campus 自绘整页已经能整页换皮，这是主力。
- 13 个壳 + 7 个槽能换顶部/局部，已经是"低风险可配区"的极限。
- 剩下 24 个业务芯不建议低代码化：交易表单、支付、退款、聊天、发布校验都有原生状态机；把它们搬进 Schema 会造出第二套校验与第二套写路径，出错时无法判定哪套为准。

**第一个该怎么做（本批已按这个做）**：
1. 先给"天然适合运营改"的原生页加顶部槽（公告、活动、规则提示），不动业务芯；一个槽的改动 = 一行 `<LowcodeShell>` + 一条登记 + 一条测试。
2. 槽位必须"未发布为空"，不能有默认 fallback；否则后台没配也会改变线上页面。
3. 只有当一个页面的**整页**都能用现有 60 个组件表达、且不涉及写路径时，才升级成 `*-lowcode` 整页。
4. 编辑器 pageKey 下拉继续只列可渲染 key（`isRenderablePageKey`），避免运营把页面建在永不渲染的 key 上。

下一步若还要加覆盖，优先 `auth`、`feed`、`secondhand-order` 这类"展示为主"的页；不要再碰发布/支付表单。

## 4. 性能：这次强在哪、没强在哪

### 4.1 已落地

| 手段 | 位置 | 效果 | 证据 |
| --- | --- | --- | --- |
| 发布中心空闲预取编辑器 | `apps/admin/src/v2/views/page-release/index.vue:242-245` | 列表首屏后 `requestIdleCallback` 预取 `page-editor-v3`（189.24KB / gzip 49.65KB），点"新建/编辑"不再等下载；失败静默，真点进去路由会再取 | 最终 `vite build` 产物（`dist-audit4`） |
| 运行时 ETag + 304 | `V2LowcodeRuntimeController`（上一批） | 页面未变时省掉重复明文传输 | `V2LowcodeRuntimeControllerTest` 5 通过 |
| 服务端明文 LRU | 仓储按 `revisionId` 缓存 128 条 / TTL 60s（上一批） | 减少解密与 DB 回读 | 单测 |
| 渲染端硬上限 | `use-lowcode-page.ts` `LOWCODE_RENDER_LIMITS` 500 节点 / 深度 8 | 脏 Schema/被篡改 Schema 不会无上限递归拖垮页面 | 既有用例 |
| 图片懒加载 | `LowcodeImage.vue:43` 默认 `lazy-load` | 首屏不加载视口外图片 | 组件既有行为 |

本批构建实测（`apps/admin/dist-audit3`）：

- 241 个文件 / 174 个 JS / JS 合计 4.85MB(min) / 全量 5.42MB。
- `page-editor-v3` 189.24KB（gzip 49.65KB）；`templates` 218.38KB（gzip 41.17KB，独立 chunk，不再随共享 chunk 全站下载）；`page-release` 14.42KB（gzip 4.82KB）。最终构建共 241 文件 / 174 JS / 4.85MB(min)。
- 唯一 >500KB chunk 仍是 `index.esm-*.js` 780.5KB（wangeditor 核心，仅 `agreements` 路由动态加载），不是低代码编辑器。

### 4.2 试过但回滚

把钱包流水 / 二手订单 / 跑腿订单 / 骑手入驻 4 个重组件改 `defineAsyncComponent`，低代码 474 个用例里 4 个 `LowcodeNode` 用例在 jsdom 下挂载不到 async 组件，全部回滚为静态 import。**不要再用这个方案**：测试环境不 resolve 动态组件，等于用不可测换不确定的字节收益。

### 4.3 还能做但没做

- 编辑器路由级 `prefetch` 已有；再做"鼠标悬停预取"收益递减。
- 运行时客户端缓存（按 pageKey+routeContext 做 session 级）会引入"发布后不刷新"的投诉，暂不做。
- 组件级懒加载要换构建方案（Taro 分包/动态 Chunk），不是一行 `defineAsyncComponent` 能解决；未验证，不建议现在动。

## 5. 表达力：按钮与容器补了什么

### 5.1 按钮（`component-registry.ts:670-686`）

| 维度 | 改前 | 改后 | 自定义方式 |
| --- | --- | --- | --- |
| 文案 | 1-20 字 | 不变 | label |
| 尺寸 | small/medium/large | 不变 | size |
| 语义色 | primary/secondary/ghost/danger | + `success` | tone |
| 图标 | 无 | 6 个受限字形：arrow-right/close/location/clock/fire/star | iconKey |
| 通栏 | 无 | 占满父容器 | block |
| 二次确认 | 无 | 填 `confirmText` 后点击先弹确认框，取消不执行；弹窗异常按未确认处理 | confirmText |
| 禁用 | 有 | 不变 | disabled |
| 外观 | 5 个样式键 | 仍走全局 styleSchema | 背景/文字/圆角/边框/阴影等 |

渲染端 `LowcodeButton.vue` 用共享字形表 `render/icon-glyphs.ts:7-17`，`LowcodeIcon` 也改成同一张表，避免两套图标映射漂移。24 个既有按钮场景不传新字段时输出与改前一致（默认 `iconKey` 空、`block` false、tone 原值）。

二次确认为什么放在宿主壳而不是按钮组件里：渲染层不直接 import Taro，jsdom 用例才能脱离宿主跑；`LowcodeNode` 只把 `confirmText` 随 action 上抛（`LowcodeNode.vue` `onButtonPress`），`LowcodeShell.onAction` 用 `platform.showModal` 确认后再执行，取消/异常一律不执行（`confirm-action.ts` 单测覆盖）。

**为什么不做任意 SVG/图标上传**：图标来自后台配置，任意 SVG 会带脚本/外链风险；6 个受限字形够覆盖"箭头、关闭、定位、时间、热门、收藏"这类运营语义。要做更多，扩这张表并过安全评审，而不是放开上传。

### 5.2 容器（`component-registry.ts:355-369`）

新增 4 个布局 props：`gap`(0-64rpx)、`align`(start/center/end/stretch)、`justify`(start/center/end/between/around)、`wrap`(bool)。`LowcodeContainer.vue:24,57` 映射到 CSS `gap/align-items/justify-content/flex-wrap`；`LowcodeNode.vue` 绑定。之前只能靠 `direction` + 子节点 margin 拼布局，现在能直接做"两端对齐"、"等间距"、"标签云换行"。

**仍然不足**：
- 没有 Repeater/循环容器，列表只能靠 `data-list` 的固定模板；这是表达力 C 的主因，不是加几个 props 能补。
- 暗色仍下架；没有 hover/active/pressed 状态样式。

### 5.3 自带卡面的样式落地（P1-3 从"提示"变"真生效"）

上一批只对 6 类自带内层卡面的组件加了"背景可能被盖住"的提示，设置仍然看不见。本批把节点 style 直接路由到真实卡面：

- `post-card` / `order-card` / `user-card` / `notice-bar`：新增 `borderColor` / `borderWidth` / `radius` props；根样式用 `backgroundColor` + `border` + `borderRadius`，节点 style 的 `backgroundColor` / `borderColor` / `borderWidth` / `borderRadius` 全部落到卡面本体。
- `data-card`：新增 `bgColor` / `borderColor` / `borderWidth` / `radius`，根样式直接消费。
- `data-list` / `wallet-ledger-list`：卡片布局的每个 item 新增 `cardBorderWidth` / `cardBorderColor`；`cardBackground` / `cardRadius` 回退到节点 style。
- 绑定位置：`LowcodeNode.vue` 各组件分支；`LowcodeNode.spec.ts` 新增 `post-card` 用例，断言节点 `backgroundColor` 出现在 `.lowcode-post-card` 内联样式上（不是只落在外层）。

覆盖面：6 类"内层卡面"组件的背景/边框/圆角现在**真的看得见**；其余非容器组件的背景/边框本来就在外层生效。仍没做的是"每个组件 × 每个样式键"的完整矩阵（例如文本颜色是否该落到子文本、列表分割线颜色等），需要逐组件定语义，不能一刀切。

## 6. 按钮"每个都能自定义、多样化"的结论

- **能做的都做了**：同一个按钮现在可组合 3 尺寸 × 5 语义色 × 6 图标 × 通栏/非通栏 × 禁用/可用 × 是否二次确认，再叠加全局样式键；这已经是"装修级"的多样度。
- **做不到"每个按钮任意自定义"**：没有任意图标上传、没有任意 SVG、没有 loading 态、没有按钮级独立主题。前两个是安全取舍，loading 需要动作执行器支持异步结果（当前执行器是同步契约，硬做只会是假 loading）。
- 如果只问"现在够不够好"：**常规运营够用**，二次确认已补；离一线按钮还差 loading 一个真实状态，以及图标/形状的更细粒度。

## 7. 回归（本批实际跑过）

| 检查 | 结果 |
| --- | --- |
| `packages/api-contract` 全量 | 19 文件 / **251 通过**（含 TS/Java parity、slot 登记、原生参数契约） |
| mini `src/v2/lowcode` + `src/v2/pages` + `src/v2/pages-trade` | **1916 通过**（低代码 483，页面 1433；样式矩阵收口后已重跑） |
| admin 编辑器 + 发布中心 | 15 文件 / **299 通过** |
| admin `vue-tsc --noEmit` | EXIT=0（本批改动文件零类型错误） |
| mini `vue-tsc --noEmit` | EXIT=0 |
| Java `LowcodeSchemaPrecheckTest` | 37 通过，`BUILD SUCCESS` |
| `assert-v2-only` | 3227 文件，0 命中（最终工作树） |
| `check-contract-sync` | 通过，未登记差异 0 |
| `check-i18n-keys` | 2684 key × 4 语全解析 |
| admin `vite build` | 成功，产物见 §4.1 |

未跑/未验证：
- 真机与真实浏览器：7 个槽的视觉位置、顶部 safe-area、暗色（暗色已下架）未实测。
- 移动端低端机：预取编辑器是桌面后台行为，不影响小程序包体；小程序包体未重新测。
- 7 个槽的发布态：只验证了"未发布为空"的代码路径与单测，没有在 staging 发布一条真实 Schema 看渲染。

## 8. 下一步优先级（如果继续）

1. **P1**：逐组件样式生效矩阵收口（先禁用未实现键，再按热度补实现）；这是"看着有、其实没有"的最大来源。
2. **P1**：按钮 loading 真实状态（需要动作执行器支持异步结果，不能再做假 loading）；二次确认已完成。
3. **P2**：Repeater/循环容器；这是表达力从 C+ 到 B 的门槛。
4. **P2**：把剩余展示型原生页按"槽优先"继续加覆盖；写路径页面明确标注"不支持低代码"。
5. **P3**：编辑器首屏 920KB 的历史债，需要构建级拆分，不是本轮范围。
