# GAP3-i18n-admin 逐行审查报告

两文件各 5655 行，本单元实读 11310 行，缺口 0。

- `packages/i18n/src/locales/zh-CN/admin.json`：5655 行，已读 1–5655 至末行 `}`。
- `packages/i18n/src/locales/zh-TW/admin.json`：5655 行，已读 1–5655 至末行 `}`。
- `packages/i18n/dist/locales/{zh-CN,zh-TW}/admin.json` 为构建产物（5654 行，差一行尾换行），未逐行重审；以 src 为唯一事实源。
- `packages/i18n/src/locales/{en,ja}/admin.json` 不存在（Glob 已确认），管理台 i18n 仅维护简繁两语，无三语对齐差异可言。

## 机械基线（Python flatten + json.load 全量解析）

| 指标 | zh-CN | zh-TW |
|---|---|---|
| 展平后 key 总数 | 5154 | 5154 |
| key 集合差集（CN only / TW only） | 0 / 0 | 0 / 0 |
| 空串/null 值 | 0 | 0 |
| `{p1}` 类数字占位 key | 0 | 0 |
| 同 key 占位符集合不一致 | — | 0 对 |
| JSON 解析错误 | 无 | 无 |

两语 key 完全对齐，占位符（`{orderNo}`、`{count}`、`{state}` 等）逐 key 一致，无 `{p1}` 旧式占位残留，无空串。

## 真读发现

### P2 — zh-TW `v2.riders` 模块系统性译文本 Corruption（13 个 key）

对照 zh-CN 原文，zh-TW 在 `admin.v2.riders.*` 命名空间出现三类成簇的错字，简体原文与繁体译文对照如下：

| zh-CN 原文 | zh-TW 误译 | 出现 key 数 |
|---|---|---|
| 服务端 | **務務端** | 8 |
| 骑手 | **駛手** | 3 |
| 可服务（时段/区域） | **可務務** | 5（与上行交叉） |
| 区域闸 | **區域閏** | 1 |

涉及 key（全部位于 `admin.v2.riders.*`）：

- `colServiceWindow`：可務務時段（应为「可服務時段」）
- `colAllowedZone`：可務務區域（应为「可服務區域」）
- `approveHint`：「…重複審批**務務端**回傳 409…」
- `approveApprovalPlaceholder`：「…缺位**務務端** 409」
- `suspendApprovalPlaceholder`：「…缺位**務務端** 409」
- `suspendHintSuffix`：「…待審檔案**務務端** 409 提示先審批」
- `denyHint`：「…重複駁回**務務端** 409…」
- `denyApprovalPlaceholder`：「…缺位**務務端** 409」
- `qualifyHint`：「…待審/已駁回**務務端** 409…同級**務務端**按空操作…」（一条内两处）
- `qualifyApprovalPlaceholder`：「…缺位**務務端** 409」
- `serviceWindowTitle`：「配置**駛手可務務**時段」（双错）
- `serviceWindowHint`：「…與校園**區域閏**同一把尺子…」（应为「區域閘」）
- `serviceZoneTitle`：「配置**駛手可務務**校園區域」（双错）
- `serviceZoneHint`：「…開放的可**務務**區域，否則**駛手**無法接該單…」

判级 P2：繁体用户在「骑手列表」页（V2 管理端 `/v2/riders`）会直接读到「务务端」「驶手」「可务务时段」「区域闰」等不成词字符，属于 UI 显示错误；不影响功能但严重损害可读性与专业性。修复为一次性术语替换：服务端→服務端（或統一用「伺服端」）、骑手→騎手、可服务→可服務、区域闸→區域閘。

### P3 — 术语风格不统一（观察项，不阻断）

- zh-TW 全文混用「服務端」与「伺服端」（如 `errand.*` 用「服務端」，`orders.forceNote` 用「服務端」，但 `pageEditor.validationMsgs.releaseIdServerGenerated` 用「服務端」）；建议统一术语表。
- zh-TW 部分键保留了 zh-CN 的「設定」「默認」等偏简体措辞（如 `secondhandSettings.hintFreeQuota` 「文檔默認 4」、`pageEditor.propFieldDescs.page-header.showBack` 「默認 true」），繁体应为「預設」。未逐条计数，属风格问题。
- `admin.login.submitLogin` = 「登 錄」（中间空格）为按钮两端对齐的排版 trick，非 bug。

## 未覆盖项

- dist 构建产物未逐行重审（假定 `pnpm build` 由 src 生成）。
- en/ja admin.json 不存在，未做跨语对齐。
- 未跑 `pnpm api:generate` / 契约门禁；本单元只审文案本身。
