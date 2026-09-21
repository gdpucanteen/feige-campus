package com.feige.v2.infrastructure.db.money;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.ledger.AccountSlot;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerPosting;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.UpdateSetMoreStep;

/**
 * {@code ledger_account} 行上仅有的两类<b>条件覆盖</b>（都要求带版本谓词、查影响行数）：
 * 余额检查点推进与风控冻结配置。
 *
 * <p>之所以独立成类：{@link JooqLedgerRepository} 必须保持"只插入分录、只读取事实"的
 * 结构性质——append-only 若靠口头承诺，一条数据改写语句迟早会被顺手加回去；把仅有的
 * 两处 CAS 隔离在这个类里，"账本不可改写"就变成对账本类文件的一条可 grep 的硬断言。
 *
 * <p>两条路径共用同一个版本列，互相可见：
 * <ul>
 *   <li>{@link #advanceCheckpoints}：随分录批次推进 {@code balance_minor}/{@code frozen_minor}，
 *       版本期望值 + 1；</li>
 *   <li>{@link #update}：冻结/解冻只写 {@code frozen} 标志，绝不写余额列——余额只能由分录推进。</li>
 * </ul>
 */
public final class LedgerAccountCas {

    private static final Table<?> ACCOUNT = table(name("ledger_account"));
    private static final Field<byte[]> ID = field(name("ledger_account", "id"), byte[].class);
    private static final Field<Long> BALANCE_MINOR = field(name("ledger_account", "balance_minor"), Long.class);
    private static final Field<Long> FROZEN_MINOR = field(name("ledger_account", "frozen_minor"), Long.class);
    private static final Field<Boolean> FROZEN = field(name("ledger_account", "frozen"), boolean.class);
    private static final Field<Long> VERSION = field(name("ledger_account", "version"), Long.class);

    private final DSLContext dsl;

    public LedgerAccountCas(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    /**
     * 随 {@link LedgerPosting} 批次推进每个被触及槽位的余额检查点。
     *
     * <p>写绝对值（{@link LedgerPosting#endingBalances()}，本批推进后的余额）而不是增量：
     * 幂等重放路径不会走到这里，而重试路径携带的永远是最新基线上重算出的终值。
     * 调用方没有携带某槽位的检查点版本时按显式让步跳过——绝不猜测版本号，
     * 猜错会把并发差异伪装成成功。
     *
     * <p><b>一个账户一行，一行只有一列 {@code version}</b>，因此同一账户被触及的多个槽位
     * 必须合进<b>同一条</b> UPDATE。逐槽位各发一条是错的：提现冻结那种
     * {@code AVAILABLE→FROZEN} 的同账户双式转移，第一条会把版本推走，第二条的
     * {@code version = ?} 谓词恒 0 行受影响 ⇒ 抛乐观锁冲突，而 {@link #advanceCheckpoints} 的调用点
     * 在"分录已插入之后"，重试那一轮撞自己刚落的分录唯一键，被判成"同一业务事实已落账"，
     * 于是<b>分录在、余额检查点不动</b>，而钱包投影却按分录推进了（两条腿开始互相矛盾）。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code OPTIMISTIC_LOCK_CONFLICT}（0 行受影响，
     *                                              或同账户各槽位带回来的版本号彼此不一致 = 基线已撕裂）
     */
    public void advanceCheckpoints(LedgerPosting posting, Map<AccountSlot, Long> expectedVersions) {
        Objects.requireNonNull(posting, "posting");
        Objects.requireNonNull(expectedVersions, "expectedVersions");
        Map<PublicId, Map<LedgerBalanceSlot, Money>> byAccount = new LinkedHashMap<>();
        for (Map.Entry<AccountSlot, Money> ending : posting.endingBalances().entrySet()) {
            byAccount.computeIfAbsent(ending.getKey().accountId(), key -> new LinkedHashMap<>())
                    .put(ending.getKey().slot(), ending.getValue());
        }
        for (Map.Entry<PublicId, Map<LedgerBalanceSlot, Money>> account : byAccount.entrySet()) {
            PublicId accountId = account.getKey();
            UpdateSetMoreStep<?> row = null;
            Long expectedVersion = null;
            AccountSlot conflictSubject = null;
            for (Map.Entry<LedgerBalanceSlot, Money> slotEnding : account.getValue().entrySet()) {
                AccountSlot slot = new AccountSlot(accountId, slotEnding.getKey());
                Long version = expectedVersions.get(slot);
                if (version == null) {
                    continue;   // 调用方没带这一槽位的版本：显式让步，不猜
                }
                if (expectedVersion == null) {
                    expectedVersion = version;
                    conflictSubject = slot;
                } else if (!expectedVersion.equals(version)) {
                    throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("同一账户 " + accountId + " 的两个槽位带着不同的"
                            + "检查点版本（" + expectedVersion + " 与 " + version + "）：它们读的是同一行，"
                            + "只能是基线已撕裂，按并发冲突重读");
                }
                Field<Long> balanceColumn = slot.slot() == LedgerBalanceSlot.AVAILABLE ? BALANCE_MINOR : FROZEN_MINOR;
                row = row == null ? dsl.update(ACCOUNT).set(balanceColumn, slotEnding.getValue().minor())
                        : row.set(balanceColumn, slotEnding.getValue().minor());
            }
            if (row == null) {
                continue;
            }
            int affected = row.set(VERSION, expectedVersion + 1)
                    .where(ID.eq(UuidBytes.toBytes(accountId.uuid())))
                    .and(VERSION.eq(expectedVersion))
                    .execute();
            if (affected == 0) {
                throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账本检查点版本已变化: " + conflictSubject
                        + " 期望 version=" + expectedVersion);
            }
        }
    }

    /**
     * 冻结/解冻：仅当库中版本仍是 {@code expectedVersion} 时生效。
     *
     * @throws com.feige.v2.kernel.error.V2Exception {@code OPTIMISTIC_LOCK_CONFLICT}（0 行受影响）
     */
    public LedgerAccount update(LedgerAccount account, long expectedVersion) {
        Objects.requireNonNull(account, "account");
        MoneyValues.requireNextVersion(account.version(), expectedVersion + 1, "账本账户", account.accountId());
        int affected = dsl.update(ACCOUNT)
                .set(FROZEN, account.frozen())
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(account.accountId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("账本账户 " + account.accountId()
                    + " 配置乐观锁冲突：期望 version=" + expectedVersion);
        }
        return account;
    }
}
