package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.V2Rejections.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;

import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link JooqCommerceNotifier} 的断言：模板键与参数分离落库（参数加密）、
 * dedupe 唯一键抑制重放通知、真错误照抛。
 */
class JooqCommerceNotifierTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final AesGcmCipher cipher = new AesGcmCipher(KEY_32);
    private final JooqCommerceNotifier notifier = new JooqCommerceNotifier(db.dsl(), cipher);

    @Test
    @DisplayName("交接通知去重由交接记录区分且内部区分符不进入正文")
    void handoffDiscriminatorScopesDedupeWithoutEnteringRenderedCopy() {
        PublicId orderId = PublicId.random();
        PublicId recipient = PublicId.random();
        var firstNotice = new NotificationPort.Notice(1001L, recipient, "errand.handoff.offered",
                orderId, Map.of("orderNo", "ER-1", "_dedupeDiscriminator", "handoff-a"), T0);
        var replayNotice = new NotificationPort.Notice(1001L, recipient, "errand.handoff.offered",
                orderId, Map.of("orderNo", "ER-1", "_dedupeDiscriminator", "handoff-a"), T0);
        var nextNotice = new NotificationPort.Notice(1001L, recipient, "errand.handoff.offered",
                orderId, Map.of("orderNo", "ER-1", "_dedupeDiscriminator", "handoff-b"), T0);

        notifier.notify(firstNotice);
        Object[] first = db.lastBindings();
        notifier.notify(replayNotice);
        Object[] replay = db.lastBindings();
        notifier.notify(nextNotice);
        Object[] next = db.lastBindings();

        assertThat(first[3]).isEqualTo(replay[3]);
        assertThat((String) first[3]).contains("handoff-a");
        assertThat(next[3]).isNotEqualTo(first[3]);
        String notificationId = UuidBytes.toString((byte[]) first[0]);
        assertThat(new String(cipher.decrypt((byte[]) first[5], JooqCommerceNotifier.aad(notificationId, "title")),
                StandardCharsets.UTF_8)).doesNotContain("handoff-a");
        assertThat(new String(cipher.decrypt((byte[]) first[6], JooqCommerceNotifier.aad(notificationId, "body")),
                StandardCharsets.UTF_8)).doesNotContain("handoff-a");
    }

    @Test
    @DisplayName("notify 写 notification 行：kind=模板键、dedupe=模板键:订单号、target 回链订单，标题/正文渲染后加密")
    void noticeRowBindsTemplateKeyAndEncryptedParams() {
        PublicId orderId = PublicId.random();
        NotificationPort.Notice notice = new NotificationPort.Notice(1001L, PublicId.random(),
                "secondhand.order.paid", orderId, Map.of("orderNo", "SH-1001-20260919-00000001"), T0);

        notifier.notify(notice);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `notification`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(11);
        assertThat(bindings[3]).isEqualTo("secondhand.order.paid:order:" + orderId.value());
        assertThat(bindings[4]).isEqualTo("secondhand.order.paid");
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        byte[] title = (byte[]) bindings[5];
        assertThat(new String(cipher.decrypt(title, JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("买家已付款");
        byte[] body = (byte[]) bindings[6];
        assertThat(new String(cipher.decrypt(body, JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 SH-1001-20260919-00000001 已付款，请尽快发货");
        assertThat(bindings[7]).isEqualTo(0);
        assertThat(bindings[8]).isEqualTo("order");
        assertThat((byte[]) bindings[9]).isEqualTo(UuidBytes.toBytes(orderId.uuid()));
        assertThat(bindings[10]).isEqualTo(java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));
    }

    @Test
    @DisplayName("退款否决/撤销两条新通知有可读文案；未知模板键不被伪装成已渲染文案")
    void refundNegotiationCopiesExistAndUnknownKeysFallBack() {
        PublicId orderId = PublicId.random();
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "secondhand.refund.rejected", orderId, Map.of("orderNo", "SH-9"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("退款申请被拒绝");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 SH-9 的退款申请被拒绝");

        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "secondhand.unknown.event", PublicId.random(), Map.of("orderNo", "SH-10"), T0));
        Object[] fallback = db.lastBindings();
        String fallbackId = UuidBytes.toString((byte[]) fallback[0]);
        assertThat(new String(cipher.decrypt((byte[]) fallback[5], JooqCommerceNotifier.aad(fallbackId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("secondhand.unknown.event");
        assertThat(new String(cipher.decrypt((byte[]) fallback[6], JooqCommerceNotifier.aad(fallbackId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("{\"orderNo\":\"SH-10\"}");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("面交建议撤回与过期通知具有可读文案")
    void meetingNegotiationLifecycleCopiesExist() {
        PublicId orderId = PublicId.random();
        for (String templateKey : java.util.List.of("secondhand.meeting.withdrawn", "secondhand.meeting.expired")) {
            notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(), templateKey, orderId,
                    Map.of("orderNo", "SH-11"), T0));
            Object[] bindings = db.lastBindings();
            String notificationId = UuidBytes.toString((byte[]) bindings[0]);
            String title = new String(cipher.decrypt((byte[]) bindings[5],
                    JooqCommerceNotifier.aad(notificationId, "title")), StandardCharsets.UTF_8);
            String body = new String(cipher.decrypt((byte[]) bindings[6],
                    JooqCommerceNotifier.aad(notificationId, "body")), StandardCharsets.UTF_8);

            assertThat(title).doesNotContain(templateKey).isNotBlank();
            assertThat(body).contains("SH-11").contains("当前预约未变");
        }
    }

    @Test
    @DisplayName("跑腿已取货真实模板键 errand.order.picked-up 使用已取货文案")
    void errandPickedUpTemplateUsesReadableCopy() {
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "errand.order.picked-up", PublicId.random(), Map.of("orderNo", "ER-9"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("骑手已取货");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 ER-9 骑手已取货");
    }

    @Test
    @DisplayName("跑腿管理员取消通知使用说明性文案")
    void errandAdminCancellationTemplateUsesReadableCopy() {
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "errand.order.admin-cancelled", PublicId.random(), Map.of("orderNo", "ER-15"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("跑腿订单已由平台取消");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 ER-15 已由平台取消，请查看订单详情了解后续处理");
    }

    @Test
    @DisplayName("跑腿退款拒绝回执真实模板键说明仍在处理中而非退款终态")
    void errandRefundRejectedTemplateUsesPendingCopy() {
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "errand.refund.failed", PublicId.random(), Map.of("orderNo", "ER-14"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("退款仍在处理中");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 ER-14 的退款暂未完成，平台将继续重试或人工处理");
    }

    @Test
    @DisplayName("跑腿结算失败真实模板键 errand.settlement.failed 使用可读重试文案")
    void errandSettlementFailedTemplateUsesReadableCopy() {
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "errand.settlement.failed", PublicId.random(), Map.of("orderNo", "ER-10"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("跑腿结算失败");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 ER-10 的结算失败，平台将自动重试");
    }

    @Test
    @DisplayName("跑腿催单真实模板键 errand.order.urged 向骑手说明催单次数")
    void errandUrgedTemplateUsesReadableCopy() {
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "errand.order.urged", PublicId.random(), Map.of("urgeCount", "3"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("用户正在等待你的跑腿服务");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("发单人已催单（第 3 次），请尽快更新履约进度");
    }

    @Test
    @DisplayName("跑腿售后争议模板键使用独立可读文案")
    void errandPostSaleDisputeTemplateUsesReadableCopy() {
        notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(),
                "errand.dispute.post-sale.opened", PublicId.random(), Map.of("orderNo", "ER-11"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("跑腿订单进入售后争议");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("订单 ER-11 已发起售后争议，请配合处理");
    }

    @Test
    @DisplayName("跑腿普通/售后裁决模板均有可读结果通知文案")
    void errandDisputeRulingTemplatesUseReadableCopy() {
        Map<String, String[]> expected = Map.of(
                "errand.dispute.resolved", new String[]{"跑腿争议已有裁决", "订单 ER-12 的争议已处理，请查看订单详情"},
                "errand.dispute.postsale.resolved",
                new String[]{"跑腿售后争议已有裁决", "订单 ER-13 的售后争议已处理，请查看订单详情"});
        expected.forEach((templateKey, copy) -> {
            notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(), templateKey,
                    PublicId.random(), Map.of("orderNo", templateKey.endsWith("postsale.resolved")
                            ? "ER-13" : "ER-12"), T0));
            Object[] bindings = db.lastBindings();
            String noticeId = UuidBytes.toString((byte[]) bindings[0]);
            assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                    StandardCharsets.UTF_8)).isEqualTo(copy[0]);
            assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                    StandardCharsets.UTF_8)).isEqualTo(copy[1]);
        });
    }

    @Test
    @DisplayName("骑手交接要约、确认、撤回均使用独立可读文案且不暴露内部区分符")
    void errandHandoffTemplatesUseReadableCopy() {
        Map<String, String[]> expected = Map.of(
                "errand.handoff.offered", new String[]{"有骑手邀请你承接订单", "订单 ER-16 有新的骑手交接邀请，请及时确认"},
                "errand.handoff.confirmed", new String[]{"骑手交接已完成", "订单 ER-16 已由新的骑手继续履约"},
                "errand.handoff.withdrawn", new String[]{"骑手交接邀请已撤回", "订单 ER-16 的交接邀请已由发起骑手撤回"});
        expected.forEach((templateKey, copy) -> {
            notifier.notify(new NotificationPort.Notice(1001L, PublicId.random(), templateKey,
                    PublicId.random(), Map.of("orderNo", "ER-16", "_dedupeDiscriminator", "handoff-secret"), T0));
            Object[] bindings = db.lastBindings();
            String noticeId = UuidBytes.toString((byte[]) bindings[0]);
            String title = new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                    StandardCharsets.UTF_8);
            String body = new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                    StandardCharsets.UTF_8);
            assertThat(title).isEqualTo(copy[0]).doesNotContain("handoff-secret");
            assertThat(body).isEqualTo(copy[1]).doesNotContain("handoff-secret");
        });
    }

    @Test
    @DisplayName("唯一键冲突 = 重复通知被抑制（尽力而为旁路的重放语义）；其余失败照抛")
    void duplicatesAreSuppressedButRealFailuresRethrown() {
        db.enqueueDuplicateKey("uk_notification_dedupe");
        notifier.notify(notice());
        assertThat(db.statementCount()).isEqualTo(1);

        db.enqueueFailure(new IllegalStateException("notification table missing"));
        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> notifier.notify(notice()));
    }

    @Test
    @DisplayName("撞的不是去重键就不许收敛：PRIMARY 冲突（通知 id 被复用）必须上抛")
    void duplicateOnAnotherIndexIsRethrown() {
        // 旧实现把任何 1062 都当成"这一单这个模板已通知过"静默吞掉。
        // 那一格吞掉的正是"通知根本没写进去"——看板与读者只会表现出少一条通知，查不出来源。
        db.enqueueDuplicateKey("notification.PRIMARY");

        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> notifier.notify(notice()))
                .withMessageContaining("PRIMARY");
    }

    @Test
    @DisplayName("模板键超过 kind 列宽在写库前拒绝")
    void oversizedTemplateKeyIsRejected() {
        assertRejected(ErrorCode.VALIDATION_FAILED, "列宽", () -> notifier.notify(new NotificationPort.Notice(
                1001L, PublicId.random(), "x".repeat(33), PublicId.random(), Map.of(), T0)));
    }

    @Test
    @DisplayName("商品维度通知（降价给想要者）：target_type=listing、dedupe 带 listing 维度、文案用 title/priceLabel")
    void listingScopedNoticeWritesListingTarget() {
        PublicId listingId = PublicId.random();
        notifier.notify(NotificationPort.Notice.listing(1001L, PublicId.random(),
                "secondhand.want.price_dropped", listingId,
                Map.of("title", "考研真题", "priceLabel", "¥99.0"), T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        // dedupe key 带维度：订单通知与商品通知即便 relatedId 同值也互不抑制
        assertThat(bindings[3]).isEqualTo("secondhand.want.price_dropped:listing:" + listingId.value());
        assertThat(bindings[8]).isEqualTo("listing");
        assertThat((byte[]) bindings[9]).isEqualTo(UuidBytes.toBytes(listingId.uuid()));
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("你想要的商品降价了");
        assertThat(new String(cipher.decrypt((byte[]) bindings[6], JooqCommerceNotifier.aad(noticeId, "body")),
                StandardCharsets.UTF_8)).isEqualTo("《考研真题》现在售价 ¥99.0，快来看看");
    }

    @Test
    @DisplayName("历史匿名留言通知落到私有管理目标并使用稳定的 32 位十六进制幂等键")
    void legacyCommentNoticeWritesPrivateManagementTarget() {
        PublicId commentId = PublicId.random();
        notifier.notify(NotificationPort.Notice.legacyComment(1001L, PublicId.random(), commentId, T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(bindings[3]).isEqualTo("secondhand.legacy.comment:legacy_comment:"
                + java.util.HexFormat.of().withUpperCase().formatHex(UuidBytes.toBytes(commentId.uuid()))
                + ":reminder:1");
        assertThat(bindings[4]).isEqualTo("secondhand.legacy.comment");
        assertThat(bindings[8]).isEqualTo("legacy_comment");
        assertThat((byte[]) bindings[9]).isEqualTo(UuidBytes.toBytes(commentId.uuid()));
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("历史匿名留言待处理");
    }

    @Test
    @DisplayName("历史匿名商品通知使用稳定去重键并指向商品管理入口")
    void legacyListingNoticeWritesPrivateManagementTarget() {
        PublicId listingId = PublicId.random();
        notifier.notify(NotificationPort.Notice.legacyListing(1001L, PublicId.random(), listingId, T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(bindings[3]).isEqualTo("secondhand.legacy.listing:legacy_listing:"
                + java.util.HexFormat.of().withUpperCase().formatHex(UuidBytes.toBytes(listingId.uuid()))
                + ":reminder:1");
        assertThat(bindings[4]).isEqualTo("secondhand.legacy.listing");
        assertThat(bindings[8]).isEqualTo("legacy_listing");
        assertThat((byte[]) bindings[9]).isEqualTo(UuidBytes.toBytes(listingId.uuid()));
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("历史匿名商品待处理");
    }

    @Test
    @DisplayName("论坛历史匿名评论通知使用稳定去重键并指向本人私有处置页")
    void legacyForumCommentNoticeWritesPrivateManagementTarget() {
        PublicId commentId = PublicId.random();
        notifier.notify(NotificationPort.Notice.legacyForumComment(1001L, PublicId.random(), commentId, T0));

        Object[] bindings = db.lastBindings();
        String noticeId = UuidBytes.toString((byte[]) bindings[0]);
        assertThat(bindings[3]).isEqualTo("forum.legacy.comment:legacy_forum_comment:"
                + java.util.HexFormat.of().withUpperCase().formatHex(UuidBytes.toBytes(commentId.uuid()))
                + ":reminder:1");
        assertThat(bindings[4]).isEqualTo("forum.legacy.comment");
        assertThat(bindings[8]).isEqualTo("legacy_forum_comment");
        assertThat((byte[]) bindings[9]).isEqualTo(UuidBytes.toBytes(commentId.uuid()));
        assertThat(new String(cipher.decrypt((byte[]) bindings[5], JooqCommerceNotifier.aad(noticeId, "title")),
                StandardCharsets.UTF_8)).isEqualTo("历史匿名评论待处理");
    }

    private NotificationPort.Notice notice() {
        return new NotificationPort.Notice(1001L, PublicId.random(), "secondhand.order.paid",
                PublicId.random(), Map.of("orderNo", "SH-1"), T0);
    }
}
