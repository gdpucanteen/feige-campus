# B1-kernel-money-contracts — L1 逐行静态审查报告

- 切片 ID：B1-kernel-money-contracts
- 范围：server-v2/feige-kernel + feige-money + feige-contracts（143 文件，约 19k 行）
- 轮次：wave1 / L1 静态逐行（不跨切片做 L2/L3/L4）
- 口径：四条业务线（二手/跑腿/论坛社区/会员付费）全量上线最严口径；生产资质已开通但不做真钱打款/退款验证。

## 1. 结论先行

Money 值对象与双式账本核心**质量很高**：不可变 record、long minor 单位、addExact 溢出即抛、借贷平衡在 LedgerPosting.build 构造期拒绝、负余额硬守卫、幂等键贯穿 capture/refund/withdrawal/settlement、红冲保留原分录。feige-money 与 feige-contracts main 源码中**裸 BigDecimal/double/float 命中 0 处**（grep 实证），BigDecimal 仅在 Money.ofDecimal/decimal 边界出现，符合 AGENTS.md 金额核心约定。

未发现 P0/P1 级资金正确性漏洞。发现 1 条 P2（提现开关缺省值与 fail-closed 注释不一致）、若干 P3（币种码表不校验、对账路径裸 long、openapi bizId 必填与 Java 可空不一致等），以及 1 条 C 类边界（手续费/折扣比例舍入口径在本切片外，需 L2 到 commerce/errand 切片核对）。

## 2. Money 值对象逐行判定（重点 1）

文件：`feige-kernel/src/main/java/com/feige/v2/kernel/money/Money.java`（143 行全读）

| 维度 | 判定 | 证据 |
|---|---|---|
| 构造校验 | 通过（币种格式）/ 弱（不校验 ISO 码表） | 行 15 `[A-Z]{3}` 接受 "XXX" |
| 精度/舍入 | 通过 | 行 38-45：scale>18 拒、整数位>18 拒、setScale(0,HALF_UP).longValueExact() |
| 负数 | 允许构造，subtract 主动抛、subtractOrNegative 显式放行 | 行 62-74 |
| add/subtract/multiply | 全部 Math.addExact/subtractExact/multiplyExact 溢出即抛 | 行 56-78 |
| divide | **无**按比例乘除方法；只有 split(int) 余数归首份 | 行 81-92 |
| equals/hashCode | record 自动，按 (minor,currency) | 行 13 |
| BigDecimal/long 边界转换 | decimal()=BigDecimal.valueOf(minor).movePointLeft(2) 固定 scale=2 | 行 52-54 |
| 序列化 | record 组件 (long,String)，Jackson/DB 原生友好；无可变状态 | — |
| 可变性 | record，字段 final | 行 13 |

**"用了 Money 就安全"是否成立**：在加/减/乘/拆语境下成立。但 Money 不提供"按费率乘除"（如 价格 × 0.06），费率舍入必须在边界用 BigDecimal 算好再 ofDecimal——本切片内无此代码，调用方责任见 B1-007。

## 3. feige-money 模块判定（重点 2）

- **借贷平衡**：LedgerPosting.build 行 92-97 在落账前拒绝 DEBIT≠CREDIT；SettlementLegPlanner.plan 末尾再 validatePlan 一次（行 192-202）。
- **余额非负**：LedgerPosting.build 行 114 `if (next.isNegative()) throw LEDGER_INSUFFICIENT_BALANCE`，并打 ledger_balance_negative 指标。
- **幂等**：capture 键 = `payment:<id>:capture`；退款 reserve/payout/restore 三段键固定；提现商户单号 = `withdrawal:<id>:payout` 从持久字段读回（WalletApplicationService 行 829-845）；结算以 (tenant,orderId,kind,scopeSuffix) 唯一。
- **超付防护**：PaymentOrder.recordRefundSettled 行 183-187 累加后 > amount 即 REFUND_EXCEEDS_PAID；在途退款闸门 RefundApplicationService 行 223-227。
- **差错/对账**：四方对账（订单/账本/钱包投影/渠道账单）只读不自动抹平；差异一律开 CompensationCase；人工红冲有租户一致+事件归属+一次消费三道守卫（ReconciliationApplicationService 行 283-327）。
- **提现两阶段**：申请时冻结到 FROZEN，出款时消费 FROZEN 槽位（非 AVAILABLE），避免二次扣减；渠道受理后不自动解冻，STUCK 转人工。

## 4. 跨业务线串账判定（用户口径第 2 条）

