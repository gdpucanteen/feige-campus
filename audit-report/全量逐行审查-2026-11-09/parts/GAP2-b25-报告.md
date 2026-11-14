# GAP2-b25 en-US 英文语言包 逐行审查报告（L1）
> 审查范围：`packages/i18n/src/locales/en-US.json`，1 文件 / 清单登记 8843 行、实际 9170 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要
- 覆盖：清单 1 文件，完整读 1（行 1–9170），部分读 0，未读 0。
- 发现：P0 0 / P1 0 / P2 3 / P3 4；A 6 / B 1 / C 0。
- 一句话判断：该文件是纯 i18n 文案数据（非可执行逻辑），无状态机/金额/越权/并发路径；JSON 合法、值中 0 个硬编码中文，不阻断上线；仅 3 处英文文案需在发布前修掉（`New && publish`、活动空态 `No task orders`、`School ID only`），其余为可维护性整洁项。

## 2. 最致命的 3 条（带 file:line）
1. `packages/i18n/src/locales/en-US.json:3183` — `createAndPublish` 值 `"New && publish"`，字面量 `&&` 直接渲染到管理后台「新建并发布」按钮。
2. `packages/i18n/src/locales/en-US.json:263` — 活动/报名管理段（lottery/party/signup，230–289 行）空态 `noData` 误植为 `"No task orders"`，与活动语境完全不符。
3. `packages/i18n/src/locales/en-US.json:283` — `schoolOnly` 译为 `"School ID only"`，与「仅本校可见」原意相反，管理员易误读。

## 3. 逻辑正确性判读（按 3.1 逐项）
本切片为 JSON 文案包，非后端/前端可执行代码，3.1/3.2 多数项不适用：
- 状态机 / 并发幂等事务 / 金额账务 / 租户越权 / 契约一致性 / 可观测性：**不适用**（无逻辑、无金额、无鉴权、无 IO）。
- 失败态降级：**不适用**。
- 结构合法性：`ConvertFrom-Json` 解析通过；顶层键 `common,content,user,errand,trade,social,payment,course,ai,validation,admin,mini,_flat`。`_flat: {}`（9150 行）为空占位，无害。
- 硬编码中文：正则扫描值中 `[\u4e00-\u9fff]` 命中 **0 行**，en-US 值未夹带中文。
- 插值占位符：通读未发现 `{p1}/{count}/{value}` 与值明显不匹配导致崩溃的情况（未做与 zh-CN 的逐键 diff，留待横切 i18n 专项）。

## 4. 功能完备性缺口
该文件本身不承载功能，无「能不能上线做生意」的阻断缺口。需在上线前修正的对客文案共 3 条（P2，均为小改，合计 < 0.5 人日），不阻断功能但影响英文用户第一观感。

## 5. findings 明细（与 csv 对应）
- **GAP2-b25-P2-001（A）** :3183 — `"createAndPublish": "New && publish"`。`&&` 原样渲染。改 `"New & publish"`。
- **GAP2-b25-P2-002（A）** :263 — 活动管理空态 `"No task orders"`，系从跑腿任务单复制。改 `"No activities"`。
- **GAP2-b25-P2-003（B）** :283 — `"schoolOnly": "School ID only"` 误译。需 PM 确认后改 `"School only"`。
- **GAP2-b25-P3-001（A）** :7230–8669 — 实测 25 个 i18n key 截断定宽、以连字符结尾（`the-order-returns-to-the-board-for-other-riders-` 等），源串一改 key 即变、英文静默回退中文。改语义稳定 key。
- **GAP2-b25-P3-002（A）** :2213–3311 — 实测 17 个 title/dialogTitle 值尾随空格（`Dashboard ` 等）。统一去尾空格。
- **GAP2-b25-P3-003（A）** :7379 — `"countWan": "{value} × 10k"`，万位换算生硬。改 `{value}0k`。
- **GAP2-b25-P3-004（A）** :1400 — 枚举 key 写成混合大小写 `UPHeld`，同文件其余为 `UPHELD`。统一。

## 6. 覆盖账本摘要
清单 1 文件，ledger 1 行，全覆盖。唯一异常：**清单登记行数 8843，实际 9170 行**（多 327 行），已按实际末行读完并在 ledger 标注。

## 7. 旧结论复核
本切片为新增补读批次，未引用旧报告结论。

## 8. 死代码与半成品清单
不适用（文案数据文件）。`_flat: {}`（9150 行）为空占位对象，疑似构建期预留，无引用风险。

## 9. 本次审不出结论的问题
- 未与 zh-CN.json 做逐键 diff，无法确认「英文缺译 key / 多余 key」清单——该对账属横切 i18n 专项，不在本切片范围。
- 各 key 在前端实际被哪些页面/按钮引用、截断 key 是否真会导致回退，需运行时与代码引用联合验证（C 类，留待 wave2）。

## 10. 自检（抽 3 条回读核对行号）
- 抽 1：:3183 `"createAndPublish": "New && publish"` —— Grep 复核命中 3183 行，成立。
- 抽 2：:263 `"noData": "No task orders"` —— Read 230–289 行复核，确在 activity 段，成立。
- 抽 3：:7379 `"countWan": "{value} × 10k"` —— Grep 复核命中 7379 行，成立。
- ledger 与清单文件数比对：清单 1 行 = ledger 1 行，无「读目录当读文件」。
