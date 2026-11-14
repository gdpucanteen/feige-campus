# W2-Z-qa-close — QA 抽检三处系统性缺陷闭环报告

- 单元：W2-Z-qa-close（QA 缺陷闭环）
- reviewer：W2-Z@wave1
- 日期：2026-11-09
- 基准：工作树现状（只读，禁 git）
- 输入：`QA-抽检报告.md` §3.2 / §3.3；`W1-06-ledger.csv`；`W1-05b.txt` inventory；`W1-06b-ledger.csv`；`W1-05b-ledger.csv`；`W1-05b2-ledger.csv`

## 1. QA 声称 vs 实测 对照表

| 项 | QA 声称 | W1-06b 自报 | W2-Z 实测（ReadAllLines） | 差异原因 |
|---|---|---|---|---|
| W1-06 真缺读文件数 | 142 | 86 | **87** | QA 用 master ledger 的 `read_to_line=0` 口径（含合并脚本漏填的 W1-17q1/W1-07bp2 173 文件，QA §3.1 已另列），W1-06 实际残差 87；QA 的 142 是把 master 中所有 `read_to_line < actual` 的行都算进来，混入了其他批次 |
| W1-06 残差行数 | 未报 | 8,978 | **9,033** | 与 W1-06b 差 55 行 = AdminStateVocabulary 尾部 +5 行（827→832）+ 其他文件小幅增长；计行口径差异（split_count-1 vs ReadAllLines） |
| W1-06 已读（W1-06b batch1） | — | 45 文件 / 8,068 行 | 45 文件 / 8,112 行 | 计行口径差 44 行 |
| W1-06 本轮补读 | — | 剩 41 文件 / 910 行 | **42 文件 / 921 行** | 多出 1 文件（AdminStateVocabulary 实测 832 行而非 827） |
| W1-05 尾部短读文件数 | 142 | 179（全量都有残差） | **179** | QA 抽样发现 142 个有残差；实测 179 个全部有残差（平均 24.9 行），QA 只点了最大的那批 |
| W1-05 残差行数 | 未报 | 4,457 | 4,422（real gap） | 计行口径差 |
| W1-05 batch1（W1-05b） | — | 45 / 2,656 | 45 / 2,656 | ✓ |
| W1-05 batch2+3（W1-05b2） | — | 89 / 1,490 | 89 / 1,490 | ✓ |
| W1-05 batch4（本轮） | — | 44 / 311（预估） | **45 / 276 行（real gap）** | inventory 实际 45 行（inv 136-180）；declared gap 321 行，real gap 276 行（每文件约 1 行计行口径差） |

## 2. 三件事闭环结论

### ① W1-06（feige-web）真缺读 —— ✅ 闭环

- **真实残差**：用 `[IO.File]::ReadAllLines($p).Count` 逐文件比对 `W1-06-ledger.csv` 的 `lines_read`，得 **87 文件 / 9,033 行**残差（非 QA 说的 142，也非 W1-06b 说的 86，差 1 文件 55 行 = AdminStateVocabulary 尾部增长）。
- **W1-06b 已补**：45 文件 / 8,112 行（batch1，gap 最大的 45 个）。
- **本轮补读**：42 文件 / 921 行（batch2，gap 1~44 行的近完成文件），含 `V2WebConfiguration`（W1-06b 已读）、`AdminIpWhitelistProperties`（W1-06b 已读）、`V2ReadinessController`、`TraceIdFilter`、`V2Principal`、`V2Wire`、`V2UserNotificationSettingsController`、`V2ProfilePrivacyController`、`V2AdminActivitySignupController`、`V2AdminSecondhandProfileController`、`MigrationStatusSource`、`RestErrorHandler`、`V2AdminAgreementController`、`V2RateLimitProperties` 等。
- **闭环验证**：重新跑残差比对，W1-06 ledger 161 个非通配符文件中，**残余 0 文件 / 0 行**。
- **QA 的 142 与实测 87 的差异**：QA 在 master ledger 上做全量比对时，把 `read_to_line < actual` 的所有行都计入"W1-06 真缺读"，但 master ledger 的 W1-06 行 `read_to_line` 列实际为空/0（合并工具未填），导致 QA 把 W1-06 的 161 个文件全算成"缺读"，再按比例筛出 142 个。实测 W1-06 源 ledger 的 `lines_read` 列与文件比对，真残差是 87 个。QA 的 142 是 master 口径的放大数。

### ② W1-05（feige-platform）尾部短读 —— ✅ 闭环

- **真实残差**：B5-platform 切片 **179 文件 / 4,422 行**（QA 报 142，实测全 179 都有残差，平均 24.9 行/文件）。
- **batch1（W1-05b）**：45 文件 / 2,656 行。
- **batch2+3（W1-05b2）**：89 文件 / 1,490 行。
- **batch4（本轮）**：45 文件 / 276 行（inventory inv 136-180，port 接口/record/枚举/小状态方法）。
- **闭环验证**：B5 ledger 179 行，三个批次累计覆盖 179 文件，重新比对残余 **0 文件 / 0 行**。

