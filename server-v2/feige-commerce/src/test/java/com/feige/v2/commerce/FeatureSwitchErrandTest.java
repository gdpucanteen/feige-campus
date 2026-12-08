package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.ZoneId;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandCampusZoneService;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.application.ErrandEvidenceService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.application.ErrandReceiptCodeService;
import com.feige.v2.commerce.application.ErrandApplicationService.PlaceErrandOrder;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyAudit;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyRow;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 跑腿发布/接单总开关（forum_setting {@code errand.publishEnabled} / {@code errand.acceptEnabled}）
 * 真实生效核验：改配置 → placeOrder/accept 在落单/状态迁移之前如实拒绝。闸是命令方法第一行，
 * 关闭态任何调用（即便入参为空）都先抛 CONFLICT，证明没有"占单不处理"。
 */
@DisplayName("errand 发布/接单开关真实控制跑腿入口")
class FeatureSwitchErrandTest {

    private static final long TENANT = 101L;
    private static final PublicId CAMPUS = PublicId.parse("018f0000-0000-7000-8000-0000000000a1");
    private static final ErrandFulfillmentPolicy ORDER_POLICY = new ErrandFulfillmentPolicy(1,
            ErrandEvidencePolicy.disabled(), ErrandEvidencePolicy.disabled(), 30, 48, 5, 180, 7, false,
            120, 120, 240, 300, 100);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(java.time.Instant.parse("2026-10-28T10:00:00Z"));
    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.Settlements settlements = new CommerceFakes.Settlements();
    private final CommerceFakes.Payments payments = new CommerceFakes.Payments();
    private final CommerceFakes.Riders riders = new CommerceFakes.Riders(3, 5_000);
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Events events = new CommerceFakes.Events();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.EvidenceMedia media = new CommerceFakes.EvidenceMedia();
    private final CommerceFakes.ErrandEvidence evidence = new CommerceFakes.ErrandEvidence();
    private final CommerceFakes.ErrandLocations locations = new CommerceFakes.ErrandLocations();
    private final CommerceFakes.ErrandReceiptCodes receiptCodeStore = new CommerceFakes.ErrandReceiptCodes();
    private final CommerceFakes.ReceiptCodes codec = new CommerceFakes.ReceiptCodes("4321");
    private final CommerceFakes.ErrandDisputes disputes = new CommerceFakes.ErrandDisputes();
    private final CommerceFakes.ErrandPhoneWindows phoneWindows = new CommerceFakes.ErrandPhoneWindows();
    private final CommerceFakes.DisplayCipher displayCipher = new CommerceFakes.DisplayCipher();
    private final PublicId systemOperator = PublicId.random();

    private final CommercePolicy policy = new CommercePolicy(Duration.ofMinutes(15), Duration.ofMinutes(30),
            Duration.ofDays(3), Duration.ofHours(2), Duration.ofDays(1), Duration.ofDays(2),
            Duration.ofMinutes(15), Duration.ofMinutes(15), 200, 300, 100,
            Duration.ofHours(6), Duration.ofMinutes(10), systemOperator);

    private final ErrandEvidenceService evidenceService = new ErrandEvidenceService(orders, evidence, media,
            idempotency, identifiers, time, UnitOfWork.passthrough());
    private final ErrandLocationService locationService = new ErrandLocationService(orders, locations,
            idempotency, time, UnitOfWork.passthrough(), ErrandLocationService.LocationThresholds.defaults());
    private final ErrandReceiptCodeService receiptCodeService = new ErrandReceiptCodeService(orders,
            receiptCodeStore, codec, idempotency, time, UnitOfWork.passthrough(), displayCipher);

    private final ErrandApplicationService service = new ErrandApplicationService(orders, settlements, payments,
            riders, notifications, idempotency, events, audit, identifiers, time, policy,
            UnitOfWork.passthrough(), evidenceService, locationService, receiptCodeService, disputes,
            phoneWindows, new CommerceFakes.RiderProfiles(), new CommerceFakes.SecondhandOrders());

