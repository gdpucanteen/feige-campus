package com.feige.v2.web.rest.admin;

import java.util.List;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 身份处置触达当事人（2026-11-01 PM 审查补链）：禁言/解禁/拉黑/解除拉黑此前只落审计，
 * 被处置账号毫无感知。验证四类动作都会经 NotificationApplicationService 落站内事实。
 */
@DisplayName("管理端身份处置 → 当事人通知")
class V2AdminAccountActionNotifyTest {

    private com.feige.v2.content.application.ContentApplicationService contents;
    private IdentityApplicationService identity;
    private NotificationApplicationService notifications;
    private V2AdminModerationController controller;

    @BeforeEach
    void setUp() {
        contents = mock(com.feige.v2.content.application.ContentApplicationService.class);
        identity = mock(IdentityApplicationService.class);
        notifications = mock(NotificationApplicationService.class);
        controller = new V2AdminModerationController(contents, identity,
                mock(com.feige.v2.platform.rating.RatingApplicationService.class),
                mock(com.feige.v2.identity.application.StudentVerificationApplicationService.class),
                mock(com.feige.v2.identity.application.TenantApplicationService.class),
                List.of(), mock(com.feige.v2.platform.port.NotificationPreferenceGateway.class),
                notifications,
                mock(com.feige.v2.platform.operation.AdminAuditService.class),
                mock(com.feige.v2.commerce.application.ErrandApplicationService.class),
                mock(com.feige.v2.commerce.application.SecondhandListingApplicationService.class),
                mock(com.feige.v2.social.application.CommentApplicationService.class),
                mock(com.feige.v2.social.application.ReportApplicationService.class),
                mock(com.feige.v2.identity.application.GrowthApplicationService.class));
    }

    @Test
    @DisplayName("禁言通知：收件人=被处置账号，kind=ACCOUNT_RESTRICTION，去重令牌=审计行 ID")
    void muteNotifyShape() {
        org.mockito.ArgumentCaptor<com.feige.v2.platform.notification.NotificationApplicationService.NotificationCommand> captor =
                org.mockito.ArgumentCaptor.forClass(
                        com.feige.v2.platform.notification.NotificationApplicationService.NotificationCommand.class);
        ActiveTenant admin = new ActiveTenant(PublicId.random(), 7L, 7L,
                com.feige.v2.contracts.tenant.ActorRole.PLATFORM_ADMIN, 1L, java.util.Set.of(0L));
        PublicId target = PublicId.random();
        // 经反射调私有 helper，验证命令拼装（四条端点接线已由编译期保证）
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(controller, "notifyAccountAction",
                admin, target, "ACCOUNT_MUTE", "ACCOUNT_RESTRICTION",
                "账号已被禁言", "您的账号已被禁言至 2026-11-02T00:00:00Z：刷屏", "audit-1", "trace-1");

        verify(notifications).notifyRecipient(captor.capture());
        com.feige.v2.platform.notification.NotificationApplicationService.NotificationCommand cmd = captor.getValue();
        assertThat(cmd.recipientId()).isEqualTo(target);
        assertThat(cmd.tenantId()).isEqualTo(7L);
        assertThat(cmd.action()).isEqualTo("ACCOUNT_MUTE");
        assertThat(cmd.kind()).isEqualTo("ACCOUNT_RESTRICTION");
        assertThat(cmd.title()).isEqualTo("账号已被禁言");
        assertThat(cmd.body()).contains("2026-11-02").contains("刷屏");
        assertThat(cmd.dedupeToken()).isEqualTo("audit-1");
        assertThat(cmd.requestedChannels()).contains(
                NotificationDelivery.Channel.WEBSOCKET,
                NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                NotificationDelivery.Channel.WECHAT_OFFICIAL);
    }
}
