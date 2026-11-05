package com.feige.v2.money.support;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.AccountSlot;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalance;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerPosting;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.CallbackInbox;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.domain.wallet.WalletOperation;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.CallbackInboxRepository;
import com.feige.v2.money.port.ChannelStatementStore;
import com.feige.v2.money.port.CompensationCaseRepository;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.DomainEventPublisher;
import com.feige.v2.money.port.IdempotentCommandRepository;
import com.feige.v2.money.port.LedgerRepository;
import com.feige.v2.money.port.PaymentOrderRepository;
import com.feige.v2.money.port.ReconciliationPort;
import com.feige.v2.money.port.RefundOrderRepository;
import com.feige.v2.money.port.SettlementRepository;
import com.feige.v2.money.port.WalletRepository;

/**
 * 内存版端口实现：用于在无 DB / 无网络 / 无 Docker 的条件下验证账务不变量。
 *
 * <p>刻意复刻真库的三条硬约束，否则测试会给出虚假的安全感：
 * <ul>
 *   <li>{@code businessEventId} 唯一索引（+ 内容指纹，区分重放与冲突）；</li>
 *   <li>余额检查点 version 的条件更新（CAS 失败即 {@code OPTIMISTIC_LOCK_CONFLICT}）。
 *       <b>版本按"账户行"记，不按槽位记</b>：真库里 {@code ledger_account} 一行同时放
 *       {@code balance_minor} 与 {@code frozen_minor}，却只有<b>一列</b> {@code version}。
 *       早先这里给 AVAILABLE/FROZEN 各发一套版本号，于是"同账户双槽位"的分录
 *       （提现冻结 {@code AVAILABLE→FROZEN}）在 1600+ 例单测里全绿，而真库里它的两条 UPDATE
 *       必然第二条 0 行受影响（见 {@code MoneyLedgerVerticalSliceIT} 的那条真库用例）。</li>
 *   <li>仓储在写入前<b>独立重算</b>余额链，不信任调用方算好的 {@code balanceAfter}。</li>
 * </ul>
 * 仍与真库不同的一处，别当它不存在：真库里"风控冻结标志"的 CAS 与"检查点推进"共用同一列版本，
 * 这里两者各自计数（本文件只有资金用例读检查点版本，没有用例同时踩两条路径）。
 * <p>所有方法 {@code synchronized}，使多线程测试观察到的是数据库行锁语义而不是集合竞态。
 */
public final class InMemoryPorts {

    /** UUIDv7 比较器：分页要的是"创建序"，与库里 {@code ORDER BY id} 同一口径。 */
    private static final Comparator<PublicId> BY_ID = PublicId::compare;

    private InMemoryPorts() {
    }

    // ------------------------------------------------------------------ 账本

    public static final class Ledger implements LedgerRepository {

        private final Map<PublicId, LedgerAccount> accounts = new LinkedHashMap<>();
        private final Map<String, List<LedgerEntry>> entriesByEvent = new LinkedHashMap<>();
        private final Map<String, String> digestByEvent = new LinkedHashMap<>();
        private final Map<AccountSlot, Checkpoint> checkpoints = new HashMap<>();
        /** 检查点版本按账户行记（真库里那是同一列），槽位只分开余额。 */
        private final Map<PublicId, Long> rowVersions = new HashMap<>();
        private final List<LedgerEntry> allEntries = new ArrayList<>();

        @Override
        public synchronized LedgerAccount openAccount(LedgerAccount account) {
            LedgerAccount existing = accounts.get(account.accountId());
            if (existing != null) {
                return existing;
            }
            accounts.put(account.accountId(), account);
            return account;
        }

        @Override
        public synchronized LedgerAccount updateAccount(LedgerAccount account, long expectedVersion) {
            LedgerAccount existing = requireExisting(account.accountId());
            if (existing.version() != expectedVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账户配置版本已变化: " + account.accountId());
            }
            accounts.put(account.accountId(), account);
            return account;
        }

        private LedgerAccount requireExisting(PublicId accountId) {
            LedgerAccount account = accounts.get(accountId);
            if (account == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("账本账户不存在: " + accountId);
            }
            return account;
        }

        @Override
        public synchronized Optional<LedgerAccount> findAccount(PublicId accountId) {
            return Optional.ofNullable(accounts.get(accountId));
        }

        @Override
        public synchronized Map<PublicId, LedgerAccount> accountsOf(Collection<PublicId> accountIds) {
            Map<PublicId, LedgerAccount> result = new LinkedHashMap<>();
            for (PublicId accountId : accountIds) {
                result.put(accountId, requireAccount(accountId));
            }
            return result;
        }

        @Override
        public synchronized Optional<LedgerAccount> findAccountByOwner(long tenantId, LedgerAccountType type,
                                                                      PublicId ownerId) {
            return accounts.values().stream()
                    .filter(account -> account.tenantId() == tenantId && account.type() == type
                            && Objects.equals(account.ownerId(), ownerId))
                    .findFirst();
        }

        @Override
        public synchronized Optional<LedgerAccount> findPlatformAccount(long tenantId, LedgerAccountType type,
                                                                        AccountNature nature) {
            return accounts.values().stream()
                    .filter(account -> account.tenantId() == tenantId && account.type() == type
                            && account.nature() == nature && account.isPlatformOwned())
                    .findFirst();
        }

        @Override
        public synchronized Optional<LedgerAccount> findPlatformAccount(long tenantId, LedgerAccountType type,
                                                                        AccountNature nature, String currency) {
            return findPlatformAccount(tenantId, type, nature)
                    .filter(account -> account.currency().equals(currency));
        }

