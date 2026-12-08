package com.feige.v2.money.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.AccountSlot;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalance;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerPosting;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.domain.wallet.WalletOperation;
import com.feige.v2.money.port.LedgerRepository;
import com.feige.v2.money.port.WalletRepository;

/**
 * 账本写入用例：所有资金变化的唯一入口。
 *
 * <p>一次 {@link #post} 在实现方的同一个数据库事务内完成三件事：
 * <ol>
 *   <li>双式校验（{@link LedgerPosting#build}）；</li>
 *   <li>带检查点版本的 append（幂等 + 并发串行化）；</li>
 *   <li>由分录净增量推导的钱包投影推进。</li>
 * </ol>
 *
 * <p>重放（{@code replayed}）不再返回新的净增量，钱包投影也由 {@code (businessEventId, accountId)}
 * 回执去重，因此"同一业务事实投递 N 次"与"恰好一次"在余额上不可区分——这就是重复回调、重复结算
 * 不会重复入账的原因。
 */
public class LedgerApplicationService {

    /** 乐观锁冲突后的重读重算次数；持续竞争则把冲突交给上层 worker 重放。 */
    private static final int MAX_APPEND_ATTEMPTS = 5;

    private final LedgerRepository ledger;
    private final WalletRepository wallets;
    private final MoneyIdGenerator ids;
    private final TimeProvider time;
    private final MoneyPolicy policy;
    private final UnitOfWork unitOfWork;
    private final V2Metrics metrics;

    public LedgerApplicationService(LedgerRepository ledger, WalletRepository wallets, MoneyIdGenerator ids,
                                    TimeProvider time, MoneyPolicy policy, UnitOfWork unitOfWork) {
        this(ledger, wallets, ids, time, policy, unitOfWork, V2Metrics.noop());
    }

    public LedgerApplicationService(LedgerRepository ledger, WalletRepository wallets, MoneyIdGenerator ids,
                                    TimeProvider time, MoneyPolicy policy, UnitOfWork unitOfWork,
                                    V2Metrics metrics) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.wallets = Objects.requireNonNull(wallets, "wallets");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.time = Objects.requireNonNull(time, "time");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /**
     * 落一笔业务事实。
     *
     * <p>并发下检查点版本会被其他业务事实推进，因此这里做"重读基线 + 重算余额链"的有界重试：
     * 每次重试都以最新余额重新校验可行性（透支依然会被拒），而不是拿旧基线硬写。
     *
     * @param operatorId 人工操作者；渠道回调 / worker 触发时传 {@code null}
     */
    public PostResult post(String businessEventId, long tenantId, List<LedgerLeg> legs, PublicId operatorId) {
        Objects.requireNonNull(legs, "legs");
        // 嵌套调用（用例套用例，如收款确认内落账）不得就地重试（D-B15-001）：前次尝试落下的
        // 半笔分录没有回滚，同事务重试会撞上自己刚插的唯一键被误判成"重放"、跳过检查点 CAS——
        // 分录落了、余额没推进，账实分离与丢事件由此而来。与 MoneyLockContentionGuard 同一条
        // 纪律：重试只发生在最外层边界，冲突上抛由它整笔回滚后完整重跑用例。
        if (unitOfWork.inTransaction()) {
            return unitOfWork.inTransaction(() -> postOnce(businessEventId, tenantId, legs, operatorId));
        }
        V2Exception lastConflict = null;
        for (int attempt = 0; attempt < MAX_APPEND_ATTEMPTS; attempt++) {
            try {
                // 一次尝试 = 一个工作单元：分录与钱包投影同提交同回滚。
                // 边界刻意只包住单次尝试——重试要在<b>新事务</b>里重读基线，
                // 若整个循环待在一个事务里，可重复读快照会让每次重试都看到同一份旧余额。
                return unitOfWork.inTransaction(() -> postOnce(businessEventId, tenantId, legs, operatorId));
            } catch (V2Exception ex) {
                if (ex.errorCode() != ErrorCode.OPTIMISTIC_LOCK_CONFLICT) {
                    throw ex;
                }
                lastConflict = ex;
            }
        }
        throw lastConflict;
    }

