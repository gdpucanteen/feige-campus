# QA 独立抽检报告（wave1 交付质检）

> 抽检人：独立 QA 代理（未参与 wave1）；时间 2026-11-09；基准：工作树现状
> 输入：`findings.csv`（184 条合并 finding）、`01-覆盖账本.csv`（2843 行 ledger）、`parts/` 全部产物、仓库源码
> 方法：只读；每条结论给 file:line + 命令原文；不做 git

## 1. finding 抽查（10 条，覆盖 P1/P2/P3 + 四条业务线 + 横切）

抽样分布：P1=4（会员/跑腿/基建/基建）、P2=4（论坛/二手/横切/横切）、P3=2（横切/二手）；业务线覆盖 会员×1、跑腿×1、基建×3、论坛×1、二手×2、横切×2。

| # | ID | 声称位置 | 核对结果 | 三态判定 |
|---|---|---|---|---|
| 1 | W2-G-P1-001 | RefundApplicationService.java:116-120 | 116-120 行确为 `refundableByOwner`，仅放行 `USER_WALLET && ownerId==order.userId()`；证据摘录逐字命中 | **成立** |
| 2 | W2-E-P1-001 | errand-order/index.vue:327-733 | 证据 `squareMode=computed(...)` 实际在 **759 行**；327 行是模板 `</view>`；但抢单广场事实成立（:346 注释 `GET /errand/orders/open`、:1221 `loadOpenOrders`） | **行号偏移**（实际 759；区间应含 759/1221） |
| 3 | W1-12-P1-001 | V115__drop_user_credit....sql:28 | 28 行确为 `DROP TABLE IF EXISTS user_credit;` | **成立** |
| 4 | W1-13-money | openapi.yaml:18042-18044 | `fee/price type:number format:decimal` 实际在 **18353/18355 行**（AdminTimelineItem:18340 起）；声称的 18042-18044 是 ErrandRiskMarkRequest 段，偏移 ~311 行；decimal 问题本身成立 | **行号偏移**（实际 18353-18355） |
| 5 | B3-P2-001 | CommentApplicationService.java:719-746 | foldByReport:719 / unfold:734 仅 `requireSameTenant`，无 `ctx.administrative()`，与证据一致 | **成立** |
| 6 | B2-002 | CommercePolicy.java:86 | 86 行确为 `Math.multiplyExact(...)/BASIS_POINTS_MAX` 整数整除 floor；HALF_UP 对照在 SecondhandFeeSnapshot.java（跨文件同根因），声称行号本身准确 | **成立** |
| 7 | W2-F-P2-002 | ForumSettingRegistry.java:178-201 | 178-201 共 12 个 Entry 全 def=1，含 `MONEY_WITHDRAWAL_ENABLED:200` def=1，与证据逐字一致 | **成立** |
| 8 | F5-P2-001b | apps/admin/src/v2/layout/menu.ts:51 | 证据 `iconOf(name){return ICON_MAP[name]??Odometer}` 实际在 **apps/admin/src/layout/index.vue:290**；menu.ts 真实路径是 `apps/admin/src/layout/menu.ts`（无 `v2/`）；但图标回退问题成立（menu.ts:51 引用 `icon:'Picture'` 不在 ICON_MAP:281-287 中） | **行号偏移**（证据实际在 layout/index.vue:289-291；路径多写 v2/） |
| 9 | B1-001 | Money.java:15 | 15 行确为 `Pattern.compile("[A-Z]{3}")`，不校验 ISO-4217 | **成立** |
| 10 | W2-B-003 | TradeOrderState.java:48 | 48 行 `case RESERVED -> target==PAID||SHIPPED||CANCELLED||CLOSED`，RESERVED→SHIPPED 边存在 | **成立** |

**finding 抽查统计：**
- 成立：**7/10 = 70%**
- 行号偏移（问题真实存在但行号/文件不对）：**3/10 = 30%**（#2 squareMode 759 vs 327-733；#4 openapi 18353 vs 18042；#8 证据在 index.vue 而非 menu.ts，且路径多写 v2/）
- 不成立：**0/10 = 0%**
- **行号准确率（声称行号直接指到问题）：7/10 = 70%**；若把"问题成立但行号偏移"算半对，则证据可追溯率 100%。

严重度复核：4 条 P1 严重度均合理（会员退款无路径、众包口径矛盾、DROP TABLE 不可逆、openapi 金额单位漂移）；P2/P3 与口径一致，未发现虚高或虚标。

## 2. "无问题"文件抽查（10 个，verdict=无问题 且 status=完整读）

抽样（种子 42）跨 W1-03/W1-04/W1-07bp1/W1-09bq1/W1-09bq2/W1-11p1。

| 文件 | ledger read_to | 实际行数 | 是否到末行 | 危险模式 grep |
|---|---|---|---|---|
| ProfilePrivacyApplicationService.java | 133 | 132 | 是（+1 约定） | 无命中 |
| ContentInteractionVerb.java | 21 | 20 | 是（+1 约定） | 无命中 |
| ContentSummaryQueryPort.java | 27 | 26 | 是（+1 约定） | 无命中 |
| DirectMessageRepository.java | 114 | 113 | 是（+1 约定） | 无命中 |
| PasswordAcceptance.java | 67 | 66 | 是（+1 约定） | 无命中 |
| JooqAccountAnonymizationAdapter.java | 291 | 290 | 是（+1 约定） | catch:232 非空（处理 duplicate key）；按 account_id 全局唯一无租户问题 |
| JooqGrowthTaskRepository.java | 101 | 100 | 是（+1 约定） | 按 accountId 查询，全局唯一 |
| StatsCounterProjectionIT.java | 132 | 131 | 是（+1 约定） | 无命中 |
| SocialCommentRollbackIT.java | 445 | 444 | 是（+1 约定） | 无命中 |
| SecondhandRefundNegotiationTest.java | 233 | 232 | 是（+1 约定） | 无命中 |

