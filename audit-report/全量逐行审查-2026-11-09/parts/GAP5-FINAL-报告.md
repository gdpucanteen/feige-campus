# GAP5-FINAL A 类收尾逐行审查报告（L1 wave1）

> 审查范围：A 类剩余清单 48 文件（`_tools/A类缺口清单.csv` 为准），逐文件读至磁盘真实末行；时间 2026-11-09；基准工作树现状。
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**。只读、未跑 git、未抽样。

## 1. 结论摘要

**48 文件共 62,005 行，本批实读 2,613 行残差（17 个未登记文件全文 2,002 行 + 31 个已登记文件尾部 611 行；逐文件 read_to_line=磁盘末行），缺口 0。**

- 覆盖：清单 48 文件，完整读 48，部分读 0，未读 0；17 个"账本从未登记"文件已在 ledger note 标 `首次登记`。
- 发现：P0 0 / P1 0 / P2 1 / P3 4；A 4 / B 1 / C 0。
- 一句话判断：本批以新模块（page-skin、SecondhandErrandPricing、ActivitySettlement）、新测试、新脚本与少量尾巴为主，逻辑与测试质量整体扎实（真断言、幂等、越权、金额边界均有钉死）；无阻断上线缺陷，仅 1 条修复脚本的操作风险与 4 条整洁/一致性项。

## 2. 两个重点文件的判读

### 2.1 `scripts/v2/check-ui-tokens.mjs`（171 行，门禁脚本）

- **是否真能拦住 token 违规**：能。三类检查各自有真实实现——输入类控件底色仍用 `var(--feige-surface-muted)`（line88-93，按行向上找选择器上下文匹配 `FIELD_SELECTOR`）、lowcode/render 层 Element 遗留色（line94-102）、裸 hex 棘轮（line104-106 只对 pages/pages-trade/shared/lowcode-render 计数，超基线即 exit 1）。
- **`--selftest` 是否真断言**：真断言，非空转。line113-137 在临时目录造 3 个样本（bad search-field / lowcode #fff / good），硬断言：surface-muted 样本必须被抓、#fff 必须被抓、good 样本不得误判、good 文件裸 hex 计数=1、棘轮上涨必须命中 2 个文件；任一不满足 `process.exit(1)`。
- **CI 接线已核实**：`.github/workflows/ci-v2.yml:124` 跑门禁、`:126` 跑 `--selftest`，违规会挡合并。
- **残余缺口**：line97 `isText` 把纯 `color:` 行判为文本色直接跳过，导致头注释(line9-11)明列的文本禁色（#606266/#909399/#f56c6c/#c0c4cc）在 lowcode 层不被拦，且 selftest 无该样本 → P3-001。门禁扫描范围仅 `apps/mini-program/src/v2`，admin 侧不在其列（属设计范围，非缺陷）。

### 2.2 `scripts/v2/repair/locked-refunded-listings.sql`（158 行，修复脚本）

收窄总体到位、误伤控制做得谨慎：默认事务内 `ROLLBACK`（line158）；第1段只读候选明细、第2段只读"LOCKED 但无终态单"人工清单；候选须同时满足 `state=LOCKED`+`deleted_at IS NULL`+有终态单+`NOT EXISTS` 在途单（line81-93）；归还库存先冻结快照再更新状态（line95-108，注释明确"必须在状态更新前算，否则 ACTIVE 行已变 RELEASED"）；预约只还 ACTIVE/CONSUMED（line118），库存缺失才补建（line134），版本自增给 CAS。

**残余误伤向量（P2-001，B 类）**：候选谓词不区分 LOCKED 成因。一个商品若"因审核/投诉/合规被 LOCKED"，同时历史恰好有一条 CANCELLED/CLOSED 单、且无在途单，会被脚本判为候选并回放 `ON_SALE`。默认 ROLLBACK 与两段只读核对可在人工环节拦截，但脚本本身不排除这类行。COMMIT 前必须在第1段结果里按 LOCKED 原因二次过滤。

## 3. 其余文件判读（无问题项）

