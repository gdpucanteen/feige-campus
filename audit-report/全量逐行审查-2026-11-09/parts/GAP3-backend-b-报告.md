# GAP3-backend-b 补读报告（L1）

> 审查范围：
> - `server-v2/feige-money/src/test/java/com/feige/v2/money/support/InMemoryPorts.java`（1124 行）
> - `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/SecondhandStateMachineTest.java`（1025 行）
> - `apps/mini-program/src/v2/services/api/trade.ts`（948 行）
> - `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2MoneyConfiguration.java`（930 行）
> - `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2IdentityConfiguration.java`（653 行）
>
> 共 5 文件 / 4680 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动。
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**。

## 1. 结论摘要

- 覆盖：清单 5 文件，全部完整读至真实末行，未读 0。
- 发现：P0 0 / P1 0 / P2 2 / P3 5；A 6 / B 1 / C 0。
- 一句话判断：**本切片未发现阻断上线的缺陷**。金额与身份装配整体 fail-closed 纪律严格；状态机测试穷举覆盖到位；trade.ts 与 OpenAPI 类型契约对齐良好。主要问题是契约文档一处数值范围与实现矛盾、积分失败静默吞掉无告警、以及若干死代码/过时注释。

## 2. 最致命的 3 条

1. **[GAP3-P2-001] openapi.yaml:14594** `UserRating.rate` 描述为"好评率 0~1，如 0.9 = 90%"，但后端 `UserReputationApplicationService#ratingOf` 实际返回 0~100（9/10 → 90.0）。trade.ts:57 注释已自曝此差异并按 0~100 消费，但契约文档未修正——admin 后台或其他新接入端若按 0~1 解析会把 90.0 显示成 9000%。
2. **[GAP3-P2-002] V2IdentityConfiguration.java:535-560** `GrowthEventPort` 的 `awardPoints/hasAwardedPoints/revokeAwardedPoints` 三个方法全部 `catch (RuntimeException ignored)` 吞掉异常，无 `log.warn`、无指标。用户发帖/评论/下单成功但积分静默丢失，运维无任何告警通道发现"差一笔积分"。注释说"差一笔对冲流水可由审计对账补"，但本切片范围内未见对账机制引用。
3. **[GAP3-P3-003] InMemoryPorts.java:100-107** `Ledger.openAccount` 已存在时按 `accountId` 静默返回既有账户；真库 `JooqLedgerRepository.openAccount`（JooqLedgerRepository.java:161-171）在 DuplicateKey 时除按 accountId 外还会按 `(tenant, kind, owner, currency)` 回读既有行。差异在单线程 synchronized 替身里不会触发，但如果未来测试引入并发，这条差异会让"不同 id 抢同一 owner/kind/currency"的场景在内存替手里成功写两行而真库只写一行。

## 3. 逻辑正确性判读

### 3.1 InMemoryPorts（测试替身 vs 真库语义）

替身类注释（line 61-78）明确声明复刻真库三条硬约束：businessEventId 唯一索引+内容指纹、余额检查点 version CAS、写入前独立重算余额链。逐行核对：

- **Ledger.append（200-245）**：在 staging 副本上重算整批分录，任一条不成立整批失败；rowVersions 按"账户行"只推一次（line 240），复刻了真库"一行一列 version 撑 AVAILABLE/FROZEN 两槽位"的语义。✅
- **Ledger.findEntriesByAccount / findTenantEntries（248-311）**：反转 matching 列表实现"最新在前"，与真库 `ORDER BY occurred_at DESC, entry_id DESC` 同口径。✅
- **Jobs.claimDue（939-965）**：租约设置后 job 仍留在 pendingByDedupeKey，靠 leaseUntil 屏蔽重复领取；markFinished/markFailed 才移除。与真库 `UPDATE ... SET leased_until WHERE (leased_until IS NULL OR leased_until<NOW())` 语义等价。✅
- **Idempotency.reserve/complete/abandon（846-881）**：scopedKey 已存在但 requestDigest 不同抛 IDEMPOTENT_KEY_REUSED；abandon 只删未完成记录。✅
- **Settlements.insert（677-692）**：businessEventId 已登记直接拒绝；uniqueKey 且 isSettled 才拒绝（未完成的同粒度记录允许重入）。✅
- **已知差异（注释自曝 line 75-76）**：真库"风控冻结标志 CAS 与检查点推进共用同一列 version"，替身里两者各自计数——但实际代码里只有 `rowVersions` 一个 map，未见第二个版本计数器。注释描述的是历史状态，现已统一为按账户行计数，注释过时（见 GAP3-P3-004）。