    private PostResult postOnce(String businessEventId, long tenantId, List<LedgerLeg> legs, PublicId operatorId) {
        // A previously committed business fact is authoritative. Resolve its idempotency key before
        // deriving balances so a legitimate replay still succeeds after later transfers consumed
        // the original account balance. The unique business-event constraint in append remains the
        // concurrency arbiter when two first attempts race.
        List<LedgerEntry> stored = ledger.findByBusinessEvent(businessEventId);
        if (!stored.isEmpty()) {
            requireMatchingReplay(businessEventId, tenantId, legs, stored);
            return new PostResult(LedgerPosting.ofStored(businessEventId, stored), true);
        }

        Instant now = time.now();
        Map<PublicId, LedgerAccount> accounts = ledger.accountsOf(distinctAccountIds(legs));
        Map<AccountSlot, LedgerBalance> checkpoints = ledger.balancesOf(distinctSlots(legs));
        Map<AccountSlot, Money> baselines = new HashMap<>();
        Map<AccountSlot, Long> expectedVersions = new HashMap<>();
        checkpoints.forEach((key, balance) -> {
            baselines.put(key, balance.balance());
            expectedVersions.put(key, balance.checkpointVersion());
        });
        LedgerPosting posting = LedgerPosting.build(businessEventId, tenantId, legs,
                new LedgerPosting.Context(accounts, baselines, operatorId, now, ids::next, metrics));
        LedgerRepository.AppendResult appended = ledger.append(posting, expectedVersions);
        // 增量始终从落地的分录推导：重试命中重放时，未完成的投影仍会被补齐且只补一次。
        projectWallets(appended.entries(), accounts, businessEventId, posting.currency(), now);
        return new PostResult(appended.replayed() ? appended.asPosting(businessEventId) : posting,
                appended.replayed());
    }

    private static void requireMatchingReplay(String businessEventId, long tenantId, List<LedgerLeg> requested,
            List<LedgerEntry> stored) {
        boolean matches = stored.size() == requested.size();
        for (int index = 0; matches && index < requested.size(); index++) {
            LedgerLeg leg = requested.get(index);
            LedgerEntry entry = stored.get(index);
            matches = entry.tenantId() == tenantId && entry.accountId().equals(leg.accountId())
                    && entry.direction() == leg.direction() && entry.slot() == leg.slot()
                    && entry.amount().equals(leg.amount()) && entry.sourceType() == leg.sourceType()
                    && entry.sourceId().equals(leg.sourceId())
                    && Objects.equals(entry.reversalOf(), leg.reversalOf());
        }
        if (!matches) {
            throw ErrorCode.LEDGER_ENTRY_DUPLICATE.of("业务事件 " + businessEventId
                    + " 已按不同内容落账，拒绝改写资金事实");
        }
    }

    /**
     * 红冲一整笔已落账的分录。
     *
     * <p>{@code reversalBusinessEventId} 必须由调用方按业务确定性生成（如
     * {@code refund:<id>:restore}），这样"重复红冲"会命中同一幂等键而只落一次；
     * 本方法不提供"任意时刻再冲一次"的入口。
     */
    public PostResult reverse(String originalBusinessEventId, String reversalBusinessEventId, PublicId operatorId) {
        List<LedgerEntry> original = ledger.findByBusinessEvent(originalBusinessEventId);
        if (original.isEmpty()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("待红冲的业务事实在账本中不存在: " + originalBusinessEventId);
        }
        LedgerPosting posting = LedgerPosting.ofStored(originalBusinessEventId, original);
        return post(reversalBusinessEventId, posting.tenantId(), posting.reversalLegs(), operatorId);
    }

    /** 已落账的业务事实；对账与补偿路径据此判断"资金事实是否已经存在"。 */
    public Optional<LedgerPosting> postingOf(String businessEventId) {
        List<LedgerEntry> entries = ledger.findByBusinessEvent(businessEventId);
        return entries.isEmpty() ? Optional.empty() : Optional.of(LedgerPosting.ofStored(businessEventId, entries));
    }

    /**
     * 按来源事实读取分录（补偿工单候选原始事件，P0-05）：租户谓词由仓储层强制，
     * 只可能返回本校账本里真实存在的来源事实。
     */
    public List<LedgerEntry> entriesBySource(long tenantId, PublicId sourceId) {
        return ledger.findEntriesBySource(tenantId, sourceId);
    }

    public LedgerAccount account(PublicId accountId) {
        return ledger.requireAccount(accountId);
    }

