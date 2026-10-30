package com.feige.v2.money.domain.ledger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;

/**
 * 一次业务事实对应的完整双式分录（append-only 的最小提交单元）。
 *
 * <p>本类是账本不变量的唯一执行者，{@code build} 阶段就拒绝非法记账：
 * <ol>
 *   <li><b>借贷平衡</b>：同一 {@code businessEventId} 内 sum(DEBIT) == sum(CREDIT)，且必须同币种；</li>
 *   <li><b>余额链连续</b>：按 (账户, 槽位) 分组，前一条 {@code balanceAfter} + 本条 delta == 本条 {@code balanceAfter}；</li>
 *   <li><b>余额非负</b>：任何槽位透支一律拒绝（{@code LEDGER_INSUFFICIENT_BALANCE}），积分/AI 额度支出同理；</li>
 *   <li><b>租户与币种一致</b>：所有腿落在同一租户、同一币种；</li>
 *   <li><b>冻结拒付</b>：被风控冻结的账户只接受红冲腿。</li>
 * </ol>
 *
 * <p>不存在 update/delete：修正只能靠 {@link #reversalLegs()} 派生的红冲分录，原分录永久保留。
 */
public final class LedgerPosting {

    private final String businessEventId;
    private final long tenantId;
    private final String currency;
    private final List<LedgerEntry> entries;
    private final Map<AccountSlot, Money> endingBalances;
    private final Map<AccountSlot, Money> netDeltas;

    private LedgerPosting(String businessEventId, long tenantId, String currency, List<LedgerEntry> entries,
                          Map<AccountSlot, Money> endingBalances, Map<AccountSlot, Money> netDeltas) {
        this.businessEventId = businessEventId;
        this.tenantId = tenantId;
        this.currency = currency;
        this.entries = List.copyOf(entries);
        this.endingBalances = Map.copyOf(endingBalances);
        this.netDeltas = Map.copyOf(netDeltas);
    }

    /**
     * @param accounts  本笔涉及的账户配置
     * @param baselines 记账前各槽位余额（仓储推导值；缺省视为 0，即全新账户）
     * @param entryIds  分录 ID 生成器：由应用层用 {@code TimeProvider} 驱动的 UUIDv7 供给，
     *                  领域层不自行读取系统时钟
     */
    public record Context(Map<PublicId, LedgerAccount> accounts,
                          Map<AccountSlot, Money> baselines,
                          PublicId operatorId,
                          Instant occurredAt,
                          Supplier<PublicId> entryIds,
                          V2Metrics metrics) {

        public Context {
            accounts = Map.copyOf(Objects.requireNonNull(accounts, "accounts"));
            baselines = Map.copyOf(Objects.requireNonNull(baselines, "baselines"));
            // operatorId 可为空：渠道回调与 worker 触发的分录没有人工操作者。
            Objects.requireNonNull(occurredAt, "occurredAt");
            Objects.requireNonNull(entryIds, "entryIds");
            metrics = metrics == null ? V2Metrics.noop() : metrics;
        }

        public Context(Map<PublicId, LedgerAccount> accounts, Map<AccountSlot, Money> baselines,
                       PublicId operatorId, Instant occurredAt, Supplier<PublicId> entryIds) {
            this(accounts, baselines, operatorId, occurredAt, entryIds, V2Metrics.noop());
        }
    }

    public static LedgerPosting build(String businessEventId, long tenantId, List<LedgerLeg> legs, Context context) {
        LedgerEntry.requireBusinessEventId(businessEventId);
        Objects.requireNonNull(context, "context");
        if (legs == null || legs.isEmpty()) {
            throw ErrorCode.LEDGER_IMBALANCE.of("业务事件 " + businessEventId + " 没有任何记账腿");
        }
        String currency = legs.get(0).amount().currency();
        for (LedgerLeg leg : legs) {
            if (!leg.amount().currency().equals(currency)) {
                throw ErrorCode.LEDGER_IMBALANCE
                        .of("同一业务事件必须同币种，否则无法判定借贷是否真平: " + leg.amount());
            }
        }
        Money debits = total(legs, LedgerDirection.DEBIT, currency);
        Money credits = total(legs, LedgerDirection.CREDIT, currency);
        if (!debits.equals(credits)) {
            throw ErrorCode.LEDGER_IMBALANCE.of(
                    "业务事件 " + businessEventId + " 借贷不平: DEBIT " + debits + " vs CREDIT " + credits);
        }

        Map<AccountSlot, Money> running = new HashMap<>(context.baselines());
        Map<AccountSlot, Money> deltas = new LinkedHashMap<>();
        List<LedgerEntry> built = new ArrayList<>(legs.size());
        for (int index = 0; index < legs.size(); index++) {
            LedgerLeg leg = legs.get(index);
            LedgerAccount account = context.accounts().get(leg.accountId());
            if (account == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("账本账户不存在: " + leg.accountId());
            }
            account.requireTenant(tenantId);
            account.requireCurrency(currency);
            account.requireAccepts(leg.sourceType());
            AccountSlot key = leg.slotKey();
            Money current = running.getOrDefault(key, Money.ofMinor(0L, currency));
            Money next = current.add(leg.delta(account.nature()));
            if (next.isNegative()) {
                // 负余额守卫是账本最硬的一条不变量：拒绝事实必须可观测，否则"有人想透支"只剩日志。
                context.metrics().ledgerBalanceNegative(account.type().name());
                throw ErrorCode.LEDGER_INSUFFICIENT_BALANCE.of("账户 " + account.accountId() + " 槽位 " + leg.slot()
                        + " 余额 " + current + " 不足以记入 " + leg.amount() + "（业务事件 " + businessEventId + "）");
            }
            running.put(key, next);
            deltas.merge(key, leg.delta(account.nature()), Money::add);
            built.add(new LedgerEntry(context.entryIds().get(), businessEventId, index, tenantId,
                    account.accountId(), leg.direction(), leg.slot(), leg.amount(), next,
                    leg.sourceType(), leg.sourceId(), context.occurredAt(), context.operatorId(), leg.reversalOf()));
        }
        Map<AccountSlot, Money> endings = new LinkedHashMap<>();
        deltas.keySet().forEach(key -> endings.put(key, running.get(key)));
        return new LedgerPosting(businessEventId, tenantId, currency, built, endings, deltas);
    }

