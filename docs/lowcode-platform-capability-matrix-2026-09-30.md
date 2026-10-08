# 低代码平台能力差异矩阵（H5 / 小程序 / 编辑器预览 · 阶段0基线）

- **日期**：2026-09-30
- **分支**：`codex/lowcode-platform-foundation`
- **事实来源**：`apps/mini-program/package.json`、`apps/mini-program/config/index.ts`、`apps/mini-program/src/app.config.ts`、`apps/mini-program/src/v2/pages/editor-preview/**`、`packages/page-renderer-schema/src/**`、`apps/admin/src/v2/views/page-editor/**`、`docker-v2/nginx/conf.d/mini-h5.conf`
- **口径**：记录**当前真实能力**与 v3 目标差距。差矩阵中的"v3 规划"列为后续阶段的验收输入，不是现状声明。

## 1. 平台形态

| 维度 | H5 | 小程序（weapp） | 编辑器预览页 |
|---|---|---|---|
| 构建产物 | 同一 Taro 工程 `taro build --type h5`（`apps/mini-program/package.json:11-12`） | `taro build --type weapp`，主包 + `v2/pages-trade` 分包 | H5 构建内的一个页面 |
| 部署 | nginx 静态站点（`docker-v2/nginx/conf.d/mini-h5.conf`，dist 必须 `build:h5` 产物）+ 同源 `/api/v2` 代理 | 微信平台发布，走审核 | 随 H5 站点 |
| 路由 | browser 路由，`publicPath: '/'`（`config/index.ts:101-116`） | 页面路径注册制（`app.config.ts`） | `/v2/pages/editor-preview/index`，仅 H5 注册（`app.config.ts:16-18`） |
| API base | `TARO_APP_API` 空串=同源 | dev `http://localhost:8092` / prod `https://api.feige-campus.com` | 同 H5 |
| Schema 渲染运行时 | `BlockRenderer.vue`（17/56 block 类型实际渲染） | **不存在**（`parsePageSchema` 仅出现在 editor-preview） | 即 BlockRenderer 本体 |
| Schema 来源 | 编辑器 BroadcastChannel/postMessage 实时广播 | 无 | 广播（sourceId + revision 单调递增校验） |

## 2. 组件支持矩阵（现状 v2 block 模型）

`packages/page-renderer-schema/src/types.ts` 声明约 56 种 block；`BlockRenderer.vue:3-69` 实际渲染 17 种，其余落到"暂不支持的组件"占位（无静默渲染，符合失败可见原则）。

| 能力 | H5（BlockRenderer） | 小程序 | v3 规划（手册 §4） |
|---|---|---|---|
| 基础展示（text/title/image/notice/divider/spacer/grid/card） | ✅ | ✅（经 H5 预览间接） | 双端 manifest 化，版本+fallback 声明 |
| rich-text | ✅ 白名单净化（`BlockRenderer.vue:111-193`，script/iframe 整体丢弃） | 同左 | 受限 Markdown，禁原始 HTML |
| post-list/secondhand-list/errand-list/schedule-table | ✅ 静态结构 | 同左 | 改造为数据组件（DataList 系）+ 数据源白名单 |
| chat-entry/ai-chat-entry | ✅ 入口卡 | 同左 | 降级为受控业务组件（native-business-action） |
| button | ⚠️ 渲染为 disabled，不消费动作（`BlockRenderer.vue:15`） | 同左 | 动作白名单 + 事件绑定（v3 events[]） |
| carousel/video/tabs/countdown 等 ~39 种 | ❌ 占位 | ❌ 占位 | 按批次补齐，未支持端发布前阻断或声明 fallback |
| html 块 | ❌ 占位（无 XSS 直渲面） | ❌ | 永不开放（任意代码注入红线） |

## 3. 样式能力