- **ActivitySettlementTest / ActivitySettlementApplicationService**：四道闸（未结束/待支付锁座/已取消/已 SETTLED 幂等）+ 乐观锁 CAS + 审计，测试用 fake 真断言版本不推进、审计不重复、跨校 TENANT_MISMATCH。无缺陷。
- **SecondhandErrandPricingService/Test**：重量边界含在上限（1000g→3元、1001g→5元、5000g→8元）、超重不兜最贵档、没填重量不伪装最轻档、空档+启用拦截、FeeBearer 非法值报错。仅类 javadoc 与实现口径不符（P3-002）。
- **TimedBanApplicationTest / AccountBanExpiryTest**：banned_until 真落库、到期读路径即放行（不依赖批量任务）、永久封禁 bannedUntil=NULL、批量任务只放已到期限时封禁、时长越界 5256000 分钟拒绝。真断言，无缺陷。
- **page-sink 前后端**（page-skin.ts / token-groups.ts / page-catalog.ts / V2AdminPageSkinController(+Test) / V2PageSkinClientControllerTest）：camel→kebab 令牌换算、长度令牌 rpx/px 折半、lowcode pageKey 正则白名单、管理端 expectedVersion 乐观锁+reason 必填、未认证 401、逐 token 校验在服务端。长度令牌白名单与 mini LENGTH_TOKENS 逐项一致。仅 spec 头注释缓存时长写错（P3-003）。
- **两个 pom.xml**：coverage 棘轮阈值（web 0.70 / infrastructure 0.54）与显式依赖，无缺陷。
- **6 个 Flyway rollback（U160-U166）**：先删 schema_catalog 登记再 DROP、顺序与正向迁移相反，标准回滚，无缺陷。
- **各尾巴文件**（StudentVerificationLifecycleTest/security/index.vue/OperationAuditTrailTest/content-review/Moderation/Read 各 spec 与 vue/InviteTest/feedback spec/packs.ts/agreement/admin-listings/announcements/native-actions/V2AdminReadController/7 个 i18n JSON）：均为测试收尾、样式收尾或 JSON 闭合，真断言/真令牌；仅 content-review/index.vue:1324 一条 admin 硬编码 hex（P3-004）。

## 4. findings 明细

| id | 级别 | 处置 | 位置 | 摘要 |
|----|------|------|------|------|
| GAP5-P2-001 | P2 | B | locked-refunded-listings.sql:81-93 | 候选集不排除"因审核被 LOCKED+历史有终态单"的商品，COMMIT 前需按 LOCKED 成因二次过滤 |
| GAP5-P3-001 | P3 | A | check-ui-tokens.mjs:94-102 | lowcode 文本色硬编码被 isText 豁免，与头注释禁色清单不一致，selftest 无该样本 |
| GAP5-P3-002 | P3 | A | SecondhandErrandPricingService.java:23-24,80-83 | javadoc 称没填重量返回空，实现按 3000g 默认档返回 defaultedWeight 估价 |
| GAP5-P3-003 | P3 | A | page-skin.spec.ts:7 | 头注释写 60s 缓存，实际 10s |
| GAP5-P3-004 | P3 | A | content-review/index.vue:1324 | 批处理条 `background:#f5f7fa` 硬编码（admin 侧不在 token 门禁范围） |

## 5. 覆盖账本摘要

- 48 行 ledger 全部落盘（`GAP5-FINAL-ledger.csv`），`read_to_line` 一律=磁盘实测末行，`reviewer=GAP5@wave1`。
- 17 个未登记文件 note 以 `首次登记；` 起头；31 个已登记文件 note 标注"此前已读 1-X，本批补读 X+1-末行"。
- 行数用 `[IO.File]::ReadAllLines` / Python `splitlines()` 实测，48 文件与 `A类缺口清单.csv` 的 actual_lines 逐条比对零偏差。
- 未改动 `01-覆盖账本.csv`（留待终裁代理并入）。

## 6. 自检

- 抽 3 条 finding 回读：P3-001 对应 line97 `isText` 行原文一致；P2-001 对应 line81-93 候选谓词原文一致；P3-004 对应 line1324 `background: #f5f7fa` 一致。
- ledger 行数=48=清单文件数；17 个 unregistered=True 全部标注首次登记。
- 两个重点文件（门禁脚本是否真拦、修复脚本 WHERE 收窄）已按要求深读并给出判据。
