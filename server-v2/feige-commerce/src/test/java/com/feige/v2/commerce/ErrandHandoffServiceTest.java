package com.feige.v2.commerce;

import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.commerce.application.ErrandHandoffService;
import com.feige.v2.commerce.application.ErrandLocationService;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidencePolicy;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceRequirement;
import com.feige.v2.commerce.domain.errand.ErrandLocationTrack;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderStanding;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.commerce.port.ErrandHandoffRepository;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffRow;
import com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyAudit;
import com.feige.v2.commerce.port.ErrandCampusPolicyRepository.PolicyRow;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 骑手中转交接（6.1）服务级测试：发起幂等（同单同 from 只一条 OPEN）、不能交给自己/发布者、
 * 只有当前骑手可发起、确认后订单 rider 换人 + 原骑手失权（authorizeRider 拒绝）、撤回、
 * 并发确认/撤回 CAS 单胜。订单用真聚合（transferTo 语义在领域层），仓储用内存实现。
 */
class ErrandHandoffServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-29T08:00:00Z");
    private static final PublicId PUBLISHER = PublicId.parse("018f0000-0000-7000-8000-000000000001");
    private static final PublicId RIDER_A = PublicId.parse("018f0000-0000-7000-8000-000000000002");
    private static final PublicId RIDER_B = PublicId.parse("018f0000-0000-7000-8000-000000000003");
    private static final PublicId RIDER_C = PublicId.parse("018f0000-0000-7000-8000-000000000004");
    private static final PublicId CAMPUS = PublicId.parse("018f0000-0000-7000-8000-000000000005");
    private static final PublicId SYSTEM = PublicId.parse("018f0000-0000-7000-8000-000000000006");
    private static final Money FEE = Money.ofCnyMinor(2_000L);
    private static final ErrandFulfillmentPolicy POLICY = new ErrandFulfillmentPolicy(4,
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            new ErrandEvidencePolicy(ErrandEvidenceRequirement.REQUIRED, 1, 3),
            30, 48, 5, 180, 7, false);

    @Test
    void deniedHandoffCreatesNoNewFactsAndDoesNotReassignTheOrder() {
        var order = acceptedOrder(RIDER_A);
        var deniedAction = new java.util.concurrent.atomic.AtomicReference<>(
                com.feige.v2.contracts.access.BusinessAction.ERRAND_HANDOFF_OFFER);
        service.setActionDecisions(request -> {
            boolean deny = request.action() == deniedAction.get();
            assertThat(request.objectId()).isEqualTo(order.orderId());
            assertThat(request.actor().actorId()).isEqualTo(
                    request.action() == com.feige.v2.contracts.access.BusinessAction.ERRAND_HANDOFF_OFFER
                            ? RIDER_A : RIDER_B);
            return new com.feige.v2.contracts.access.ActionDecision(request.action().key, deny
                    ? com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED
                    : com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE, request.action().unverified, 1);
        });
        assertThatThrownBy(() -> service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t"))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(store).isEmpty();
        deniedAction.set(com.feige.v2.contracts.access.BusinessAction.ERRAND_HANDOFF_ACCEPT);
        var open = service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        assertThatThrownBy(() -> service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t"))
                .isInstanceOf(com.feige.v2.contracts.access.SchoolActionDenied.class);
        assertThat(service.openFor(TENANT, order.orderId())).contains(open);
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);
        assertThat(locationFacts).isEmpty();
    }

    private final Map<String, HandoffRow> store = new LinkedHashMap<>();
    private final Map<String, ErrandHandoffRepository.HandoffLocationFact> locationFacts = new LinkedHashMap<>();
    /** CAS 失败注入点：并发确认/撤回用例里让下一次 compareAndSet 返回 0 行。 */
    private boolean failNextCas;

    private final ErrandHandoffRepository handoffs = new ErrandHandoffRepository() {
        @Override
        public boolean insert(HandoffRow row) {
            if (hasOpenConflict(row)) {
                return false;
            }
            store.put(row.id().value(), row);
            return true;
        }

        @Override
        public boolean insertLocationFact(ErrandHandoffRepository.HandoffLocationFact fact) {
            return locationFacts.putIfAbsent(fact.handoffId().value(), fact) == null;
        }

        @Override
        public List<ErrandHandoffRepository.HandoffLocationFact> findLocationFacts(long tenantId,
                                                                                    PublicId orderId) {
            return locationFacts.values().stream()
                    .filter(fact -> fact.tenantId() == tenantId && fact.orderId().equals(orderId))
                    .sorted(java.util.Comparator.comparing(ErrandHandoffRepository.HandoffLocationFact::handoffAt))
                    .toList();
        }

        @Override
        public int eraseExpiredLocationCoordinates(Instant now, int limit) {
            List<ErrandHandoffRepository.HandoffLocationFact> expired = locationFacts.values().stream()
                    .filter(fact -> !fact.coordinatesExpiresAt().isAfter(now))
                    .limit(limit)
                    .toList();
            expired.forEach(fact -> locationFacts.put(fact.handoffId().value(),
                    new ErrandHandoffRepository.HandoffLocationFact(fact.tenantId(), fact.handoffId(),
                            fact.orderId(), fact.stage(), fact.fromRider(), fact.toRider(), fact.handoffAt(),
                            fact.fromConsentVersion(), fact.fromConsentTextVersion(), fact.fromConsentedAt(),
                            null, null, fact.toConsentVersion(), fact.toConsentTextVersion(),
                            fact.toConsentedAt(), null, fact.coordinatesExpiresAt())));
            return expired.size();
        }

        @Override
        public boolean compareAndSet(HandoffRow next, long expectRowVersion) {
            if (failNextCas) {
                failNextCas = false;
                return false;
            }
            HandoffRow current = store.get(next.id().value());
            // 与生产同语义：谓词带 status='OFFERED'，终态行不可再推进
            if (current == null || current.rowVersion() != expectRowVersion
                    || current.status() != HandoffStatus.OFFERED) {
                return false;
            }
            // 唯一键语义（与 V87 的 uk_handoff_open (order_id, from_rider, open_token) 等价）：
            // 终态行不占键位（open_token=NULL），只有把行写成 OFFERED 才可能与另一条 OPEN 行撞键。
            if (hasOpenConflict(next)) {
                return false;
            }
            store.put(next.id().value(), next);
            return true;
        }

        /**
         * P1-11：镜像 V87 之后真实唯一键的语义——"同单同发起骑手至多一条 OFFERED"，
         * 与目标行状态**无关**的终态行不参与约束（旧键 {@code (order_id, status, from_rider)}
         * 覆盖三态全域，会把第二条终态行判成冲突 → 生产 500）。
         */
        private boolean hasOpenConflict(HandoffRow row) {
            return row.status() == HandoffStatus.OFFERED && store.values().stream()
                    .anyMatch(existing -> !existing.id().equals(row.id())
                            && existing.orderId().equals(row.orderId())
                            && existing.fromRider().equals(row.fromRider())
                            && existing.status() == HandoffStatus.OFFERED);
        }

        @Override
        public Optional<HandoffRow> find(long tenantId, PublicId id) {
            return Optional.ofNullable(store.get(id.value())).filter(row -> row.tenantId() == tenantId);
        }

        @Override
        public Optional<HandoffRow> findOpenByOrder(long tenantId, PublicId orderId) {
            return store.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.orderId().equals(orderId)
                            && row.status() == HandoffStatus.OFFERED)
                    .findFirst();
        }

        @Override
        public Optional<HandoffRow> findOpenByOrderAndRider(long tenantId, PublicId orderId, PublicId fromRider) {
            return store.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.orderId().equals(orderId)
                            && row.fromRider().equals(fromRider) && row.status() == HandoffStatus.OFFERED)
                    .findFirst();
        }

        @Override
        public List<HandoffRow> findIncoming(long tenantId, PublicId toRider) {
            return store.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.toRider().equals(toRider)
                            && row.status() == HandoffStatus.OFFERED)
                    .sorted(java.util.Comparator.comparing(HandoffRow::createdAt)
                            .thenComparing(row -> row.id().value()))
                    .toList();
        }

        @Override
        public CursorPage<HandoffRow> page(long tenantId, HandoffStatus status, String cursor, int limit) {
            List<HandoffRow> rows = store.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> status == null || row.status() == status)
                    .sorted(java.util.Comparator.comparing(HandoffRow::createdAt)
                            .thenComparing(row -> row.id().value()))
                    .toList();
            boolean hasMore = rows.size() > limit;
            List<HandoffRow> items = hasMore ? rows.subList(0, limit) : rows;
            return new CursorPage<>(items, hasMore ? "n|" + items.get(items.size() - 1).id().value() : null,
                    hasMore);
        }
    };

    private final CommerceFakes.ErrandOrders orders = new CommerceFakes.ErrandOrders();
    private final CommerceFakes.Audit audit = new CommerceFakes.Audit();
    private final CommerceFakes.ErrandLocations locations = new CommerceFakes.ErrandLocations();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Notifications notifications = new CommerceFakes.Notifications();

    /** 承接资质评估替身：按请求回显资质事实；置位后返回不合格决策（测 confirm 资质闸门）。 */
    private final AtomicReference<String> ineligibleReason = new AtomicReference<>(null);
    /** 评估器收到的每一次请求：用来断言传给它的当日接单量是真实事实而不是硬编码值（ER-5）。 */
    private final List<RiderEligibilityPort.Request> eligibilityRequests = new java.util.ArrayList<>();
    /** 承接骑手当日配额；默认不限，用满时评估器判 DAILY_QUOTA_EXCEEDED。 */
    private final java.util.concurrent.atomic.AtomicInteger dailyQuota =
            new java.util.concurrent.atomic.AtomicInteger(Integer.MAX_VALUE);

    private final ErrandLocationService locationService = new ErrandLocationService(orders, locations,
            idempotency, TimeProvider.fixed(T0), UnitOfWork.passthrough(),
            ErrandLocationService.LocationThresholds.defaults());

    private final ErrandHandoffService service = new ErrandHandoffService(handoffs, orders, audit, SYSTEM,
            TimeProvider.fixed(T0), UnitOfWork.passthrough(), echoEligibility(), locationService, null,
            notifications);

    @Test
    void offerRejectsEvidenceMediaWhenOwnershipValidationFails() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        PublicId evidence = PublicId.random();
        service.setEvidenceMedia((tenantId, uploaderId, mediaId) -> {
            throw ErrorCode.MEDIA_REJECTED.of("媒体不属于当前骑手");
        });

        assertThatThrownBy(() -> service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A),
                order.orderId(), RIDER_B, evidence, "handoff-media-rejected"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MEDIA_REJECTED));

        assertThat(store).isEmpty();
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);
    }

    private RiderEligibilityPort echoEligibility() {
        return new RiderEligibilityPort() {
            @Override
            public void lockForAccept(PublicId riderId) {
                throw new UnsupportedOperationException("交接确认不使用接单行锁");
            }

            @Override
            public RiderEligibility evaluate(Request request) {
                eligibilityRequests.add(request);
                boolean overQuota = request.acceptedCountToday() >= dailyQuota.get();
                RiderEligibility.Decision decision;
                String detail = ineligibleReason.get();
                if (detail != null) {
                    decision = RiderEligibility.Decision.TIER_TOO_LOW;
                } else if (overQuota) {
                    decision = RiderEligibility.Decision.DAILY_QUOTA_EXCEEDED;
                    detail = "当日已接单 " + request.acceptedCountToday() + " 单，达到配额 "
                            + dailyQuota.get();
                } else {
                    decision = RiderEligibility.Decision.ELIGIBLE;
                }
                return new RiderEligibility(request.riderId(), request.orderId(), request.tenantId(),
                        request.campusId(), 3, 1, request.distanceMeters(), 5_000,
                        T0.minusSeconds(3_600), T0.plusSeconds(21_600), T0, T0, decision, detail);
            }

            @Override
            public RiderStanding evaluateStanding(StandingRequest request) {
                throw new UnsupportedOperationException("交接确认不使用 evaluateStanding");
            }
        };
    }

    @BeforeEach
    void resetCas() {
        failNextCas = false;
        ineligibleReason.set(null);
        eligibilityRequests.clear();
        dailyQuota.set(Integer.MAX_VALUE);
    }

    // ------------------------------------------------------------------ 承接资质

    @Test
    void confirmRejectsIneligibleTargetRider() {
        // D-B12-001 回归：交接是接单的后门——承接骑手等级不足/校园不符/被停用时，
        // 即使被指定为 to_rider 并点击确认，也必须在评估器处被拒，而不是换人后靠
        // 结算复核兜底（那道防线拦不住"等级不足但账号正常"的承接人拿收益）。
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        ineligibleReason.set("等级 2 低于订单要求 3");

        assertThatThrownBy(() -> service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE));

        // 行未被置 CONFIRMED（可由合格骑手重新确认），订单骑手未换人。
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);
        assertThat(store.values().iterator().next().status()).isEqualTo(HandoffStatus.OFFERED);

        // 资质恢复后同一行可正常确认换人。
        ineligibleReason.set(null);
        var confirmation = service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t");
        assertThat(confirmation.order().riderId()).isEqualTo(RIDER_B);
        assertThat(confirmation.handoff().status()).isEqualTo(HandoffStatus.CONFIRMED);
    }

    @Test
    void handoffConfirmationRespectsThePlatformAndSchoolAcceptSwitches() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        service.setAcceptEnabled(() -> false);

        assertThatThrownBy(() -> service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);
        assertThat(store.values().iterator().next().status()).isEqualTo(HandoffStatus.OFFERED);
    }

    @Test
    void handoffConfirmationRespectsTheSchoolAcceptSwitch() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        ErrandCampusPolicyRepository pausedPolicy = new ErrandCampusPolicyRepository() {
            @Override
            public Optional<PolicyRow> find(long tenantId) {
                return Optional.of(new PolicyRow(tenantId, true, false, ZoneId.of("UTC"), 1,
                        SYSTEM, T0, "本校暂停接单"));
            }

            @Override
            public boolean save(PolicyRow next, long expectedVersion, PolicyAudit audit) {
                throw new UnsupportedOperationException("该用例只读取学校接单开关");
            }
        };
        var pausedZones = new com.feige.v2.commerce.application.ErrandCampusZoneService(
                new CommerceFakes.ErrandCampusZones(), pausedPolicy, TimeProvider.fixed(T0),
                UnitOfWork.passthrough());
        var paused = new ErrandHandoffService(handoffs, orders, audit, SYSTEM, TimeProvider.fixed(T0),
                UnitOfWork.passthrough(), echoEligibility(), locationService, pausedZones, notifications);

        assertThatThrownBy(() -> paused.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);
        assertThat(store.values().iterator().next().status()).isEqualTo(HandoffStatus.OFFERED);
    }

    @Test
    void confirmEnforcesDailyQuotaForTargetRider() {
        // ER-5 回归：交接是接单的后门，同样受"每日 N 单"约束。此前 confirm 把当日接单量硬编码成 0，
        // 等于"换人不占配额"——骑手接满配额后仍能靠承接他人交接无限加单。
        dailyQuota.set(1);
        acceptedOrder(RIDER_B);                       // B 当日已接 1 单（事实行）
        ErrandOrder order = acceptedOrder(RIDER_A);   // A 手上待交接的单

        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        assertThatThrownBy(() -> service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE));

        // 订单未换人、交接行仍是 OPEN：配额腾出后可换合格骑手重新确认
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);
        assertThat(store.values().iterator().next().status()).isEqualTo(HandoffStatus.OFFERED);
        // 关键断言：交给评估器的是真实当日接单量（1），不是硬编码的 0
        assertThat(eligibilityRequests.get(eligibilityRequests.size() - 1).acceptedCountToday())
                .isEqualTo(1);
    }

    @Test
    void confirmUsesClockTimeAfterEligibilityEvaluation() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        TimeProvider.MutableTimeProvider clock = TimeProvider.mutable(T0);
        ErrandLocationService clockLocations = new ErrandLocationService(orders, locations, idempotency,
                clock, UnitOfWork.passthrough(), ErrandLocationService.LocationThresholds.defaults());
        RiderEligibilityPort tickingEligibility = new RiderEligibilityPort() {
            @Override
            public void lockForAccept(PublicId riderId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public RiderEligibility evaluate(Request request) {
                clock.advance(java.time.Duration.ofSeconds(1));
                return new RiderEligibility(request.riderId(), request.orderId(), request.tenantId(),
                        request.campusId(), 3, request.requiredTier(), request.distanceMeters(), 5_000,
                        request.serviceWindowStart(), request.serviceWindowEnd(), request.serviceAt(),
                        clock.now(), RiderEligibility.Decision.ELIGIBLE, null);
            }

            @Override
            public RiderStanding evaluateStanding(StandingRequest request) {
                throw new UnsupportedOperationException();
            }
        };
        ErrandHandoffService clockService = new ErrandHandoffService(handoffs, orders, audit, SYSTEM,
                clock, UnitOfWork.passthrough(), tickingEligibility, clockLocations, null, notifications);

        var confirmation = clockService.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t");

        assertThat(confirmation.handoff().toConfirmedAt()).isEqualTo(T0.plusSeconds(1));
        assertThat(confirmation.order().riderId()).isEqualTo(RIDER_B);
    }

    // ------------------------------------------------------------------ 发起

    @Test
    void offerIsIdempotentPerOrderAndRider() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        HandoffRow first = service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        assertThat(first.status()).isEqualTo(HandoffStatus.OFFERED);
        assertThat(first.stage()).isEqualTo("ACCEPTED");
        assertThat(first.fromConfirmedAt()).isEqualTo(T0);
        assertThat(first.toConfirmedAt()).isNull();

        // 同单同 from 同目标：幂等返回既有行，不建第二条 OPEN
        HandoffRow replay = service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(store).hasSize(1);

        // 同单同 from 改目标：409（改派必须先撤回，不是覆盖）
        assertThatThrownBy(() -> service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_C, null, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThat(store).hasSize(1);
    }

    @Test
    void offerNotifiesOnlyTargetAndReplayDoesNotAddAnotherNotice() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        HandoffRow first = service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A),
                order.orderId(), RIDER_B, null, "t");

        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.handoff.offered"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(RIDER_B);
                    assertThat(notice.relatedId()).isEqualTo(order.orderId());
                    assertThat(notice.params().get("_dedupeDiscriminator")).isEqualTo(first.id().value());
                });

        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A),
                order.orderId(), RIDER_B, null, "t");
        assertThat(notifications.all()).filteredOn(n -> n.templateKey().equals("errand.handoff.offered"))
                .hasSize(1);
    }

    @Test
    void confirmationNotifiesPublisherAndNewRiderOnly() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        HandoffRow offered = service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A),
                order.orderId(), RIDER_B, null, "t");

        service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(),
                handoffConsent(), "t");

        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.handoff.confirmed"))
                .extracting(com.feige.v2.commerce.port.NotificationPort.Notice::recipientId)
                .containsExactlyInAnyOrder(PUBLISHER, RIDER_B);
        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.handoff.confirmed"))
                .allSatisfy(notice -> {
                    assertThat(notice.relatedId()).isEqualTo(order.orderId());
                    assertThat(notice.params().get("_dedupeDiscriminator")).isEqualTo(offered.id().value());
                });
    }

    @Test
    void withdrawalNotifiesDesignatedRiderOnly() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B,
                null, "t");

        service.cancel(TENANT, order.orderId(), RIDER_A, "t");

        assertThat(notifications.all())
                .filteredOn(notice -> notice.templateKey().equals("errand.handoff.withdrawn"))
                .singleElement()
                .satisfies(notice -> {
                    assertThat(notice.recipientId()).isEqualTo(RIDER_B);
                    assertThat(notice.relatedId()).isEqualTo(order.orderId());
                });
    }

    @Test
    void offerRejectsSelfPublisherAndNonCurrentRider() {
        ErrandOrder order = acceptedOrder(RIDER_A);

        // 交接给自己 400
        assertThatThrownBy(() -> service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_A, null, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("VALIDATION_FAILED"));
        // 交接给发布者 403（反作弊不变量）
        assertThatThrownBy(() -> service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), PUBLISHER, null, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ERRAND_RIDER_NOT_ELIGIBLE"));
        // 非当前骑手（路人/原骑手已被换掉）403
        assertThatThrownBy(() -> service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), RIDER_C, null, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ACCESS_DENIED"));
        assertThat(store).isEmpty();

        // PICKED_UP 阶段同样可发起；DELIVERED 之后不可
        ErrandOrder picked = pickedUp(acceptedOrder(RIDER_A));
        assertThat(service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), picked.orderId(), RIDER_B, null, "t").stage())
                .isEqualTo("PICKED_UP");
    }

    @Test
    void confirmRejectsSourceTradeCounterpartyAsRider() {
        ErrandOrder accepted = acceptedOrder(RIDER_A);
        ErrandOrder sourceBound = new ErrandOrder(accepted.orderId(), accepted.tenantId(), accepted.orderNo(),
                accepted.publisherId(), accepted.riderId(), accepted.campusId(), accepted.requiredRiderTier(),
                accepted.distanceMeters(), accepted.serviceWindowStart(), accepted.serviceWindowEnd(),
                accepted.pickUpPoint(), accepted.deliverToPoint(), accepted.itemType(), accepted.itemDescription(),
                accepted.itemValueMinor(), accepted.funds(), accepted.status(), accepted.fulfillment(),
                accepted.timeline(), accepted.version(), accepted.pendingRefundTicket(),
                new ErrandOrder.ErrandSource(ErrandOrder.ErrandSource.SECONDHAND_ORDER,
                        PublicId.random(), RIDER_C), accepted.sellerAdvance());
        orders.put(sourceBound);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), sourceBound.orderId(), RIDER_C, null, "t");

        assertThatThrownBy(() -> service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_C), sourceBound.orderId(), handoffConsent(), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ERRAND_RIDER_NOT_ELIGIBLE));
        assertThat(orders.findById(sourceBound.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);
        assertThat(service.openFor(TENANT, sourceBound.orderId()).orElseThrow().status())
                .isEqualTo(HandoffStatus.OFFERED);
    }

    // ------------------------------------------------------------------ 确认

    @Test
    void confirmTransfersRiderAndStripsOldRiderAuthority() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");

        // 非 to_rider（路人）确认 403
        assertThatThrownBy(() -> service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_C), order.orderId(), handoffConsent(), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ACCESS_DENIED"));

        var confirmation = service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t");
        assertThat(confirmation.handoff().status()).isEqualTo(HandoffStatus.CONFIRMED);
        assertThat(confirmation.handoff().toConfirmedAt()).isEqualTo(T0);
        ErrandOrder transferred = confirmation.order();
        assertThat(transferred.riderId()).isEqualTo(RIDER_B);
        assertThat(transferred.orderState()).isEqualTo(ErrandOrderState.ACCEPTED);
        // timeline.acceptedAt 保留原值（接单时刻不因换人重置）
        assertThat(transferred.acceptedAt()).isEqualTo(order.acceptedAt());
        assertThat(transferred.version()).isEqualTo(order.version() + 1);

        // 原骑手失权：对换人后的订单再取货，authorizeRider 拒绝（ACCESS_DENIED）
        assertThatThrownBy(() -> transferred.markPickedUp(
                new ErrandOrder.DeliveryProof("evi-1", "note", T0.plusSeconds(120)),
                riderSupervision(RIDER_A), ErrandOrderState.ACCEPTED, transferred.version()))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ACCESS_DENIED"));
        // 新骑手可以继续取货
        ErrandOrder picked = transferred.markPickedUp(
                new ErrandOrder.DeliveryProof("evi-2", "note", T0.plusSeconds(180)),
                riderSupervision(RIDER_B), ErrandOrderState.ACCEPTED, transferred.version());
        assertThat(picked.orderState()).isEqualTo(ErrandOrderState.PICKED_UP);

        // 确认审计一行，reason 记录承接人
        assertThat(audit.withAction("errand.handoff.confirm")).hasSize(1);
        assertThat(audit.withAction("errand.handoff.confirm").get(0).reason()).contains(RIDER_B.value());
    }

    @Test
    void confirmTransfersLocationTrackRiderSoNewRiderCanReport() {
        // 回归：交接确认只换 order.riderId 会让 errand_location_track.rider_id 留在旧骑手名下——
        // 新骑手上报被"订单骑手校验"放行后，轨迹行却对不上人（403/空轨迹）。confirm 必须同事务改挂轨迹。
        ErrandOrder order = acceptedOrder(RIDER_A);
        locationService.persistConsent(TENANT, order.orderId(), RIDER_A, consent(T0.minusSeconds(300)));
        assertThat(locations.find(TENANT, order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);

        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t");

        // 承接骑手独立同意后开启自己的轨迹段，首点不继承 A 的首点事实。
        ErrandLocationTrack transferred = locations.find(TENANT, order.orderId()).orElseThrow();
        assertThat(transferred.riderId()).isEqualTo(RIDER_B);
        assertThat(transferred.consentedAt()).isEqualTo(T0.plusSeconds(1));
        assertThat(transferred.firstPoint().latitude()).isEqualTo(30.6586D);
        assertThat(transferred.firstPoint().capturedAt()).isEqualTo(T0.plusSeconds(1));
        assertThat(transferred.firstPoint()).isNotNull();

        // 新骑手上报成功（首点同坐标，不触发跳点）；旧骑手对换人后的订单上报被订单骑手校验拒绝
        ErrandLocationTrack reported = locationService.recordLocation(TENANT, order.orderId(), RIDER_B,
                30.6586D, 104.0634D, 20, T0.plusSeconds(1), "loc-b-1", false);
        assertThat(reported.riderId()).isEqualTo(RIDER_B);
        assertThatThrownBy(() -> locationService.recordLocation(TENANT, order.orderId(), RIDER_A,
                30.6586D, 104.0634D, 20, T0, "loc-a-1", false))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("ACCESS_DENIED"));
    }

    @Test
    void concurrentConfirmAndCancelHaveSingleWinner() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");

        // 并发撤回赢下 CAS：确认输家拿到 CONFLICT，订单不变
        failNextCas = true;
        assertThatThrownBy(() -> service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("CONFLICT"));
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);
        assertThat(store.values().iterator().next().status()).isEqualTo(HandoffStatus.OFFERED);
        assertThat(notifications.all()).noneMatch(notice ->
                notice.templateKey().equals("errand.handoff.confirmed"));

        // 撤回成功后行是终态：再确认找不到 OPEN 行 404
        service.cancel(TENANT, order.orderId(), RIDER_A, "t");
        assertThatThrownBy(() -> service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("RESOURCE_NOT_FOUND"));

        // PICKED_UP 阶段的交接同样成立：发起后订单继续推进取货，确认以订单当前态换人
        // （行上 stage 快照仍是发起时的 ACCEPTED，订单态以当前为准）。
        ErrandOrder fresh = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), fresh.orderId(), RIDER_B, null, "t");
        ErrandOrder picked = pickedUp(fresh);
        var lateConfirmation = service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), fresh.orderId(), handoffConsent(), "t");
        assertThat(lateConfirmation.order().orderState()).isEqualTo(ErrandOrderState.PICKED_UP);
        assertThat(lateConfirmation.order().riderId()).isEqualTo(RIDER_B);
        assertThat(lateConfirmation.handoff().stage()).isEqualTo("ACCEPTED");
    }

    // ------------------------------------------------------------------ 撤回

    @Test
    void cancelIsOnlyForTheInitiator() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");

        // 别的骑手撤不到这条行（幂等键查询按 from_rider 收口）→ 404
        assertThatThrownBy(() -> service.cancel(TENANT, order.orderId(), RIDER_B, "t"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode().name()).isEqualTo("RESOURCE_NOT_FOUND"));

        HandoffRow cancelled = service.cancel(TENANT, order.orderId(), RIDER_A, "t");
        assertThat(cancelled.status()).isEqualTo(HandoffStatus.CANCELLED);
        assertThat(cancelled.toConfirmedAt()).isNull();
        // 订单不变
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);

        // 撤回后可重新发起（新 OPEN 行），改派目标也允许
        HandoffRow again = service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_C, null, "t");
        assertThat(again.status()).isEqualTo(HandoffStatus.OFFERED);
        assertThat(again.id()).isNotEqualTo(cancelled.id());
        assertThat(store).hasSize(2);
    }

    // ------------------------------------------------------ P1-11 唯一键回归（终态行不占键位）

    @Test
    void secondCancelDoesNotCollideWithOpenUniqueKey() {
        // P1-11 回归（撤回路径）：旧键 uk_handoff_open (order_id, status, from_rider) 覆盖三态全域，
        // "撤回 → 再发起 → 再撤回"里第二条 (order, CANCELLED, A) 会与第一条撞键 → 生产 500。
        // V87 以生成列 open_token（终态 NULL）把终态行排除出唯一键；本用例锁住该语义
        // （假仓储的 hasOpenConflict 已镜像真实唯一键）。
        ErrandOrder order = acceptedOrder(RIDER_A);
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        service.cancel(TENANT, order.orderId(), RIDER_A, "t");

        HandoffRow second = service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_C, null, "t");
        assertThat(second.status()).isEqualTo(HandoffStatus.OFFERED);

        // 第二次撤回：旧索引下这里会撞 row1 的 (order, CANCELLED, A) → 500；现在必须成功
        HandoffRow cancelledAgain = service.cancel(TENANT, order.orderId(), RIDER_A, "t");
        assertThat(cancelledAgain.status()).isEqualTo(HandoffStatus.CANCELLED);

        // 两条终态行并存；且在同一发起人名下第三次发起仍成立（第三条 OPEN 行）
        assertThat(store.values().stream().filter(row -> row.status() == HandoffStatus.CANCELLED))
                .hasSize(2);
        assertThat(service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t").status())
                .isEqualTo(HandoffStatus.OFFERED);
    }

    @Test
    void repeatedConfirmationsBySameInitiatorCoexist() {
        // P1-11 回归（确认路径）：A→B 确认、B→A 确认后，A 再发起给 C 并确认——
        // 第二条 (order, CONFIRMED, A) 行在旧索引下撞 row1 → 500，且会永久卡住 A 的交接
        // （订单骑手仍是 A，而 A 恰是想脱手的人）。
        ErrandOrder order = acceptedOrder(RIDER_A);

        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), handoffConsent(), "t");   // row1 CONFIRMED / from=A
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_B);

        // 当前骑手 B → A 交接并确认
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_B), order.orderId(), RIDER_A, null, "t");
        service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), consent(T0.plusSeconds(2)), "t");   // row2 CONFIRMED / from=B
        assertThat(orders.findById(order.orderId()).orElseThrow().riderId()).isEqualTo(RIDER_A);

        // 当前骑手 A → C 交接并确认：这是第二条 (order, CONFIRMED, A) 行，旧索引下触发 500
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_C, null, "t");
        var third = service.confirm(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_C), order.orderId(), consent(T0.plusSeconds(3)), "t");
        assertThat(third.handoff().status()).isEqualTo(HandoffStatus.CONFIRMED);
        assertThat(third.order().riderId()).isEqualTo(RIDER_C);
        assertThat(store.values().stream().filter(row -> row.status() == HandoffStatus.CONFIRMED))
                .hasSize(3);
    }

    // ------------------------------------------------------------------ 读用例

    @Test
    void openForAndListNarrowByTenant() {
        ErrandOrder order = acceptedOrder(RIDER_A);
        assertThat(service.openFor(TENANT, order.orderId())).isEmpty();
        service.offer(com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, RIDER_A), order.orderId(), RIDER_B, null, "t");
        assertThat(service.openFor(TENANT, order.orderId())).isPresent();
        assertThat(service.openFor(202L, order.orderId())).isEmpty();

        assertThat(service.list(TENANT, HandoffStatus.OFFERED, null, 20).items()).hasSize(1);
        assertThat(service.list(TENANT, HandoffStatus.CONFIRMED, null, 20).items()).isEmpty();
        assertThat(service.list(TENANT, null, null, 20).items()).hasSize(1);
    }

    // ------------------------------------------------------------------ 夹具

    /** 真聚合：开单 → 支付到账 → 骑手 A 接单（ACCEPTED，v3）。 */
    private ErrandOrder acceptedOrder(PublicId rider) {
        PublicId orderId = PublicId.random();
        ErrandOrder open = ErrandOrder.open(new ErrandOrder.NewErrandOrder(orderId, TENANT,
                "E" + orderId.value().substring(0, 13), PUBLISHER, CAMPUS, 1, 800,
                T0.minusSeconds(3_600), T0.plusSeconds(21_600), "一号宿舍楼", "图书馆",
                "CATERING", null, null, FEE, POLICY, T0));
        ErrandOrder paid = open.confirmPayment(new ErrandOrder.PaymentConfirmation(PublicId.random(), FEE,
                PublicId.random(), PublicId.random(), T0), systemSupervision(), ErrandOrderState.UNPAID, 1);
        Instant acceptedAt = T0;
        ErrandOrder accepted = paid.accept(new ErrandOrder.RiderAcceptance(rider, acceptedAt),
                eligibility(orderId, rider), consent(acceptedAt), riderSupervision(rider),
                ErrandOrderState.PAID, 2);
        orders.put(accepted);
        return accepted;
    }

    private ErrandOrder pickedUp(ErrandOrder accepted) {
        ErrandOrder picked = accepted.markPickedUp(new ErrandOrder.DeliveryProof("evi-pickup", "已取货", T0),
                riderSupervision(accepted.riderId()), ErrandOrderState.ACCEPTED, accepted.version());
        orders.put(picked);
        return picked;
    }

    private static RiderEligibility eligibility(PublicId orderId, PublicId rider) {
        return new RiderEligibility(rider, orderId, TENANT, CAMPUS, 3, 1, 800, 5_000,
                T0.minusSeconds(3_600), T0.plusSeconds(21_600), T0, T0, RiderEligibility.Decision.ELIGIBLE, null);
    }

    private static ErrandOrder.LocationConsent consent(Instant at) {
        return new ErrandOrder.LocationConsent(1, "rider-terms-2026-09", at, 30.6586D, 104.0634D, 20, at);
    }

    private static ErrandOrder.LocationConsent handoffConsent() {
        return consent(T0.plusSeconds(1));
    }

    private static Supervision riderSupervision(PublicId rider) {
        return Supervision.byParty(rider, com.feige.v2.contracts.tenant.ActorRole.STUDENT, "骑手动作", T0);
    }

    private static Supervision systemSupervision() {
        return Supervision.bySystem(SYSTEM, "支付到账", "payment-test", T0);
    }
}