### 3.2 SecondhandStateMachineTest（迁移对覆盖）

28 个 @Test 方法，覆盖：
- 正向闭环：付款→发货→收货→放款→结算回执（escrowReleaseHappensExactlyOnce）
- 已发货禁止直接退款/取消/关闭（shippedOrderCannotBeRefundedDirectly）
- 裁决是唯一事后退款通道（arbitrationIsTheOnlyPostShipmentRefundPath）
- 未收货/有仲裁/已裁决未执行时拦放款（releaseRequiresReceiptOrTimeoutAutoConfirm / releaseDeniedWhileArbitrationFiled / releaseDeniedWhileRulingNotYetExecuted）
- 放款后执行裁决被拒（ruledRefundDeniedAfterSettlement，直构聚合模拟遗留形态）
- 终态拒绝一切后续迁移（terminalOrderRejectsEveryFurtherTransition，9 个动作全测）
- 退款不超额、全额退款终态唯一（refundsCannotExceedPaidAmount）
- 0 元订单不触钱（freeGiftOrderNeverTouchesMoney，含构造器不变量测试）
- CAS 并发写（conditionalMoveAndVersionCasAreEnforced）
- 下单/支付幂等+伪造支付通知拒绝（placementAndPaymentAreIdempotent）
- 管理员强制迁移审批+跨租户拒绝（adminForcedMovesAreApprovedAndAudited）
- 未付关闭释放库存/已付取消投退款（unpaidClosesAndPaidCancelsWithRefundIntent）
- 改价窗口（repriceOnlyBeforeFundsAreCaptured）
- 放款拒绝后同幂等键重试（rejectedReleaseRetriesWithTheSameIdempotencyKey）
- 退款在途不能关闭/不能被重复支付通知洗掉/不能换工单再审/自动审核让路（4 条 P0-G/P0-F 专项）
- 外币金额按 400 拒绝（foreignCurrencyRefundAmountsFailAsInvalidRequests）
- 孤儿到账落审计不吞（paymentArrivingAfterTerminalOrderIsRecordedNotSwallowed）
- 无运单交付/快递运单号冻结（V73）

**覆盖评价**：状态机主迁移对基本穷举。未显式覆盖的边角：①卖家超时未发货自动关闭这条迁移（PAID→?）；②SHIPPED→RECEIVED 的买家手动确认已在 releaseRequiresReceiptOrTimeoutAutoConfirm 测了，自动确认也测了。整体覆盖质量高，断言精确到版本号/事件计数/审计 action 名。

### 3.3 trade.ts（契约一致性）

- 所有 DTO 类型从 `@api-schema`（OpenAPI 生成）导入，无手搓 schema。✅
- TRADE_PATHS 集中管理，全部 `/api/v2/` 前缀，无 V1 残留。✅
- 写操作普遍 `{ skipRetry: true }`，防止弱网自动重试换新幂等键。✅
- **无硬编码错误码 if/else 分支**：错误码字符串只出现在注释里作为文档说明，前端不做 `if (code === 'XXX')` 分支判断，统一走 apiClient 错误处理。✅
- **发现一处契约文档与实现矛盾**（见 GAP3-P2-001）。
- **发现一处死代码**：line 153 `pay` 与 line 148 `secondhandOrderPay` 同 URL 且 `pay` 无引用。

### 3.4 V2MoneyConfiguration（金额装配生产安全）

- **fail-closed 贯穿**：enabled=true 时缺必填证书/密钥直接 throw（line 755-763, 854-866），无默认密钥兜底。✅
- **域分离密钥派生**：cursor key（line 108, 676-684）与 vault key（line 348-358）都从 `jwtRefreshKey` 用 HMAC-SHA256 + 不同 domain label 派生，不复用原始密钥。✅
- **RuntimeChannelRegistry**：运行时热切换渠道，DB 加密凭据+环境播种；未注册渠道调用期 503（fail-closed）。✅
- **funds-mode 默认 MATCH_ONLY**（line 561）：漏配/拼错都按撮合处理，不静默回落到"平台代收"。✅
- **PayoutGateway 未配置时 UnconfiguredPayoutGateway 503**（line 604-615），冻结资金保持冻结不假装打款。✅
- **商户号两向映射互相印证**（line 467-509）：同一商户号在微信与天阙指向不同租户即启动失败。✅
- **遗留**：`assemblePaymentGateway`（369-385）与 `assembleCallbackVerifier`（416-431）public static 方法，生产 Bean 不调用，仅 TianqueChannelWiringTest 引用。P3。

