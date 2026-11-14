# GAP2-b28 管理后台 i18n 文案缺口（ja-JP/en-US admin.json）逐行审查报告（L1）
> 审查范围：`packages/i18n/src/locales/ja-JP/admin.json`、`packages/i18n/src/locales/en-US/admin.json`，2 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 2 文件，完整读 2，未读 0。
- 清单行数与实际不符：清单写 ja-JP=5562、en-US=5561；实际 ja-JP=5656、en-US=5655（均多 94/94 行），以实际末行为准。
- 发现：P0 0 / P1 0 / P2 3 / P3 3；A 6 / B 0 / C 0。
- 一句话判断：两文件键集合与 zh-CN 基线基本对齐（5154 vs 5154/5155），无缺键、无孤儿键、en-US 无中文残留；但 ja-JP 在 V2 活动管理与版块管理两个表单共 10 个标签直接抄了英文未译，提现页「放款」按钮与积分签到两处残留中文，属于可直接补译的本地化缺口，不阻断上线。

## 2. 最致命的 3 条（带 file:line）
1. [GAP2-b28-P2-001] `packages/i18n/src/locales/ja-JP/admin.json:1851-1869` V2 活动管理表单 6 个标签仍是英文（Activity title / Capacity / Ticket fee (minor units) / 0 = free / Starts at / Ends at）。
2. [GAP2-b28-P2-002] `packages/i18n/src/locales/ja-JP/admin.json:2126-2139` V2 版块管理表单 4 个标签/提示仍是英文（Board name / Slug (unique key) / slugHint 长句 / Sort weight (0~10000)）。
3. [GAP2-b28-P2-003] `packages/i18n/src/locales/ja-JP/admin.json:5174` 出金操作按钮 `actionSettle = "放款"` 是中文金融术语，日文运营无法直接理解（同文件 5163/5164 已经用「出金」解释，按钮本身却未译）。

## 3. 逻辑正确性判读
本切片为 i18n 静态资源 JSON，不涉及状态机/事务/金额/越权/失败态。按 3.1 后端口径逐条核对：
- **键集合对齐**：以 `zh-CN/admin.json`（5154 键）为基线，en-US=5154 键（0 缺、0 孤儿），ja-JP=5155 键（0 缺、1 孤儿 `admin.@review`）。
- **en-US 干净度**：en-US 全量值扫描，含中文字符的键 = 0；与 zh-CN 完全同值的键 = 0。英文侧无中文泄漏。
- **ja-JP 干净度**：ja-JP 与 zh-CN 同值的键共 84 条，但逐条人工判读后，绝大多数为中日共享汉字词（保存/操作/成功/正常/商品/学生/投票/匿名/学期/背景色/文字色/行数/理由/内容/合格/生成中/解析中/保存中/判定/事由/成立/区域名/中/弱/元），在日文 UI 中本身合法，不构成未译。真正残留中文的只有 3 处（微信客服 / 放款 / 签到×2）。
- **ja-JP 英文残留**：与 en-US 同值且含 3+ 拉丁字母的键共 17 条；其中 7 条为通用缩写/品牌（DAU/GMV/WeChat AppID/WeChat Pay/User-Agent/CIDR/params(JSON)），日文 UI 原样可接受；其余 10 条集中在 activities 与 boards 两个 V2 表单，确属未译。
- **JSON 结构**：两文件均合法 JSON，顶层 `admin` 对象完整闭合，无重复键（python json.load 成功），无 BOM，行尾规范。

## 4. 功能完备性缺口
| 缺口 | 工作量 | 上线前必须？ |
|------|--------|--------------|
| ja-JP activities/boards 表单 10 个英文标签补译 | 0.5 人日 | 否（管理后台内部工具，日本运营可临时对照英文；但既然 ja-JP 文件存在就应补齐） |
| ja-JP 放款按钮改日文（出金/送金確定） | 0.1 人日 | 否（同段 note 已解释含义） |
| ja-JP 微信客服/签到残留中文补译 | 0.1 人日 | 否 |
| `admin.@review` 元数据键是否保留需与 i18n 工具约定一致 | 0.1 人日 | 否 |

## 5. findings 明细
### GAP2-b28-P2-001 ja-JP 活动管理表单标签未译（英文残留）
- 位置：`packages/i18n/src/locales/ja-JP/admin.json:1851,1865,1866,1867,1868,1869`
- 问题：6 个表单标签直接抄了 en-US，未翻成日文。
- 证据：`"labelTitle": "Activity title"` / `"labelCapacity": "Capacity"` / `"labelTicket": "Ticket fee (minor units)"` / `"feeUnit": "0 = free"` / `"labelStartsAt": "Starts at"` / `"labelEndsAt": "Ends at"`
- 影响：日文运营在创建/编辑活动时看到全英文表单标签，操作成本上升。
- 建议：译为 「イベントタイトル」「定員」「チケット代金（最小単位）」「0=無料」「開始日時」「終了日時」。
- 处置：A。

