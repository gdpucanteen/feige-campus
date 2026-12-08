package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 通知模板覆盖的模板键必须落在真实会发送的键清单里。
 *
 * <p>回归的是"配置静默失效"：以前 templateKey 只校验长度，写错一个字符也能保存，
 * 页面回显正常、发送侧却永远匹配不到 {@code overrideOf}，管理员以为文案已改。
 */
class SecondhandNotificationTemplatesTest {

    @Test
    void acceptsEveryKeyThatTheSenderActuallyUses() {
        for (String key : SecondhandNotificationKeys.ALL) {
            assertThatCode(() -> new SecondhandGlobalSettings.NotificationTemplates(
                    List.of(new SecondhandGlobalSettings.TemplateOverride(key, "标题", "正文")))
                    .validate())
                    .as("已知模板键应被接受: %s", key)
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void rejectsUnknownTemplateKeySoItCannotSilentlyDoNothing() {
        assertThatThrownBy(() -> new SecondhandGlobalSettings.NotificationTemplates(
                List.of(new SecondhandGlobalSettings.TemplateOverride("secondhand.order.paid2", "标题", null)))
                .validate())
                .hasMessageContaining("未知通知模板键");
        assertThatThrownBy(() -> new SecondhandGlobalSettings.NotificationTemplates(
                List.of(new SecondhandGlobalSettings.TemplateOverride("secondhand.order.", "标题", null)))
                .validate())
                .hasMessageContaining("未知通知模板键");
        assertThatThrownBy(() -> new SecondhandGlobalSettings.NotificationTemplates(
                List.of(new SecondhandGlobalSettings.TemplateOverride("errand.order.paid", "标题", null)))
                .validate())
                .as("跑腿模板不属于二手设置，跨域覆盖同样会静默不生效")
                .hasMessageContaining("未知通知模板键");
    }

    @Test
    void keepsDuplicateAndLengthRules() {
        assertThatThrownBy(() -> new SecondhandGlobalSettings.NotificationTemplates(List.of(
                new SecondhandGlobalSettings.TemplateOverride("secondhand.order.paid", "标题", null),
                new SecondhandGlobalSettings.TemplateOverride("secondhand.order.paid", "标题2", null)))
                .validate())
                .hasMessageContaining("模板键不得重复");
        assertThatThrownBy(() -> new SecondhandGlobalSettings.NotificationTemplates(
                List.of(new SecondhandGlobalSettings.TemplateOverride("abc", "标题", null)))
                .validate())
                .hasMessageContaining("模板键长度");
    }

    @Test
    void catalogCoversAllSecondhandKindsTheNotifierDeclares() {
        assertThat(SecondhandNotificationKeys.ALL)
                .hasSize(35)
                .contains(SecondhandNotificationKeys.SALE_REMINDER, SecondhandNotificationKeys.SALE_TAKEDOWN,
                        SecondhandNotificationKeys.STOCK_RESTORED, SecondhandNotificationKeys.REFUND_FAILED,
                        SecondhandNotificationKeys.MEETING_UNAVAILABLE)
                .allMatch(key -> key.startsWith("secondhand.") || key.startsWith("forum."))
                .doesNotHaveDuplicates();
    }
}