| 维度 | H5 | 小程序 | v3 约束 |
|---|---|---|---|
| 单位 | CSS 全集 | rpx 为主 | 统一 `LengthValue{value, unit: rpx/px/percent}`，`units.ts` px↔rpx 换算复用 |
| 主题 token | 页面根变量注入（`editor-preview/index.vue:66-79`） | 同左 | `themeRef` + `token:` 前缀引用，token 清单随主题资产版本化 |
| 颜色/字号等 props | 无格式约束直进内联样式（`validation.ts` 只查结构与 URL） | 同左 | v3 颜色仅 `#RGB/#RRGGBB/#RRGGBBAA/token:xxx`；字号/圆角/透明度数值范围约束 |
| 暗色模式 | `darkmode: true` + `theme.json`（`app.config.ts:62-63`） | 同左 | token 必须双主题可用；暗色校验列入发布前检查 |

## 4. 动作能力（现状：无动作执行）

| 动作 | H5 | 小程序 | v3 规划 |
|---|---|---|---|
| navigate | ❌（GridItem.url/TagItem.url 声明未消费） | ❌ | 站内 pageKey / 登记路由；H5 `navigateTo` vs weapp `Taro.navigateTo` 适配器 |
| login-gate | ❌ | ❌ | 未登录进登录页，成功后回跳原动作（防开放重定向） |
| open-modal / copy-text | ❌ | ❌ | Taro.showModal / setClipboardData 双端一致 |
| call-phone | ❌ | ❌ | weapp `makePhoneCall`；H5 `tel:` 链接（需明确提示） |
| share | ❌ | ❌ | weapp `onShareAppMessage`；H5 `navigator.share` 或复制链接降级 |
| track-event | ❌ | ❌ | 统一埋点字段（页面/组件/动作/releaseId） |
| native-business-action | ❌ | ❌ | 仅引用注册动作 key（如 `trade:secondhand:order-create`），发布前核对注册表 |

## 5. 资源能力

| 维度 | H5 | 小程序 | v3 约束 |
|---|---|---|---|
| 图片校验 | `isSafeImageUrl`（`BlockRenderer.vue:195-200`）：https?:///相对/`data:image/` | 同左 | **收敛不一致**：schema 层统一 https + 对象存储 assetId/白名单域名，去掉 `data:image/` |
| actionUrl | 相对路径 / `tel:` / https 且 host ∈ `feige.com`+子域（`validation.ts:70-86`） | 同左 | v3 不再使用 block 内 actionUrl，统一走 actions[] 白名单 |
| 危险协议 | `javascript|vbscript|data|file:` 与 `//` 全拒（`validation.ts:254-266`） | 同左 | v3 全量字符串深扫：`javascript:`/`vbscript:`/`data:text/html`/`<script` |
| 资源域名白名单 | 上层仅有 feige.com 约束 | 同左 | 发布前校验对象存储域名清单，失败占位必填 |

## 6. 预览与同步通道

| 维度 | 现状 | v3 规划 |
|---|---|---|
| 编辑器→预览 | BroadcastChannel `feige-page-editor-preview`（同源）+ `window.postMessage(msg, '*')`（`preview-sync.ts:40`，无 origin 校验） | 保留实时预览，但 postMessage 改为目标 origin 显式校验 |
| 小程序真机预览 | 无 | 服务端草稿预览接口（授权用户可见），weapp 走同一运行时拉取链路 |
| revision 防回退 | ✅ 单调递增校验（`renderer.ts:26-42`） | 运行时以 `releaseId` 判定，拒绝旧版本静默回退 |

## 7. v3 实现缺口清单（进入阶段一/二的输入）

1. 小程序端 schema 渲染运行时完全缺失（最大缺口，阶段六真机验证的前置）。
2. 动作执行层缺失：button disabled、事件未消费——v3 events[] + 动作白名单需双端适配器。
3. 已发布 PageTemplate 的端侧拉取接口与消费代码不存在（后端管道已就绪，缺 `runtime` 类端点，属阶段五）。
4. `postMessage('*')` 与 `data:image/` 两处安全不一致，须在 v3 校验收敛。
5. 56-17=39 种已声明 block 无渲染实现；v3 按 manifest 重新登记，未实现组件不得出现在面板（阶段二）。
6. 样式 props 无格式约束——v3 Schema 层先收敛（阶段一本契约已含）。
