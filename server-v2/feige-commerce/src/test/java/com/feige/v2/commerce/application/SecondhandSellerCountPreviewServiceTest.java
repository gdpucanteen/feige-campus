package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.commerce.port.SecondhandSellerSummaryRepository;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SecondhandSellerCountPreviewServiceTest {
    private final SecondhandGlobalSettingRepository settings = mock(SecondhandGlobalSettingRepository.class);
    private final SecondhandSellerSummaryRepository summaries = mock(SecondhandSellerSummaryRepository.class);

    @Test
    void previewsCurrentSchoolPolicyWithoutWritingSettings() {
        var current = SecondhandGlobalSettings.defaults();
        var proposed = new SecondhandGlobalSettings.SellerCountPolicy(true, false, false);
        when(settings.find(101L)).thenReturn(Optional.of(new SecondhandGlobalSettingRepository.Saved(
                4, current, PublicId.random(), Instant.EPOCH)));
        when(summaries.previewSoldCount(101L, current.operational().sellerCountPolicy(), proposed))
                .thenReturn(new SecondhandSellerSummaryRepository.SoldCountPreview(3, 2, 3));

        var preview = new SecondhandSellerCountPreviewService(settings, summaries).preview(101L, 4, proposed);

        assertThat(preview.version()).isEqualTo(4);
        assertThat(preview.counts().affectedOrders()).isEqualTo(3);
        verify(summaries).previewSoldCount(101L, current.operational().sellerCountPolicy(), proposed);
    }

    @Test
    void rejectsStaleVersionBeforeQueryingOrders() {
        when(settings.find(101L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> new SecondhandSellerCountPreviewService(settings, summaries).preview(
                101L, 2, SecondhandGlobalSettings.SellerCountPolicy.defaults()))
                .hasMessageContaining("版本");
        org.mockito.Mockito.verifyNoInteractions(summaries);
    }
}
