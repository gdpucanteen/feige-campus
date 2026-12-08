package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Conversation;
import com.feige.v2.social.domain.ConversationListScope;

/**
 * {@link JooqConversationRepository} 的 SQL 与映射断言：参与者对规范化、唯一键显式分类、
 * CAS 更新与"内存态不落库"的边界。
 */
class JooqConversationRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> PARTICIPANT_A = field(name("participant_a"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_B = field(name("participant_b"), byte[].class);
    private static final Field<LocalDateTime> LAST_MESSAGE_AT = field(name("last_message_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Boolean> PENDING_REQUEST = field(name("pending_request"), Boolean.class);
    private static final Field<Boolean> REQUEST_HIDDEN = field(name("request_hidden"), Boolean.class);
    private static final Field<byte[]> OPENER_ID = field(name("opener_id"), byte[].class);
    private static final Field<byte[]> LISTING_ID = field(name("listing_id"), byte[].class);

    private static final Field<?>[] ROW = {ID, TENANT_ID, PARTICIPANT_A, PARTICIPANT_B, LAST_MESSAGE_AT, CREATED_AT,
            VERSION, PENDING_REQUEST, REQUEST_HIDDEN, OPENER_ID, LISTING_ID};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long TENANT = 7301L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqConversationRepository repository = new JooqConversationRepository(db.dsl());

    private Conversation conversation() {
        return Conversation.open(PublicId.random(), TENANT, PublicId.random(), PublicId.random(), T0);
    }

    @Test
    @DisplayName("插入：participant_a/b 按字典序规范化，保证 uk_conversation_pair 挡得住同一对用户")
    void insertNormalizesParticipantOrder() {
        Conversation conversation = conversation();
        PublicId first = conversation.firstParticipant();
        PublicId second = conversation.secondParticipant();
        byte[] smaller = PublicId.compare(first, second) < 0
                ? UuidBytes.toBytes(first.uuid())
                : UuidBytes.toBytes(second.uuid());
        byte[] larger = PublicId.compare(first, second) < 0
                ? UuidBytes.toBytes(second.uuid())
                : UuidBytes.toBytes(first.uuid());

        repository.insert(conversation);

        Object[] bindings = db.lastBindings();
        assertThat(bindings[2]).isEqualTo(smaller);
        assertThat(bindings[3]).isEqualTo(larger);
        // V65 起 insert 追加请求态三列（pending/hidden/opener）：opener 即发起方参与者
        assertThat(db.lastBindings()).startsWith(UuidBytes.toBytes(conversation.id().uuid()), TENANT,
                bindings[2], bindings[3], null, UTC_T0, 1L, false, false,
                UuidBytes.toBytes(conversation.firstParticipant().uuid()));
    }

    @Test
    @DisplayName("命中 uk_conversation_pair：显式 1062 转 CONFLICT，不吞成正常返回")
    void insertDuplicatePairSurfacesConflict() {
        db.enqueueDuplicateKey("uk_conversation_pair");
        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.insert(conversation()))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    @DisplayName("更新：CAS 谓词绑定期望版本，0 行即 OPTIMISTIC_LOCK_CONFLICT")
    void updateIsCasOnVersion() {
        Conversation conversation = conversation();
        long expected = conversation.lockVersion();
        conversation.recordMessage(T0.plusSeconds(5));

        db.enqueueUpdateCount(1);
        repository.update(conversation, expected);

        assertThat(db.wherePart()).contains("`id` = ?").contains("`version` = ?");
        Object[] bindings = db.lastBindings();
        // SET 顺序（V65 起）：last_message_at, pending_request, request_hidden, version
        assertThat(bindings[0]).isEqualTo(LocalDateTime.ofInstant(T0.plusSeconds(5), ZoneOffset.UTC));
        assertThat(bindings[1]).isEqualTo(false);
        assertThat(bindings[2]).isEqualTo(false);
        assertThat(bindings[3]).isEqualTo(expected + 1);
        assertThat(bindings[4]).isEqualTo(UuidBytes.toBytes(conversation.id().uuid()));

        db.enqueueUpdateCount(0);
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "乐观锁冲突",
                () -> repository.update(conversation, expected));
    }

    @Test
    @DisplayName("按两人查找：两个方向都查（防御历史非规范化行），租户谓词在场")
    void findBetweenChecksBothOrientations() {
        Conversation conversation = conversation();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(conversation.id().uuid()), TENANT,
                UuidBytes.toBytes(conversation.firstParticipant().uuid()),
                UuidBytes.toBytes(conversation.secondParticipant().uuid()), null, UTC_T0, 1L, false, false, null, null});

        Conversation found = repository.findBetween(conversation.firstParticipant(),
                conversation.secondParticipant(), TENANT).orElseThrow();
        assertThat(found.id()).isEqualTo(conversation.id());

        String sql = db.last().normalised();
        assertThat(sql).contains("`tenant_id` = ?");
        assertThat(sql).contains("`participant_a` = ?");
        assertThat(sql).contains("`participant_b` = ?");
    }

    @Test
    @DisplayName("锁读（IM 打磨 2026-10-24）：findBetweenForUpdate 渲染 FOR UPDATE，谓词与 findBetween 同口径")
    void findBetweenForUpdateLocksRow() {
        db.enqueueEmptySelect();
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();

        assertThat(repository.findBetweenForUpdate(first, second, TENANT)).isEmpty();

        String sql = db.last().normalised();
        assertThat(sql).as("3 条硬闸与并发首开的串行化点：必须是锁读").contains("for update");
        assertThat(sql).contains("`tenant_id` = ?");
        assertThat(sql).contains("`participant_a` = ?");
        assertThat(sql).contains("`participant_b` = ?");
    }

    @Test
    void listingScopedReadIncludesListingAndTenantConditions() {
        db.enqueueEmptySelect();
        repository.findBetween(PublicId.random(), PublicId.random(), TENANT, PublicId.random());
        assertThat(db.last().normalised()).contains("`conversation`.`listing_id` = ?")
                .contains("`conversation`.`tenant_id` = ?");
    }

    @Test
    @DisplayName("参与者会话分页：活跃序（R-5，last_message_at 复合 keyset）+ 双侧分支（V105 索引路径）")
    void pageOfUsesKeyset() {
        db.enqueueEmptySelect();
        java.time.Instant cursorTs = java.time.Instant.parse("2026-10-24T08:30:00.123456Z");
        long micros = cursorTs.getEpochSecond() * 1_000_000L + cursorTs.getNano() / 1_000L;
        String cursorId = PublicId.random().value();
        String cursor = micros + ":" + cursorId;
        repository.pageOf(PublicId.random(), TENANT, ConversationListScope.INBOX, java.util.Set.of(), cursor, 5, null);

        // 双侧分支（IM 打磨 2026-10-24 P2-9/R-5）：participant_a/b 各一条分支查询，
        // 活跃序 = last_message_at 降序（NULL 天然垫底）+ id 降序
        String sql = db.last().normalised();
        assertThat(sql).contains("`participant_b` = ?");
        assertThat(sql).as("活跃序排序键").contains("`last_message_at` desc").contains("`id` desc");
        // INBOX 视角（V65/V68）：隐藏只影响接收方视图；受限集合为空时不产生限制谓词
        assertThat(sql).contains("`pending_request`").contains("`request_hidden`").contains("`opener_id`");
        assertThat(sql).doesNotContain("`user_restrict`");

        // 传入受限集合：本分支 peer 列 NOT IN (…) 进查询（V68 收件方向过滤；分支形态下无 CASE）
        repository.pageOf(PublicId.random(), TENANT, ConversationListScope.INBOX,
                java.util.Set.of(PublicId.random()), cursor, 5, null);
        assertThat(db.last().normalised()).contains("not in").doesNotContain("case when");

        // 活跃序 keyset：(位点, id) 复合谓词；微秒完整编码（毫秒截断会丢同毫秒内的更晚行）
        String keyed = db.last().normalised();
        assertThat(keyed).contains("`last_message_at` < ?").contains("`last_message_at` = ?");
        assertThat(keyed).contains("`conversation`.`id` < ?");
        java.time.LocalDateTime expectedTs = java.time.LocalDateTime.ofInstant(cursorTs, java.time.ZoneOffset.UTC);
        assertThat(java.util.Arrays.stream(db.lastBindings())
                .anyMatch(binding -> expectedTs.equals(binding)))
                .as("游标位点以微秒精度绑定下传").isTrue();

        // 非法游标：VALIDATION_FAILED（游标是服务端生成的盲串，格式错 = 客户端篡改）
        db.enqueueEmptySelect();
        assertRejected(ErrorCode.VALIDATION_FAILED, "游标", () ->
                repository.pageOf(PublicId.random(), TENANT, ConversationListScope.INBOX,
                        java.util.Set.of(), "not-a-cursor", 5, null));
    }

    @Test
    @DisplayName("读取映射：restore 口径还原参与者与版本")
    void findByIdMapsRow() {
        Conversation conversation = conversation();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(conversation.id().uuid()), TENANT,
                UuidBytes.toBytes(conversation.firstParticipant().uuid()),
                UuidBytes.toBytes(conversation.secondParticipant().uuid()),
                LocalDateTime.ofInstant(T0.plusSeconds(9), ZoneOffset.UTC), UTC_T0, 3L, false, false, null, null});

        Conversation restored = repository.findById(conversation.id()).orElseThrow();
        assertThat(restored.firstParticipant()).isEqualTo(conversation.firstParticipant());
        assertThat(restored.secondParticipant()).isEqualTo(conversation.secondParticipant());
        assertThat(restored.lastMessageAt()).isEqualTo(T0.plusSeconds(9));
        assertThat(restored.lockVersion()).isEqualTo(3L);
    }
}
