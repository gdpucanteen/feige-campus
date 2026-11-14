# GAP2-b31 packages/i18n 门禁脚本与配置 逐行审查报告（L1）
> 审查范围：`packages/i18n/scripts/` 4 个门禁脚本 + `package.json`/`tsconfig.json`/`turbo.json`，7 文件 / 441 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 7 文件，完整读 7，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 1；A 1 / B 0 / C 0
- 一句话判断：i18n 门禁链整体可用，check-modules/check-params/check-translation-placeholders 三个核心门禁逻辑正确；check-missing.mjs 基准方向与确定性有缺陷，但被 check-modules.mjs 覆盖，无上线阻断。

## 2. 最致命的 3 条
本切片无 P0/P1/P2。唯一缺陷为 P3：
1. [GAP2-P3-001] `packages/i18n/scripts/check-missing.mjs:40-41` 基准语言取 readdir 第一个文件（Windows 上为 en-US.json），既非 zh-CN、也非跨平台确定；与同包 check-modules.mjs:32 硬编码 zh-CN 为基准的方向不一致。

## 3. 逻辑正确性判读（按 3.1 逐项）
本切片为前端 i18n 门禁脚本，不涉及业务状态机/金额/租户。
- **门禁有效性**：
  - `check-modules.mjs:31-58`：以 `zh-CN/<mod>.json` 为基准，逐模块比对 en-US/zh-TW/ja-JP 是否缺键。`flattenKeys` 递归展开嵌套对象，未把数组误当对象（line 16 判 `!Array.isArray`），逻辑正确。
  - `check-params.mjs:38-98`：以 zh-CN 为基准，用 `/\{([a-zA-Z0-9_]+)\}/g` 抽取命名插值参数，集合相等即通过；缺参/多参都报。`withParams` 计数在 continue 之前自增（line 81 在 line 82 之前），成功路径汇总数正确。
  - `check-translation-placeholders.mjs:83-124`：三道探针——en-US 出现 CJK 即占位；ja-JP 与 zh-CN 逐字相同且无假名且（长句≥6 汉字 或 动补尾「成功/失败/完成」≥3 汉字）即占位；ja-JP 出现 `SIMPLIFIED_ONLY_CHARS` 任一字符即占位；zh-TW 经 OpenCC s2tw 归一后若有改动即残留简体。判据闭合，与注释一致。
- **事务/并发/金额/越权/失败态**：不适用（纯静态脚本）。
- **契约一致性**：脚本本身不产契约；MODULES 列表（12 个模块）与 `src/locales/{lang}/` 实际目录一致（已核对 ja-JP 下 12 个 json 文件齐全）。
- **可观测性**：所有违规走 `console.error` 并 `process.exit(1)`，成功打 ✅ 汇总；失败路径可被 CI 捕获。

## 4. 功能完备性缺口
无上线阻断项。本切片为工具链脚本，不直接对客。

## 5. findings 明细
### GAP2-P3-001（A）check-missing.mjs 基准语言非确定且方向错误
- 位置：`packages/i18n/scripts/check-missing.mjs:40-41`
- 问题：`const baseLocale = Object.keys(locales)[0]`。`locales` 的 key 来自 `readdirSync(localesDir)`（line 25），在 Windows NTFS 上按文件名序排列为 `en-US.json, ja-JP.json, zh-CN.json, zh-TW.json`，故 base = `en-US.json`；在 Linux ext4 上 readdir 不保证字母序，base 可能是任意一个聚合文件。后果有二：
  1. 方向错误：脚本只校验「其他语言是否含 base 的所有键」（line 48），不校验「其他语言是否含 zh-CN 的所有键」。若 zh-CN 新增一键而 en-US 未译，本脚本不报错。
  2. 跨平台行为不一致：同一仓库在 Windows 与 Linux CI 上 base 不同，可能出现本地绿、CI 红（或反之）。
- 影响：`pnpm test` / `verify-all`（package.json:21-22）会跑此脚本，但因 `check-modules.mjs:32` 已硬编码 zh-CN 为基准且直接读源 per-module 文件，正确方向的缺键检测由后者兜底，**无生产漏检缺口**；本脚本仅为冗余且误导。
- 证据：line 25 `readdirSync(localesDir).filter(f => f.endsWith('.json'))`；line 40 `const baseLocale = Object.keys(locales)[0]`；对比 check-modules.mjs:32 `const refFile = join(localesDir, 'zh-CN', ...)`。
- 建议：二选一——(a) 直接删除 check-missing.mjs 及 package.json 中对应 script（check-modules.mjs 已覆盖且更严格）；(b) 改为硬编码 `BASE='zh-CN'` 并直接读 `src/locales/zh-CN/<mod>.json` 源文件，与 check-modules.mjs 对齐。
- 处置：A（可直接改，无需产品决策）。

## 6. 覆盖账本摘要
7 文件全部完整读，无异常。明细见 ledger.csv。

## 7. 旧结论复核
本切片未对旧报告做逐条比对（无历史结论指向这 7 个文件）。

## 8. 死代码与半成品清单
无死代码。4 个脚本均在 package.json:13-20 scripts 中注册并被 verify-all/test 调用。
- 附注：`check-missing.mjs` 功能与 `check-modules.mjs` 高度重叠且方向更弱，属"冗余门禁"而非死代码（见 GAP2-P3-001）。

## 9. 本次审不出结论的问题
- opencc-js（`opencc-js@1.4.2`，main=`./dist/umd/full.js`，type=module）的 default import 互操作：`check-translation-placeholders.mjs:31` 用 `import OpenCC from 'opencc-js'` 后调 `OpenCC.Converter(...)`。静态读无法确认 Node ESM interop 下 default 是否正确落到 `Converter` 函数；因本切片只读、未跑脚本，未能实测。若 CI 上该脚本通过则说明互操作正常。
- `check-registry-labels.mjs` / `check-source-keys.mjs` / `check-validation-msgs.mjs` / `aggregate-locales.cjs` 在 package.json 中被引用但不在本切片清单内，未审。

## 10. 自检
- 抽 3 条回读：
  1. GAP2-P3-001 指认 `check-missing.mjs:40` —— 已回读 line 40 `const baseLocale = Object.keys(locales)[0]`，成立。
  2. 指认 `check-modules.mjs:32` 硬编码 zh-CN —— 已回读 line 32 `const refFile = join(localesDir, 'zh-CN', ...)`，成立。
  3. 指认 ja-JP 下 12 个模块文件齐全且 `@review` 在首根键下 —— 已 PowerShell 枚举 ja-JP 目录得 12 个 json，且 Read `ja-JP/common.json:54` 见 `"@review": "needs-native-review"` 位于 `common` 命名空间内，成立。
- ledger 与清单比对：清单 7 行，ledger 7 行，行数一致。
- 无"读目录当读文件"：每个文件均用 Read 工具逐行打开。