    public Optional<LedgerAccount> findAccount(PublicId accountId) {
        return ledger.findAccount(accountId);
    }

    public LedgerAccount accountOfOwner(long tenantId, LedgerAccountType type, PublicId ownerId) {
        return ledger.findAccountByOwner(tenantId, type, ownerId).orElseThrow(
                () -> ErrorCode.RESOURCE_NOT_FOUND.of("租户 " + tenantId + " 用户 " + ownerId + " 缺少 " + type + " 账户"));
    }

    public Optional<LedgerAccount> findAccountOfOwner(long tenantId, LedgerAccountType type, PublicId ownerId) {
        return ledger.findAccountByOwner(tenantId, type, ownerId);
    }

    public Optional<LedgerAccount> findAccountOfOwner(long tenantId, LedgerAccountType type, PublicId ownerId,
                                                      String currency) {
        return ledger.findAccountByOwner(tenantId, type, ownerId, currency);
    }

    public LedgerAccount platformAccount(long tenantId, LedgerAccountType type, AccountNature nature) {
        return ledger.requirePlatformAccount(tenantId, type, nature);
    }

    public Optional<LedgerAccount> findPlatformAccount(long tenantId, LedgerAccountType type, AccountNature nature) {
        return ledger.findPlatformAccount(tenantId, type, nature);
    }

    public Optional<LedgerAccount> findPlatformAccount(long tenantId, LedgerAccountType type, AccountNature nature,
                                                       String currency) {
        return ledger.findPlatformAccount(tenantId, type, nature, currency);
    }

    /** Reads one balance checkpoint without scanning the account's full append-only statement. */
    public LedgerBalance balanceOf(PublicId accountId, LedgerBalanceSlot slot) {
        LedgerAccount account = ledger.requireAccount(accountId);
        AccountSlot key = new AccountSlot(accountId, slot);
        return ledger.balancesOf(List.of(key)).getOrDefault(key,
                LedgerBalance.empty(accountId, slot, account.currency(), 0));
    }

    public LedgerAccount openAccount(LedgerAccount account) {
        return ledger.openAccount(account);
    }

    /**
     * 更新账户配置（风控冻结标志）。
     *
     * <p>配置变更与资金变更分开：冻结不会写任何分录，也不会改余额，只让后续 {@code post} 被拒绝。
     */
    public LedgerAccount updateAccountConfig(LedgerAccount account, long expectedVersion) {
        return ledger.updateAccount(account, expectedVersion);
    }

    /**
     * 游标读某个账户槽位的分录（对账重算与内部编排共用）。
     *
     * <p><b>本方法不做租户归属校验</b>：它按账户直读，供对账/推导余额使用。
     * 对外流水（{@code GET /wallet/ledger}）必须走
     * {@link WalletApplicationService#statementOf} —— 那条路径先把账户收敛到"当前租户的当前用户"。
     */
    public CursorPage<LedgerEntry> entriesOf(PublicId accountId, LedgerBalanceSlot slot, String cursor) {
        return ledger.findEntriesByAccount(accountId, slot, Set.of(), cursor, policy.ledgerPageSize());
    }

    /**
     * 从分录独立重算账户余额（对账侧真相）。
     *
     * <p>逐槽位取回追加顺序的分录后直接拼接：余额链按 (账户, 槽位) 独立推进，跨槽位的先后不影响校验；
     * 反过来"按分录 ID 排序"是错的——UUIDv7 只保证毫秒级时间序，同毫秒内的分录顺序不可靠。
     */
    public LedgerAccount.DerivedBalances deriveBalances(PublicId accountId) {
        LedgerAccount account = ledger.requireAccount(accountId);
        List<LedgerEntry> all = new ArrayList<>();
        for (LedgerBalanceSlot slot : LedgerBalanceSlot.values()) {
            all.addAll(allEntries(accountId, slot));
        }
        return account.deriveBalance(all);
    }