同租户内平台科目（USER_WALLET/ASSET 备付金、PLATFORM_ESCROW、PLATFORM_REVENUE、VIP_LIABILITY）被二手+跑腿+活动+会员四条线**共用一个池**。判定：

- **不会串户**：账户按 (tenantId, type, nature, currency, ownerId) 定位，跨租户不共用；每条腿 sourceId 钉死 orderId/settlementId，放款/退款按单逐笔动 exact 金额；负余额守卫拒绝"用 A 单的钱放 B 单"。
- **结算周期/冻结**：SettlementRecord 唯一键含 orderId:kind，单订单独立；提现冻结在用户自己钱包的 FROZEN 槽位，与平台池无关。
- **手续费口径**：feige-money 不计算费率（无 BigDecimal），SECESSION_PLATFORM_FEE/RIDER_EARNING 的金额由业务上下文算好后整体传入 SettlementCommand。会员折扣作用于跑腿计价、佣金=价格×费率的舍入策略**不在本切片**，已列 B1-007 转 L2。
- **风险点**：PLATFORM_ESCROW 池是控制科目而非客户明细池，其余额 = 所有在途订单应付款之和；若某业务线退款先于放款发生，LedgerPosting 负余额守卫会拒绝并抛 LEDGER_INSUFFICIENT_BALANCE（ loud failure，进补偿工单），不会静默错配。

## 5. feige-contracts 与 openapi.yaml 对照（重点 3）

- PaymentBizType（8 值）与 openapi.yaml:16185 **逐字一致**。
- SettlementCommand.SettlementKind（15 值）为内部跨上下文命令枚举，不在 openapi 直接暴露；其 requiresPayer/requiresPayee 在 record 构造期校验。
- EventKind 30+ 事件在 DomainEventEnvelope 构造期强制 resolve，未登记事件无法构造；资金事件 Category.MONEY 走独立队列。
- **差异**：openapi.yaml:16181 PaymentOrder.required 含 bizId，但 Java PaymentOrder.bizId 可空（B1-006，疑似，待 REST DTO 切片核实）。

## 6. kernel 其他共享能力误用口子（重点 4）

- PublicId UUIDv7、CursorCodec、TimeProvider、UnitOfWork、PhoneMask 均为无状态/不可变，未见误用。
- ErrorCode 枚举声明顺序与数字顺序不一致（B1-004，纯可读性）。

## 7. 裸 BigDecimal/double/float 检索（重点 5）

- feige-kernel main：仅 Money.java 行 3/36/41/49/53 边界使用 BigDecimal（即值对象本身）。
- feige-money main：grep 命中 **0**。
- feige-contracts main：grep 命中 **0**。
- 结论：本切片内无裸浮点/裸 BigDecimal 参与金额计算的遗留点。

## 8. 疑似 / 本次审不出结论的问题

- B1-006：openapi PaymentOrder.bizId required vs Java 可空——REST DTO 在交付层（出本切片），需 L2 核实序列化是否处理 null。
- B1-007：会员折扣/佣金费率舍入在 commerce/errand 切片，本切片无法判定 HALF_UP 口径是否一致。
- 真钱打款/退款/连通性：按用户硬约束不做，相关验证方法已在 findings 标 C 类。

## 9. 死代码

- WalletApplicationService 行 703-704 注释明确记录 riskUnfreezeAccount 已删除（零调用）；SettlementApplicationService 行 330-332 记录 reverseSettlement 已删除。这些是有意删除并留痕，非本次死代码。
- 切片内未发现"能改余额但零调用"的公开方法残留。

## 10. 自检（随机抽 3 条 finding 回读源码核对行号）

1. **B1-001**（Money.java:15 `Pattern CURRENCY = [A-Z]{3}`）——回读 Money.java 第 15 行，原文一致。
2. **B1-005**（FourWayReconciliation.java:48 `Money.ofMinor(1L, snapshot.currency())` / 行 49 `Money.ofMinor(ledger.captureCount(), ...)`）——回读 offset=40 起第 48/49 行，原文一致。
3. **B1-003**（WalletApplicationService.java:76 `withdrawalEnabled = () -> true`）——回读 WalletApplicationService 第 76 行，原文一致；行 73 javadoc "fail-closed" 与缺省 true 的矛盾成立。

## 11. 交付物

- 本报告：`parts/B1-kernel-money-contracts-报告.md`
- 清单台账：`parts/B1-kernel-money-contracts-ledger.csv`（143 行，逐文件）
- 发现清单：`parts/B1-kernel-money-contracts-findings.csv`（13 条：POS 3 / INFO 1 / P3 7 / P2 1 / C 1）