**read_to_line 口径说明**：inventory 工具用 `([IO.File]::ReadAllText(p) -split "`n").Count` 计行（见 `_tools/measure.ps1:7`），文件末行带换行时该值 = 实际行数+1。本次 10 个抽样全部 ledger=实际+1，即审查者确实读到了文件末行，**未发现 read_to_line 造假**。

**grep 危险模式**（catch 空块 / BigDecimal 资金 / 硬编码 password/secret/apikey / TODO/FIXME / 无租户查询）：10 文件零命中。
- **误判漏报数：0/10 = 0%**。

## 3. 系统性问题（点名批次）

对 master ledger 2843 行做全量比对，发现三类系统性偏差：

### 3.1 合并工具缺陷：W1-17q1 + W1-07bp2 共 173 文件 read_to_line=0（非审查者造假）
- **W1-17q1**：91 个文件在 master 中 read_to_line=0。源 ledger `parts/W1-17q1-ledger.csv` schema 是 `file,lines,status,notes`（无 read_to_line 列），`_tools/合并说明.md §1` 明确声明"read_to_line = lines"，但实际 master 留空=0。源 ledger status=`read`，lines=99/310/1071 等，审查者自报读全。
- **W1-07bp2**：82 个文件 read_to_line=0。源 ledger `lines_read=1-218` 区间形式，合并说明声明"取尾"，但 master 留空=0。源 ledger 实际读了 1-218 全段。
- **判定**：这是**合并脚本漏填 read_to_line 列**，不是审查者没读。但 master ledger 的覆盖率统计（合并说明 §3：79.45%）会因此把这 173 文件计为未读，导致覆盖率被低估。建议合并工具补跑这两批的 read_to_line。

### 3.2 真缺读：W1-06 共 142 文件 lines_read 远短于实际
- 源 `parts/W1-06-ledger.csv` schema `file,lines_read,reviewed`，reviewed=full。
- 抽样核对：
  - `V2WebConfiguration.java`：lines_read=104，实际 **241**（只读 43%）
  - `AdminIpWhitelistProperties.java`：lines_read=50，实际 **152**（只读 33%）
  - `V2GatewayProperties.java`：lines_read=80，实际 85（接近）
  - `V2RateLimitFilterConfiguration.java`：lines_read=45，实际 43（略多）
- **判定**：W1-06 的 lines_read 列不可靠，部分文件标 full 但实际只读了 1/3。这 142 文件中至少有相当比例尾部未逐行读。建议 W1-06 对 lines_read/实际 <0.7 的文件补读尾部。

### 3.3 尾部短读：W1-05 共 142 文件 read_to_line 比实际少 ~18 行
- 源 `parts/B5-platform-ledger.csv` schema `file,lines,read_to_line,review_depth=逐行`。
- 抽样：
  - `AiApplicationService.java`：ledger lines=874/read_to=874，实际 **946**（缺 72 行）
  - `AiChargePolicy.java`：ledger=66，实际 **75**（缺 9 行：ceilPerThousand 尾部 + `defaults()` 工厂方法未读）
  - `AiCitation.java`：ledger=31，实际 36
- 平均缺读 18.1 行，最大 115 行。
- **判定**：审查者行数统计偏小（可能用了不同计行方式或文件在读完后增长），尾部若干方法未进入审查视野。问题不如 3.2 严重，但属于"自报逐行但尾部未读"。

### 3.4 非问题（排除项）
- W1-15b 43 文件 gap=1 行：即 §2 所述 +1 计行约定，**不是缺读**。
- W1-14p3 41 文件 gap 为负（read_to > lines）：不同计行约定，**不是缺读**。
- 本次抽样的 10 个 clean 文件全部来自 schema 规范的切片（W1-03/04/07bp1/09bq1/09bq2/11p1），未踩 3.1/3.2/3.3 三个问题批次，因此 0 漏报不代表全局 0 漏报。

## 4. 结论

- finding 抽查成立率 **70%**（7/10 行号精确命中；3/10 问题真实但行号/文件偏移；0 条编造）。
- finding 行号准确率 **70%**（7/10 声称行号直接指到问题；偏移的 3 条均能在邻近 300 行内或邻近文件找到证据）。
- 无问题文件抽查误判漏报 **0/10**（抽样范围内）；但抽样未覆盖 W1-06/W1-05/W1-17q1/W1-07bp2 四个问题批次，全局漏报率需重抽这四批才能定论。
- 系统性问题：**合并脚本漏填 W1-17q1（91）+W1-07bp2（82）共 173 文件 read_to_line**（覆盖率被低估）；**W1-06（142 文件）存在真缺读**（部分文件只读 1/3）；**W1-05（142 文件）尾部短读平均 18 行**。

## 5. 产物
- 本报告：`parts/QA-抽检报告.md`
- 问题清单：`parts/QA-抽检问题清单.csv`
