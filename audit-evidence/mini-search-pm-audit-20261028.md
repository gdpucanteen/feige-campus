# 方向 B：全局搜索 · PM 审查报告

- 日期：2026-10-28
- 范围：`apps/mini-program/src/v2/pages-trade/search/`（V2-only）
- 对标：小红书 / 闲鱼 / 美团全局搜索

---

## 0. 入口盘点（先承认已有，再定增量）

- **feed 顶部入口已存在**：`pages/feed/index.vue` 顶栏右侧搜索图标 + 宽屏右侧面板「搜索」入口 → `openSearch()` 跳 `/v2/pages-trade/search/index`。本期不改 feed 顶栏视觉（Threads 式极简是既定设计，改成通栏搜索条属于视觉改版，不在本期）。
- **搜索页已存在**：`pages-trade/search/index.vue`（30KB + 16KB 用例），三维度 tab、历史、热门话题、游标翻页、空/错/三态全部在线。

## 1. 现有搜索能力盘点（契约事实，逐条核对 openapi.yaml）

| 维度 | 端点 | 参数 | 状态 |
| --- | --- | --- | --- |
| 帖子/内容 | `GET /api/v2/search/contents` | `q` + cursor + limit | ✅ 已接入（ES 不可用服务端降级 search_mirror，前端无感） |
| 用户 | `GET /api/v2/search/users` | `query` + cursor + limit | ✅ 已接入（UserSummary 仅 userId+handle） |
| 二手商品 | `GET /api/v2/secondhand/listings`（`listListings`） | `keyword` 标题子串 + cursor | ✅ 已接入 |
| 话题 | `topicsPager`（话题列表） | cursor | ✅ 空态「热门话题」入口（非检索端点，页内注释已明确不摆假 tab） |
| **跑腿任务** | `listErrandOrders` 仅 `role/state` 过滤；`listOpenErrandOrders` 仅 cursor | **无 keyword 参数** | ❌ **无检索端点**——本期不摆跑腿 tab（与话题同一原则：没有端点不做假 tab） |
| **热搜词** | openapi 全量无 hot-words 端点 | — | ❌ **无后端热搜**——不前端造假词表；空态引导复用已有「热门话题」+ 本地历史词 |

## 2. 聚合方案结论（前端并发 vs 后端聚合）

**结论：本期不做后端聚合接口，保留分域 tab。**

理由：
1. 小红书/闲鱼/美团的全局搜索结果页**本身就是分域 tab**（综合/帖子/商品/用户），不是一个混合流——现有三维度 tab 已同构；
2. 三个端点各自游标分页，前端并发 fan-out 做「综合」流要自行处理三游标合并、跨域去重、翻页语义——复杂度高且无契约保障；
3. 后端聚合接口需改 openapi + 生成类型 + 服务端联调，超出本轮小程序前端范围，记 follow-up（待后端评估 `GET /api/v2/search/all?q=` 聚合端点）。

## 3. 本期增量（体验层，契约零变更）

| 增量 | 方案 | 依据 |
| --- | --- | --- |
| **输入防抖 300ms** | input 事件 300ms 防抖自动触发 `handleSearch`（保留确认键/搜索钮即时触发） | 对标小红书边输边搜；页内已有 searchGeneration 代际守卫，连搜/切域旧响应不回写，防抖安全 |
| **清空按钮** | 输入框有值时尾部渲染「×」，点按清空 query 并复位 empty 态 | 二手发现页同款 `v2-sh-order__search-clear` 语系 |
| **命中高亮** | 结果标题/正文中与 query 大小写不敏感的匹配片段包 `<text mark>` 高亮（原生 text 内联，不用 HTML） | 小红书/搜索通用；空 query 不高亮 |
| **空态** | 已完善（未搜索=历史+热门话题；搜过=「没找到」）——保持不动 | — |
| **热搜词** | 无后端端点：空态继续展示热门话题（话题即本校热词代理）；**不造假热搜词表** | 纪律：无端点不发明能力 |
| **跑腿域** | 不摆 tab；页内注释与话题同口径说明「无检索端点」 | 同上 |

## 4. weapp / H5 一致性

- 防抖用 `setTimeout` 纯 JS，两端一致；
- 高亮用 `<text>` 内联分段渲染，两端组件模型一致；
- 清空按钮 `@tap`，两端一致。

## 5. 非目标（本期不做）

- 后端聚合搜索接口 / 热搜词接口（follow-up，需契约变更）；
- 跑腿任务搜索（需后端加 keyword 参数 + search_mirror 索引）；
- feed 顶栏改通栏搜索条（视觉改版，另立项）；
- 搜索联想词下拉（无端点）。

## 6. 验证

- type-check；
- 搜索页既有 300+ 行用例回归（空词不发请求/三态/切域代际守卫）；
- 新增：防抖触发时机、清空按钮复位、高亮分段渲染用例。
