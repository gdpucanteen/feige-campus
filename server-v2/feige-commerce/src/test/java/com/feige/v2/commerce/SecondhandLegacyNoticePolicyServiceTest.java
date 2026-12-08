package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandLegacyNoticePolicyService;
import com.feige.v2.commerce.domain.policy.SecondhandLegacyNoticePolicy;
import com.feige.v2.commerce.port.SecondhandLegacyNoticePolicyRepository;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

class SecondhandLegacyNoticePolicyServiceTest {

    @Test
    void savesTwoIndependentPerSchoolNotificationAndDisposalOptions() {
        var repository = mock(SecondhandLegacyNoticePolicyRepository.class);
        var service = new SecondhandLegacyNoticePolicyService(repository);
        when(repository.find(101L)).thenReturn(Optional.empty());
        var softDelete = new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                SecondhandLegacyNoticePolicy.OverdueAction.SOFT_DELETE);
        var operator = PublicId.random();
        var now = Instant.parse("2026-12-04T00:00:00Z");
        when(repository.saveVersioned(101L, softDelete, operator, now, 0)).thenReturn(true);
        assertThat(service.save(101L, softDelete, operator, now, 0))
                .isEqualTo(new SecondhandLegacyNoticePolicyService.Versioned(softDelete, 1, true));
    }

    @Test
    void rejectsReducingResponseWindowSoExistingAuthorsKeepTheirPromisedTime() {
        var repository = mock(SecondhandLegacyNoticePolicyRepository.class);
        when(repository.find(101L)).thenReturn(Optional.of(new SecondhandLegacyNoticePolicyRepository.Snapshot(
                new SecondhandLegacyNoticePolicy(true, 168, 3, 30,
                        SecondhandLegacyNoticePolicy.OverdueAction.KEEP_PRIVATE), 4)));
        var service = new SecondhandLegacyNoticePolicyService(repository);

        assertThatThrownBy(() -> service.save(101L,
                new SecondhandLegacyNoticePolicy(true, 168, 3, 14,
                        SecondhandLegacyNoticePolicy.OverdueAction.KEEP_PRIVATE),
                PublicId.random(), Instant.parse("2026-12-01T00:00:00Z"), 4))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("不能缩短");

        verify(repository, never()).saveVersioned(anyLong(), any(), any(), any(), eq(4L));
    }
}