    @Test
    @DisplayName("发布 0=拒绝；接单 0=拒绝（闸在落单/状态迁移之前）")
    void publishAndAcceptToggle() {
        // 关闭发布 → placeOrder 第一行闸抛 CONFLICT（不触生命周期、不占单）
        service.setFeatureFlags(() -> false, () -> true);
        assertThatThrownBy(() -> service.placeOrder(null, null, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        // 关闭接单 → accept 第一行闸抛 CONFLICT
        service.setFeatureFlags(() -> true, () -> false);
        assertThatThrownBy(() -> service.accept(null, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("关闭发布后仍能用原幂等键取回已创建的订单")
    void completedPlacementCanBeRecoveredAfterPublishingIsPaused() {
        ActiveTenant actor = ActiveTenant.of(TENANT, PublicId.random());
        PlaceErrandOrder command = new PlaceErrandOrder(TENANT, CAMPUS, 1, 800,
                time.now().minus(Duration.ofHours(1)), time.now().plus(Duration.ofHours(6)),
                "一号宿舍楼", "图书馆", "CATERING", null, null, Money.ofCnyMinor(500),
                ORDER_POLICY, "retry-after-pause");
        IdempotencyKey key = IdempotencyKey.of("retry-after-pause");

        service.setFeatureFlags(() -> true, () -> true);
        var created = service.placeOrder(command, actor, key);
        service.setFeatureFlags(() -> false, () -> true);

        var replayed = service.placeOrder(command, actor, key);

        assertThat(replayed.orderId()).isEqualTo(created.orderId());
    }

    @Test
    @DisplayName("本校暂停新发单/新接单只影响当前租户的命令入口")
    void schoolPauseRejectsNewCommands() {
        ErrandCampusPolicyRepository pausedPolicy = new ErrandCampusPolicyRepository() {
            @Override
            public Optional<PolicyRow> find(long tenantId) {
                if (tenantId != TENANT) return Optional.empty();
                return Optional.of(new PolicyRow(TENANT, false, false, ZoneId.of("UTC"), 1,
                        systemOperator, time.now(), "学校暂停"));
            }

            @Override
            public boolean save(PolicyRow next, long expectedVersion, PolicyAudit audit) {
                throw new UnsupportedOperationException("本用例只验证策略读取与命令拦截");
            }
        };
        var campusZones = new ErrandCampusZoneService(new CommerceFakes.ErrandCampusZones(), pausedPolicy,
                time, UnitOfWork.passthrough());
        service.setCampusZoneService(campusZones);
        service.setFeatureFlags(() -> true, () -> true);
        ActiveTenant actor = ActiveTenant.of(TENANT, PublicId.random());

        assertThatThrownBy(() -> service.placeOrder(null, actor, null))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.accept(null, actor))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("配置了但当前关闭的服务区域拒绝新发单")
    void closedCampusZoneRejectsNewPublishing() {
        var zoneRows = new CommerceFakes.ErrandCampusZones();
        zoneRows.put(new com.feige.v2.commerce.port.ErrandCampusZoneRepository.ZoneRow(
                PublicId.random(), TENANT, CAMPUS, "夜间区", 1320, 360, true,
                systemOperator, time.now(), time.now(), 1));
        var zones = new ErrandCampusZoneService(zoneRows, time, UnitOfWork.passthrough());
        service.setCampusZoneService(zones);
        service.setFeatureFlags(() -> true, () -> true);
        ActiveTenant actor = ActiveTenant.of(TENANT, PublicId.random());
        PlaceErrandOrder command = new PlaceErrandOrder(TENANT, CAMPUS, 1, 800,
                time.now(), time.now().plus(Duration.ofHours(2)), "宿舍", "图书馆", "OTHER", null,
                null, Money.ofCnyMinor(500), ORDER_POLICY, "zone-gate");

        assertThatThrownBy(() -> service.placeOrder(command, actor, IdempotencyKey.of("closed-zone-publish")))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