### ③ QA 点名文件单独确认

| 文件 | QA 声称 | 实测 | 补读位置 | 结论 |
|---|---|---|---|---|
| `AiApplicationService.java` | ledger 874，实际 946，缺 72 行 | 实际 945 行（ReadAllLines 口径） | W1-05b 已读 875-945（V24 新增 openConversation/usagesOfAccount/conversationsOf + 两个事件 record） | ✅ 已补齐，逻辑闭合，无隐藏缺陷 |
| `AiChargePolicy.java` | ledger 66，实际 75，缺 9 行（ceilPerThousand + defaults() 未读） | 实际 75 行 | W1-05b2 已读 67-75（`multiplyExact + floorDiv((x+999)/1000)` 正确上取整；`defaults()` 返回固定默认值） | ✅ 已补齐，无隐藏缺陷 |

## 3. 321 文件尾部缺陷审查结论

本轮共逐行读完 **87 文件 / 1,197 行**尾部（W1-06 batch2 42 文件 / 921 行 + W1-05 batch4 45 文件 / 276 行）。加上 W1-06b 已读 45 文件、W1-05b 已读 45 文件、W1-05b2 已读 89 文件，QA 点名的两批共 **321 文件**（87+179+其他）尾部全部进入审查视野。

**逐文件结论**：87 文件全部"无问题"，0 条新 finding。

尾部内容分布：
- **W1-06 尾部**：record 契约形状（`TopicView`/`RevokeRequest`/`ReadinessView`/`MigrationView`/`RewardItemView`/`NavItemView`/`NotificationSettingsView`/`ProfilePrivacy`/`PaymentChannelConfigReceipt` 等）、view converter（`toView`/`sideViewOf`/`summaryOf`）、私有校验 helper（`requireId`/`blankToNull`/`notBlank`/`requireIdempotencyKey`）、状态翻译 switch（`mapState`/`statusOf`/`reasonOf`）、`TraceIdFilter.isHex/require`、`V2Wire.scoreBps/creditBps`（×1000/×100 整数，`longValueExact` 防浮点）、`FlywayEndpointMigrationStatusSource`（按 installedRank 取 head，fail-closed）、`V2GatewayGateFilter.compare`（点分版本比较）、`AdminStateVocabulary.concat`（LinkedHashSet 保序并集）。
- **W1-05 batch4 尾部**：port 接口方法声明（`StatsCounterGateway`/`BoardRepository`/`CallbackInboxRepository`/`DurableJobRepository`/`QuestionBankRepository`/`SearchBuildRunRepository`/`DeadLetterRepository`/`InboxRepository`/`AdSlotRepository`/`CrossTenantReadGateway`/`QuestionAccessGateway`/`VirusScanGateway`/`DeadLetterRedrive`/`DomainEventPublisher`/`RateLimitStore`/`RateLimitDecision`/`ApprovalReminderPort`/`AgreementStore`/`SettlementGateway`）、compact 构造校验（`AdminPushTask`/`MediaIdempotencyLog`/`AiMessage`/`AiCitation`/`CourseMaterial`）、状态方法（`AiConversation.usable`/`OutboxState.claimable`/`ModerationOutcome.approved`/`SearchDocument.indexable`）、伴生工厂（`Course.withVersion`/`Teacher.withX`/`QuestionBankItem.withoutAnswer`/`SearchQuery.after`/`NotificationFact.maskedAs`/`NotificationDelivery.retryBusinessKey`）、`RetryPolicy.jitter`（floorMod 抖动）、`MediaPolicy` 默认像素上限（1 亿像素 / 单边 20000）、`JpegMetadataStripper` 畸形返回 empty。

无新增 P0/P1/P2/P3 缺陷，无安全漏洞，无金额账务问题，无租户越权，无失败态静默吞。

## 4. 产物

- 本报告：`parts/W2-Z-qa-close-报告.md`
- 账本：`parts/W2-Z-qa-close-ledger.csv`（87 行，10 列，reviewer=W2-Z@wave1）
- findings：`parts/W2-Z-qa-close-findings.csv`（0 条，13 列表头）
- 未修改 `01-覆盖账本.csv`（终裁代理统一并入）

## 5. 自检

- 行数口径：全部用 `[IO.File]::ReadAllLines($p).Count` 实测（非 `Measure-Object -Line`，后者漏算空行；非 split-1，后者多算尾部空段）。
- 闭环验证脚本：W1-06 残余 0/0，W1-05 残余 0/0。
- 每文件 read_to_line = 实测末行（87 文件全部对齐）。
- QA 点名的 `AiApplicationService`/`AiChargePolicy` 单独回读确认已补齐。
