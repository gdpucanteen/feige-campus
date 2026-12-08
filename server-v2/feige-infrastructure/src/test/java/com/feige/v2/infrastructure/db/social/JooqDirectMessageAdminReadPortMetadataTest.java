package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.DirectMessageAdminReadPort;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JooqDirectMessageAdminReadPortMetadataTest {
    @Test
    void reportEvidenceLookupReadsOneTenantScopedMessage() {
        var db = new RecordingDatabase(SQLDialect.MYSQL);
        var repository = new JooqDirectMessageAdminReadPort(db.dsl(), mock(AesGcmCipher.class));
        db.enqueueEmptySelect();

        assertThat(repository.findById(71L, PublicId.random())).isEmpty();
        String sql = db.last().normalised();
        assertThat(sql).contains("join `conversation`")
                .contains("`direct_message`.`tenant_id` = ?")
                .contains("`conversation`.`tenant_id` = ?")
                .contains("`direct_message`.`id` = ?")
                .contains("limit ?");
    }


    private static final Field<byte[]> ID = DSL.field(DSL.name("direct_message", "id"), byte[].class);
    private static final Field<byte[]> SENDER_ID = DSL.field(DSL.name("direct_message", "sender_id"), byte[].class);
    private static final Field<byte[]> BODY_CIPHERTEXT = DSL.field(DSL.name("direct_message", "body_ciphertext"), byte[].class);
    private static final Field<byte[]> MEDIA_ID = DSL.field(DSL.name("direct_message", "media_id"), byte[].class);
    private static final Field<Boolean> ATTACHMENT_PRESENT = DSL.field(
            "case when {0} is not null then true else false end", Boolean.class, MEDIA_ID);
    private static final Field<LocalDateTime> READ_AT = DSL.field(DSL.name("direct_message", "read_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> RECALLED_AT = DSL.field(DSL.name("direct_message", "recalled_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DESTROYED_AT = DSL.field(DSL.name("direct_message", "destroyed_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = DSL.field(DSL.name("direct_message", "created_at"), LocalDateTime.class);

    @Test
    @DisplayName("取证超过 200 条时游标指向最早已返回消息，续页限定同租户会话和时间键")
    void evidenceCanContinuePastTwoHundredMessages() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        var repository = new JooqDirectMessageAdminReadPort(db.dsl(), mock(AesGcmCipher.class));
        PublicId conversationId = PublicId.random();
        PublicId sender = PublicId.random();
        Field<?>[] fields = {ID, SENDER_ID, BODY_CIPHERTEXT, MEDIA_ID, READ_AT, RECALLED_AT,
                DESTROYED_AT, CREATED_AT};
        PublicId[] ids = new PublicId[201];
        Object[][] tuples = new Object[201][];
        LocalDateTime start = LocalDateTime.parse("2026-11-20T10:00:00");
        for (int index = 0; index < 201; index++) {
            ids[index] = PublicId.random();
            tuples[index] = new Object[] {UuidBytes.toBytes(ids[index].uuid()), UuidBytes.toBytes(sender.uuid()),
                    null, null, null, null, start, start.minusSeconds(index)};
        }
        db.enqueueRows(fields, tuples);
        var first = repository.pageOf(71L, conversationId, null, 200);
        assertThat(first.items()).hasSize(200);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isEqualTo(ids[199].value());
        assertThat(first.items().get(0).id()).isEqualTo(ids[199]);
        assertThat(db.lastBindings()).contains(201L);

        db.enqueueRows(new Field<?>[] {CREATED_AT}, new Object[] {start.minusSeconds(199)});
        db.enqueueRows(fields, tuples[200]);
        var second = repository.pageOf(71L, conversationId, ids[199], 200);
        assertThat(second.items()).extracting(DirectMessageAdminReadPort.Message::id).containsExactly(ids[200]);
        assertThat(second.hasMore()).isFalse();
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("created_at", "<", "conversation_id", "tenant_id");
    }

    @Test
    @DisplayName("当前租户会话之外的取证游标拒绝，且不读取消息正文")
    void foreignCursorCannotReadEvidence() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        AesGcmCipher cipher = mock(AesGcmCipher.class);
        var repository = new JooqDirectMessageAdminReadPort(db.dsl(), cipher);
        assertThatThrownBy(() -> repository.pageOf(71L, PublicId.random(), PublicId.random(), 200))
                .hasMessageContaining("游标无效");
        assertThat(db.statementCount()).isEqualTo(1);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("tenant_id", "conversation_id", "id");
        verifyNoInteractions(cipher);
    }

    @Test
    @DisplayName("订单取证分页和游标都限定租户、会话及订单")
    void orderEvidenceScopeIsAppliedToBothCursorAndPage() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        var repository = new JooqDirectMessageAdminReadPort(db.dsl(), mock(AesGcmCipher.class));
        PublicId orderId = PublicId.random();
        PublicId conversationId = PublicId.random();
        PublicId cursorId = PublicId.random();
        LocalDateTime cursorAt = LocalDateTime.parse("2026-11-30T10:00:00");
        db.enqueueRows(new Field<?>[] {CREATED_AT}, new Object[] {cursorAt});

        repository.pageOfOrder(71L, orderId, conversationId, cursorId, 20);

        assertThat(db.statementCount()).isEqualTo(2);
        for (RecordingDatabase.Executed statement : db.executed()) {
            String sql = statement.normalised();
            assertThat(sql).contains("secondhand_order_message_link", "tenant_id", "conversation_id", "order_id");
            assertThat(statement.bindings()).contains(71L, UuidBytes.toBytes(orderId.uuid()),
                    UuidBytes.toBytes(conversationId.uuid()));
        }
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("created_at", "limit ?");
    }

    @Test
    @DisplayName("其他订单的消息游标在解密前被拒绝")
    void foreignOrderCursorCannotReadEvidence() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        AesGcmCipher cipher = mock(AesGcmCipher.class);
        var repository = new JooqDirectMessageAdminReadPort(db.dsl(), cipher);
        PublicId orderId = PublicId.random();

        assertThatThrownBy(() -> repository.pageOfOrder(71L, orderId, PublicId.random(), PublicId.random(), 20))
                .hasMessageContaining("订单沟通消息游标无效");

        assertThat(db.statementCount()).isEqualTo(1);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).contains("secondhand_order_message_link", "order_id");
        assertThat(db.lastBindings()).contains(UuidBytes.toBytes(orderId.uuid()));
        verifyNoInteractions(cipher);
    }

    @Test
    @DisplayName("档案元数据查询不选择 body_ciphertext，且 cipher 零调用")
    void metadataProjectionNeverReadsOrDecryptsBody() {
        RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
        AesGcmCipher cipher = mock(AesGcmCipher.class);
        var repository = new JooqDirectMessageAdminReadPort(db.dsl(), cipher);
        PublicId availableId = PublicId.random();
        PublicId recalledId = PublicId.random();
        PublicId destroyedId = PublicId.random();
        LocalDateTime now = LocalDateTime.parse("2026-11-20T10:00:00.123456");
        db.enqueueRows(new Field<?>[] {ID, ATTACHMENT_PRESENT, READ_AT, RECALLED_AT, DESTROYED_AT, CREATED_AT},
                new Object[] {UuidBytes.toBytes(destroyedId.uuid()), true, now, null, now, now},
                new Object[] {UuidBytes.toBytes(recalledId.uuid()), true, null, now, null, now},
                new Object[] {UuidBytes.toBytes(availableId.uuid()), true, null, null, null, now});

        List<DirectMessageAdminReadPort.Metadata> rows = repository.metadataPageOf(71L, PublicId.random(), 200);

        assertThat(rows).extracting(DirectMessageAdminReadPort.Metadata::id)
                .containsExactly(availableId, recalledId, destroyedId);
        assertThat(rows.get(0).contentState()).isEqualTo("AVAILABLE");
        assertThat(rows.get(0).attachmentPresent()).isTrue();
        assertThat(rows.get(1).contentState()).isEqualTo("REVOKED");
        assertThat(rows.get(1).attachmentPresent()).isFalse();
        assertThat(rows.get(2).contentState()).isEqualTo("DESTROYED");
        assertThat(rows.get(2).attachmentPresent()).isFalse();
        String sql = db.lastSql().toLowerCase(Locale.ROOT);
        assertThat(sql).doesNotContain("body_ciphertext").contains("case when", "limit ?");
        verifyNoInteractions(cipher);
    }
}
