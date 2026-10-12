package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.bytes;
import static com.feige.v2.infrastructure.db.money.MoneyValues.id;
import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireInstant;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.domain.wallet.WalletOperation;
import com.feige.v2.money.port.WalletRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectOnConditionStep;
import org.jooq.Table;

/**
 * {@code wallet_account}（钱包读模型）+ {@code wallet_projection_receipt}（投影回执）的
 * jOOQ 仓储。
 *
 * <p>读模型不是事实源：余额事实在账本分录里，本表只是让"查余额"不必回放整条分录链。
 * 因此本类只承认一条写路径——{@link #save} 的版本 CAS（0 行即 {@code OPTIMISTIC_LOCK_CONFLICT}，
 * 并发投影只有一方获胜），以及 {@link #firstTimeMutation} 的回执去重：
 * {@code wallet_projection_receipt} 主键 {@code (account_id, business_event_id)} 保证同一业务事实
 * 对同一钱包只投影一次，投影在分录提交后崩溃重放时能准确续做且只做一次。
 *
 * <p>owner 归属不落 {@code wallet_account} 列：归属者是账户主数据的事实，读取时经
 * {@code wallet_ledger_id} 连接取回，不在两处存同一事实。<b>一个 owner 可以有多行</b>——
 * 每个建投影的科目一行（{@code USER_WALLET} 可消费余额、{@code RIDER_EARNING} 待结算收益，
 * P2-32 起骑手两者都有）。所以"可消费钱包"的读取必须带 {@code kind='USER_WALLET'} 谓词
 * （见 {@link #findByOwner}）；按 owner 裸查 {@code limit(1)} 会随机落到收益行上，
 * 让不可消费的待结算收益冒充余额、甚至被花掉。
 */
public final class JooqWalletRepository implements WalletRepository {

    private static final Table<?> WALLET = table(name("wallet_account"));
    private static final Table<?> LEDGER = table(name("ledger_account"));
    private static final Table<?> RECEIPT = table(name("wallet_projection_receipt"));

    private static final Field<byte[]> ACCOUNT_ID = field(name("wallet_account", "account_id"), byte[].class);
    private static final Field<Long> TENANT = field(name("wallet_account", "tenant_id"), Long.class);
    private static final Field<byte[]> WALLET_LEDGER_ID =
            field(name("wallet_account", "wallet_ledger_id"), byte[].class);
    private static final Field<Long> AVAILABLE_MINOR =
            field(name("wallet_account", "available_minor"), Long.class);
    private static final Field<Long> FROZEN_MINOR = field(name("wallet_account", "frozen_minor"), Long.class);
    private static final Field<Long> VERSION = field(name("wallet_account", "version"), Long.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("wallet_account", "updated_at"), java.time.LocalDateTime.class);
    private static final Field<String> LAST_BUSINESS_EVENT_ID =
            field(name("wallet_account", "last_business_event_id"), String.class);

    private static final Field<byte[]> LEDGER_OWNER_ID =
            field(name("ledger_account", "owner_id"), byte[].class);
    private static final Field<String> LEDGER_KIND = field(name("ledger_account", "kind"), String.class);
    private static final Field<String> LEDGER_CURRENCY =
            field(name("ledger_account", "currency"), String.class);

    private static final Field<byte[]> RECEIPT_ACCOUNT_ID =
            field(name("wallet_projection_receipt", "account_id"), byte[].class);
    private static final Field<String> RECEIPT_EVENT =
            field(name("wallet_projection_receipt", "business_event_id"), String.class);
    private static final Field<Long> RECEIPT_TENANT =
            field(name("wallet_projection_receipt", "tenant_id"), Long.class);
    private static final Field<String> RECEIPT_OPERATION =
            field(name("wallet_projection_receipt", "operation"), String.class);
    private static final Field<Long> RECEIPT_AMOUNT =
            field(name("wallet_projection_receipt", "amount_minor"), Long.class);
    private static final Field<String> RECEIPT_CURRENCY =
            field(name("wallet_projection_receipt", "currency"), String.class);
    private static final Field<java.time.LocalDateTime> RECEIPT_APPLIED_AT =
            field(name("wallet_projection_receipt", "applied_at"), java.time.LocalDateTime.class);

    private static final Field<byte[]> LEDGER_PRIMARY = field(name("ledger_account", "id"), byte[].class);

