package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.bytes;
import static com.feige.v2.infrastructure.db.money.MoneyValues.decodeCursor;
import static com.feige.v2.infrastructure.db.money.MoneyValues.encodeCursor;
import static com.feige.v2.infrastructure.db.money.MoneyValues.id;
import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.pageOf;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireInstant;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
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
import com.feige.v2.money.port.LedgerRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code ledger_account} / {@code money_ledger_entry} 的 jOOQ 仓储。
 *
 * <p><b>append-only 是本类的结构性质，不是注释。</b>通篇只有插入与查询两类语句：
 * 分录永远追加，错账只能以 {@code reversal_of} 反向分录冲抵，分录表上没有任何数据改写
 * 或抹除路径。因此"账本不可改写"可以用一条 grep（本文件不含改写/抹除类数据操作关键字）
 * 持续验证，而不依赖评审记忆。仅有的两处账户行条件覆盖（余额检查点推进、风控冻结配置）
 * 隔离在 {@link LedgerAccountCas}，由 {@link #append} 与 {@link #updateAccount} 委托。
 *
 * <p>三条资金硬约束在本类的落点：
 * <ol>
 *   <li><b>幂等</b>：{@code uk_ledger_business_event (business_event_id, account_id, direction)}
 *       是最终防线。{@link #append} 先按序插入整批分录；命中唯一键时整批转入重读判重——
 *       内容指纹（{@link LedgerEntry#canonicalForm()}）逐条一致才认定重放并返回既有分录
 *       （{@code replayed=true}），不一致抛 {@code LEDGER_ENTRY_DUPLICATE}。</li>
 *   <li><b>并发串行化</b>：{@link #append} 以 {@code expectedCheckpointVersions} 对
 *       {@code ledger_account} 的余额检查点做条件覆盖（版本谓词 + 影响行数），
 *       0 行即 {@code OPTIMISTIC_LOCK_CONFLICT}，调用方重读基线后重算整批——绝不基于旧余额硬写。</li>
 *   <li><b>原子</b>：整批插入 + 检查点推进包在同一个 jOOQ 事务里（有外层事务则并入其保存点），
 *       "半个业务事实"不可能被提交。</li>
 * </ol>
 *
 * <p>余额快照的 {@code lastEntryId}/{@code entryCount} 不设列、每次由分录表派生：
 * 落列就会制造"第二份余额真相"，与 V1 的事故根因同款。
 */
public final class JooqLedgerRepository implements LedgerRepository {

    private static final Table<?> ACCOUNT = table(name("ledger_account"));
    private static final Table<?> ENTRY = table(name("money_ledger_entry"));

    private static final Field<byte[]> ACCOUNT_ID = field(name("ledger_account", "id"), byte[].class);
    private static final Field<Long> ACCOUNT_TENANT = field(name("ledger_account", "tenant_id"), Long.class);
    private static final Field<String> KIND = field(name("ledger_account", "kind"), String.class);
    private static final Field<byte[]> OWNER_ID = field(name("ledger_account", "owner_id"), byte[].class);
    private static final Field<String> CURRENCY = field(name("ledger_account", "currency"), String.class);
    private static final Field<Long> BALANCE_MINOR = field(name("ledger_account", "balance_minor"), Long.class);
    private static final Field<Long> FROZEN_MINOR = field(name("ledger_account", "frozen_minor"), Long.class);
    private static final Field<Long> ACCOUNT_VERSION = field(name("ledger_account", "version"), Long.class);
    private static final Field<Boolean> FROZEN = field(name("ledger_account", "frozen"), boolean.class);
    private static final Field<String> NATURE = field(name("ledger_account", "account_nature"), String.class);
    private static final Field<LocalDateTime> OPENED_AT =
            field(name("ledger_account", "opened_at"), LocalDateTime.class);

    private static final Field<byte[]> ENTRY_ID = field(name("money_ledger_entry", "id"), byte[].class);
    private static final Field<String> BUSINESS_EVENT_ID =
            field(name("money_ledger_entry", "business_event_id"), String.class);
    private static final Field<byte[]> ENTRY_ACCOUNT_ID =
            field(name("money_ledger_entry", "account_id"), byte[].class);
    private static final Field<String> DIRECTION = field(name("money_ledger_entry", "direction"), String.class);
    private static final Field<Long> AMOUNT_MINOR = field(name("money_ledger_entry", "amount_minor"), Long.class);
    private static final Field<String> ENTRY_CURRENCY = field(name("money_ledger_entry", "currency"), String.class);
    private static final Field<Long> BALANCE_AFTER = field(name("money_ledger_entry", "balance_after"), Long.class);
    private static final Field<String> SOURCE_TYPE = field(name("money_ledger_entry", "source_type"), String.class);
    private static final Field<byte[]> SOURCE_ID = field(name("money_ledger_entry", "source_id"), byte[].class);
    private static final Field<byte[]> REVERSAL_OF = field(name("money_ledger_entry", "reversal_of"), byte[].class);
    private static final Field<String> SLOT = field(name("money_ledger_entry", "slot"), String.class);
    private static final Field<Integer> SEQUENCE_NO = field(name("money_ledger_entry", "sequence_no"), Integer.class);
    private static final Field<Long> ENTRY_TENANT = field(name("money_ledger_entry", "tenant_id"), Long.class);
    private static final Field<byte[]> OPERATOR_ID = field(name("money_ledger_entry", "operator_id"), byte[].class);
    private static final Field<LocalDateTime> OCCURRED_AT =
            field(name("money_ledger_entry", "occurred_at"), LocalDateTime.class);

    private static final Field<?>[] ACCOUNT_COLUMNS = {ACCOUNT_ID, ACCOUNT_TENANT, KIND, OWNER_ID, CURRENCY,
            BALANCE_MINOR, FROZEN_MINOR, ACCOUNT_VERSION, FROZEN, NATURE, OPENED_AT};

    private static final Field<?>[] ENTRY_COLUMNS = {ENTRY_ID, BUSINESS_EVENT_ID, ENTRY_ACCOUNT_ID, DIRECTION,
            AMOUNT_MINOR, ENTRY_CURRENCY, BALANCE_AFTER, SOURCE_TYPE, SOURCE_ID, REVERSAL_OF, SLOT, SEQUENCE_NO,
            ENTRY_TENANT, OPERATOR_ID, OCCURRED_AT};

    private final DSLContext dsl;
    private final CursorCodec cursors;
    private final TimeProvider time;
    private final LedgerAccountCas accountCas;
    private V2Metrics metrics = V2Metrics.noop();

    public JooqLedgerRepository(DSLContext dsl, CursorCodec cursors, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cursors = Objects.requireNonNull(cursors, "cursors");
        this.time = Objects.requireNonNull(time, "time");
        this.accountCas = new LedgerAccountCas(dsl);
    }

    public void setMetrics(V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    // ------------------------------------------------------------------ 开户与账户读取

    @Override
    public LedgerAccount openAccount(LedgerAccount account) {
        Objects.requireNonNull(account, "account");
        requireFreshVersion(account.version(), "账本账户", account.accountId());
        // opened_at 没有对应的聚合字段：UUIDv7 的创建毫秒即开户时刻，确定性可重放。
        Instant openedAt = Instant.ofEpochMilli(account.accountId().createdAtMillis());
        try {
            dsl.insertInto(ACCOUNT)
                    .set(ACCOUNT_ID, bytes(account.accountId()))
                    .set(ACCOUNT_TENANT, account.tenantId())
                    .set(KIND, account.type().name())
                    .set(OWNER_ID, bytes(account.ownerId()))
                    .set(CURRENCY, account.currency())
                    .set(BALANCE_MINOR, 0L)
                    .set(FROZEN_MINOR, 0L)
                    .set(ACCOUNT_VERSION, account.version())
                    .set(FROZEN, account.frozen())
                    .set(NATURE, account.nature().name())
                    .set(OPENED_AT, utc(openedAt))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 幂等开户：同 id 已存在返回既有配置（不覆盖）；不同 id 抢同一 (kind, owner, currency)
            // 时同样返回既有账户——调用方以 owner/type 定位账户，行才是事实。
            return findAccount(account.accountId())
                    .or(() -> findByKindOwnerCurrency(account))
                    .orElseThrow(() -> ErrorCode.CONFLICT.of(
                            "账本账户开户冲突（唯一键挡下且无法回读既有行）: " + account.accountId()));
        }
        return account;
    }

    @Override
    public LedgerAccount updateAccount(LedgerAccount account, long expectedVersion) {
        // 委托给专门的 CAS 类：账本类自身保持"只插入、只读取"（见类注释）。
        return accountCas.update(account, expectedVersion);
    }

    /** 同一 (tenant, kind, owner, currency) 的既有账户；owner 为空的平台科目按 IS NULL 匹配。 */
    private Optional<LedgerAccount> findByKindOwnerCurrency(LedgerAccount account) {
        // 租户必须在谓词里：账本是一校一本账，跨校回读会把别人的账户当成自己的幂等结果。
        org.jooq.Condition condition = ACCOUNT_TENANT.eq(account.tenantId())
                .and(KIND.eq(account.type().name()))
                .and(account.ownerId() == null ? OWNER_ID.isNull() : OWNER_ID.eq(bytes(account.ownerId())))
                .and(CURRENCY.eq(account.currency()))
                // 性质也是定位坐标的一部分（平台现金 ASSET vs 额度池 LIABILITY），
                // 与 findPlatformAccount(tenant, type, nature) 和 V106 唯一键同源。
                .and(NATURE.eq(account.nature().name()));
        return dsl.select(ACCOUNT_COLUMNS).from(ACCOUNT)
                .where(condition)
                .limit(1)
                .fetch(this::mapAccount).stream().findFirst();
    }

    @Override
    public Optional<LedgerAccount> findAccount(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return dsl.select(ACCOUNT_COLUMNS).from(ACCOUNT)
                .where(ACCOUNT_ID.eq(bytes(accountId)))
                .limit(1)
                .fetch(this::mapAccount).stream().findFirst();
    }

    @Override
    public Optional<LedgerAccount> findAccountByOwner(long tenantId, LedgerAccountType type, PublicId ownerId) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(ownerId, "ownerId");
        // 不带币种的定位只给"展示/历史兼容"用；支付与结算必须走带 currency 的重载。
        return dsl.select(ACCOUNT_COLUMNS).from(ACCOUNT)
                .where(KIND.eq(type.name())).and(OWNER_ID.eq(bytes(ownerId))).and(ACCOUNT_TENANT.eq(tenantId))
                .orderBy(CURRENCY)
                .limit(1)
                .fetch(this::mapAccount).stream().findFirst();
    }

    @Override
    public Optional<LedgerAccount> findAccountByOwner(long tenantId, LedgerAccountType type, PublicId ownerId,
                                                      String currency) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(currency, "currency");
        return dsl.select(ACCOUNT_COLUMNS).from(ACCOUNT)
                .where(KIND.eq(type.name())).and(OWNER_ID.eq(bytes(ownerId)))
                .and(ACCOUNT_TENANT.eq(tenantId)).and(CURRENCY.eq(currency))
                .limit(1)
                .fetch(this::mapAccount).stream().findFirst();
    }

    /**
     * 平台科目只按学校记账：账户必须挂具体租户，这里<b>不接受</b> tenant_id 为空的"全平台公共账户"。
     *
     * <p>账本是一个学校一本账：佣金/担保只有记进某所学校才谈得上对账，混入一行公共账户会让
     * 这所学校的分录指向账外科目，单校损益当场不完整。读取侧 {@code LedgerAccount.tenantId}
     * 也是基元 long（NULL 按缺列处理），空租户行本来就读不出来——此前那条
     * {@code tenant_id IS NULL} 回退是纸面功能：真有一行 NULL 时查询会报"缺列"而不是回退。
     *
     * <p>列在 DDL 上仍可空是历史形状，但没有任何写入路径会造出这种行：存量学校由
     * {@code V97} 播种、新建学校由开户适配器播种，两处都按 tenant_id 一行。
     */
    @Override
    public Optional<LedgerAccount> findPlatformAccount(long tenantId, LedgerAccountType type, AccountNature nature) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(nature, "nature");
        return dsl.select(ACCOUNT_COLUMNS).from(ACCOUNT)
                .where(KIND.eq(type.name()))
                .and(NATURE.eq(nature.name()))
                .and(OWNER_ID.isNull())
                .and(ACCOUNT_TENANT.eq(tenantId))
                .limit(1)
                .fetch(this::mapAccount).stream().findFirst();
    }

    @Override
    public Optional<LedgerAccount> findPlatformAccount(long tenantId, LedgerAccountType type, AccountNature nature,
                                                       String currency) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(nature, "nature");
        Objects.requireNonNull(currency, "currency");
        return dsl.select(ACCOUNT_COLUMNS).from(ACCOUNT)
                .where(KIND.eq(type.name()))
                .and(NATURE.eq(nature.name()))
                .and(OWNER_ID.isNull())
                .and(ACCOUNT_TENANT.eq(tenantId))
                .and(CURRENCY.eq(currency))
                .limit(1)
                .fetch(this::mapAccount).stream().findFirst();
    }

    // ------------------------------------------------------------------ 分录读取

    @Override
    public List<LedgerEntry> findByBusinessEvent(String businessEventId) {
        if (businessEventId == null || businessEventId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("businessEventId 不得为空");
        }
        return dsl.select(ENTRY_COLUMNS).from(ENTRY)
                .where(BUSINESS_EVENT_ID.eq(businessEventId))
                .orderBy(SEQUENCE_NO, ENTRY_ID)
                .fetch(this::mapEntry);
    }

    @Override
    public List<LedgerEntry> findEntriesBySource(long tenantId, PublicId sourceId) {
        Objects.requireNonNull(sourceId, "sourceId");
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("按来源读分录必须限定租户");
        }
        return dsl.select(ENTRY_COLUMNS).from(ENTRY)
                .where(ENTRY_TENANT.eq(tenantId).and(SOURCE_ID.eq(bytes(sourceId))))
                .orderBy(OCCURRED_AT, ENTRY_ID)
                .fetch(this::mapEntry);
    }

    @Override
    public Map<AccountSlot, LedgerBalance> balancesOf(Collection<AccountSlot> slots) {
        Objects.requireNonNull(slots, "slots");
        Map<AccountSlot, LedgerBalance> result = new LinkedHashMap<>();
        for (AccountSlot slot : slots) {
            Objects.requireNonNull(slot, "slot");
            balanceOf(slot).ifPresent(balance -> result.put(slot, balance));
        }
        return result;
    }

    /**
     * 单槽位检查点：余额列 + 派生的最后分录/分录数 + 账户版本；账户不存在则跳过
     * （调用方先经 {@code accountsOf} 校验账户，缺账户会在那里先失败）。
     */
    private Optional<LedgerBalance> balanceOf(AccountSlot slot) {
        Record row = dsl.select(ACCOUNT_COLUMNS)
                .from(ACCOUNT)
                .where(ACCOUNT_ID.eq(bytes(slot.accountId())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        long minor = slot.slot() == LedgerBalanceSlot.AVAILABLE
                ? requireColumn(row.get(BALANCE_MINOR), "balance_minor", "账本检查点", slot.accountId())
                : requireColumn(row.get(FROZEN_MINOR), "frozen_minor", "账本检查点", slot.accountId());
        return Optional.of(new LedgerBalance(slot.accountId(), slot.slot(),
                Money.ofMinor(minor, requireColumn(row.get(CURRENCY), "currency", "账本检查点", slot.accountId())),
                lastEntryId(slot),
                entryCount(slot),
                requireColumn(row.get(ACCOUNT_VERSION), "version", "账本检查点", slot.accountId())));
    }

    /** 槽位最后一条分录（余额链链头）；没有任何分录时为 NULL。 */
    private PublicId lastEntryId(AccountSlot slot) {
        return id(dsl.select(field(lastEntryIdProjection(slot.slot().name()), byte[].class))
                .from(ACCOUNT)
                .where(ACCOUNT_ID.eq(bytes(slot.accountId())))
                .fetchOne(field(lastEntryIdProjection(slot.slot().name()), byte[].class)));
    }

    /** 槽位分录总数（对账独立重算的条数基线）。 */
    private long entryCount(AccountSlot slot) {
        Long count = dsl.select(field(entryCountProjection(slot.slot().name()), Long.class))
                .from(ACCOUNT)
                .where(ACCOUNT_ID.eq(bytes(slot.accountId())))
                .fetchOne(field(entryCountProjection(slot.slot().name()), Long.class));
        return requireColumn(count, "entry_count", "账本检查点", slot.accountId());
    }

    private static String lastEntryIdProjection(String slotName) {
        return "(select e.id from money_ledger_entry e where e.account_id = ledger_account.id"
                + " and e.slot = '" + slotName + "' order by e.occurred_at desc, e.id desc limit 1)";
    }

    private static String entryCountProjection(String slotName) {
        return "(select count(*) from money_ledger_entry e where e.account_id = ledger_account.id"
                + " and e.slot = '" + slotName + "')";
    }

    @Override
    public CursorPage<LedgerEntry> findEntriesByAccount(PublicId accountId, LedgerBalanceSlot slot,
                                                        Set<LedgerSourceType> sourceTypes, String cursor,
                                                        int pageSize) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(slot, "slot");
        if (pageSize < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须为正");
        }
        EntryCursorKey cursorKey = decodeEntryCursor(cursor);
        Condition condition = ENTRY_ACCOUNT_ID.eq(bytes(accountId)).and(SLOT.eq(slot.name()));
        // 空集合 = 不过滤。来源筛选只是同一批不可变分录的子集，不参与任何余额口径。
        // 排序后入 IN 列表：同一组来源必须生成同一条语句，否则谓词顺序随 Set 实现细节漂移。
        if (sourceTypes != null && !sourceTypes.isEmpty()) {
            condition = condition.and(SOURCE_TYPE.in(
                    sourceTypes.stream().map(LedgerSourceType::name).sorted().toList()));
        }
        if (cursorKey != null) {
            condition = condition.and(OCCURRED_AT.lt(cursorKey.occurredAt())
                    .or(OCCURRED_AT.eq(cursorKey.occurredAt()).and(ENTRY_ID.lt(cursorKey.entryId))));
        }
        List<LedgerEntry> fetched = dsl.select(ENTRY_COLUMNS).from(ENTRY)
                .where(condition)
                .orderBy(OCCURRED_AT.desc(), ENTRY_ID.desc())
                .limit(pageSize + 1)
                .fetch(this::mapEntry);
        return pageOf(fetched, pageSize, entry ->
                encodeCursor(cursors, entryCursorPayload(entry.occurredAt(), entry.entryId()), time.now()));
    }

    @Override
    public CursorPage<LedgerEntry> findTenantEntries(long tenantId, Set<LedgerSourceType> sourceTypes,
                                                      LedgerDirection direction, String cursor, int pageSize) {
        if (tenantId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("资金流水查询必须限定租户");
        }
        if (pageSize < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("分页尺寸必须为正");
        }
        EntryCursorKey cursorKey = decodeEntryCursor(cursor);
        // 租户谓词钉死在仓储层：管理端拿到的每一行都带本租户 tenant_id（分录写侧同列），
        // 跨租户读取在这里结构性不可达，而不是靠调用方自觉传参。
        Condition condition = ENTRY_TENANT.eq(tenantId);
        if (sourceTypes != null && !sourceTypes.isEmpty()) {
            condition = condition.and(SOURCE_TYPE.in(
                    sourceTypes.stream().map(LedgerSourceType::name).sorted().toList()));
        }
        if (direction != null) {
            condition = condition.and(DIRECTION.eq(direction.name()));
        }
        if (cursorKey != null) {
            condition = condition.and(OCCURRED_AT.lt(cursorKey.occurredAt())
                    .or(OCCURRED_AT.eq(cursorKey.occurredAt()).and(ENTRY_ID.lt(cursorKey.entryId))));
        }
        List<LedgerEntry> fetched = dsl.select(ENTRY_COLUMNS).from(ENTRY)
                .where(condition)
                .orderBy(OCCURRED_AT.desc(), ENTRY_ID.desc())
                .limit(pageSize + 1)
                .fetch(this::mapEntry);
        return pageOf(fetched, pageSize, entry ->
                encodeCursor(cursors, entryCursorPayload(entry.occurredAt(), entry.entryId()), time.now()));
    }

    private record EntryCursorKey(LocalDateTime occurredAt, byte[] entryId) {
    }

    private EntryCursorKey decodeEntryCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        String payload = decodeCursor(cursors, cursor, time.now());
        int separator = payload.lastIndexOf('|');
        if (separator <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("分录游标负载非法");
        }
        try {
            Instant occurredAt = Instant.ofEpochMilli(Long.parseLong(payload.substring(0, separator)));
            return new EntryCursorKey(utc(occurredAt), bytes(PublicId.parse(payload.substring(separator + 1))));
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("分录游标负载非法: " + ex.getMessage());
        }
    }

    private static String entryCursorPayload(Instant occurredAt, PublicId entryId) {
        return occurredAt.toEpochMilli() + "|" + entryId;
    }

    // ------------------------------------------------------------------ 追加（唯一写路径）

    /**
     * 追加一整批分录并推进检查点。
     *
     * <p><b>本方法刻意不自开事务</b>：唯一调用方 {@code LedgerApplicationService.post} 已经在
     * {@code UnitOfWork} 边界里执行它，"分录 + 检查点 + 钱包投影"因此是同一个工作单元。
     * 之前这里包了一层 {@code dsl.transactionResult}，注释还写着"外层已有事务则并入其保存点"——
     * 那是假的：jOOQ 的 {@code ThreadLocalTransactionProvider} 不做保存点嵌套，嵌套层的 commit
     * 会直接抛 {@code DataAccessException: Cannot commit transaction} 并把领域异常顶掉
     * （MoneyTransactionAtomicityIT 的收款确认用例实测）。仓储只写语句，边界归应用层。
     */
    @Override
    public AppendResult append(LedgerPosting posting, Map<AccountSlot, Long> expectedCheckpointVersions) {
        Objects.requireNonNull(posting, "posting");
        Objects.requireNonNull(expectedCheckpointVersions, "expectedCheckpointVersions");
        try {
            for (LedgerEntry entry : posting.entries()) {
                insertEntry(entry);
            }
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 撞唯一键 = 同一业务事实已落过账；只可能是重放，不当失败处理。
            return replayOrDuplicate(posting);
        }
        accountCas.advanceCheckpoints(posting, expectedCheckpointVersions);
        return new AppendResult(posting.entries(), false);
    }

    private void insertEntry(LedgerEntry entry) {
        dsl.insertInto(ENTRY)
                .set(ENTRY_ID, bytes(entry.entryId()))
                .set(BUSINESS_EVENT_ID, entry.businessEventId())
                .set(ENTRY_ACCOUNT_ID, bytes(entry.accountId()))
                .set(DIRECTION, entry.direction().name())
                .set(AMOUNT_MINOR, entry.amount().minor())
                .set(ENTRY_CURRENCY, entry.amount().currency())
                .set(BALANCE_AFTER, entry.balanceAfter().minor())
                .set(SOURCE_TYPE, entry.sourceType().name())
                .set(SOURCE_ID, bytes(entry.sourceId()))
                .set(REVERSAL_OF, bytes(entry.reversalOf()))
                .set(SLOT, entry.slot().name())
                .set(SEQUENCE_NO, entry.sequenceNo())
                .set(ENTRY_TENANT, entry.tenantId())
                .set(OPERATOR_ID, bytes(entry.operatorId()))
                .set(OCCURRED_AT, utc(entry.occurredAt()))
                .execute();
        metrics.ledgerEntry(entry.sourceType().name(), entry.direction().name());
    }

    /**
     * 唯一键命中后的判重：内容指纹逐条一致 → 返回首次写入的分录（{@code replayed=true}，
     * 调用方据此不再产生增量副作用）；不一致或行数对不上 → {@code LEDGER_ENTRY_DUPLICATE}。
     */
    private AppendResult replayOrDuplicate(LedgerPosting posting) {
        List<LedgerEntry> stored = findByBusinessEvent(posting.businessEventId());
        if (stored.size() == posting.entries().size() && sameCanonical(stored, posting.entries())) {
            return new AppendResult(stored, true);
        }
        throw ErrorCode.LEDGER_ENTRY_DUPLICATE.of("业务事件 " + posting.businessEventId()
                + " 已按不同内容落账，拒绝改写资金事实");
    }

    private static boolean sameCanonical(List<LedgerEntry> stored, List<LedgerEntry> submitted) {
        Iterator<LedgerEntry> left = stored.iterator();
        Iterator<LedgerEntry> right = submitted.iterator();
        while (left.hasNext() && right.hasNext()) {
            if (!left.next().canonicalForm().equals(right.next().canonicalForm())) {
                return false;
            }
        }
        return !left.hasNext() && !right.hasNext();
    }

    // ------------------------------------------------------------------ 行映射

    private LedgerAccount mapAccount(Record row) {
        PublicId accountId = requireColumn(id(row.get(ACCOUNT_ID)), "id", "账本账户", null);
        return new LedgerAccount(accountId,
                requireColumn(row.get(ACCOUNT_TENANT), "tenant_id", "账本账户", accountId),
                LedgerAccountType.valueOf(requireColumn(row.get(KIND), "kind", "账本账户", accountId)),
                AccountNature.valueOf(requireColumn(row.get(NATURE), "account_nature", "账本账户", accountId)),
                id(row.get(OWNER_ID)),
                requireColumn(row.get(CURRENCY), "currency", "账本账户", accountId),
                Boolean.TRUE.equals(row.get(FROZEN)),
                requireColumn(row.get(ACCOUNT_VERSION), "version", "账本账户", accountId));
    }

    private LedgerEntry mapEntry(Record row) {
        PublicId entryId = requireColumn(id(row.get(ENTRY_ID)), "id", "账本分录", null);
        long tenantId = requireColumn(row.get(ENTRY_TENANT), "tenant_id", "账本分录", entryId);
        String currency = requireColumn(row.get(ENTRY_CURRENCY), "currency", "账本分录", entryId);
        return new LedgerEntry(entryId,
                requireColumn(row.get(BUSINESS_EVENT_ID), "business_event_id", "账本分录", entryId),
                requireColumn(row.get(SEQUENCE_NO), "sequence_no", "账本分录", entryId),
                tenantId,
                requireColumn(id(row.get(ENTRY_ACCOUNT_ID)), "account_id", "账本分录", entryId),
                LedgerDirection.valueOf(requireColumn(row.get(DIRECTION), "direction", "账本分录", entryId)),
                LedgerBalanceSlot.valueOf(requireColumn(row.get(SLOT), "slot", "账本分录", entryId)),
                Money.ofMinor(requireColumn(row.get(AMOUNT_MINOR), "amount_minor", "账本分录", entryId), currency),
                Money.ofMinor(requireColumn(row.get(BALANCE_AFTER), "balance_after", "账本分录", entryId), currency),
                LedgerSourceType.valueOf(requireColumn(row.get(SOURCE_TYPE), "source_type", "账本分录", entryId)),
                requireColumn(id(row.get(SOURCE_ID)), "source_id", "账本分录", entryId),
                requireInstant(row.get(OCCURRED_AT), "occurred_at", "账本分录", entryId),
                id(row.get(OPERATOR_ID)),
                id(row.get(REVERSAL_OF)));
    }
}
