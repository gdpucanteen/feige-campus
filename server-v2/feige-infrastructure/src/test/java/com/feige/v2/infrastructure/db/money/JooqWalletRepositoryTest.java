package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.domain.wallet.WalletOperation;

/**
 * {@link JooqWalletRepository} 的关键断言：save 必须带版本 CAS、投影回执以
 * (account_id, business_event_id) 主键判重、owner 从账本账户连接读取而不落冗余列。
 */
class JooqWalletRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    private static final Field<?>[] WALLET_COLUMNS = columns("account_id", "tenant_id", "owner_id", "currency",
            "available_minor", "frozen_minor", "version", "updated_at", "last_business_event_id");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqWalletRepository repository = new JooqWalletRepository(db.dsl(), TimeProvider.system());

    @Test
    @DisplayName("save：余额与版本写 expectedVersion+1，WHERE 带期望版本谓词（CAS 查影响行数）")
    void saveUsesVersionPredicate() {
        PublicId accountId = PublicId.random();
        WalletAccount wallet = new WalletAccount(accountId, TENANT, PublicId.random(), "CNY",
                Money.ofCnyMinor(300L), Money.ofCnyMinor(0L), 1L, T0, "evt-1");

        repository.save(wallet, 0L);

        assertThat(db.lastSql()).containsIgnoringCase("`wallet_account`");
        assertThat(db.setPart()).contains("`version` = ?");
        assertThat(db.wherePart()).contains("`version` = ?");
        assertThat(db.lastBindings()).contains(300L, 1L, 0L);
    }

    @Test
    @DisplayName("save：0 行受影响必须抛 OPTIMISTIC_LOCK_CONFLICT——并发投影只有一个赢家")
    void saveZeroRowsConflicts() {
        db.enqueueUpdateCount(0);

        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.save(wallet(PublicId.random(), 1L), 0L), V2Exception.class);

        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("firstTimeMutation：首次插入回执返回 true；唯一键冲突返回 false 且绝不覆盖回执")
    void firstTimeMutationIsReceiptDeduplicated() {
        db.enqueueFailure(new org.jooq.exception.DataAccessException("DML failed",
                new java.sql.SQLIntegrityConstraintViolationException(
                        "Duplicate entry for key 'PRIMARY'", "23000", 1062)));

        assertThat(repository.firstTimeMutation(PublicId.random(), "evt-2", WalletOperation.DEBIT,
                Money.ofCnyMinor(100L))).as("回执已存在 = 该业务事实已投影过，余额只推进一次").isFalse();

        assertThat(db.lastSql()).containsIgnoringCase("insert into `wallet_projection_receipt`");
    }

    @Test
    @DisplayName("读模型连接账本账户取 owner/币种，不双写归属事实")
    void ownerComesFromLedgerJoin() {
        PublicId accountId = PublicId.random();
        PublicId ownerId = PublicId.random();
        db.enqueueRows(WALLET_COLUMNS, new Object[] {UuidBytes.toBytes(accountId.uuid()), TENANT,
                UuidBytes.toBytes(ownerId.uuid()), "CNY", 300L, 0L, 2L,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), "evt-9"});

        WalletAccount wallet = repository.find(accountId).orElseThrow();

        assertThat(db.lastSql()).containsIgnoringCase("left outer join `ledger_account`");
        assertThat(wallet.ownerId()).isEqualTo(ownerId);
        assertThat(wallet.available()).isEqualTo(Money.ofCnyMinor(300L));
        assertThat(wallet.version()).isEqualTo(2L);
    }

    @Test
    @DisplayName("findByOwner 必须带 kind='USER_WALLET' 谓词：骑手收益行不得冒充可消费钱包（P2-32）")
    void findByOwnerFiltersWalletKind() {
        PublicId ownerId = PublicId.random();
        db.enqueueRows(WALLET_COLUMNS, new Object[] {UuidBytes.toBytes(PublicId.random().uuid()), TENANT,
                UuidBytes.toBytes(ownerId.uuid()), "CNY", 0L, 0L, 1L,
                java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC), null});

        assertThat(repository.findByOwner(TENANT, ownerId)).isPresent();

        assertThat(db.wherePart()).as("按 owner 裸查会随机落到 RIDER_EARNING 收益行上")
                .contains("`kind` = ?").contains("`owner_id` = ?");
        assertThat(Arrays.asList(db.lastBindings())).contains("USER_WALLET");
    }

    private static WalletAccount wallet(PublicId accountId, long version) {
        return new WalletAccount(accountId, TENANT, PublicId.random(), "CNY",
                Money.ofCnyMinor(300L), Money.ofCnyMinor(0L), version, T0, "evt-1");
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }
}