### 3.5 V2IdentityConfiguration（身份装配生产安全）

- **admin IP 白名单 require-configured**：@Value 默认 false（line 142），但 application.yml line 502 prod profile 显式设为 `true`（`FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED:true`）。prod 起不来才阻断空表白名单。✅（不是 finding）
- **VerificationEvidencePort**：storage.enabled=true 时强制 S3 适配器 instanceof 检查（line 280-284），否则 throw；未启用时 UnconfiguredVerificationEvidenceAdapter 503。✅
- **WechatGateway appId/secret 默认空串**，网关自身 fail-closed 每次调用 503。✅
- **identityServices 三参 compose**（line 384-391）：生产路径不走两参退化（内存计数+无事务）。✅
- **发现**：GrowthEventPort 吞所有异常无日志（GAP3-P2-002）。

## 4. 功能完备性缺口

本切片是测试替身/装配层/前端 API 封装，不直接面向业务功能。无"能不能上线做生意"的功能缺口。

## 5. findings 明细

### GAP3-P2-001 openapi.yaml UserRating.rate 数值范围与后端实现矛盾
- 位置：`packages/api-contract/openapi.yaml:14594`；前端注释自曝 `apps/mini-program/src/v2/services/api/trade.ts:56-58`
- 问题：openapi 写 `rate: 好评率 0~1，如 0.9 = 90%`；后端 `UserReputationApplicationService#ratingOf` 实际按 `positive/total*100` 返回 0~100（9/10 → 90.0）。
- 影响：admin 后台或新接入端若按契约 0~1 解析，会把 90.0 显示成 9000%。
- 证据：openapi.yaml:14594 `rate: { type: number, format: double, description: 好评率 0~1，如 0.9 = 90%；无评价时为 0 }`；trade.ts:57 `注：openapi 把 rate 注释成 0~1 是文档误差；后端实际按 positive/total*100 计算（如 9/10 → 90.0）`
- 建议：修正 openapi.yaml 描述为"0~100，整数百分数"，或改后端返回 0~1。需要 PM/后端确认哪个是目标口径。
- 处置：**B**（需 PM 拍板哪个口径是对的，再改契约或改实现）

### GAP3-P2-002 GrowthEventPort 吞异常无日志无指标
- 位置：`server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2IdentityConfiguration.java:535-560`
- 问题：`awardPoints` catch RuntimeException 后注释"积分失败不影响主业务：吞掉"；`hasAwardedPoints` catch 后 return false；`revokeAwardedPoints` catch 后"差一笔对冲流水可由审计对账补"。三个 catch 块都没有 `log.warn` 也没有 `V2Metrics` 计数。
- 影响：积分发放/回收静默失败，用户发帖成功但积分不到账，运维无任何告警通道。对账机制在本切片范围内未见实现引用。
- 证据：line 535-537 `} catch (RuntimeException ignored) { // 积分失败不影响主业务：吞掉。 }`
- 建议：至少 `log.warn("积分接线失败 accountId={} reason={}", accountId, reason, ex)` 并打一个 counter 指标（`feige.growth.award.failure`），让对账有数据来源。
- 处置：**A**

### GAP3-P3-001 trade.ts TRADE_PATHS.pay 死代码
- 位置：`apps/mini-program/src/v2/services/api/trade.ts:153`
- 问题：`pay: (id: string) => \`/api/v2/secondhand/orders/${id}/pay\`` 与 line 148 `secondhandOrderPay` 指向同一 URL；grep 全 src/v2 无任何 `TRADE_PATHS.pay` 引用。
- 影响：误导后续开发者以为有两个支付端点。
- 证据：line 148 `secondhandOrderPay: (id: string) => \`/api/v2/secondhand/orders/${id}/pay\`,`；line 153 `pay: (id: string) => \`/api/v2/secondhand/orders/${id}/pay\`,`
- 建议：删除 line 153。
- 处置：**A**

### GAP3-P3-002 V2MoneyConfiguration assemble* 静态方法仅测试用
- 位置：`server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/config/V2MoneyConfiguration.java:369-385, 416-431`
- 问题：`assemblePaymentGateway` 与 `assembleCallbackVerifier` 是 public static，注释说"包内可见供装配测试直测"但实际声明为 `public`。生产 Bean（line 299-303 RegistryBackedPaymentGateway、line 408-413 RegistryBackedCallbackVerifier）不调用它们。仅 TianqueChannelWiringTest 引用。
- 影响：public API 面暴露了不再走的装配路径，未来维护者可能误以为是生产路径。
- 建议：降为 package-private（去掉 `public`），或加 `@VisibleForTesting` 注解。
- 处置：**A**

