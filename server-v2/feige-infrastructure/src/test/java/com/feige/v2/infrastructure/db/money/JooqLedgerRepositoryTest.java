package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.AccountSlot;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerPosting;
import com.feige.v2.money.domain.ledger.LedgerSourceType;

/**
 * {@link JooqLedgerRepository} 的语句形状与绑定值断言，外加本包最重要的结构断言：
 * 账本类在完整走一遍开户/记账/读余额/读流水后，执行过的语句里<b>不允许出现任何
 * 数据改写或抹除语句</b>——append-only 必须能被测试咬住，而不是只写在注释里。
 */
class JooqLedgerRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Field<?>[] ACCOUNT_COLUMNS = columns("id", "tenant_id", "kind", "owner_id", "currency",
            "balance_minor", "frozen_minor", "version", "frozen", "account_nature", "opened_at");
    private static final Field<?>[] ENTRY_COLUMNS = columns("id", "business_event_id", "account_id", "direction",
            "amount_minor", "currency", "balance_after", "source_type", "source_id", "reversal_of", "slot",
            "sequence_no", "tenant_id", "operator_id", "occurred_at");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final CursorCodec cursors = new CursorCodec(KEY_32, Duration.ofMinutes(30));
    private final JooqLedgerRepository repository =
            new JooqLedgerRepository(db.dsl(), cursors, () -> T0);

    // ---------------------------------------------------------------- 开户

    @Test
    @DisplayName("开户：nature/初始余额/域初始版本逐列落库")
    void openAccountBindsFreshRow() {
        PublicId accountId = PublicId.random();
        PublicId ownerId = PublicId.random();

        repository.openAccount(LedgerAccount.open(accountId, TENANT, LedgerAccountType.USER_WALLET,
                ownerId, "CNY"));

        assertThat(db.lastSql()).containsIgnoringCase("insert into `ledger_account`");
        Object[] bindings = db.lastBindings();
        assertThat((byte[]) bindings[0]).isEqualTo(UuidBytes.toBytes(accountId.uuid()));
        assertThat((byte[]) bindings[3]).isEqualTo(UuidBytes.toBytes(ownerId.uuid()));
        assertThat(bindings[2]).isEqualTo("USER_WALLET");
        assertThat(bindings[5]).isEqualTo(0L);
        assertThat(bindings[6]).isEqualTo(0L);
        assertThat(bindings[7]).isEqualTo(0L);
        assertThat(bindings[9]).isEqualTo("LIABILITY");
    }

    @Test
    @DisplayName("幂等开户：唯一键冲突后回读既有行并原样返回，不覆盖")
    void openAccountReplayReturnsExistingRow() {
        PublicId accountId = PublicId.random();
        db.enqueueDuplicateKey("ledger_account.PRIMARY");
        db.enqueueRows(ACCOUNT_COLUMNS, new Object[] {UuidBytes.toBytes(accountId.uuid()), TENANT, "USER_WALLET",
                null, "CNY", 0L, 0L, 0L, false, "LIABILITY", UTC_T0});

        LedgerAccount replayed = repository.openAccount(LedgerAccount.open(accountId, TENANT,
                LedgerAccountType.USER_WALLET, PublicId.random(), "CNY"));

        assertThat(replayed.accountId()).isEqualTo(accountId);
        assertThat(replayed.version()).isZero();
        assertThat(db.executed()).as("冲突后只允许一次回读，绝不能覆盖既有配置").hasSize(2);
    }

    // ---------------------------------------------------------------- 追加与幂等

    @Test
    @DisplayName("追加：整批分录按序插入（slot/sequence_no 逐腿绑定），随后按槽位推进检查点")
    void appendInsertsBatchThenAdvancesCheckpoints() {
        Setup setup = setup();
        LedgerPosting posting = postingOf(setup);

        JooqLedgerRepository.AppendResult result = repository.append(posting,
                Map.of(new AccountSlot(setup.walletId(), LedgerBalanceSlot.AVAILABLE), 0L,
                        new AccountSlot(setup.cashId(), LedgerBalanceSlot.AVAILABLE), 0L));

        assertThat(result.replayed()).isFalse();
        List<RecordingDatabase.Executed> executed = db.executed();
        assertThat(executed).hasSize(4);
        assertThat(executed.get(0).sql()).containsIgnoringCase("insert into `money_ledger_entry`");
        assertThat(executed.get(0).bindings()).as("slot/sequence_no 必须落列，余额链才可独立重算")
                .contains("AVAILABLE", 0);
        assertThat(executed.get(2).sql()).containsIgnoringCase("`ledger_account`");
        assertThat(executed.get(3).sql()).containsIgnoringCase("`ledger_account`");
        assertThat(executed.get(2).wherePart())
                .as("检查点推进必须带版本谓词（CAS），绝不能无条件覆盖余额")
                .contains("`version` = ?");
    }

    @Test
    @DisplayName("重放：唯一键命中后按 businessEventId 回读，内容指纹一致返回既有分录（replayed=true）")
    void appendDuplicateWithSameDigestIsReplay() {
        Setup setup = setup();
        LedgerPosting posting = postingOf(setup);
        db.enqueueDuplicateKey("uk_ledger_business_event");
        db.enqueueRows(ENTRY_COLUMNS, entryRow(posting.entries().get(0)), entryRow(posting.entries().get(1)));

        JooqLedgerRepository.AppendResult result = repository.append(posting, Map.of());

        assertThat(result.replayed()).as("同键同内容必须判为重放").isTrue();
        assertThat(result.entries()).hasSize(2);
        assertThat(db.executed()).as("重放路径不得再推进检查点").hasSize(2);
    }

    @Test
    @DisplayName("同键不同内容：回读指纹不一致必须抛 LEDGER_ENTRY_DUPLICATE")
    void appendDuplicateWithDifferentDigestIsRejected() {
        Setup setup = setup();
        LedgerPosting posting = postingOf(setup);
        LedgerEntry stored = posting.entries().get(0);
        LedgerEntry tampered = new LedgerEntry(stored.entryId(), stored.businessEventId(), stored.sequenceNo(),
                stored.tenantId(), stored.accountId(), stored.direction(), stored.slot(),
                Money.ofMinor(stored.amount().minor() + 1, stored.amount().currency()), stored.balanceAfter(),
                stored.sourceType(), stored.sourceId(), stored.occurredAt(), stored.operatorId(),
                stored.reversalOf());
        db.enqueueDuplicateKey("uk_ledger_business_event");
        db.enqueueRows(ENTRY_COLUMNS, entryRow(tampered), entryRow(posting.entries().get(1)));

        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.append(posting, Map.of()), V2Exception.class);

        assertThat(thrown).as("同键不同内容是资金事故信号，必须显式拒绝").isNotNull();
        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.LEDGER_ENTRY_DUPLICATE);
    }

    @Test
    @DisplayName("检查点 CAS 冲突：0 行受影响必须抛 OPTIMISTIC_LOCK_CONFLICT（整批回滚交上层重算）")
    void appendStaleCheckpointConflicts() {
        Setup setup = setup();
        LedgerPosting posting = postingOf(setup);
        db.enqueueUpdateCount(1);   // 分录 1 插入成功
        db.enqueueUpdateCount(1);   // 分录 2 插入成功
        db.enqueueUpdateCount(1);   // 槽位 1 CAS 成功
        db.enqueueUpdateCount(0);   // 槽位 2 CAS 0 行 → 冲突

        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.append(posting,
                        Map.of(new AccountSlot(setup.walletId(), LedgerBalanceSlot.AVAILABLE), 0L,
                                new AccountSlot(setup.cashId(), LedgerBalanceSlot.AVAILABLE), 0L)),
                V2Exception.class);

        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    // ---------------------------------------------------------------- 结构断言

    @Test
    @DisplayName("append-only 结构断言：除被授权的账户 CAS 外，只允许出现插入与查询语句")
    void ledgerClassNeverMutatesOrRemovesRows() {
        Setup setup = setup();
        LedgerPosting posting = postingOf(setup);

        repository.openAccount(LedgerAccount.open(PublicId.random(), TENANT, LedgerAccountType.USER_WALLET,
                PublicId.random(), "CNY"));
        repository.append(posting,
                Map.of(new AccountSlot(setup.walletId(), LedgerBalanceSlot.AVAILABLE), 0L,
                        new AccountSlot(setup.cashId(), LedgerBalanceSlot.AVAILABLE), 0L));
        repository.findAccount(setup.walletId());
        repository.balancesOf(List.of(new AccountSlot(setup.walletId(), LedgerBalanceSlot.AVAILABLE)));
        repository.findByBusinessEvent(posting.businessEventId());
        repository.findEntriesByAccount(setup.walletId(), LedgerBalanceSlot.AVAILABLE, Set.of(), null, 10);

        assertThat(db.executed()).as("前置条件：本用例确实执行过语句").isNotEmpty();
        for (RecordingDatabase.Executed statement : db.executed()) {
            String sql = statement.normalised();
            if (sql.startsWith("select") || sql.startsWith("insert")) {
                continue;
            }
            if (sql.startsWith("update `ledger_account`")) {
                // 唯一被授权的改写：LedgerAccountCas 的检查点推进。它不得触碰分录表，
                // 且必须带版本谓词（CAS）——否则 append-only 就有了后门。
                assertThat(sql).as("账户行 CAS 不得触碰分录表").doesNotContain("`money_ledger_entry`");
                assertThat(statement.wherePart()).as("检查点推进必须带版本谓词").contains("`version` = ?");
                continue;
            }
            throw new AssertionError("账本执行链路出现了未授权的语句: " + sql);
        }
    }

    // ---------------------------------------------------------------- 游标分页

    @Test
    @DisplayName("流水分页：游标谓词落在 (occurred_at, id) 复合键，limit 取 pageSize+1 探测")
    void entryPagingUsesKeysetPredicate() {
        PublicId walletId = PublicId.random();
        String cursor = cursors.encode(T0.toEpochMilli() + "|" + walletId, T0);

        repository.findEntriesByAccount(walletId, LedgerBalanceSlot.AVAILABLE, Set.of(), cursor, 10);

        assertThat(db.lastSql()).containsIgnoringCase("order by `money_ledger_entry`.`occurred_at` desc");
        assertThat(db.wherePart()).as("过滤必须含槽位与游标键").contains("`slot` = ?")
                .as("空来源集合 = 不生成来源谓词，读的是全量流水")
                .doesNotContain("`source_type` in");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[2]).isEqualTo(UTC_T0);
        assertThat(bindings[bindings.length - 1]).as("探测式翻页：多取一条判 hasMore").isEqualTo(11L);
    }

    @Test
    @DisplayName("来源筛选落在 WHERE 上且集合顺序稳定：同一组来源永远生成同一条语句")
    void entryPagingFiltersSourceTypes() {
        PublicId walletId = PublicId.random();

        repository.findEntriesByAccount(walletId, LedgerBalanceSlot.AVAILABLE,
                Set.of(LedgerSourceType.TOP_UP, LedgerSourceType.REFUND), null, 5);
        String firstSql = db.lastSql();
        Object[] firstBindings = db.lastBindings();
        assertThat(db.wherePart()).contains("`source_type` in");
        // 排序后绑定：REFUND 在 TOP_UP 之前——不排序就会随 Set 实现细节漂移出两条不同语句。
        assertThat(firstBindings[2]).isEqualTo("REFUND");
        assertThat(firstBindings[3]).isEqualTo("TOP_UP");

        repository.findEntriesByAccount(walletId, LedgerBalanceSlot.AVAILABLE,
                Set.of(LedgerSourceType.REFUND, LedgerSourceType.TOP_UP), null, 5);
        assertThat(db.lastSql()).isEqualTo(firstSql);
        assertThat(db.lastBindings()).isEqualTo(firstBindings);
    }

    // ---------------------------------------------------------------- 工具

    private record Setup(PublicId walletId, PublicId cashId) {
    }

    private Setup setup() {
        return new Setup(PublicId.random(), PublicId.random());
    }

    /** 充值双腿：平台备付金（USER_WALLET/ASSET）借方，用户钱包（LIABILITY）贷方，借贷相等。 */
    private LedgerPosting postingOf(Setup setup) {
        LedgerAccount wallet = LedgerAccount.open(setup.walletId(), TENANT, LedgerAccountType.USER_WALLET,
                PublicId.random(), "CNY");
        LedgerAccount cash = LedgerAccount.openPlatformAccount(setup.cashId(), TENANT,
                LedgerAccountType.USER_WALLET, AccountNature.ASSET, "CNY");
        Money amount = Money.ofCnyMinor(2500L);
        List<LedgerLeg> legs = List.of(
                new LedgerLeg(setup.cashId(), LedgerDirection.DEBIT, LedgerBalanceSlot.AVAILABLE, amount,
                        LedgerSourceType.TOP_UP, setup.walletId(), null),
                new LedgerLeg(setup.walletId(), LedgerDirection.CREDIT, LedgerBalanceSlot.AVAILABLE, amount,
                        LedgerSourceType.TOP_UP, setup.walletId(), null));
        return LedgerPosting.build("topup:" + setup.walletId(), TENANT, legs, new LedgerPosting.Context(
                Map.of(setup.walletId(), wallet, setup.cashId(), cash),
                Map.of(new AccountSlot(setup.walletId(), LedgerBalanceSlot.AVAILABLE), Money.ofCnyMinor(0L),
                        new AccountSlot(setup.cashId(), LedgerBalanceSlot.AVAILABLE), Money.ofCnyMinor(0L)),
                null, T0, () -> PublicId.random(T0.toEpochMilli(), new SecureRandom())));
    }

    private static Object[] entryRow(LedgerEntry entry) {
        return new Object[] {
                UuidBytes.toBytes(entry.entryId().uuid()),
                entry.businessEventId(),
                UuidBytes.toBytes(entry.accountId().uuid()),
                entry.direction().name(),
                entry.amount().minor(),
                entry.amount().currency(),
                entry.balanceAfter().minor(),
                entry.sourceType().name(),
                UuidBytes.toBytes(entry.sourceId().uuid()),
                entry.reversalOf() == null ? null : UuidBytes.toBytes(entry.reversalOf().uuid()),
                entry.slot().name(),
                entry.sequenceNo(),
                entry.tenantId(),
                null,
                UTC_T0};
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }

    @Test
    @DisplayName("findPlatformAccount 只认本校账户：WHERE 里不再有 tenant_id IS NULL 的公共户回退")
    void platformAccountLookupIsTenantOnly() {
        repository.findPlatformAccount(TENANT, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE);

        String where = db.last().wherePart();
        assertThat(where).contains("`tenant_id`").contains("`kind`");
        assertThat(where).as("平台科目不挂个人，这一条必须保留——它同时证明下面的否定性断言看得见 IS NULL")
                .contains("`owner_id` is null");
        assertThat(where).as("公共账户（tenant_id 为空）已删除：读取侧对 NULL 按缺列处理，回退是纸面功能")
                .doesNotContain("`tenant_id` is null");
        assertThat(db.lastBindings()).contains(TENANT);
    }
}
