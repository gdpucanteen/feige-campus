package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.RiderApplicationService;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository.EarningsBucket;
import com.feige.v2.commerce.port.ErrandEvidenceMediaPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.RiderDocumentRepository;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

class RiderEarningsTimezoneTest {

    private static final long TENANT_ID = 71L;
    private static final Instant NOW = Instant.parse("2026-12-01T01:00:00Z");
    private static final PublicId RIDER_ID = PublicId.random();

    @Test
    @DisplayName("今日收益桶按本校时区的本地零点开始")
    void todayBucketStartsAtSchoolLocalMidnight() {
        RiderProfileRepository profiles = mock(RiderProfileRepository.class);
        RiderDocumentRepository documents = mock(RiderDocumentRepository.class);
        RiderEligibilityPort eligibility = mock(RiderEligibilityPort.class);
        ErrandOrderRepository orders = mock(ErrandOrderRepository.class);
        when(orders.riderEarningsSince(eq(TENANT_ID), eq(RIDER_ID), any())).thenReturn(EarningsBucket.empty());
        RiderApplicationService service = new RiderApplicationService(profiles, documents, eligibility, orders,
                mock(ErrandEvidenceMediaPort.class), mock(DomainEventPublisher.class),
                mock(OrderNumberGenerator.class), TimeProvider.fixed(NOW), "terms-v1");
        ErrandCampusZoneService campusZones = mock(ErrandCampusZoneService.class);
        when(campusZones.schoolPolicy(TENANT_ID)).thenReturn(new ErrandCampusZoneService.CampusPolicyView(
                true, true, "Asia/Shanghai", 1, NOW, "school timezone"));
        service.setCampusZoneService(campusZones);

        service.myEarnings(ActiveTenant.of(TENANT_ID, RIDER_ID));

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        verify(orders, org.mockito.Mockito.times(4)).riderEarningsSince(eq(TENANT_ID), eq(RIDER_ID), from.capture());
        assertThat(from.getAllValues().get(0)).isEqualTo(Instant.parse("2026-11-30T16:00:00Z"));
    }
}