    /**
     * 从仓储已存分录重建（幂等重放路径）。
     *
     * <p>{@code netDeltas} 故意留空：重放时副作用（钱包投影、事件）已由首次写入者完成，
     * 再返回增量会造成二次入账。
     */
    public static LedgerPosting ofStored(String businessEventId, List<LedgerEntry> stored) {
        if (stored == null || stored.isEmpty()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("业务事件 " + businessEventId + " 在账本中没有任何分录");
        }
        List<LedgerEntry> ordered = new ArrayList<>(stored);
        ordered.sort((left, right) -> Integer.compare(left.sequenceNo(), right.sequenceNo()));
        String currency = ordered.get(0).amount().currency();
        long tenantId = ordered.get(0).tenantId();
        Map<AccountSlot, Money> endings = new LinkedHashMap<>();
        for (LedgerEntry entry : ordered) {
            if (!entry.businessEventId().equals(businessEventId)) {
                throw ErrorCode.LEDGER_IMBALANCE.of("重建分录时 businessEventId 不一致: " + entry.entryId());
            }
            if (!entry.amount().currency().equals(currency)) {
                throw ErrorCode.LEDGER_IMBALANCE.of("同一业务事件出现多币种分录: " + entry.entryId());
            }
            endings.put(entry.slotKey(), entry.balanceAfter());
        }
        return new LedgerPosting(businessEventId, tenantId, currency, ordered, endings, Map.of());
    }

    public String businessEventId() {
        return businessEventId;
    }

    public long tenantId() {
        return tenantId;
    }

    public String currency() {
        return currency;
    }

    public List<LedgerEntry> entries() {
        return entries;
    }

    public List<PublicId> entryIds() {
        return entries.stream().map(LedgerEntry::entryId).toList();
    }

    /** 记账后各槽位余额。 */
    public Map<AccountSlot, Money> endingBalances() {
        return endingBalances;
    }

    /**
     * 各槽位净变化，用于同一事务内推进钱包读模型。
     * 由分录推导，因此钱包投影不可能与账本"各算各的"。
     */
    public Map<AccountSlot, Money> netDeltas() {
        return netDeltas;
    }

    public Money totalDebit() {
        return totalEntries(LedgerDirection.DEBIT);
    }

    public Money totalCredit() {
        return totalEntries(LedgerDirection.CREDIT);
    }

    public List<AccountSlot> touchedSlots() {
        return entries.stream().map(LedgerEntry::slotKey).distinct().toList();
    }

    /**
     * 幂等指纹：只含记账意图（账户/槽位/方向/金额/来源），不含分录 ID 与余额快照，
     * 使"同一业务事实重复提交"可被判为重放，而"同一幂等键不同内容"必须报错。
     */
    public String digest() {
        return businessEventId + "#" + entries.stream()
                .map(LedgerEntry::canonicalForm)
                .collect(Collectors.joining("&"));
    }

    /** 红冲腿：方向取反、槽位不变、指向原分录，由调用方以新的 businessEventId 落账。 */
    public List<LedgerLeg> reversalLegs() {
        return entries.stream().map(LedgerEntry::toReversalLeg).toList();
    }

    public boolean containsAccount(PublicId accountId) {
        return entries.stream().anyMatch(entry -> entry.accountId().equals(accountId));
    }

    /** 指定账户在指定方向上的合计（对账用：例如"该订单在账本里实际记了多少 CREDIT"）。 */
    public Money amountOf(PublicId accountId, LedgerDirection direction) {
        return entries.stream()
                .filter(entry -> entry.accountId().equals(accountId) && entry.direction() == direction)
                .map(LedgerEntry::amount)
                .reduce(Money.ofMinor(0L, currency), Money::add);
    }

    /** 指定业务事件的合计金额 = 借方合计（借贷已强制相等）。 */
    public Money grossAmount() {
        return totalDebit();
    }

    @Override
    public String toString() {
        return "LedgerPosting[" + businessEventId + " x" + entries.size() + " " + currency + "]";
    }

    private Money totalEntries(LedgerDirection direction) {
        return entries.stream().filter(entry -> entry.direction() == direction)
                .map(LedgerEntry::amount).reduce(Money.ofMinor(0L, currency), Money::add);
    }

    private static Money total(List<LedgerLeg> legs, LedgerDirection direction, String currency) {
        return legs.stream().filter(leg -> leg.direction() == direction)
                .map(LedgerLeg::amount).reduce(Money.ofMinor(0L, currency), Money::add);
    }
}