        @Override
        public synchronized Optional<LedgerAccount> findAccountByOwner(long tenantId, LedgerAccountType type,
                                                                      PublicId ownerId, String currency) {
            return findAccountByOwner(tenantId, type, ownerId)
                    .filter(account -> account.currency().equals(currency));
        }

        @Override
        public synchronized List<LedgerEntry> findByBusinessEvent(String businessEventId) {
            return List.copyOf(entriesByEvent.getOrDefault(businessEventId, List.of()));
        }

        @Override
        public synchronized List<LedgerEntry> findEntriesBySource(long tenantId, PublicId sourceId) {
            return allEntries.stream()
                    .filter(entry -> entry.tenantId() == tenantId && entry.sourceId().equals(sourceId))
                    .sorted(Comparator.comparing(LedgerEntry::occurredAt)
                            .thenComparing(LedgerEntry::entryId, PublicId::compare))
                    .toList();
        }

        @Override
        public synchronized Map<AccountSlot, LedgerBalance> balancesOf(Collection<AccountSlot> slots) {
            Map<AccountSlot, LedgerBalance> result = new LinkedHashMap<>();
            for (AccountSlot slot : slots) {
                Checkpoint checkpoint = checkpointFor(slot);
                if (checkpoint != null) {
                    result.put(slot, checkpoint.snapshot(slot, rowVersion(slot)));
                }
            }
            return result;
        }