### GAP3-P3-003 InMemoryPorts.openAccount 与真库回读谓词差异
- 位置：`server-v2/feige-money/src/test/java/com/feige/v2/money/support/InMemoryPorts.java:100-107`
- 问题：替身 `openAccount` 已存在时按 `accountId` 查 Map 返回 existing；真库 `JooqLedgerRepository.openAccount`（JooqLedgerRepository.java:161-171）在 DuplicateKey 时除按 accountId 外还按 `(tenant, kind, owner, currency)` 回读既有行。
- 影响：单线程 synchronized 替身不会触发此差异；但若未来测试引入并发或调用方用新 id 抢同一 owner/kind/currency，替身会写两行而真库幂等只写一行。
- 证据：InMemoryPorts.java:101-104 `LedgerAccount existing = accounts.get(account.accountId()); if (existing != null) { return existing; }`；JooqLedgerRepository.java:167-170 `return findAccount(account.accountId()).or(() -> findByKindOwnerCurrency(account)).orElseThrow(...)`
- 建议：在 InMemoryPorts.openAccount 里补一条"按 (tenant,type,ownerId,currency) 回读"的分支，对齐真库幂等语义。
- 处置：**A**

### GAP3-P3-004 InMemoryPorts 类注释过时
- 位置：`server-v2/feige-money/src/test/java/com/feige/v2/money/support/InMemoryPorts.java:75-76`
- 问题：注释说"真库里'风控冻结标志'的 CAS 与'检查点推进'共用同一列版本，这里两者各自计数（本文件只有资金用例读检查点版本，没有用例同时踩两条路径）"。但实际代码里只有 `rowVersions` 一个 map（line 96），没有第二个版本计数器——注释描述的"各自计数"已不存在，现在是按账户行统一计数。
- 影响：阅读者会误以为替身里还有一个独立的风控版本计数器，增加理解成本。
- 证据：line 75-76 `仍与真库不同的一处，别当它不存在：真库里"风控冻结标志"的 CAS 与"检查点推进"共用同一列版本，这里两者各自计数`
- 建议：更新注释，说明"已统一为按账户行计数，与真库一列 version 同口径"。
- 处置：**A**

### GAP3-P3-005 SecondhandStateMachineTest:249 格式异常
- 位置：`server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/SecondhandStateMachineTest.java:249`
- 问题：`void releaseRequiresReceiptOrTimeoutAutoConfirm() {        SecondhandOrder shipped = ...`——方法左括号后同一行紧贴下一行语句，8 个空格分隔，应为换行。
- 影响：无功能影响，仅格式。
- 证据：line 249 原文 `void releaseRequiresReceiptOrTimeoutAutoConfirm() {        SecondhandOrder shipped = service.ship(...)`
- 建议：格式化。
- 处置：**A**

## 6. 覆盖账本摘要

5 文件全部完整读至真实末行，无部分读/未读。详见 `GAP3-backend-b-ledger.csv`。

## 7. 旧结论复核

本切片为补读，无旧报告结论需复核。

## 8. 死代码与半成品清单

| 文件 | 行号 | 说明 | 判定 |
|------|------|------|------|
| trade.ts | 153 | `TRADE_PATHS.pay` 与 `secondhandOrderPay` 重复且无引用 | 死代码，建议删 |
| V2MoneyConfiguration.java | 369-385, 416-431 | `assemblePaymentGateway`/`assembleCallbackVerifier` public static，仅测试引用 | 测试辅助方法暴露面过宽 |

## 9. 本次审不出结论的问题

- InMemoryPorts 与真库的并发语义差异需 Docker-backed 集成测试（`MoneyLedgerVerticalSliceIT`）才能真实验证，本切片只做静态对比。
- GrowthEventPort 吞异常后"审计对账补"的具体对账机制在本切片范围内未实现/未引用，需 L2 跨文件追踪确认是否真有对账。

## 10. 自检

抽 3 条 finding 回读核对：
1. GAP3-P2-001：回读 openapi.yaml:14594，确为"好评率 0~1"；trade.ts:57 确为"openapi 把 rate 注释成 0~1 是文档误差"。✅
2. GAP3-P2-002：回读 V2IdentityConfiguration.java:535-537，确为 `catch (RuntimeException ignored) { // 积分失败不影响主业务：吞掉。 }`，无 log。✅
3. GAP3-P3-001：回读 trade.ts:148 与 153，确为同 URL 两条 key；grep `TRADE_PATHS.pay` 全 src/v2 无引用。✅
