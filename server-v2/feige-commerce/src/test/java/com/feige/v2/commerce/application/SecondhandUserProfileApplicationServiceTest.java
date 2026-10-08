package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository;
import com.feige.v2.commerce.port.SecondhandUserDirectoryPort;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SecondhandUserProfileApplicationServiceTest {

    private static final long SCHOOL = 731L;
    private final SecondhandUserDirectoryPort directory = mock(SecondhandUserDirectoryPort.class);
    private final SecondhandProfileAccessAuditRepository audit = mock(SecondhandProfileAccessAuditRepository.class);
    private final SecondhandListingRepository listings = mock(SecondhandListingRepository.class);
    private final SecondhandOrderRepository orders = mock(SecondhandOrderRepository.class);
    private final SecondhandCreditRepository credits = mock(SecondhandCreditRepository.class);
    private final StudentVerificationSnapshotPort verifications = mock(StudentVerificationSnapshotPort.class);
    private final TimeProvider time = TimeProvider.mutable(Instant.parse("2026-09-30T10:00:00Z"));
    private final ActiveTenant admin = new ActiveTenant(PublicId.random(), SCHOOL, SCHOOL,
            ActorRole.SCHOOL_ADMIN, 1, java.util.Set.of());
    private SecondhandUserProfileApplicationService service;

    @BeforeEach
    void setUp() {
        service = new SecondhandUserProfileApplicationService(listings, orders, credits, audit,
                verifications, time, V2Metrics.noop(), directory);
    }

    @Test
    @DisplayName("手机号查询按可信学校精确查找，命中后先写访问审计")
    void exactPhoneLookupUsesTrustedTenantAndAuditsSubject() {
        PublicId subject = PublicId.random();
        when(directory.findByExactPhone(SCHOOL, "13800138000"))
                .thenReturn(List.of(new SecondhandUserDirectoryPort.Identity(subject, "小明")));

        var result = service.findByExactPhone(admin, "13800138000", "投诉核查");

        assertThat(result.userId()).isEqualTo(subject);
        assertThat(result.displayName()).isEqualTo("小明");
        verify(directory).findByExactPhone(SCHOOL, "13800138000");
        verify(audit).insert(org.mockito.ArgumentMatchers.argThat(record ->
                record.tenantId() == SCHOOL && record.subjectId().equals(subject)
                        && record.viewerId().equals(admin.actorId()) && record.reason().equals("投诉核查")));
    }

    @Test
    @DisplayName("同一精确手机号有多个候选时明确冲突，不能任选一个用户")
    void ambiguousExactPhoneLookupConflicts() {
        when(directory.findByExactPhone(SCHOOL, "13800138000")).thenReturn(List.of(
                new SecondhandUserDirectoryPort.Identity(PublicId.random(), "甲"),
                new SecondhandUserDirectoryPort.Identity(PublicId.random(), "乙")));

        assertThatThrownBy(() -> service.findByExactPhone(admin, "13800138000", "投诉核查"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        verify(audit, never()).insert(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("非管理员及无效号码/理由在访问目录与写审计前被拒绝")
    void lookupRejectsUnauthorizedOrInvalidInputBeforePorts() {
        ActiveTenant student = new ActiveTenant(PublicId.random(), SCHOOL, SCHOOL,
                ActorRole.STUDENT, 1, java.util.Set.of());

        assertThatThrownBy(() -> service.findByExactPhone(student, "13800138000", "投诉核查"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThatThrownBy(() -> service.findByExactPhone(admin, "138 0013 8000", "投诉核查"))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.findByExactPhone(admin, "13800138000", "  "))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        verify(directory, never()).findByExactPhone(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString());
        verify(audit, never()).insert(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("full profile resolves real admin-only account identity inside the trusted tenant")
    void profileIncludesTenantScopedRealIdentityAndAllListings() {
        PublicId subject = PublicId.random();
        when(directory.findByUserId(SCHOOL, subject)).thenReturn(java.util.Optional.of(
                new SecondhandUserDirectoryPort.Identity(subject, "Li Student", "13800138000")));
        when(verifications.snapshot(subject, SCHOOL)).thenReturn(new StudentVerificationSnapshotPort.Snapshot(
                com.feige.v2.contracts.access.VerificationStatus.VERIFIED, SCHOOL, true));
        when(listings.listingStatsFor(SCHOOL, subject)).thenReturn(
                new SecondhandListingRepository.ListingStats(0, 0, 0, 0, 0));
        when(listings.findPageBySeller(SCHOOL, subject, null, 5)).thenReturn(CursorPage.empty());
        when(orders.orderStatsFor(SCHOOL, subject)).thenReturn(new SecondhandOrderRepository.OrderStats(0, 0, 0, 0));
        when(credits.find(SCHOOL, subject)).thenReturn(java.util.Optional.empty());
        when(credits.countEvents(SCHOOL, subject)).thenReturn(0L);

        var profile = service.profile(admin, subject, "complaint audit");

        assertThat(profile.identity().phone()).isEqualTo("13800138000");
        assertThat(profile.identity().displayName()).isEqualTo("Li Student");
        verify(directory).findByUserId(SCHOOL, subject);
    }

}