        @Override
        public synchronized AppendResult append(LedgerPosting posting, Map<AccountSlot, Long> expectedVersions) {
            List<LedgerEntry> existing = entriesByEvent.get(posting.businessEventId());
            if (existing != null) {
                if (!digestByEvent.get(posting.businessEventId()).equals(posting.digest())) {
                    throw ErrorCode.LEDGER_ENTRY_DUPLICATE.of("业务事件 " + posting.businessEventId()
                            + " 已按不同内容落账，拒绝改写资金事实");
                }
                return new AppendResult(existing, true);
            }
            // 先在副本上重算整批分录：任一条不成立就整批失败，绝不留"半笔资金事实"。
            Map<AccountSlot, Checkpoint> staging = new LinkedHashMap<>();
            Set<PublicId> touchedRows = new LinkedHashSet<>();
            for (LedgerEntry entry : posting.entries()) {
                LedgerAccount account = accounts.get(entry.accountId());
                if (account == null) {
                    throw ErrorCode.RESOURCE_NOT_FOUND.of("账本账户不存在: " + entry.accountId());
                }
                Checkpoint stored = requireCheckpoint(entry.slotKey());
                long row = rowVersion(entry.slotKey());
                Long expected = expectedVersions.get(entry.slotKey());
                if (expected != null && row != expected) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账本检查点版本已变化: " + entry.slotKey()
                            + " 期望 " + expected + " 实际账户行版本 " + row);
                }
                touchedRows.add(entry.accountId());
                Checkpoint working = staging.computeIfAbsent(entry.slotKey(), key -> stored.copy());
                Money recomputed = working.balance.add(entry.delta(account.nature()));
                if (recomputed.isNegative()) {
                    throw ErrorCode.LEDGER_INSUFFICIENT_BALANCE.of("槽位 " + entry.slotKey() + " 余额不足");
                }
                if (!recomputed.equals(entry.balanceAfter())) {
                    throw ErrorCode.LEDGER_IMBALANCE.of("余额链断裂：" + entry.entryId() + " 声称 "
                            + entry.balanceAfter() + "，仓储重算为 " + recomputed);
                }
                working.balance = recomputed;
                working.entryCount++;
                working.lastEntryId = entry.entryId();
            }
            staging.forEach((key, checkpoint) -> checkpoints.put(key, checkpoint));
            // 一行只有一列 version：同一账户在本批里被碰了几个槽位都只推进一次行版本。
            touchedRows.forEach(accountId -> rowVersions.merge(accountId, 1L, Long::sum));
            entriesByEvent.put(posting.businessEventId(), List.copyOf(posting.entries()));
            digestByEvent.put(posting.businessEventId(), posting.digest());
            allEntries.addAll(posting.entries());
            return new AppendResult(posting.entries(), false);
        }

        @Override
        public synchronized CursorPage<LedgerEntry> findEntriesByAccount(PublicId accountId, LedgerBalanceSlot slot,
                                                                        Set<LedgerSourceType> sourceTypes,
                                                                        String cursor, int pageSize) {
            List<LedgerEntry> matching = new ArrayList<>();
            for (LedgerEntry entry : allEntries) {
                if (entry.accountId().equals(accountId) && entry.slot() == slot
                        && (sourceTypes == null || sourceTypes.isEmpty() || sourceTypes.contains(entry.sourceType()))) {
                    matching.add(entry);
                }
            }
            // 分页方向必须与真库一致：JooqLedgerRepository 的这条语句是
            // ORDER BY occurred_at DESC, entry_id DESC（最新在前）。替身以前给的是追加顺序，
            // 于是"把分页倒回追加顺序"这件事在单测里永远测不到——见 LedgerApplicationService#allEntries。
            java.util.Collections.reverse(matching);
            int from = 0;
            if (cursor != null) {
                for (int index = 0; index < matching.size(); index++) {
                    if (matching.get(index).entryId().value().equals(cursor)) {
                        from = index + 1;
                        break;
                    }
                }
            }
            if (from >= matching.size()) {
                return CursorPage.empty();
            }
            int to = Math.min(matching.size(), from + Math.max(1, pageSize));
            List<LedgerEntry> page = List.copyOf(matching.subList(from, to));
            String next = to < matching.size() ? page.get(page.size() - 1).entryId().value() : null;
            return CursorPage.of(page, next);
        }

        @Override
        public synchronized CursorPage<LedgerEntry> findTenantEntries(long tenantId,
                                                                      Set<LedgerSourceType> sourceTypes,
                                                                      LedgerDirection direction, String cursor,
                                                                      int pageSize) {
            List<LedgerEntry> matching = new ArrayList<>();
            for (LedgerEntry entry : allEntries) {
                if (entry.tenantId() == tenantId
                        && (sourceTypes == null || sourceTypes.isEmpty() || sourceTypes.contains(entry.sourceType()))
                        && (direction == null || entry.direction() == direction)) {
                    matching.add(entry);
                }
            }
            // 与 findEntriesByAccount 同一纪律：最新在前，游标按 entryId 续取。
            java.util.Collections.reverse(matching);
            int from = 0;
            if (cursor != null) {
                for (int index = 0; index < matching.size(); index++) {
                    if (matching.get(index).entryId().value().equals(cursor)) {
                        from = index + 1;
                        break;
                    }
                }
            }
            if (from >= matching.size()) {
                return CursorPage.empty();
            }
            int to = Math.min(matching.size(), from + Math.max(1, pageSize));
            List<LedgerEntry> page = List.copyOf(matching.subList(from, to));
            String next = to < matching.size() ? page.get(page.size() - 1).entryId().value() : null;
            return CursorPage.of(page, next);
        }

        private Checkpoint checkpointFor(AccountSlot slot) {
            Checkpoint existing = checkpoints.get(slot);
            if (existing != null) {
                return existing;
            }
            LedgerAccount account = accounts.get(slot.accountId());
            if (account == null) {
                return null;
            }
            // 账户一开户就有两条零余额检查点：余额永远由分录推进，不存在"未初始化余额"。
            Checkpoint created = new Checkpoint(Money.ofMinor(0L, account.currency()));
            checkpoints.put(slot, created);
            return created;
        }

        private Checkpoint requireCheckpoint(AccountSlot slot) {
            Checkpoint checkpoint = checkpointFor(slot);
            if (checkpoint == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("账本账户不存在: " + slot.accountId());
            }
            return checkpoint;
        }

        public synchronized Money balance(PublicId accountId, LedgerBalanceSlot slot) {
            return requireCheckpoint(new AccountSlot(accountId, slot)).balance;
        }

        public synchronized long checkpointVersion(AccountSlot slot) {
            requireCheckpoint(slot);   // 槽位不存在仍按原语义炸出来
            return rowVersion(slot);
        }

        /** 账户行的检查点版本：同账户的 AVAILABLE 与 FROZEN 共用它（真库里那就是同一列）。 */
        private long rowVersion(AccountSlot slot) {
            return rowVersions.getOrDefault(slot.accountId(), 0L);
        }

        public synchronized List<LedgerEntry> entries() {
            return List.copyOf(allEntries);
        }

        public synchronized int entryCount() {
            return allEntries.size();
        }
    }

    private static final class Checkpoint {
        private Money balance;
        private long entryCount;
        private PublicId lastEntryId;

        private Checkpoint(Money openingBalance) {
            this.balance = openingBalance;
        }

        private Checkpoint copy() {
            Checkpoint copy = new Checkpoint(balance);
            copy.entryCount = entryCount;
            copy.lastEntryId = lastEntryId;
            return copy;
        }

        /** 版本由外层按"账户行"给：一列 version 撑两个槽位，槽位自己不带版本号。 */
        LedgerBalance snapshot(AccountSlot slot, long rowVersion) {
            return new LedgerBalance(slot.accountId(), slot.slot(), balance, lastEntryId, entryCount, rowVersion);
        }
    }

    // ------------------------------------------------------------------ 钱包读模型

    public static final class Wallets implements WalletRepository {

        private final Map<PublicId, WalletAccount> accounts = new LinkedHashMap<>();
        private final Set<String> mutationReceipts = new LinkedHashSet<>();

        @Override
        public synchronized Optional<WalletAccount> find(PublicId accountId) {
            return Optional.ofNullable(accounts.get(accountId));
        }

        @Override
        public synchronized Optional<WalletAccount> findByOwner(long tenantId, PublicId ownerId) {
            return accounts.values().stream()
                    .filter(wallet -> wallet.tenantId() == tenantId && wallet.ownerId().equals(ownerId))
                    .findFirst();
        }

        @Override
        public synchronized WalletAccount open(PublicId accountId, long tenantId, PublicId ownerId, String currency,
                                               Instant openedAt) {
            WalletAccount existing = accounts.get(accountId);
            if (existing != null) {
                return existing;
            }
            WalletAccount created = WalletAccount.open(accountId, tenantId, ownerId, currency, openedAt);
            accounts.put(accountId, created);
            return created;
        }

        @Override
        public synchronized WalletAccount save(WalletAccount wallet, long expectedVersion) {
            WalletAccount current = accounts.get(wallet.accountId());
            if (current == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("钱包读模型未建档: " + wallet.accountId());
            }
            if (current.version() != expectedVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("钱包 " + wallet.accountId() + " 版本 "
                        + current.version() + " != 期望 " + expectedVersion);
            }
            accounts.put(wallet.accountId(), wallet);
            return wallet;
        }

        @Override
        public synchronized boolean firstTimeMutation(PublicId accountId, String businessEventId,
                                                     WalletOperation operation, Money amount) {
            Objects.requireNonNull(operation, "operation");
            Objects.requireNonNull(amount, "amount");
            return mutationReceipts.add(accountId + "|" + businessEventId);
        }

        public synchronized int mutationCount() {
            return mutationReceipts.size();
        }
    }

    // ------------------------------------------------------------------ 支付订单

    public static final class PaymentOrders implements PaymentOrderRepository {

        private final Map<PublicId, PaymentOrder> orders = new LinkedHashMap<>();

        @Override
        public synchronized Optional<PaymentOrder> findById(PublicId orderId) {
            return Optional.ofNullable(orders.get(orderId));
        }

        @Override
        public synchronized Optional<PaymentOrder> findByChannelTransaction(PaymentChannel channel, String txId) {
            return orders.values().stream()
                    .filter(order -> order.channel() == channel && txId != null && txId.equals(order.channelTransactionId()))
                    .findFirst();
        }

        @Override
        public synchronized PaymentOrder insert(PaymentOrder order) {
            if (orders.putIfAbsent(order.orderId(), order) != null) {
                throw ErrorCode.CONFLICT.of("支付订单已存在: " + order.orderId());
            }
            return order;
        }

        @Override
        public synchronized PaymentOrder save(PaymentOrder order, long expectedVersion) {
            PaymentOrder current = orders.get(order.orderId());
            if (current == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("支付订单不存在: " + order.orderId());
            }
            if (current.version() != expectedVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("支付订单 " + order.orderId() + " 版本已被推进");
            }
            orders.put(order.orderId(), order);
            return order;
        }

        @Override
        public synchronized List<PublicId> findExpiredPayable(Instant now, int limit) {
            List<PublicId> result = new ArrayList<>();
            for (PaymentOrder order : orders.values()) {
                if (order.state().payable() && order.isExpired(now) && result.size() < limit) {
                    result.add(order.orderId());
                }
            }
            return result;
        }

        @Override
        public synchronized List<PaymentOrder> findPaidBetween(long tenantId, Instant from, Instant to,
                                                               Instant afterPaidAt, PublicId afterOrderId,
                                                               int limit) {
            if ((afterPaidAt == null) != (afterOrderId == null)) {
                throw new IllegalArgumentException("游标必须成对");
            }
            List<PaymentOrder> ordered = orders.values().stream()
                    .filter(order -> order.tenantId() == tenantId && order.state() == PaymentState.PAID
                            && order.paidAt() != null && !order.paidAt().isBefore(from)
                            && order.paidAt().isBefore(to))
                    .sorted(Comparator.comparing(PaymentOrder::paidAt)
                            .thenComparing((left, right) -> PublicId.compare(left.orderId(), right.orderId())))
                    .filter(order -> afterPaidAt == null
                            || order.paidAt().isAfter(afterPaidAt)
                            || (order.paidAt().equals(afterPaidAt)
                                    && PublicId.compare(order.orderId(), afterOrderId) > 0))
                    .limit(limit)
                    .toList();
            return List.copyOf(ordered);
        }

        @Override
        public synchronized List<PaymentOrder> findLiveByBiz(long tenantId, String bizType, PublicId bizId) {
            List<PaymentOrder> result = new ArrayList<>();
            for (PaymentOrder order : orders.values()) {
                boolean sameBiz = order.tenantId() == tenantId && bizType.equals(order.bizType())
                        && order.bizId() != null && order.bizId().equals(bizId);
                if (sameBiz && !order.state().isFinal()) {
                    result.add(order);
                }
            }
            return result;
        }

        /**
         * 与 {@code JooqPaymentOrderRepository.findByUser} 同语义：租户 + 用户两个谓词，
         * 按 ID（UUIDv7 即创建序）倒序，游标是上一页最后一条的订单号且只取比它更老的记录，
         * limit+1 探测 hasMore。真适配器多一道游标签名，替身这里管的是翻页算术。
         */
        @Override
        public synchronized CursorPage<PaymentOrder> findByUser(long tenantId, PublicId userId, String cursor,
                                                               int pageSize) {
            PublicId before = cursor == null || cursor.isBlank() ? null : PublicId.parse(cursor);
            List<PaymentOrder> newestFirst = orders.values().stream()
                    .filter(order -> order.tenantId() == tenantId && order.userId().equals(userId))
                    .sorted(Comparator.comparing(PaymentOrder::orderId, PublicId::compare).reversed())
                    .filter(order -> before == null || PublicId.compare(order.orderId(), before) < 0)
                    .toList();
            boolean hasMore = newestFirst.size() > pageSize;
            List<PaymentOrder> items = List.copyOf(newestFirst.subList(0, Math.min(pageSize, newestFirst.size())));
            return new CursorPage<>(items, hasMore ? items.get(items.size() - 1).orderId().value() : null, hasMore);
        }

        public synchronized List<PaymentOrder> all() {
            return List.copyOf(orders.values());
        }
    }

    // ------------------------------------------------------------------ 退款单

    public static final class Refunds implements RefundOrderRepository {

        private final Map<PublicId, RefundOrder> refunds = new LinkedHashMap<>();

        @Override
        public synchronized Optional<RefundOrder> findById(PublicId refundId) {
            return Optional.ofNullable(refunds.get(refundId));
        }

        @Override
        public synchronized Optional<RefundOrder> findByChannelRefundId(String channelRefundId) {
            return refunds.values().stream()
                    .filter(refund -> channelRefundId != null && channelRefundId.equals(refund.channelRefundId()))
                    .findFirst();
        }

        @Override
        public synchronized List<RefundOrder> findByPaymentOrder(PublicId paymentOrderId) {
            return refunds.values().stream()
                    .filter(refund -> refund.paymentOrderId().equals(paymentOrderId))
                    .toList();
        }

        @Override
        public synchronized RefundOrder insert(RefundOrder refund) {
            if (refunds.putIfAbsent(refund.refundId(), refund) != null) {
                throw ErrorCode.CONFLICT.of("退款单已存在: " + refund.refundId());
            }
            return refund;
        }

        @Override
        public synchronized RefundOrder save(RefundOrder refund, long expectedVersion) {
            RefundOrder current = refunds.get(refund.refundId());
            if (current == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("退款单不存在: " + refund.refundId());
            }
            if (current.version() != expectedVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("退款单 " + refund.refundId() + " 版本已被推进");
            }
            refunds.put(refund.refundId(), refund);
            return refund;
        }

        public synchronized List<RefundOrder> all() {
            return List.copyOf(refunds.values());
        }
    }

    // ------------------------------------------------------------------ 结算记录

    public static final class Settlements implements SettlementRepository {

        private final Map<PublicId, SettlementRecord> byId = new LinkedHashMap<>();

        @Override
        public synchronized Optional<SettlementRecord> findByBusinessEvent(String businessEventId) {
            return byId.values().stream()
                    .filter(record -> record.businessEventId().equals(businessEventId))
                    .findFirst();
        }

        @Override
        public synchronized Optional<SettlementRecord> findByUniqueKey(long tenantId, PublicId orderId,
                                                                      SettlementCommand.SettlementKind kind,
                                                                      String uniqueSuffix) {
            return byId.values().stream()
                    .filter(record -> record.tenantId() == tenantId && record.orderId().equals(orderId)
                            && record.kind() == kind && record.uniqueSuffix().equals(uniqueSuffix))
                    .findFirst();
        }

        @Override
        public synchronized List<SettlementRecord> findByOrder(PublicId orderId) {
            return byId.values().stream().filter(record -> record.orderId().equals(orderId)).toList();
        }

        /**
         * 与真适配器同语义：租户 + 付款账户 + {@code kind=WITHDRAWAL} 三个谓词同时成立，
         * 按 ID 倒序（UUIDv7 即创建序）翻页，游标是上一页最后一条的单号、只取比它更老的记录。
         */
        @Override
        public synchronized CursorPage<SettlementRecord> findWithdrawalsByPayerAccount(long tenantId,
                                                                                     PublicId payerAccountId,
                                                                                     String cursor, int pageSize,
                                                                                     Set<SettlementRecord.State> states) {
            PublicId after = cursor == null || cursor.isBlank() ? null : PublicId.parse(cursor);
            List<SettlementRecord> newestFirst = byId.values().stream()
                    .filter(record -> record.tenantId() == tenantId)
                    .filter(record -> Objects.equals(record.payerAccountId(), payerAccountId))
                    .filter(record -> record.kind() == SettlementCommand.SettlementKind.WITHDRAWAL)
                    .filter(record -> states.isEmpty() || states.contains(record.state()))
                    .sorted(Comparator.comparing(SettlementRecord::settlementId,
                            PublicId::compare).reversed())
                    .filter(record -> after == null || PublicId.compare(record.settlementId(), after) < 0)
                    .toList();
            boolean hasMore = newestFirst.size() > pageSize;
            List<SettlementRecord> items = List.copyOf(newestFirst.subList(0, Math.min(pageSize, newestFirst.size())));
            return new CursorPage<>(items, hasMore ? items.get(items.size() - 1).settlementId().value() : null,
                    hasMore);
        }

        @Override
        public synchronized CursorPage<SettlementRecord> findWithdrawalsByTenant(long tenantId, String cursor,
                                                                                 int pageSize,
                                                                                 Set<SettlementRecord.State> states) {
            PublicId after = cursor == null || cursor.isBlank() ? null : PublicId.parse(cursor);
            List<SettlementRecord> newestFirst = byId.values().stream()
                    .filter(record -> record.tenantId() == tenantId)
                    .filter(record -> record.kind() == SettlementCommand.SettlementKind.WITHDRAWAL)
                    .filter(record -> states.isEmpty() || states.contains(record.state()))
                    .sorted(Comparator.comparing(SettlementRecord::settlementId,
                            PublicId::compare).reversed())
                    .filter(record -> after == null || PublicId.compare(record.settlementId(), after) < 0)
                    .toList();
            boolean hasMore = newestFirst.size() > pageSize;
            List<SettlementRecord> items = List.copyOf(newestFirst.subList(0, Math.min(pageSize, newestFirst.size())));
            return new CursorPage<>(items, hasMore ? items.get(items.size() - 1).settlementId().value() : null,
                    hasMore);
        }

        @Override
        public synchronized Optional<SettlementRecord> findById(PublicId settlementId) {
            return Optional.ofNullable(byId.get(settlementId));
        }

        @Override
        public synchronized SettlementRecord insert(SettlementRecord record) {
            findByBusinessEvent(record.businessEventId()).ifPresent(existing -> {
                // 同一业务事实已有记录（无论首次仍在处理还是已完成）：只认一个事实，直接拒绝第二条。
                throw ErrorCode.SETTLEMENT_ALREADY_DONE
                        .of("幂等键 " + record.businessEventId() + " 已登记结算（状态 " + existing.state() + "）");
            });
            findByUniqueKey(record.tenantId(), record.orderId(), record.kind(), record.uniqueSuffix())
                    .filter(SettlementRecord::isSettled)
                    .ifPresent(existing -> {
                        throw ErrorCode.SETTLEMENT_ALREADY_DONE
                                .of("订单 " + record.orderId() + " 的 " + record.kind()
                                        + "（粒度 " + record.uniqueSuffix() + "）已完成结算");
                    });
            byId.put(record.settlementId(), record);
            return record;
        }

        @Override
        public synchronized SettlementRecord save(SettlementRecord record, long expectedVersion) {
            SettlementRecord current = byId.get(record.settlementId());
            if (current == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("结算记录不存在: " + record.settlementId());
            }
            if (current.version() != expectedVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("结算记录 " + record.settlementId() + " 版本已被推进");
            }
            byId.put(record.settlementId(), record);
            return record;
        }

        public synchronized List<SettlementRecord> all() {
            return List.copyOf(byId.values());
        }
    }

    // ------------------------------------------------------------------ 回调收件箱

    public static final class Inboxes implements CallbackInboxRepository {

        private final Map<PublicId, CallbackInbox> byId = new LinkedHashMap<>();

        private static String key(PaymentChannel channel, String tx, String digest) {
            return channel + "|" + tx + "|" + digest;
        }

        @Override
        public synchronized CallbackInbox recordIfAbsent(CallbackInbox inbox) {
            for (CallbackInbox existing : byId.values()) {
                if (key(existing.channel(), existing.channelTransactionId(), existing.payloadDigest())
                        .equals(key(inbox.channel(), inbox.channelTransactionId(), inbox.payloadDigest()))) {
                    return existing;
                }
            }
            byId.put(inbox.receiptId(), inbox);
            return inbox;
        }

        @Override
        public synchronized Optional<CallbackInbox> findById(PublicId receiptId) {
            return Optional.ofNullable(byId.get(receiptId));
        }

        @Override
        public synchronized Optional<CallbackInbox> findByTransaction(PaymentChannel channel, String tx,
                                                                     String digest) {
            return byId.values().stream()
                    .filter(inbox -> inbox.channel() == channel && inbox.channelTransactionId().equals(tx)
                            && inbox.payloadDigest().equals(digest))
                    .findFirst();
        }

        @Override
        public synchronized List<CallbackInbox> findByPaymentOrder(PublicId paymentOrderId) {
            return byId.values().stream().filter(inbox -> Objects.equals(inbox.paymentOrderId(), paymentOrderId))
                    .toList();
        }

        @Override
        public synchronized boolean decide(CallbackInbox inbox) {
            CallbackInbox current = byId.get(inbox.receiptId());
            if (current == null || current.alreadyDecided()) {
                return false;
            }
            byId.put(inbox.receiptId(), inbox);
            return true;
        }

        public synchronized List<CallbackInbox> all() {
            return List.copyOf(byId.values());
        }
    }

    // ------------------------------------------------------------------ 补偿工单

    public static final class Cases implements CompensationCaseRepository {

        private final Map<PublicId, CompensationCase> byId = new LinkedHashMap<>();

        @Override
        public synchronized OpenResult openIfAbsent(CompensationCase caseToOpen) {
            Optional<CompensationCase> existing = findByDedupeKeyInternal(caseToOpen.kind(), caseToOpen.subjectId());
            if (existing.isPresent()) {
                return new OpenResult(existing.get(), false);
            }
            byId.put(caseToOpen.caseId(), caseToOpen);
            return new OpenResult(caseToOpen, true);
        }

        @Override
        public synchronized Optional<CompensationCase> findById(PublicId caseId) {
            return Optional.ofNullable(byId.get(caseId));
        }

        @Override
        public synchronized Optional<CompensationCase> findByDedupeKey(CompensationKind kind, PublicId subjectId) {
            return findByDedupeKeyInternal(kind, subjectId);
        }

        private Optional<CompensationCase> findByDedupeKeyInternal(CompensationKind kind, PublicId subjectId) {
            return byId.values().stream()
                    .filter(item -> item.kind() == kind && item.subjectId().equals(subjectId))
                    .findFirst();
        }

        @Override
        public synchronized List<CompensationCase> findBySubject(CompensationKind kind, PublicId subjectId) {
            return findByDedupeKeyInternal(kind, subjectId).map(List::of).orElseGet(List::of);
        }

        @Override
        public synchronized List<CompensationCase> findOpenByTenant(long tenantId, int limit) {
            return byId.values().stream().filter(item -> item.tenantId() == tenantId && item.isOpen())
                    .limit(limit).toList();
        }

        @Override
        public synchronized CompensationCase save(CompensationCase caseToUpdate, long expectedVersion) {
            CompensationCase current = byId.get(caseToUpdate.caseId());
            if (current == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("补偿工单不存在: " + caseToUpdate.caseId());
            }
            if (current.version() != expectedVersion) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("工单 " + caseToUpdate.caseId() + " 已被其他管理员处理");
            }
            byId.put(caseToUpdate.caseId(), caseToUpdate);
            return caseToUpdate;
        }

        public synchronized List<CompensationCase> all() {
            return List.copyOf(byId.values());
        }

        public synchronized int openCount() {
            return (int) byId.values().stream().filter(CompensationCase::isOpen).count();
        }
    }

    // ------------------------------------------------------------------ 命令幂等

    public static final class Idempotency implements IdempotentCommandRepository {

        private final Map<String, CommandRecord> records = new LinkedHashMap<>();

        @Override
        public synchronized Optional<CommandRecord> find(String scopedKey) {
            return Optional.ofNullable(records.get(scopedKey));
        }

        @Override
        public synchronized CommandRecord reserve(String scopedKey, PublicId actorId, String requestDigest,
                                                  Instant now) {
            CommandRecord existing = records.get(scopedKey);
            if (existing != null) {
                if (!existing.requestDigest().equals(requestDigest)) {
                    throw ErrorCode.IDEMPOTENT_KEY_REUSED
                            .of("幂等键 " + scopedKey + " 被不同请求体复用");
                }
                return new CommandRecord(existing.scopedKey(), existing.actorId(), existing.requestDigest(),
                        existing.resultRef(), existing.createdAt(), existing.completedAt(), false);
            }
            CommandRecord created = new CommandRecord(scopedKey, actorId, requestDigest, null, now, null, true);
            records.put(scopedKey, created);
            return created;
        }

        @Override
        public synchronized CommandRecord complete(String scopedKey, String resultRef, Instant now) {
            CommandRecord existing = records.get(scopedKey);
            if (existing == null) {
                throw ErrorCode.RESOURCE_NOT_FOUND.of("幂等键未占有: " + scopedKey);
            }
            CommandRecord completed = new CommandRecord(existing.scopedKey(), existing.actorId(),
                    existing.requestDigest(), resultRef, existing.createdAt(), now, false);
            records.put(scopedKey, completed);
            return completed;
        }

        /** 等价于 {@code DELETE FROM idempotency_record WHERE scoped_key = ? AND completed_at IS NULL}。 */
        @Override
        public synchronized void abandon(String scopedKey) {
            CommandRecord existing = records.get(scopedKey);
            if (existing != null && existing.completedAt() == null) {
                records.remove(scopedKey);
            }
        }

        public synchronized Set<String> keys() {
            return new HashSet<>(records.keySet());
        }
    }

    // ------------------------------------------------------------------ 事件 / 任务 / 审计 / 账单

    public static final class Events implements DomainEventPublisher {

        private final List<DomainEventEnvelope<?>> published = new ArrayList<>();

        @Override
        public synchronized void publish(DomainEventEnvelope<?> event) {
            published.add(event);
        }

        public synchronized List<DomainEventEnvelope<?>> all() {
            return List.copyOf(published);
        }

        public synchronized List<DomainEventEnvelope<?>> of(EventKind kind) {
            return published.stream().filter(event -> kind.eventType().equals(event.eventType())
                    && kind.eventVersion() == event.eventVersion()).toList();
        }

        public synchronized int countOf(EventKind kind) {
            return of(kind).size();
        }
    }

    public static final class Jobs implements DurableJobPort {

        private final Map<String, DurableJob> pendingByDedupeKey = new LinkedHashMap<>();
        private final Map<PublicId, DurableJob> byId = new LinkedHashMap<>();
        private final Map<PublicId, String> finished = new LinkedHashMap<>();
        private final Map<PublicId, String> failed = new LinkedHashMap<>();
        private final Map<PublicId, String> heldBy = new LinkedHashMap<>();
        private final Map<PublicId, Instant> heldUntil = new LinkedHashMap<>();

        @Override
        public synchronized boolean schedule(DurableJob job) {
            if (pendingByDedupeKey.containsKey(job.dedupeKey())) {
                return false;
            }
            pendingByDedupeKey.put(job.dedupeKey(), job);
            byId.put(job.jobId(), job);
            return true;
        }

        @Override
        public synchronized boolean enqueueExists(String dedupeKey) {
            return pendingByDedupeKey.containsKey(dedupeKey)
                    || byId.values().stream().anyMatch(job -> job.dedupeKey().equals(dedupeKey));
        }

        @Override
        public synchronized List<DurableJob> claimDue(Kind kind, String workerId, Instant now, int limit,
                                                      Duration lease) {
            Objects.requireNonNull(kind, "kind");
            if (workerId == null || workerId.isBlank()) {
                throw new IllegalArgumentException("worker 署名不能为空");
            }
            if (limit < 1 || lease == null || lease.isNegative() || lease.isZero()) {
                throw new IllegalArgumentException("批次上限必须 >= 1 且租约必须为正时长");
            }
            List<DurableJob> claimed = new ArrayList<>();
            for (DurableJob job : new ArrayList<>(pendingByDedupeKey.values())) {
                if (claimed.size() == limit) {
                    break;
                }
                if (job.kind() != kind || job.runAfter().isAfter(now)) {
                    continue;
                }
                Instant leaseUntil = heldUntil.get(job.jobId());
                if (leaseUntil != null && leaseUntil.isAfter(now)) {
                    continue;
                }
                heldUntil.put(job.jobId(), now.plus(lease));
                heldBy.put(job.jobId(), workerId);
                claimed.add(job);
            }
            return List.copyOf(claimed);
        }

        /** 当前持有该任务租约的 worker（未被领取则为空）：断言"同一任务不被两个 worker 同时领到"。 */
        public synchronized String leaseOwner(PublicId jobId) {
            return heldBy.get(jobId);
        }

        @Override
        public synchronized boolean markFinished(PublicId jobId, Instant finishedAt) {
            DurableJob job = pendingByDedupeKey.remove(byId.get(jobId) == null ? null : byId.get(jobId).dedupeKey());
            if (job == null) {
                return false;
            }
            heldBy.remove(jobId);
            heldUntil.remove(jobId);
            finished.put(jobId, finishedAt.toString());
            return true;
        }

        @Override
        public synchronized boolean markFailed(PublicId jobId, String reason, Instant nextRunAt) {
            DurableJob job = pendingByDedupeKey.remove(byId.get(jobId) == null ? null : byId.get(jobId).dedupeKey());
            if (job == null) {
                return false;
            }
            heldBy.remove(jobId);
            heldUntil.remove(jobId);
            failed.put(jobId, reason);
            // 与真库仓储同形：markFailed 只推 attempts 与 run_after，payload（含 params）原地不动。
            DurableJob retry = new DurableJob(job.jobId(), job.kind(), job.dedupeKey(), job.tenantId(),
                    job.subjectId(), nextRunAt, job.attempt() + 1, job.traceId(), job.params());
            pendingByDedupeKey.put(retry.dedupeKey(), retry);
            byId.put(retry.jobId(), retry);
            return true;
        }

        public synchronized List<DurableJob> pending() {
            return List.copyOf(pendingByDedupeKey.values());
        }

        /** 某次任务最近一次失败时写下的原因（未被领过或已结单则为 null）：断言"预算真的前进了"。 */
        public synchronized String failureReason(PublicId jobId) {
            return failed.get(jobId);
        }

        /** 某次任务是否已结单（值为其完成时刻字符串，未结单为 null）。 */
        public synchronized String finishedAt(PublicId jobId) {
            return finished.get(jobId);
        }

        public synchronized List<DurableJob> all() {
            return List.copyOf(byId.values());
        }

        public synchronized long countOf(Kind kind) {
            return byId.values().stream().filter(job -> job.kind() == kind).count();
        }
    }

    public static final class Audit implements AuditTrailPort {

        private final List<AuditFact> facts = new ArrayList<>();

        @Override
        public synchronized void record(AuditFact fact) {
            facts.add(fact);
        }

        public synchronized List<AuditFact> all() {
            return List.copyOf(facts);
        }

        public synchronized boolean contains(String action) {
            return facts.stream().anyMatch(fact -> fact.action().equals(action));
        }

        public synchronized long countOf(String action) {
            return facts.stream().filter(fact -> fact.action().equals(action)).count();
        }
    }

    public static final class Books implements ReconciliationPort {

        private final List<ChannelStatementLine> lines = new ArrayList<>();

        public synchronized void add(ChannelStatementLine line) {
            lines.add(line);
        }

        @Override
        public synchronized CursorPage<ChannelStatementLine> statement(PaymentChannel channel, String merchantId,
                                                                      LocalDate statementDate, String cursor,
                                                                      int pageSize) {
            List<ChannelStatementLine> matching = lines.stream()
                    .filter(line -> line.channel() == channel && Objects.equals(line.merchantId(), merchantId)
                            && Objects.equals(line.statementDate(), statementDate))
                    .toList();
            return CursorPage.of(matching, null);
        }

        @Override
        public synchronized Optional<ChannelStatementLine> findLine(PaymentChannel channel, String merchantId,
                                                                   LocalDate statementDate, PublicId paymentOrderId) {
            return lines.stream()
                    .filter(line -> line.channel() == channel && Objects.equals(line.merchantId(), merchantId)
                            && (statementDate == null || Objects.equals(line.statementDate(), statementDate))
                            && line.matchesOrder(paymentOrderId))
                    .findFirst();
        }

        @Override
        public synchronized boolean statementImported(PaymentChannel channel, String merchantId,
                                                      LocalDate statementDate) {
            return lines.stream()
                    .anyMatch(line -> line.channel() == channel
                            && Objects.equals(line.merchantId(), merchantId)
                            && Objects.equals(line.statementDate(), statementDate));
        }
    }

    /** 账单导入写半区的内存替身：同键不同内容照 jOOQ 实现的口径抛 CONFLICT。 */
    public static final class Statements implements ChannelStatementStore {

        private final List<ReconciliationPort.ChannelStatementLine> rows = new ArrayList<>();

        @Override
        public synchronized void upsertAll(List<ReconciliationPort.ChannelStatementLine> lines) {
            for (ReconciliationPort.ChannelStatementLine line : lines) {
                if (conflictsWithStoredRow(line)) {
                    throw ErrorCode.CONFLICT.of("账单行已存在且内容不一致: " + line.channelTransactionId());
                }
                if (!rows.contains(line)) {
                    rows.add(line);
                }
            }
        }

        public synchronized List<ReconciliationPort.ChannelStatementLine> rows() {
            return List.copyOf(rows);
        }

        private boolean conflictsWithStoredRow(ReconciliationPort.ChannelStatementLine line) {
            return rows.stream().anyMatch(stored -> sameIdentity(stored, line)
                    && (!stored.billedAmount().equals(line.billedAmount()) || stored.paid() != line.paid()));
        }

        private static boolean sameIdentity(ReconciliationPort.ChannelStatementLine a,
                                            ReconciliationPort.ChannelStatementLine b) {
            return a.channel() == b.channel()
                    && Objects.equals(a.merchantId(), b.merchantId())
                    && Objects.equals(a.statementDate(), b.statementDate())
                    && Objects.equals(identityToken(a), identityToken(b));
        }

        private static String identityToken(ReconciliationPort.ChannelStatementLine line) {
            return line.paymentOrderId() == null ? "txn:" + line.channelTransactionId()
                    : "order:" + line.paymentOrderId();
        }
    }
}
