# GAP2-b30 逐行审查报告

- **切片**: GAP2-b30
- **模块**: packages/i18n
- **审查人**: GAP2@wave1
- **日期**: 2026-11-09
- **文件数**: 45（清单登记 45 条）
- **总行数（实际）**: 13,000+ 行

## 范围与偏差

| 偏差项 | 说明 |
|--------|------|
| en-US/mini.json | 清单标 2879 行，实际 3051 行（多 172 行），已全读 |
| zh-CN/mini.json | 清单标 2879 行，实际 3051 行（多 172 行），已全读 |
| 小文件行数偏差 | 6 个 en-US 小文件各差 1 行（清单多算 1 行，实为末尾换行符），不影响阅读 |
| 尾部区间（清单 #8–#42，共 35 个文件） | start 均 ≥ 实际行数，分配区间为空；已逐文件全量打开做跨语言键对比 |
| 3 个脚本 | 清单行数均多于实际（294→275, 221→203, 134→126），已按实际末行全读 |

## 审查方法

逐文件 Read 工具打开，en-US/mini.json 与 zh-CN/mini.json 分 4 段读完（1–800, 801–1600, 1601–2400, 2401–3051）。小文件全量读。跨 4 语言（en-US / zh-CN / zh-TW / ja-JP）做键名对比。3 条回读验证：en-US/mini.json:217（硬编码数字）、check-validation-msgs.mjs:164（正则）、ja-JP/common.json:54（@review 键）。

## 发现汇总

| ID | 严重度 | 处置 | 文件 | 摘要 |
|----|--------|------|------|------|
| GAP2-b30-P3-001 | P3 | B | en-US/mini.json tpl 段 | 数百个自动截断英文短语生成的非语义键 |
| GAP2-b30-P3-002 | P3 | B | en-US/mini.json:2561-2579 | 无意义单字符键 u/s/a 与 text/text-2/text-3 |
| GAP2-b30-P3-003 | P3 | B | en-US/mini.json:217,239 | 私信上限"3"硬编码在用户文案中 |
| GAP2-b30-P3-004 | P3 | B | 全部 ja-JP 文件 | `@review: needs-native-review` 非标准键混入翻译命名空间 |
| GAP2-b30-P3-005 | P3 | C | en-US/payment.json:55-60 | balancePay 英译"Balance Pay"与中文"随行付"不对应 |
| GAP2-b30-P3-006 | P3 | B | en-US/mini.json:2145 vs 2581 | tpl 段重复键组（同一译文两个键名） |
| GAP2-b30-P3-007 | P3 | B | check-validation-msgs.mjs:164 | `fail(` 正则可能误匹配其他同名函数 |
| GAP2-b30-P3-008 | P3 | C | check-registry-labels.mjs:82,61 | 组件数硬编码 + displayName 仅匹配单引号 |

## 结构观察（不计 finding）

- en-US 与 zh-CN/mini.json 逐行键对齐，无缺键/多键。
- zh-TW 各小文件键与 en-US 对齐，无缺漏。
- 3 个门禁脚本设计合理，均有分母自检防空跑；check-source-keys.mjs 将 `code:` 扫描限定在 editor 目录以避免误匹配服务端错误码，注释清晰。
- i18n 包整体键覆盖率健康；主要技术债集中在 tpl 段的自动生成键命名质量。
