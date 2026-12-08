package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import com.feige.v2.commerce.application.SellerFollowApplicationService;
import com.feige.v2.commerce.port.SecondhandSellerDirectoryPort;
import com.feige.v2.commerce.port.SellerFollowRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.application.UserBlockApplicationService;
import com.feige.v2.social.port.SocialActorQueryPort;
import com.feige.v2.social.port.UserBlockRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SellerFollowWiringTest {

    @Test
    @DisplayName("生产 sellerFollowService 注入真实双向拉黑服务，命中拉黑时不写关注关系")
    void productionBeanUsesRealBlockCheck() {
        long tenantId = 7201L;
        PublicId follower = PublicId.random();
        PublicId seller = PublicId.random();
        SellerFollowRepository follows = mock(SellerFollowRepository.class);
        UserBlockRepository blocks = mock(UserBlockRepository.class);
        UserBlockApplicationService userBlocks = new UserBlockApplicationService(blocks,
                mock(SocialActorQueryPort.class), TimeProvider.fixed(Instant.parse("2026-11-25T00:00:00Z")));
        SecondhandSellerDirectoryPort sellers = ignored -> new SecondhandSellerDirectoryPort.HomeSchool(true, tenantId);
        when(blocks.existsDirection(tenantId, seller, follower)).thenReturn(true);

        SellerFollowApplicationService service = new V2CommerceConfiguration().sellerFollowService(
                follows, TimeProvider.fixed(Instant.parse("2026-11-25T00:00:00Z")), userBlocks, sellers,
                request -> new com.feige.v2.contracts.access.ActionDecision(request.action().key,
                        com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                        request.action().unverified, 1L));

        assertThatThrownBy(() -> service.follow(ActiveTenant.of(tenantId, follower), seller))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.USER_BLOCKED));
        verify(blocks).existsDirection(tenantId, follower, seller);
        verify(blocks).existsDirection(tenantId, seller, follower);
        verify(follows, never()).upsert(tenantId, follower, seller, Instant.parse("2026-11-25T00:00:00Z"));
    }
}
