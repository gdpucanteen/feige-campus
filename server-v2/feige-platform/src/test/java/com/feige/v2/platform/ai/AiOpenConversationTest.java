package com.feige.v2.platform.ai;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V24: openConversation / usagesOfAccount 用例（AI 契约两条路由转真的事实层）。
 */
class AiOpenConversationTest {

    private AiApplicationService service;
    private V2PlatformTestFakes.FakeAiStore store;
    private ActiveTenant tenant;

    @BeforeEach
    void setUp() {
        store = new V2PlatformTestFakes.FakeAiStore();
        service = new AiApplicationService(store,
                org.mockito.Mockito.mock(AiGatewayPort.class),
                org.mockito.Mockito.mock(com.feige.v2.platform.port.SettlementGateway.class),
                org.mockito.Mockito.mock(com.feige.v2.platform.search.SearchApplicationService.class),
                org.mockito.Mockito.mock(com.feige.v2.platform.port.ContentAccessGateway.class),
                org.mockito.Mockito.mock(com.feige.v2.platform.port.DomainEventPublisher.class),
                TimeProviderHolder.fixed(), AiChargePolicy.defaults());
        var actor = PublicId.random();
        tenant = new ActiveTenant(actor, 7301L, 7301L,
                com.feige.v2.contracts.tenant.ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
    }

    @Test
    @DisplayName("openConversation 落库 scene 并返回 ACTIVE 会话")
    void openPersistsScene() {
        var conversation = service.openConversation(tenant,
                new AiApplicationService.OpenConversationCommand("RAG_QA", "课程问答", true));
        assertThat(conversation.scene()).isEqualTo("RAG_QA");
        assertThat(conversation.state()).isEqualTo(AiConversation.ACTIVE);
        assertThat(conversation.title()).isEqualTo("课程问答");
        assertThat(store.conversation(conversation.id())).isPresent();
    }

    @Test
    @DisplayName("未知场景拒绝")
    void rejectsUnknownScene() {
        assertThatThrownBy(() -> service.openConversation(tenant,
                new AiApplicationService.OpenConversationCommand("TRANSLATE", null, true)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("未知的会话场景");
    }

    @Test
    @DisplayName("标题超 80 字符拒绝")
    void rejectsOverlongTitle() {
        assertThatThrownBy(() -> service.openConversation(tenant,
                new AiApplicationService.OpenConversationCommand("SUMMARY", "x".repeat(81), true)))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("标题长度");
    }

    @Test
    @DisplayName("usagesOfAccount 只返回本账号的用量（租户/账号隔离）")
    void usageListIsAccountScoped() {
        var mine = AiUsageRecord.charged(PublicId.random(), 7301L, tenant.actorId(),
                "test-provider", "test-model", com.feige.v2.kernel.money.Money.ofMinor(500, "CNY"),
                PublicId.random(), "evt-1", Instant.now());
        store.insertUsage(mine);
        // 他人（同租户不同账号）的用量不得出现在我的列表
        store.insertUsage(AiUsageRecord.charged(PublicId.random(), 7301L, PublicId.random(),
                "test-provider", "test-model", com.feige.v2.kernel.money.Money.ofMinor(900, "CNY"),
                PublicId.random(), "evt-2", Instant.now()));

        var page = service.usagesOfAccount(tenant, tenant.actorId(), null, null, null, 20);
        assertThat(page.hasMore()).isFalse();
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).id()).isEqualTo(mine.id());
    }

    @Test
    @DisplayName("limit 越界拒绝")
    void rejectsOutOfRangeLimit() {
        assertThatThrownBy(() -> service.usagesOfAccount(tenant, tenant.actorId(), null, null, null, 0))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> service.usagesOfAccount(tenant, tenant.actorId(), null, null, null, 101))
                .isInstanceOf(V2Exception.class);
    }

    /** 测试台：固定时钟（AiChargePolicy.defaults 需要非空 TimeProvider）。 */
    private static final class TimeProviderHolder {
        private static com.feige.v2.kernel.time.TimeProvider fixed() {
            return () -> Instant.parse("2026-09-20T08:00:00Z");
        }
    }
}
