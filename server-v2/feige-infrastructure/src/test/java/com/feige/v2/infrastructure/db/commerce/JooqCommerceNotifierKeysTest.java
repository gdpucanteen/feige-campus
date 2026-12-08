package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * 文案表与领域清单对账：管理端只允许覆盖 {@link SecondhandNotificationKeys} 里的键，
 * 而发送侧真正认的键在这里。两边一旦不同步，管理端保存的覆盖就会静默失效。
 */
class JooqCommerceNotifierKeysTest {

    @Test
    void notifierDeclaresEveryErrandTemplateActuallySentByCommerce() {
        assertThat(JooqCommerceNotifier.copyKeys())
                .as("跑腿服务发送键必须有可读文案，不能把模板键或参数 JSON 展示给用户")
                .containsAll(List.of(
                        "errand.order.paid",
                        "errand.order.urged",
                        "errand.order.picked-up",
                        "errand.order.delivered",
                        "errand.order.released",
                        "errand.order.expired",
                        "errand.order.admin-cancelled",
                        "errand.rider.defaulted",
                        "errand.refund.final",
                        "errand.refund.failed",
                        "errand.settlement.done",
                        "errand.settlement.failed",
                        "errand.dispute.opened",
                        "errand.dispute.post-sale.opened",
                        "errand.dispute.resolved",
                        "errand.dispute.postsale.resolved",
                        "errand.auto-completed",
                        "errand.auto-completion.blocked",
                        "errand.source-invalidated",
                        "errand.source-refunded-pending",
                        "errand.handoff.offered",
                        "errand.handoff.confirmed",
                        "errand.handoff.withdrawn"));
    }

    @Test
    void notifierDeclaresEverySecondhandKeyThatAdminMayOverride() {
        assertThat(JooqCommerceNotifier.copyKeys())
                .as("发送侧缺少管理端允许覆盖的键，配置会保存成功但永远不生效")
                .containsAll(SecondhandNotificationKeys.ALL);
    }

    @Test
    void adminCatalogDoesNotMissAnySecondhandKeyTheNotifierSends() {
        Set<String> sentSecondhandKeys = JooqCommerceNotifier.copyKeys().stream()
                .filter(key -> key.startsWith("secondhand."))
                .collect(Collectors.toSet());
        assertThat(SecondhandNotificationKeys.ALL)
                .as("发送侧新增了二手模板而管理端清单没跟上，管理员将无法覆盖它")
                .containsAll(sentSecondhandKeys);
    }
}