### GAP2-b28-P2-002 ja-JP 版块管理表单标签未译（英文残留）
- 位置：`packages/i18n/src/locales/ja-JP/admin.json:2126,2127,2128,2139`
- 问题：4 个标签/提示直接抄了 en-US，slugHint 是一整句英文长说明。
- 证据：`"labelName": "Board name"` / `"labelSlug": "Slug (unique key)"` / `"slugHint": "The slug is the unique board key for your school (lowercase letters, digits, hyphens); duplicates get 409"` / `"labelSortIndex": "Sort weight (0~10000)"`
- 影响：日文运营配置论坛版块时看到英文表单与英文长提示。
- 建议：译为 「掲示板名」「スラッグ（ユニークキー）」「スラッグは学校内で一意の掲示板キーです（小文字英数字・ハイフン）。重複時は 409」「並び順（0〜10000）」。
- 处置：A。

### GAP2-b28-P2-003 ja-JP 出金操作按钮文案残留中文「放款」
- 位置：`packages/i18n/src/locales/ja-JP/admin.json:5174`
- 问题：`actionSettle = "放款"`。「放款」是中文金融术语，日文不用于提现出金语境；同文件 5163/5164 行已经用「出金」解释同一动作。
- 证据：`"actionSettle": "放款"`；对比 `"noteTitle": "出金申請はユーザーウォレットの凍結枠から発生します。放款＝ユーザーへの出金…"`。
- 影响：日文运营在出金审批页看到中文按钮，可能误读为「贷款发放」而非「确认出金给用户」。
- 建议：按钮改为 「出金確定」或 「送金する」；noteTitle/note 中「放款＝」也顺手改「出金＝」。
- 处置：A。

### GAP2-b28-P3-001 ja-JP 微信客服入口标题未译
- 位置：`packages/i18n/src/locales/ja-JP/admin.json:5382`
- 问题：`previewEntryTitle = "微信客服"`，同段 note（5350/5369）已经写作「WeChat カスタマーサービス」，入口标题却保留中文品牌名。
- 影响：日文用户/运营看到入口标题是中文。
- 建议：改为 「WeChat カスタマーサービス」。
- 处置：A。

### GAP2-b28-P3-002 ja-JP 积分签到两个标签残留中文「签到」
- 位置：`packages/i18n/src/locales/ja-JP/admin.json:5577,5579`
- 问题：`signInBasePoints = "签到ベース点"`、`signInMaxPoints = "签到上限点"`，前两字是中文，后面是日文假名。
- 影响：日式混合文案，运营看得懂但不伦不类。
- 建议：改为 「打刻ベースポイント」「打刻上限ポイント」或 「サインイン基本ポイント」「サインイン上限ポイント」。
- 处置：A。

### GAP2-b28-P3-003 ja-JP 独有 `admin.@review` 元数据键
- 位置：`packages/i18n/src/locales/ja-JP/admin.json:685`
- 问题：`"@review": "needs-native-review"` 仅 ja-JP 存在，en-US/zh-CN/zh-TW 均无。这是 i18n 工具写入的人工复核标记，不在 UI 展示。
- 影响：键集合与基线不一致（ja-JP 5155 vs zh-CN 5154）；若构建期做键对齐校验会告警。
- 建议：与 i18n 工具作者确认 `@review` 是否为约定元数据；若是，其他语言也应补；若否，删除。
- 处置：A。

## 6. 覆盖账本摘要
- 清单 2 文件全部完整读，未读 0。
- 行数偏差已标注：清单 5562/5561 → 实际 5656/5655（差 +94/+94），以实际末行为准。
- 异常项：无。详见 `GAP2-b28-ledger.csv`。

## 7. 旧结论复核
本切片为 GAP2 补读批次，无对应旧结论可复核。

## 8. 死代码与半成品清单
本切片为 i18n 资源文件，不涉及死代码。`@review` 元数据键见 P3-003。

## 9. 本次审不出结论的问题
- 日文是否真在上线范围内：若日本市场不在首批，以上 P2/P3 全部可降级。需 PM 拍板。
- 「GMV(元)」「元」等货币单位在日文语境下是否应改「人民元」或保留，需 PM 按对日品牌口径决定。
- i18n 工具（.mimosa/hook-state 等）的 `@review` 语义需工具作者确认。

## 10. 自检
- 抽 3 条 finding 回读源码核对行号：
  1. P2-001 → 重读 `ja-JP/admin.json:1851`：`"labelTitle": "Activity title"` ✓
  2. P2-003 → 重读 `ja-JP/admin.json:5174`：`"actionSettle": "放款"` ✓
  3. P3-002 → 重读 `ja-JP/admin.json:5577`：`"signInBasePoints": "签到ベース点"` ✓
- ledger 与清单文件数比对：清单 2 行，ledger 2 行，一致。
- 无"读目录当读文件"：两文件均用 python json.load 全量解析 + Select-String 定位行号 + Read 头尾抽样核对。