    /**
     * 一个槽位的全部分录，<b>按追加顺序（最旧在前）</b>返回。
     *
     * <p>为什么这里要显式倒序：{@code findEntriesByAccount} 是分页读模型，方向是"最新在前"
     * （真库语句 {@code ORDER BY occurred_at DESC, entry_id DESC}，游标语义与之一致），
     * 而余额链只能按追加方向重算——倒着走会把第一笔 debit 当成从 0 起扣，
     * 于是每个有多笔分录的正常账户都会被报成"余额链断裂"（{@link #deriveBalances} 的
     * {@code chainBroken} 就是对账差异信号）。顺序在这里归一，而不是让每个调用方各记一遍方向。
     */
    public List<LedgerEntry> allEntries(PublicId accountId, LedgerBalanceSlot slot) {
        List<LedgerEntry> collected = new ArrayList<>();
        String cursor = null;
        do {
            CursorPage<LedgerEntry> page = ledger.findEntriesByAccount(accountId, slot, Set.of(), cursor,
                    policy.ledgerPageSize());
            collected.addAll(page.items());
            cursor = page.nextCursor();
        } while (cursor != null);
        java.util.Collections.reverse(collected);
        return List.copyOf(collected);
    }

    private void projectWallets(List<LedgerEntry> entries, Map<PublicId, LedgerAccount> accounts,
                                String businessEventId, String currency, Instant now) {
        Map<PublicId, Money[]> byAccount = new LinkedHashMap<>();
        for (LedgerEntry entry : entries) {
            LedgerAccount account = accounts.get(entry.accountId());
            if (account == null || !account.projectsToWallet()) {
                continue;
            }
            Money[] pair = byAccount.computeIfAbsent(entry.accountId(),
                    key -> new Money[]{Money.ofMinor(0L, currency), Money.ofMinor(0L, currency)});
            int index = entry.slot() == LedgerBalanceSlot.AVAILABLE ? 0 : 1;
            pair[index] = pair[index].add(entry.delta(account.nature()));
        }
        byAccount.forEach((accountId, pair) -> {
            LedgerAccount account = accounts.get(accountId);
            WalletOperation operation = inferOperation(pair[0], pair[1]);
            Money magnitude = pair[0].isNegative() ? pair[0].negate() : pair[0];
            if (magnitude.isZero()) {
                magnitude = pair[1].isNegative() ? pair[1].negate() : pair[1];
            }
            if (!wallets.firstTimeMutation(accountId, businessEventId, operation, magnitude)) {
                return;
            }
            WalletAccount wallet = wallets.find(accountId).orElseGet(
                    () -> wallets.open(accountId, account.tenantId(), account.ownerId(), account.currency(), now));
            long expectedVersion = wallet.version();
            WalletAccount updated = wallet.applyProjection(pair[0], pair[1], businessEventId, now,
                    ErrorCode.LEDGER_INSUFFICIENT_BALANCE);
            wallets.save(updated, expectedVersion);
            if (!updated.equals(wallets.require(accountId))) {
                // 投影与账本必须同步落地；不一致说明实现方事务边界有问题，宁可失败也不留差额。
                metrics.ledgerImbalance();
                throw ErrorCode.LEDGER_IMBALANCE
                        .of("钱包投影与账本分录不同步: " + accountId + " 业务事件 " + businessEventId);
            }
        });
    }

    private static WalletOperation inferOperation(Money availableDelta, Money frozenDelta) {
        boolean availableUp = availableDelta.minor() > 0;
        boolean frozenUp = frozenDelta.minor() > 0;
        if (frozenUp) {
            return WalletOperation.FREEZE;
        }
        if (frozenDelta.isNegative()) {
            return WalletOperation.UNFREEZE;
        }
        return availableUp ? WalletOperation.CREDIT : WalletOperation.DEBIT;
    }

    private static List<PublicId> distinctAccountIds(List<LedgerLeg> legs) {
        List<PublicId> ids = new ArrayList<>();
        legs.forEach(leg -> {
            if (!ids.contains(leg.accountId())) {
                ids.add(leg.accountId());
            }
        });
        return ids;
    }

    private static List<AccountSlot> distinctSlots(List<LedgerLeg> legs) {
        Map<AccountSlot, AccountSlot> seen = new LinkedHashMap<>();
        legs.forEach(leg -> seen.putIfAbsent(leg.slotKey(), leg.slotKey()));
        return List.copyOf(seen.values());
    }

    /** 落账结果：{@code replayed} 告诉调用方是否已经存在同一资金事实。 */
    public record PostResult(LedgerPosting posting, boolean replayed) {

        public PostResult {
            Objects.requireNonNull(posting, "posting");
        }

        public boolean appliedNow() {
            return !replayed;
        }

        public Money grossAmount() {
            return posting.grossAmount();
        }
    }
}