    /** 投影列：owner/币种来自 ledger_account，其余来自 wallet_account（见类注释，不双写归属）。 */
    private static final Field<?>[] COLUMNS = {ACCOUNT_ID, TENANT, LEDGER_OWNER_ID, LEDGER_CURRENCY,
            AVAILABLE_MINOR, FROZEN_MINOR, VERSION, UPDATED_AT, LAST_BUSINESS_EVENT_ID};

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqWalletRepository(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public Optional<WalletAccount> find(PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        return walletJoin().where(ACCOUNT_ID.eq(bytes(accountId)))
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public Optional<WalletAccount> findByOwner(long tenantId, PublicId ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        // 必须按 kind=USER_WALLET 收敛：P2-32 起骑手收益落 RIDER_EARNING，该科目同样建钱包投影
        // （enum 设计如此），一个骑手会有两行 wallet_account。少了这个过滤，limit(1) 会随机返回
        // 其中一行——用户端"钱包余额"可能显示待结算收益，AI 代币购买更会直接花掉不可消费的收益。
        return walletJoin().where(TENANT.eq(tenantId)).and(LEDGER_OWNER_ID.eq(bytes(ownerId)))
                .and(LEDGER_KIND.eq("USER_WALLET"))
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public WalletAccount open(PublicId accountId, long tenantId, PublicId ownerId, String currency,
                              Instant openedAt) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(openedAt, "openedAt");
        // 钱包与账本账户一对一：两列同为账户主键，读侧按 wallet_ledger_id 连接。
        try {
            dsl.insertInto(WALLET)
                    .set(ACCOUNT_ID, bytes(accountId))
                    .set(TENANT, tenantId)
                    .set(WALLET_LEDGER_ID, bytes(accountId))
                    .set(AVAILABLE_MINOR, 0L)
                    .set(FROZEN_MINOR, 0L)
                    .set(VERSION, 0L)
                    .set(UPDATED_AT, utc(openedAt))
                    .set(LAST_BUSINESS_EVENT_ID, (String) null)
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 幂等建档：账户首次被触达才建投影，重复触达返回既有行，绝不覆盖余额。
            return find(accountId).orElseThrow(() -> ErrorCode.CONFLICT.of(
                    "钱包读模型建档冲突（唯一键挡下且无法回读既有行）: " + accountId));
        }
        return WalletAccount.open(accountId, tenantId, ownerId, currency, openedAt);
    }

    @Override
    public WalletAccount save(WalletAccount wallet, long expectedVersion) {
        Objects.requireNonNull(wallet, "wallet");
        MoneyValues.requireNextVersion(wallet.version(), expectedVersion + 1, "钱包读模型", wallet.accountId());
        int affected = dsl.update(WALLET)
                .set(AVAILABLE_MINOR, wallet.available().minor())
                .set(FROZEN_MINOR, wallet.frozen().minor())
                .set(VERSION, expectedVersion + 1)
                .set(UPDATED_AT, utc(wallet.updatedAt()))
                .set(LAST_BUSINESS_EVENT_ID, wallet.lastBusinessEventId())
                .where(ACCOUNT_ID.eq(bytes(wallet.accountId())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("钱包 " + wallet.accountId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion);
        }
        return wallet;
    }

    @Override
    public boolean firstTimeMutation(PublicId accountId, String businessEventId, WalletOperation operation,
                                     Money amount) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(businessEventId, "businessEventId");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(amount, "amount");
        try {
            dsl.insertInto(RECEIPT)
                    .set(RECEIPT_ACCOUNT_ID, bytes(accountId))
                    .set(RECEIPT_EVENT, businessEventId)
                    .set(RECEIPT_TENANT, tenantOf(accountId))
                    .set(RECEIPT_OPERATION, operation.name())
                    .set(RECEIPT_AMOUNT, amount.minor())
                    .set(RECEIPT_CURRENCY, amount.currency())
                    .set(RECEIPT_APPLIED_AT, utc(time.now()))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 回执已存在 = 该业务事实已推进过该钱包：重复投递在这里被挡下，余额只被投影一次。
            return false;
        }
    }

    private Long tenantOf(PublicId accountId) {
        return dsl.select(TENANT).from(WALLET)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .fetchOne(TENANT);
    }

    /**
     * 钱包 + 账本账户的单条读取语句：owner/币种在同一瞬间与余额一起取出，
     * 避免读模型与账户主数据在两次读取之间漂移。
     */
    private SelectOnConditionStep<Record> walletJoin() {
        return dsl.select(COLUMNS)
                .from(WALLET)
                .leftJoin(LEDGER).on(WALLET_LEDGER_ID.eq(LEDGER_PRIMARY));
    }

    private WalletAccount map(Record row) {
        PublicId accountId = requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "钱包读模型", null);
        long tenantId = requireColumn(row.get(TENANT), "tenant_id", "钱包读模型", accountId);
        String currency = requireColumn(row.get(LEDGER_CURRENCY), "ledger_account.currency", "钱包读模型",
                accountId);
        return new WalletAccount(accountId,
                tenantId,
                id(row.get(LEDGER_OWNER_ID)),
                currency,
                Money.ofMinor(requireColumn(row.get(AVAILABLE_MINOR), "available_minor", "钱包读模型", accountId),
                        currency),
                Money.ofMinor(requireColumn(row.get(FROZEN_MINOR), "frozen_minor", "钱包读模型", accountId),
                        currency),
                requireColumn(row.get(VERSION), "version", "钱包读模型", accountId),
                requireInstant(row.get(UPDATED_AT), "updated_at", "钱包读模型", accountId),
                row.get(LAST_BUSINESS_EVENT_ID));
    }
}
