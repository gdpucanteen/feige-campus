package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.SecondhandSellerDirectoryPort;
import com.feige.v2.commerce.port.SellerFollowRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SellerFollowApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final long OTHER_TENANT = 202L;
    private final SellerFollowRepository follows = mock(SellerFollowRepository.class);
    private final CommerceFakes.SecondhandSellerDirectory sellers = new CommerceFakes.SecondhandSellerDirectory();
    private final PublicId follower = PublicId.random();
    private final PublicId seller = PublicId.random();
    private final ActiveTenant actor = ActiveTenant.of(TENANT, follower);
    private boolean blocked;
    private int blockChecks;
    private SellerFollowApplicationService service;

    @BeforeEach
    void setUp() {
        service = new SellerFollowApplicationService(follows, TimeProvider.fixed(Instant.parse("2026-11-25T00:00:00Z")),
                (tenantId, actorId, targetId) -> {
                    blockChecks++;
                    if (blocked) {
                        throw ErrorCode.USER_BLOCKED.of("双向拉黑拒绝关注");
                    }
                }, sellers);
        when(follows.find(TENANT, follower, seller)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("关注/状态/取关全部使用 tenant+follower+seller，重复取关保持幂等")
    void allSingleRelationOperationsAreTenantScoped() {
        sellers.put(seller, TENANT);
        assertThat(service.follow(actor, seller).followed()).isTrue();
        verify(follows).find(TENANT, follower, seller);
        verify(follows).upsert(TENANT, follower, seller, Instant.parse("2026-11-25T00:00:00Z"));

        when(follows.find(TENANT, follower, seller)).thenReturn(Optional.of(new SellerFollowRepository.Record(
                PublicId.random(), TENANT, follower, seller, Instant.parse("2026-11-25T00:00:00Z"))));
        assertThat(service.status(actor, seller).followed()).isTrue();
        assertThat(service.unfollow(actor, seller).followed()).isFalse();
        assertThat(service.unfollow(actor, seller).followed()).isFalse();
        verify(follows, org.mockito.Mockito.times(2)).remove(TENANT, follower, seller);
    }

    @Test
    @DisplayName("不存在、未登记学校与他校卖家在关注/状态/取关均统一 404，不惊动关系与拉黑端口")
    void sellerMustBelongToCurrentTenant() {
        PublicId missing = PublicId.random();
        PublicId noSchool = PublicId.random();
        PublicId foreign = PublicId.random();
        sellers.put(noSchool, null);
        sellers.put(foreign, OTHER_TENANT);

        for (PublicId target : java.util.List.of(missing, noSchool, foreign)) {
            assertNotFound(() -> service.follow(actor, target));
            assertNotFound(() -> service.status(actor, target));
            assertNotFound(() -> service.unfollow(actor, target));
        }
        assertThat(blockChecks).isZero();
        verifyNoInteractions(follows);
    }

    @Test
    @DisplayName("真实双向拉黑校验拒绝关注且不落关系")
    void blockCheckRunsBeforeFollowWrite() {
        sellers.put(seller, TENANT);
        blocked = true;
        assertThatThrownBy(() -> service.follow(actor, seller))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.USER_BLOCKED));
        assertThat(blockChecks).isEqualTo(1);
        verify(follows, never()).upsert(TENANT, follower, seller, Instant.parse("2026-11-25T00:00:00Z"));
    }

    @Test
    @DisplayName("关注动作被学校策略拒绝时不继续拉黑检查或关系写入")
    void actionDecisionRunsBeforeFollowSideEffects() {
        sellers.put(seller, TENANT);
        service.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                request.action().unverified, 4L));

        assertThatThrownBy(() -> service.follow(actor, seller))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);

        assertThat(blockChecks).isZero();
        verifyNoInteractions(follows);
    }

    @Test
    @DisplayName("不同学校卖家分别关注，关系写入与状态读取始终绑定操作者租户")
    void relationWritesStayWithinActorsTenant() {
        PublicId otherSeller = PublicId.random();
        ActiveTenant otherActor = ActiveTenant.of(OTHER_TENANT, follower);
        sellers.put(seller, TENANT);
        sellers.put(otherSeller, OTHER_TENANT);

        service.follow(actor, seller);
        service.follow(otherActor, otherSeller);

        verify(follows).upsert(TENANT, follower, seller, Instant.parse("2026-11-25T00:00:00Z"));
        verify(follows).upsert(OTHER_TENANT, follower, otherSeller, Instant.parse("2026-11-25T00:00:00Z"));
        verify(follows, never()).upsert(OTHER_TENANT, follower, seller, Instant.parse("2026-11-25T00:00:00Z"));
        assertNotFound(() -> service.status(otherActor, seller));
        verify(follows, never()).find(OTHER_TENANT, follower, seller);
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(V2Exception.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }
}
