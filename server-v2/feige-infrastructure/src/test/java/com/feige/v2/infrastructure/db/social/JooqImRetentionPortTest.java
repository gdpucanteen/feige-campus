package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.Duration;
import java.util.List;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.social.port.ImRetentionPort.RetentionBatch;
import com.feige.v2.social.port.ImRetentionPort.ExpiredMessage;
import com.feige.v2.social.port.ImRetentionPort.Scope;
import org.jooq.Field;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * IM 保留期销毁的 SQL 形状：销毁 UPDATE 必须**同一条语句**清掉密文正文与附件关联。
 * 幂等谓词 destroyed_at IS NULL 与审计写入是既有契约，这里一并钉住防回退。
 */
@DisplayName("IM 销毁批处理：正文与附件关联同语句清空")
class JooqImRetentionPortTest {

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqImRetentionPort port = new JooqImRetentionPort(db.dsl());

    @Test
    void expiredScanUsesListingScopeRatherThanNonNullableGeneratedKey() {
        db.enqueueEmptySelect();
        port.findExpiredBatch(7301L, Scope.FORUM, Instant.EPOCH, Instant.EPOCH, 20);
        assertThat(db.last().normalised()).contains("`conversation`.`listing_id` is null")
                .contains("`conversation_listing_link`", "`has_open_case`", "`order_state`", "`payment_state`",
                        "`buyer_id`", "`seller_id`", "`participant_a`", "`participant_b`",
                        "`secondhand_order_image_hold`", "`secondhand_order_message_link`")
                .doesNotContain("for share", "for update")
                .doesNotContain("`conversation`.`scope_listing_id`");

        db.enqueueEmptySelect();
        port.findExpiredBatch(7301L, Scope.SECONDHAND, Instant.EPOCH, Instant.EPOCH, 20);
        assertThat(db.last().normalised()).contains("`conversation`.`listing_id` is not null")
                .contains("`secondhand_order_arbitration`", "`has_open_case`", "`secondhand_order`",
                        "`has_unexecuted_case`", "`open_case_document_sha256`", "sha2",
                        "`secondhand_payout_hold`", "`hold_until`", "`order_state`", "`payment_state`",
                        "`buyer_id`", "`seller_id`", "`participant_a`", "`participant_b`",
                        "`secondhand_order_image_hold`", "`secondhand_order_message_link`")
                .doesNotContain("for share", "for update")
                .doesNotContain("`conversation`.`scope_listing_id`");
    }

    @Test
    @DisplayName("destroyBatch：SET 子句同时含 body_ciphertext / media_id / destroyed_at，且幂等谓词在场")
    void destroyClearsCiphertextAndMediaReference() {
        var messageId = PublicId.random();
        var conversationId = PublicId.random();
        db.enqueueEmptySelect();
        db.enqueueEmptySelect();
        db.enqueueRows(new Field<?>[] {
                        field(name("direct_message", "id"), byte[].class),
                        field(name("direct_message", "conversation_id"), byte[].class),
                        field(name("conversation", "listing_id"), byte[].class),
                        field(name("direct_message", "media_id"), byte[].class)},
                new Object[] {UuidBytes.toBytes(messageId.uuid()), UuidBytes.toBytes(conversationId.uuid()),
                        null, null});
        db.enqueueUpdateCount(1);
        int destroyed = port.destroyBatch(new RetentionBatch(7301L,
                List.of(new ExpiredMessage(messageId, conversationId, null))), Instant.EPOCH, "batch-1");

        assertThat(destroyed).isEqualTo(1);
        assertThat(db.statementCount()).as("商品锁、订单锁、消息锁、清空与审计在同一事务").isEqualTo(5);
        assertThat(db.executed().get(2).normalised()).contains("`secondhand_order_image_hold`", "for share", "for update");
        String update = db.executed().get(3).normalised().toLowerCase();
        int set = update.indexOf(" set ");
        int where = update.lastIndexOf(" where ");
        assertThat(set).as("UPDATE 带 SET 子句").isGreaterThanOrEqualTo(0);
        String setPart = update.substring(set, where < 0 ? update.length() : where);
        String wherePart = where < 0 ? "" : update.substring(where);
        assertThat(setPart).as("密文正文").contains("body_ciphertext");
        assertThat(setPart).doesNotContain("body_search");
        assertThat(setPart).as("附件").contains("media_id");
        assertThat(setPart).as("销毁时间戳").contains("destroyed_at");
        assertThat(wherePart).as("幂等：只清未销毁行").contains("destroyed_at").contains("is null");
    }

    @Test
    @DisplayName("带附件消息销毁时，同事务记录可重试的媒体回收任务")
    void destroyPersistsAttachmentRetirementBeforeClearingMediaId() {
        var messageId = PublicId.random();
        var conversationId = PublicId.random();
        var mediaId = PublicId.random();
        db.enqueueEmptySelect();
        db.enqueueEmptySelect();
        db.enqueueRows(new Field<?>[] {
                        field(name("direct_message", "id"), byte[].class),
                        field(name("direct_message", "conversation_id"), byte[].class),
                        field(name("conversation", "listing_id"), byte[].class),
                        field(name("direct_message", "media_id"), byte[].class)},
                new Object[] {UuidBytes.toBytes(messageId.uuid()), UuidBytes.toBytes(conversationId.uuid()),
                        null, UuidBytes.toBytes(mediaId.uuid())});
        db.enqueueUpdateCount(1);

        assertThat(port.destroyBatch(new RetentionBatch(7301L,
                List.of(new ExpiredMessage(messageId, conversationId, null))), Instant.EPOCH, "batch-media"))
                .isEqualTo(1);
        assertThat(db.executed()).anySatisfy(statement -> {
            assertThat(statement.normalised()).contains("`im_attachment_retirement`");
            assertThat(statement.bindings()).contains(UuidBytes.toBytes(mediaId.uuid()));
        });
    }

    @Test
    @DisplayName("附件任务认领和完成均以持久租约令牌裁决")
    void attachmentRetirementClaimAndCompletionAreFenced() {
        var messageId = PublicId.random();
        var mediaId = PublicId.random();
        db.enqueueRows(new Field<?>[] {
                        field(name("message_id"), byte[].class),
                        field(name("tenant_id"), Long.class),
                        field(name("media_id"), byte[].class),
                        field(name("attempts"), Integer.class)},
                new Object[] {UuidBytes.toBytes(messageId.uuid()), 7301L, UuidBytes.toBytes(mediaId.uuid()), 0});
        db.enqueueUpdateCount(1);
        var claimed = port.claimAttachmentRetirements(Instant.EPOCH, Duration.ofMinutes(5), 10);

        assertThat(claimed).hasSize(1);
        assertThat(claimed.getFirst().messageId()).isEqualTo(messageId);
        assertThat(claimed.getFirst().mediaId()).isEqualTo(mediaId);
        assertThat(claimed.getFirst().attempts()).isEqualTo(1);
        assertThat(db.executed().get(1).normalised()).contains("`lease_token`")
                .contains("`completed_at` is null");

        db.enqueueUpdateCount(1);
        assertThat(port.completeAttachmentRetirement(messageId, claimed.getFirst().token(), Instant.EPOCH)).isTrue();
        assertThat(db.last().normalised()).contains("`lease_token` = ?")
                .contains("`lease_until` > ?")
                .contains("`completed_at` is null");
    }
}
