# GAP2-b16 补读批次 逐行审查报告（L1）
> 审查范围：清单 45 文件（42 测试 + 4 前端共享生产模块 + 2 测试内 memory 仓储），共约 5,134 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0（SettlementFailureDurabilityTest 从 81 行起读，实际读全文件 1-214），未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 2；A 2 / B 0 / C 0
- 一句话判断：本切片以测试与前端小工具为主，未发现阻断上线缺陷；2 条 P3 为健壮性/边界打磨，不影响交易与资金主链路。

## 2. 最致命的 3 条
本切片无 P0/P1/P2。最重的两条均为 P3：
1. [GAP2-b16-P3-001] apps/mini-program/src/v2/shared/shell-events.ts:56-62 title 观察锚点只挂在现存 `<title>` 节点上，若 Taro 重建该节点则 title 事件静默失效。
2. [GAP2-b16-P3-002] apps/mini-program/src/v2/shared/poster/poster-shared.ts:55-58 单字符宽度即超 maxWidth 时会先压入一个空行。

## 3. 逻辑正确性判读
- **状态机/事务/金额**：本切片不含生产领域代码；测试侧（SecondhandOfferTest、SecondhandRefundRelistsListingTest、SettlementFailureDurabilityTest、SettlementChannelAcceptanceIT）对金额（long minor）、状态迁移、回滚留痕、CAS 版本均有断言，与 Money 值对象口径一致，未见裸 BigDecimal。
- **租户越权**：测试均验证租户取自 ActiveTenant/身份上下文（V2AdminActivitySignupControllerTest:72、SecondhandUserProfileApplicationServiceTest:62、ReportOutcomeLookupIT:107），未发现请求体携带 tenantId 的反例。
- **失败态降级**：subscribe.ts:58-70 模板拉取失败静默回落空表；shell-events.ts:46 weapp/SSR 返回空 dispose；onboarding 存储 throw 回落展示态——均为显式降级，无伪装成功。
- **契约一致性**：MicrometerV2MetricsExpositionTest 用真 Prometheus 导出器 scrape 文本，钉住指标名；V2ComposeRabbitPropertyBindingTest 用 NoUnboundElementsBindHandler 反查幽灵键——两类哨兵设计合理。
- **测试质量**：未见 @Disabled；IT 类均要求真 MySQL/Flyway，未用 mock 掉被测逻辑；SecondhandCommentEncryptionBackfillWorkerTest 明确复现"队头阻塞"旧缺陷。

## 4. 功能完备性缺口
本切片不直接承载可对客功能，无上线前必须补齐项。

## 5. findings 明细
- GAP2-b16-P3-001（A）shell-events.ts:56-62：titleHost 优先取现存 `<title>` 节点。若运行时该节点被整体替换（Taro H5 navigation-bar 重建 head 子树是已知行为），挂在旧节点上的 MutationObserver 随之失效，后续路由 title 变化不再触发，H5 外壳标题同步会停。建议直接观察 `doc.head` 子树（或同时观察 head），不依赖具体 title 节点存活。
- GAP2-b16-P3-002（A）poster-shared.ts:55-58：当首字符宽度已超过 maxWidth 时，先 push 空串再把该字符置为新行，导致首行为空。建议在 push 前判断 `line.length === 0 && ch 单独超宽` 时直接 break，不产生空行。

## 6. 覆盖账本摘要
45/45 完整读，全部命中清单；无部分读、无未读。明细见 ledger.csv。

## 7. 旧结论复核
本切片为补读批次，未携带旧结论条目。

## 8. 死代码与半成品清单
- InMemoryErrandSlaStore.java / InMemoryErrandZoneStore.java：web 测试包内内存仓储替身，仅供 admin controller 单测装配，非生产代码，引用范围仅限同包测试，不列为死代码。
- 其余测试文件均被 Maven Surefire 实际执行（未见 @Disabled/@EnabledIfSystemProperty 跳过标记）。

## 9. 本次审不出结论的问题
- 各 IT（Testcontainers MySQL 8.4）在本切片只读静态源码，未实际起容器跑；它们是否在 CI 真跑通属 L3 运行时验证范围。
- shell-events 的 title 节点重建场景需真 H5 容器复现。

## 10. 自检（抽 3 条 finding 回读核对行号）
- 抽 1：GAP2-b16-P3-001 行号 56-62 —— 回读 shell-events.ts:56 `const titleNode = doc.querySelector('title')`、:57 `const titleHost = titleNode ?? doc.head`、:59-61 observe，成立。
- 抽 2：GAP2-b16-P3-002 行号 55-58 —— 回读 poster-shared.ts:55 `if (ctx.measureText(line + ch).width > maxWidth)`、:56 `lines.push(line)`、:57 `line = ch`，成立（line 初始为空串时 push 空行）。
- 抽 3：随机抽 ledger 中一个文件 settlement test 行号 81-91 断言 `assertThat(failed).isNotNull()` —— 回读 SettlementFailureDurabilityTest.java:71-77，成立。
- ledger 与清单文件数比对：清单 45 行，ledger 45 行，一致。
