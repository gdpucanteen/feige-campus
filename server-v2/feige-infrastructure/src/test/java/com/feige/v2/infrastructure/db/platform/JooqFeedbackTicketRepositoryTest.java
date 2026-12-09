package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Function;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.operation.FeedbackTicket;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqFeedbackTicketRepository} 的语句形状断言：列表投影不选 contact_ciphertext
 * （端口契约"列表不得回传联系方式"）、状态推进 CAS 落在 id+tenant+version、
 * PRIMARY 1062 不被翻译成"已存在"。
 */
class JooqFeedbackTicketRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<byte[]> DETAIL = field(name("detail_ciphertext"), byte[].class);
    private static final Field<byte[]> CONTACT = field(name("contact_ciphertext"), byte[].class);
    private static final Field<byte[]> REPLY = field(name("reply_ciphertext"), byte[].class);
    private static final Field<LocalDateTime> REPLIED_AT = field(name("replied_at"), LocalDateTime.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<String> OUTCOME = field(name("outcome"), String.class);
    private static final Field<byte[]> HANDLER_ID = field(name("handler_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CLOSED_AT = field(name("closed_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<LocalDateTime> RESPONSE_DEADLINE = field(name("response_deadline"), LocalDateTime.class);
    private static final Field<LocalDateTime> RESOLUTION_DEADLINE = field(name("resolution_deadline"), LocalDateTime.class);

    private static final Field<?>[] FULL_ROW = {ID, TENANT_ID, ACCOUNT_ID, KIND, DETAIL, CONTACT, REPLY,
            REPLIED_AT, STATE, OUTCOME, HANDLER_ID, CREATED_AT, CLOSED_AT, VERSION, RESPONSE_DEADLINE, RESOLUTION_DEADLINE};
    private static final Field<?>[] LIST_ROW = {ID, TENANT_ID, ACCOUNT_ID, KIND, DETAIL, REPLY,
            REPLIED_AT, STATE, OUTCOME, HANDLER_ID, CREATED_AT, CLOSED_AT, VERSION, RESPONSE_DEADLINE, RESOLUTION_DEADLINE};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqFeedbackTicketRepository repository;
    private PublicId ticketId;
    private PublicId accountId;
    private PublicId handlerId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        cipher = new AesGcmCipher(newAesKey());
        repository = new JooqFeedbackTicketRepository(db.dsl(), cipher);
        ticketId = PublicId.random();
        accountId = PublicId.random();
        handlerId = PublicId.random();
    }

    private static byte[] newAesKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    private FeedbackTicket open() {
        return FeedbackTicket.open(ticketId, 100L, accountId, "BUG", "详情正文", "13800000000", T0);
    }

    private String detailAad() {
        return "feedback_ticket:" + ticketId.value() + ":detail";
    }

    private String contactAad() {
        return "feedback_ticket:" + ticketId.value() + ":contact";
    }

    private Object[] fullRow(FeedbackTicket ticket) {
        return new Object[] {BYTES.apply(ticket.id().value()), ticket.tenantId(),
                BYTES.apply(ticket.accountId().value()), ticket.kind(),
                cipher.encrypt(ticket.detail(), detailAad()),
                ticket.contact() == null ? null : cipher.encrypt(ticket.contact(), contactAad()),
                ticket.reply() == null ? null : cipher.encrypt(ticket.reply(), replyAad()),
                ticket.repliedAt() == null ? null : LocalDateTime.ofInstant(ticket.repliedAt(), ZoneOffset.UTC),
                ticket.state(), ticket.outcome(), BYTES.apply(handlerId.value()), UTC_T0, null, ticket.version(),
                utc(ticket.responseDeadline()), utc(ticket.resolutionDeadline())};
    }

    /** 列表投影没有 contact 列，行值按 LIST_COLUMNS 的顺序提供。 */
    private Object[] listRow(FeedbackTicket ticket) {
        return new Object[] {BYTES.apply(ticket.id().value()), ticket.tenantId(),
                BYTES.apply(ticket.accountId().value()), ticket.kind(),
                cipher.encrypt(ticket.detail(), detailAad()),
                ticket.reply() == null ? null : cipher.encrypt(ticket.reply(), replyAad()),
                ticket.repliedAt() == null ? null : LocalDateTime.ofInstant(ticket.repliedAt(), ZoneOffset.UTC),
                ticket.state(), ticket.outcome(), BYTES.apply(handlerId.value()), UTC_T0, null, ticket.version(),
                utc(ticket.responseDeadline()), utc(ticket.resolutionDeadline())};
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private String replyAad() {
        return "feedback_ticket:" + ticketId.value() + ":reply";
    }

    @Test
    @DisplayName("insert：正常写入绑定 OPEN 状态与密文；PRIMARY 冲突抛 CONFLICT 而不是返回 false")
    void insertWithPrimaryKeyConflict() {
        assertThat(repository.insert(open())).isTrue();
        assertThat(db.lastSql()).startsWith("insert into");
        assertThat(db.lastBindings()).contains("OPEN", "BUG");

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insert(open()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);

        db.enqueueFailure(new IllegalStateException("连接断了"));
        assertThatThrownBy(() -> repository.insert(open()))
                .as("只有唯一键冲突才被翻译，其余照抛")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("update：CAS 谓词绑定期望版本，0 行受影响返回 false")
    void updateCasBindsExpectedVersion() {
        FeedbackTicket handling = open().startHandling(handlerId, T0.plusSeconds(60));

        assertThat(repository.update(handling, 1L)).isTrue();
        assertThat(db.setPart()).contains("`state` = ?").contains("`closed_at` = ?")
                .contains("`version` = ?");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?")
                .contains("`version` = ?");
        assertThat(db.lastBindings()).contains(1L);

        db.enqueueUpdateCount(0);
        assertThat(repository.update(handling, 1L))
                .as("两名管理员同时受理同一单时后提交者必须失败重读")
                .isFalse();
    }

    @Test
    @DisplayName("listByState：SQL 层不含 contact_ciphertext，租户谓词进 WHERE")
    void listByStateOmitsContactColumn() {
        db.enqueueRows(LIST_ROW, listRow(open()));
        CursorPage<FeedbackTicket> page = repository.listByState(100L, "OPEN", null, 5);

        assertThat(db.last().normalised()).doesNotContain("contact_ciphertext");
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`state` = ?");
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).contact())
                .as("列表条目连密文都不携带（列未被选取），回传前再抹一层是双保险")
                .isNull();
    }

    @Test
    @DisplayName("findById：受理动作读取完整事实，联系方式密文可解回")
    void findByIdDecryptsContact() {
        db.enqueueRows(FULL_ROW, fullRow(open()));

        FeedbackTicket loaded = repository.findById(ticketId).orElseThrow();

        assertThat(db.wherePart()).contains("`id` = ?");
        assertThat(loaded.contact()).isEqualTo("13800000000");
        assertThat(loaded.detail()).isEqualTo("详情正文");
        assertThat(loaded.state()).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("私信证据关联前锁定工单行，和结单 CAS 共享序列化边界")
    void findByIdForUpdateLocksTicketRow() {
        db.enqueueRows(FULL_ROW, fullRow(open()));

        FeedbackTicket loaded = repository.findByIdForUpdate(100L, ticketId).orElseThrow();

        assertThat(loaded.id()).isEqualTo(ticketId);
        assertThat(db.last().normalised().toLowerCase(java.util.Locale.ROOT)).contains("for update");
        assertThat(db.wherePart()).contains("`id` = ?").contains("`tenant_id` = ?");
        assertThat(db.lastBindings()).contains(100L);
    }

    @Test
    @DisplayName("listMine：本人自查按 account_id 收窄，同样不带联系方式列")
    void listMineByAccount() {
        db.enqueueRows(LIST_ROW, listRow(open()));
        repository.listMine(accountId, ticketId, 5);

        assertThat(db.wherePart()).contains("`account_id` = ?").contains("`id` > ?");
        assertThat(db.last().normalised()).doesNotContain("contact_ciphertext");
    }

    @Test
    @DisplayName("follow-up lock lookup scopes school and does not select encrypted contact details")
    void followUpLockIsTenantScopedAndUsesRedactedProjection() {
        repository.findByIdInTenantForUpdate(100L, ticketId);
        String sql = db.last().normalised();
        assertThat(sql).contains("`tenant_id` = ?")
                .contains("for update")
                .doesNotContain("contact_ciphertext");
        assertThat(db.lastBindings()).contains(100L);
    }

    @Test
    @DisplayName("V36 回复落库：findById/listByState 都解得回 reply 密文；从未回复的行 reply 为 null")
    void replyRoundTripsThroughCiphertext() {
        FeedbackTicket replied = open().startHandling(handlerId, T0.plusSeconds(60), "已复现，排期修复");

        db.enqueueRows(FULL_ROW, fullRow(replied));
        FeedbackTicket loaded = repository.findById(ticketId).orElseThrow();
        assertThat(loaded.reply()).isEqualTo("已复现，排期修复");
        assertThat(loaded.repliedAt()).isEqualTo(T0.plusSeconds(60));

        db.enqueueRows(LIST_ROW, listRow(replied));
        FeedbackTicket listed = repository.listByState(100L, "HANDLING", null, 5).items().get(0);
        assertThat(listed.reply()).as("reply 是要回显给用户的事实，列表投影选它").isEqualTo("已复现，排期修复");

        db.enqueueRows(FULL_ROW, fullRow(open()));
        assertThat(repository.findById(ticketId).orElseThrow().reply())
                .as("OPEN 且从未回复的工单没有这一格事实")
                .isNull();
    }

    @Test
    @DisplayName("V36 提交幂等：uk_feedback_idem 冲突按重放返回既有工单；PRIMARY 冲突仍抛 CONFLICT")
    void insertIdempotentReplaysExistingTicketOnUniqueKey() {
        assertThat(repository.insertIdempotent(open(), accountId + ":feedback.submit:key-0001")).isEmpty();
        assertThat(db.lastSql()).startsWith("insert into");
        assertThat(db.lastBindings()).contains(accountId + ":feedback.submit:key-0001");

        // 同键重放：INSERT 撞 uk_feedback_idem → 重查既有行并返回
        db.enqueueDuplicateKey("uk_feedback_idem");
        db.enqueueRows(FULL_ROW, fullRow(open()));
        FeedbackTicket replayed = repository
                .insertIdempotent(open(), accountId + ":feedback.submit:key-0001").orElseThrow();
        assertThat(replayed.id()).isEqualTo(ticketId);
        assertThat(db.wherePart()).contains("`idempotency_key` = ?");

        // PRIMARY 冲突不是"已存在"的业务语义，照抛 CONFLICT
        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insertIdempotent(open(), "other-key-0001"))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);

        // 无幂等键退化为普通写入
        assertThat(repository.insertIdempotent(open(), null)).isEmpty();
    }

    @Test
    @DisplayName("V166 结单结论：outcome 列写入/读回，CLOSED 行区分 RESOLVED 与 REJECTED")
    void outcomeRoundTripsAndDistinguishesRejection() {
        FeedbackTicket rejected = open()
                .startHandling(handlerId, T0.plusSeconds(60), "已受理")
                .close(handlerId, T0.plusSeconds(120), "证据不足，不予处理", FeedbackTicket.OUTCOME_REJECTED);
        assertThat(rejected.outcome()).isEqualTo(FeedbackTicket.OUTCOME_REJECTED);

        db.enqueueRows(FULL_ROW, fullRow(rejected));
        FeedbackTicket loaded = repository.findById(ticketId).orElseThrow();
        assertThat(loaded.outcome()).isEqualTo(FeedbackTicket.OUTCOME_REJECTED);
        assertThat(loaded.state()).isEqualTo(FeedbackTicket.CLOSED);

        db.enqueueRows(LIST_ROW, listRow(rejected));
        assertThat(repository.listByState(100L, "CLOSED", null, 5).items().get(0).outcome())
                .as("列表投影也选 outcome，管理端/用户端才能分开显示已解决与已驳回")
                .isEqualTo(FeedbackTicket.OUTCOME_REJECTED);

        assertThat(repository.update(rejected, 2L)).isTrue();
        assertThat(db.setPart()).contains("`outcome` = ?");
    }
}
