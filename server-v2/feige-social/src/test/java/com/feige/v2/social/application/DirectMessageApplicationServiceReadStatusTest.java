package com.feige.v2.social.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Set;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.DirectMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DirectMessageApplicationServiceReadStatusTest {

    private static final long TENANT = 71L;
    private static final Instant CREATED_AT = Instant.parse("2026-10-01T08:00:00Z");
    private static final Instant READ_AT = Instant.parse("2026-10-01T08:01:00Z");

    @Test
    @DisplayName("readStatus 只返回契约允许的 UNREAD/READ：收件人未读、已读、发送者和撤回消息")
    void readStatusUsesContractValuesForEveryMessageState() {
        PublicId sender = PublicId.random();
        PublicId recipient = PublicId.random();
        ViewerAccess recipientView = viewer(recipient);
        ViewerAccess senderView = viewer(sender);

        DirectMessage sent = message(sender, recipient);
        DirectMessage read = message(sender, recipient).markRead(READ_AT);
        DirectMessage revoked = message(sender, recipient).revoke(sender, READ_AT,
                java.time.Duration.ofMinutes(2));

        assertThat(DirectMessageApplicationService.readStatus(recipientView, sent)).isEqualTo("UNREAD");
        assertThat(DirectMessageApplicationService.readStatus(recipientView, read)).isEqualTo("READ");
        assertThat(DirectMessageApplicationService.readStatus(senderView, sent)).isEqualTo("UNREAD");
        assertThat(DirectMessageApplicationService.readStatus(senderView, read)).isEqualTo("READ");
        assertThat(DirectMessageApplicationService.readStatus(recipientView, revoked)).isEqualTo("UNREAD");
        assertThat(DirectMessageApplicationService.readStatus(senderView, revoked)).isEqualTo("UNREAD");
    }

    @Test
    @DisplayName("便捷 MessageView 构造器也不生成契约之外的 REVOKED 状态")
    void convenienceMessageViewUsesReadStatusEnum() {
        DirectMessageApplicationService.MessageView view = new DirectMessageApplicationService.MessageView(
                PublicId.random(), PublicId.random(), PublicId.random(), PublicId.random(),
                "[消息已撤回]", true, CREATED_AT, READ_AT, null, null, false);

        assertThat(view.readStatus()).isIn("UNREAD", "READ");
        assertThat(view.readStatus()).isEqualTo("UNREAD");
    }

    @Test
    @DisplayName("已读（READ）消息在撤回窗口内仍可撤回（B2 / D4）——收件人进会话即置读，撤回不能因此失效")
    void readMessageWithinWindowIsRevocable() {
        PublicId sender = PublicId.random();
        PublicId recipient = PublicId.random();

        DirectMessage revoked = message(sender, recipient).markRead(READ_AT)
                .revoke(sender, READ_AT, java.time.Duration.ofMinutes(2));

        assertThat(revoked.status()).isEqualTo(com.feige.v2.social.domain.DirectMessageStatus.REVOKED);
        assertThat(revoked.renderedBody()).isEqualTo("[消息已撤回]");
        assertThat(revoked.lockVersion()).isEqualTo(3L); // send(1) → markRead(2) → revoke(3)
    }

    @Test
    @DisplayName("重复撤回 409（D4 收口后唯一被挡的状态）")
    void revokeTwiceConflicts() {
        PublicId sender = PublicId.random();
        DirectMessage message = message(sender, PublicId.random());
        message.revoke(sender, READ_AT, java.time.Duration.ofMinutes(2));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> message.revoke(sender, READ_AT.plusSeconds(1), java.time.Duration.ofMinutes(2)))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .hasMessageContaining("已撤回");
    }

    private static DirectMessage message(PublicId sender, PublicId recipient) {
        return DirectMessage.send(PublicId.random(), PublicId.random(), sender, recipient, TENANT, null,
                "hello", "read-status-test-" + PublicId.random().value(), CREATED_AT);
    }

    private static ViewerAccess viewer(PublicId actorId) {
        return new ViewerAccess(actorId, ActorRole.STUDENT, TENANT, VerificationStatus.VERIFIED,
                TENANT, 1L, Set.of());
    }
}
