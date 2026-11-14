# GAPC2 packages 补缺批次 逐行审查报告（L1）
> 审查范围：packages/ 下 45 个文件的尾部补缺（从 inventory 标注的 start+1 读到末行）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要
- 覆盖：清单 45 文件；其中 38 文件 start 已等于实际末行（no-gap，无需补读），7 文件有真实尾部缺口并已补读至末行；完整读 45，未读 0。
- 发现：P0 0 / P1 0 / P2 0 / P3 0；A 0 / B 0 / C 0。
- 一句话判断：本批次全为配置收尾、测试尾部、工具函数尾部和 i18n 翻译串，无逻辑缺陷，不阻断上线。

## 2. 最致命的 3 条
无。本批次未发现任何 P0/P1/P2 问题。

## 3. 逻辑正确性判读
- **状态机/并发/金额/越权**：本批次尾部不含此类逻辑。
- **buildUrlParams（packages/api-core/src/index.ts:159-167）**：基于 URLSearchParams 封装，跳过 undefined/null，空对象返回空串（不产出裸 `?`），中文与空格编码与原生 URLSearchParams 一致。正确。
- **canRetryOn401（packages/api-core/src/index.ts:183-189）**：写请求（POST/PUT/DELETE 经 isWriteRequest）不重试；URL 含 `/v2/auth/` 的认证接口不重试；GET 非认证接口可重试。策略安全，避免了写请求 401 后重复提交导致的重复创建。正确。
- **测试覆盖（index.spec.ts:230-265）**：buildUrlParams 的空对象/undefined/null 跳过/中文编码三点有断言；canRetryOn401 覆盖 GET/POST/PUT/DELETE/认证接口五条分支。断言真实，未 mock 被测函数本身。
- **LanguageSwitcher 测试（components.spec.ts:338-377）**：覆盖默认语言、未知语言回落简体中文、未知短标签回落原始 label、下拉内部点击不收起、无 localStorage 环境可挂载交互。断言充分。
- **i18n JSON（ja-JP/mini.json:2879-3052、zh-TW/mini.json:2879-3051）**：两段尾部均为 adminOrders/board/payments 三个命名空间的翻译串，键结构与 zh-CN/en-US 对齐，JSON 括号闭合正确。ja-JP 末尾含 `"@review": "needs-native-review"` 标记（第 3050 行），表明日语翻译待母语复核——这是已知 i18n 债，非缺陷。

## 4. 功能完备性缺口
无。本批次为补缺尾部，不涉及新功能。

## 5. findings 明细
无 findings（findings.csv 仅表头）。

## 6. 覆盖账本摘要
- 45 文件全部覆盖，ledger 见 `GAPC2-ledger.csv`。
- 38 个 no-gap 文件：start 已等于实际总行数（含全部 en-US/zh-CN/zh-TW 小语种 JSON、api-core/package.json、tsconfig.json、ui/package.json 等），无需补读。
- 7 个真实补读文件：
  - packages/api-contract/vitest.config.ts（21-26）
  - packages/api-core/src/index.spec.ts（229-265）
  - packages/api-core/src/index.ts（157-189）
  - packages/api-core/vitest.config.ts（24）
  - packages/i18n/src/locales/ja-JP/mini.json（2879-3052）
  - packages/i18n/src/locales/zh-TW/mini.json（2879-3051）
  - packages/ui/src/components.spec.ts（338-377）

## 7. 旧结论复核
本批次为补缺，不涉及旧结论复核。

## 8. 死代码与半成品清单
无新增死代码。ja-JP/mini.json 的 `@review: needs-native-review` 是翻译质量标记，非死代码。

## 9. 本次审不出结论的问题
- ja-JP 翻译串的母语地道性（如 `amountLabel` 用「セント」描述分单位）需日语母语者复核，代码层面无法判定。

## 10. 自检
- 抽 3 条核对：
  1. index.ts:183-189 `canRetryOn401` — 回读确认写请求返回 false、auth URL 返回 false，行号正确。
  2. index.spec.ts:262-264 认证接口不可重试测试 — 回读确认 `expect(canRetryOn401('GET', '/v2/auth/refresh')).toBe(false)`，行号正确。
  3. ja-JP/mini.json:3050 `@review` 标记 — 回读确认存在，行号正确。
- ledger 行数 = 45，与清单 45 文件一一对应（已用 PowerShell 逐文件核对实际行数）。
- 无「读目录当读文件」情况。
