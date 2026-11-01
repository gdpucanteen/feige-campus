package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.DirectMessage;
import com.feige.v2.social.domain.DirectMessageStatus;

/**
 * {@link JooqDirectMessageRepository} 的 SQL 与映射断言：作用域幂等键、1062 重放分类、
 * <b>派生状态版本的 CAS</b>（表无 version 列）、单条 UPDATE 批量置读、收件人经会话 join 推导。
 */
class JooqDirectMessageRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> CONVERSATION_ID = field(name("conversation_id"), byte[].class);
    private static final Field<byte[]> SENDER_ID = field(name("sender_id"), byte[].class);
    private static final Field<byte[]> BODY = field(name("body_ciphertext"), byte[].class);
    private static final Field<byte[]> QUOTED = field(name("quoted_content_id"), byte[].class);
    private static final Field<String> SCOPE = field(name("client_message_id"), String.class);
    private static final Field<String> BODY_SEARCH = field(name("body_search"), String.class);
    private static final Field<byte[]> FORWARDED = field(name("forwarded_from_message_id"), byte[].class);
    private static final Field<byte[]> REPLY_TO = field(name("reply_to_message_id"), byte[].class);
    private static final Field<LocalDateTime> DELIVERED_AT = field(name("delivered_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> READ_AT = field(name("read_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RECALLED_AT = field(name("recalled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DESTROYED_AT = field(name("destroyed_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<byte[]> PARTICIPANT_A = field(name("participant_a"), byte[].class);
    private static final Field<byte[]> PARTICIPANT_B = field(name("participant_b"), byte[].class);

    private static final Field<?>[] ROW = {ID, TENANT_ID, CONVERSATION_ID, SENDER_ID, BODY, BODY_SEARCH, QUOTED,
            FORWARDED, REPLY_TO, SCOPE, DELIVERED_AT, READ_AT, RECALLED_AT, DESTROYED_AT, CREATED_AT,
            PARTICIPANT_A, PARTICIPANT_B};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final AesGcmCipher CIPHER = new AesGcmCipher(new byte[32]);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqDirectMessageRepository repository = new JooqDirectMessageRepository(db.dsl(), CIPHER);

    private DirectMessage message() {
        return DirectMessage.send(PublicId.random(), PublicId.random(), PublicId.random(), PublicId.random(),
                7301L, null, "私信正文", "dm:actor:dm.send:conv:key-1", T0);
    }

    @Test
    @DisplayName("insertIfNew：全列绑定，作用域幂等键落 client_message_id，撤回/已读为 NULL")
    void insertIfNewBindsAllColumns() {
        DirectMessage message = message();
        Optional<DirectMessage> inserted = repository.insertIfNew(message);

        assertThat(inserted).contains(message);
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).startsWith("insert into `direct_message`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[7]).as("转发来源为空").isNull();
        assertThat(bindings[8]).as("引用消息为空").isNull();
        assertThat(bindings[9]).isEqualTo("dm:actor:dm.send:conv:key-1");
        assertThat(bindings[10]).as("delivered 为空").isNull();
        assertThat(bindings[11]).as("read 为空").isNull();
        assertThat(bindings[12]).as("recalled 为空").isNull();
        assertThat(bindings[13]).isEqualTo(UTC_T0);
        assertThat((byte[]) bindings[4]).as("正文密文")
                .isNotEqualTo("私信正文".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("引用回复：reply_to_message_id 按列绑定（V130）")
    void insertBindsReplyToMessage() {
        PublicId replyTo = PublicId.random();
        DirectMessage reply = DirectMessage.send(PublicId.random(), PublicId.random(), PublicId.random(),
                PublicId.random(), 7301L, null, null, replyTo, "引用回复", "dm:reply:key", T0);
        repository.insertIfNew(reply);

        assertThat((byte[]) db.lastBindings()[8]).isEqualTo(UuidBytes.toBytes(replyTo.uuid()));
    }

    @Test
    @DisplayName("insertIfNew 撞 uk_message_client：1062 显式分类返回 empty（幂等重放），其它失败照抛")
    void duplicateScopeMeansReplay() {
        db.enqueueDuplicateKey("uk_message_client");
        assertThat(repository.insertIfNew(message())).isEmpty();

        db.enqueueFailure(new org.jooq.exception.DataAccessException("connection dead"));
        org.assertj.core.api.Assertions.assertThatExceptionOfType(org.jooq.exception.DataAccessException.class)
                .isThrownBy(() -> repository.insertIfNew(message()));
    }

    @Test
    @DisplayName("update：CAS 谓词是派生状态版本（delivered/read/recalled 计数），不是先查后改")
    void updateUsesDerivedVersionCas() {
        DirectMessage message = message();
        message.markDelivered(T0.plusSeconds(1));

        db.enqueueUpdateCount(1);
        repository.update(message, 1L);

        String where = db.wherePart();
        assertThat(where).contains("`id` = ?");
        assertThat(where).contains("`delivered_at` is not null");
        assertThat(where).contains("`read_at` is not null");
        assertThat(where).contains("`recalled_at` is not null");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[3]).isEqualTo(LocalDateTime.ofInstant(T0.plusSeconds(1), ZoneOffset.UTC));
        assertThat(bindings[7]).as("派生版本谓词绑定 1").isEqualTo(1L);

        db.enqueueUpdateCount(0);
        assertRejected(com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "派生状态版本冲突",
                () -> repository.update(message, 1L));
    }

    @Test
    @DisplayName("版本不连续在写库前拒绝：调用方带着错误期望版本进不来")
    void versionDiscontinuityRejectedEarly() {
        DirectMessage message = message();
        assertRejected(com.feige.v2.kernel.error.ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "乐观锁版本不连续",
                () -> repository.update(message, 5L));
        assertThat(db.statementCount()).as("未产生任何写库").isZero();
    }

    @Test
    @DisplayName("读取映射：状态按 recalled/read/delivered 推导，收件人取会话里非发送方一方")
    void mapDerivesStatusAndRecipient() {
        PublicId messageId = PublicId.random();
        PublicId conversationId = PublicId.random();
        PublicId sender = PublicId.random();
        PublicId recipient = PublicId.random();
        byte[] body = CIPHER.encrypt("还原正文", JooqDirectMessageRepository.bodyAad(messageId));
        PublicId replyTo = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(messageId.uuid()), 7301L,
                UuidBytes.toBytes(conversationId.uuid()), UuidBytes.toBytes(sender.uuid()), body, "还原正文",
                null, null, UuidBytes.toBytes(replyTo.uuid()), "scope-x",
                LocalDateTime.ofInstant(T0.plusSeconds(1), ZoneOffset.UTC), null, null,
                null, UTC_T0, UuidBytes.toBytes(sender.uuid()), UuidBytes.toBytes(recipient.uuid())});

        DirectMessage restored = repository.findById(messageId).orElseThrow();
        assertThat(restored.recipientId()).isEqualTo(recipient);
        assertThat(restored.status()).isEqualTo(DirectMessageStatus.DELIVERED);
        assertThat(restored.deliveredAt()).isEqualTo(T0.plusSeconds(1));
        assertThat(restored.persistedBodyForStorage()).isEqualTo("还原正文");
        assertThat(restored.replyToMessageId()).isEqualTo(replyTo);
        assertThat(restored.lockVersion()).as("派生版本 = 1 + delivered").isEqualTo(2L);
    }

    @Test
    @DisplayName("90天销毁消息读取安全占位，不解密空正文且不再暴露引用内容")
    void mapDestroyedMessageWithoutCiphertext() {
        PublicId messageId = PublicId.random();
        PublicId conversationId = PublicId.random();
        PublicId sender = PublicId.random();
        PublicId recipient = PublicId.random();
        PublicId quotedContentId = PublicId.random();
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(messageId.uuid()), 7301L,
                UuidBytes.toBytes(conversationId.uuid()), UuidBytes.toBytes(sender.uuid()), null, null,
                UuidBytes.toBytes(quotedContentId.uuid()), null, UuidBytes.toBytes(PublicId.random().uuid()),
                "scope-destroyed", null, null, null,
                LocalDateTime.ofInstant(T0.plusSeconds(90 * 24 * 60 * 60L), ZoneOffset.UTC), UTC_T0,
                UuidBytes.toBytes(sender.uuid()), UuidBytes.toBytes(recipient.uuid())});

        DirectMessage restored = repository.findById(messageId).orElseThrow();

        assertThat(restored.persistedBodyForStorage()).isEqualTo("[消息已销毁]");
        assertThat(restored.replyToMessageId()).as("销毁时引用回链一并清空").isNull();
        assertThat(restored.renderedBody()).isEqualTo("[消息已销毁]");
        assertThat(restored.quotedContentId()).isNull();
        assertThat(restored.carriesContent()).isFalse();
    }
    @Test
    @DisplayName("批量置读：单条 UPDATE 同时筛选对方消息与未读状态，返回影响行数")
    void markConversationReadIsSingleConditionalUpdate() {
        db.enqueueUpdateCount(3);
        PublicId conversationId = PublicId.random();
        PublicId reader = PublicId.random();

        int marked = repository.markConversationRead(conversationId, reader, T0);

        assertThat(marked).isEqualTo(3);
        assertThat(db.last().normalised()).startsWith("update `direct_message`");
        assertThat(db.wherePart()).contains("`sender_id` <> ?")
                .contains("`read_at` is null")
                .contains("`recalled_at` is null");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[0]).isEqualTo(LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
        assertThat(bindings[1]).isEqualTo(UuidBytes.toBytes(conversationId.uuid()));
    }

    @Test
    @DisplayName("离线补发：join 会话取收件人（participant_a/b），delivered_at IS NULL 过滤")
    void undeliveredForJoinsConversation() {
        db.enqueueEmptySelect();
        List<DirectMessage> pending = repository.undeliveredFor(PublicId.random(), 50);

        assertThat(pending).isEmpty();
        assertThat(db.last().normalised()).contains("join `conversation`");
        assertThat(db.last().normalised()).contains("`delivered_at` is null");
        assertThat(db.lastBindings()[db.lastBindings().length - 1]).as("LIMIT 绑定").isEqualTo(50L);
    }

    @Test
    @DisplayName("会话消息分页：最新优先（id desc）+ 回走游标（id < cursor），首页即最新一页")
    void pageOfIsNewestFirstWithBackwardCursor() {
        db.enqueueEmptySelect();
        PublicId conversationId = PublicId.random();
        PublicId cursor = PublicId.random();

        repository.pageOf(conversationId, null, cursor.value(), 20);

        String sql = db.last().normalised();
        assertThat(sql).as("最新优先：倒序").contains("order by `direct_message`.`id` desc");
        assertThat(db.wherePart()).as("回走游标：id < cursor")
                .contains("`direct_message`.`id` < ?");
        byte[] expectedCursor = UuidBytes.toBytes(cursor.uuid());
        boolean cursorBound = false;
        for (Object binding : db.lastBindings()) {
            if (binding instanceof byte[] bytes && java.util.Arrays.equals(bytes, expectedCursor)) {
                cursorBound = true;
            }
        }
        assertThat(cursorBound).as("游标值已绑定为回走谓词参数").isTrue();
    }

    @Test
    @DisplayName("未读计数：对方 + 未读 + 未撤回 + 已读位点之后")
    void unreadCountFiltersByReadPoint() {
        db.enqueueRows(new Field<?>[] {field(name("count(*)"), Integer.class)}, new Object[] {4});
        PublicId conversationId = PublicId.random();
        PublicId reader = PublicId.random();

        assertThat(repository.unreadCount(conversationId, reader, T0)).isEqualTo(4L);

        Object[] bindings = db.lastBindings();
        assertThat(bindings[0]).isEqualTo(UuidBytes.toBytes(conversationId.uuid()));
        assertThat(bindings[1]).isEqualTo(UuidBytes.toBytes(reader.uuid()));
        assertThat(bindings[2]).isEqualTo(UTC_T0);
    }

    @Test
    @DisplayName("未读总览（R-3）：第一条 COUNT 排除隐藏请求/限制对端/撤回销毁；第二条 COUNT 只数待处理请求")
    void unreadSummaryRendersSilencingPredicates() {
        db.enqueueRows(new Field<?>[] {field(name("count(*)"), Integer.class)}, new Object[] {5});
        db.enqueueRows(new Field<?>[] {field(name("count(*)"), Integer.class)}, new Object[] {2});
        PublicId me = PublicId.random();
        long tenant = 7301L;

        var summary = repository.unreadSummaryOf(tenant, me, java.util.Set.of());

        assertThat(summary.totalUnread()).isEqualTo(5L);
        assertThat(summary.pendingRequests()).isEqualTo(2L);
        var executed = db.executed();
        String totalSql = executed.get(executed.size() - 2).normalised();
        assertThat(totalSql).as("总未读必须带会话级排除谓词").contains("not (").contains("request_hidden");
        assertThat(totalSql).contains("read_at").contains("recalled_at").contains("destroyed_at");
        String pendingSql = db.last().normalised();
        assertThat(pendingSql).as("待处理请求：请求态 + 我是接收方 + 未隐藏").contains("pending_request")
                .contains("request_hidden").contains("opener_id");

        // 限制集合非空时：总未读写入 sender NOT IN，待处理请求写入 opener NOT IN
        db.enqueueRows(new Field<?>[] {field(name("count(*)"), Integer.class)}, new Object[] {0});
        db.enqueueRows(new Field<?>[] {field(name("count(*)"), Integer.class)}, new Object[] {0});
        repository.unreadSummaryOf(tenant, me, java.util.Set.of(PublicId.random()));
        var restrictedRun = db.executed();
        assertThat(restrictedRun.get(restrictedRun.size() - 2).normalised()).contains("not in");
        assertThat(db.last().normalised()).contains("not in");
    }
}
