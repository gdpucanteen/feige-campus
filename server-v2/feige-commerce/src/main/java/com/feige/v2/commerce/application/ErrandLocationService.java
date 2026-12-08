package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongFunction;

import com.feige.v2.commerce.domain.errand.ErrandLocationStatus;
import com.feige.v2.commerce.domain.errand.ErrandLocationTrack;
import com.feige.v2.commerce.domain.errand.ErrandLocationTrack.Point;
import com.feige.v2.commerce.domain.errand.ErrandOperationSettings;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.port.ErrandLocationRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

/**
 * 定位服务：接单同意 + 首点校验、履约期持续上报、异常状态与保留期匿名化。
 *
 * <p>服务端强制门槛：未同意不能接单（{@code buildConsentForAccept} 产出的同意事实随接单进入
 * 同一事务）；没有通过校验的首点就没有同意事实。精度超限、时间窗漂移、跳点、送达后的实时上报
 * 都被真实拒绝或标记，不伪装成功。对外只发摘要（坐标按展示精度取整），不向无关方暴露精确坐标。
 */
public class ErrandLocationService {

    static final String ACTION_LOCATION_REPORT = "errand.location.report";

    private static final int STALE_SWEEP_PAGE_SIZE = 100;
    /** 单轮翻页上限：防御"游标一直 hasMore"的异常数据把调度线程占死，没扫完的下一轮继续。 */
    private static final int STALE_SWEEP_MAX_PAGES = 50;

    private final ErrandOrderRepository orders;
    private final ErrandLocationRepository locations;
    private final com.feige.v2.commerce.port.IdempotentCommandRepository idempotency;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;
    private final LocationThresholds thresholds;

    /**
     * 按校运营参数来源（V147，后置注入）：{@code null} = 全部走 {@link #thresholds}，单测零感知；
     * 生产装配接配置中心后，失联与跳点阈值按本校发布配置即时生效，其余阈值仍是平台口径。
     */
    private volatile LongFunction<ErrandOperationSettings> operations;

    public ErrandLocationService(ErrandOrderRepository orders,
                                 ErrandLocationRepository locations,
                                 com.feige.v2.commerce.port.IdempotentCommandRepository idempotency,
                                 TimeProvider time,
                                 UnitOfWork unitOfWork,
                                 LocationThresholds thresholds) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.locations = Objects.requireNonNull(locations, "locations");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.thresholds = Objects.requireNonNull(thresholds, "thresholds");
    }

    /** 接入配置中心（V147）：装配根在 compose 之后调用。 */
    public void setOperations(LongFunction<ErrandOperationSettings> operations) {
        this.operations = Objects.requireNonNull(operations, "operations");
    }

    /**
     * 定位阈值（平台口径；失联与跳点两格在接入配置中心后由 {@code operations} 按校覆盖）。
     *
     * @param maxAccuracyMeters  精度上限（超过视为不可信上报）
     * @param staleAfter         过期阈值（超过没有新有效点标记 STALE）
     * @param jumpMeters         相邻有效点距离超过该值标记 JUMP_DETECTED（不推进末点）
     * @param capturedAtMaxSkew  设备时钟允许漂移
     * @param retentionDays      履约结束后坐标保留天数（到期匿名化）
     * @param displayDecimals    对外展示的小数位（3 位约 110m 精度摘要）
     */
    public record LocationThresholds(int maxAccuracyMeters, Duration staleAfter, int jumpMeters,
                                     Duration capturedAtMaxSkew, int retentionDays, int displayDecimals) {

        public LocationThresholds {
            Objects.requireNonNull(staleAfter, "staleAfter");
            Objects.requireNonNull(capturedAtMaxSkew, "capturedAtMaxSkew");
            if (maxAccuracyMeters < 10 || maxAccuracyMeters > 1000) {
                throw ErrorCode.VALIDATION_FAILED.of("定位精度上限非法: " + maxAccuracyMeters);
            }
            if (jumpMeters < 50 || jumpMeters > 1000) {
                throw ErrorCode.VALIDATION_FAILED.of("跳点阈值非法: " + jumpMeters);
            }
            if (retentionDays < 1 || retentionDays > 30) {
                throw ErrorCode.VALIDATION_FAILED.of("定位保留天数必须落在 1–30: " + retentionDays);
            }
        }

        public static LocationThresholds defaults() {
            return new LocationThresholds(100, Duration.ofMinutes(3), 150, Duration.ofMinutes(5), 7, 3);
        }
    }

    /** 用户可见的定位摘要：取整坐标 + 状态 + 时刻；精确坐标永不出端口。 */
    public record LocationSummary(String status, String anomalyReason, Double displayLatitude,
                                  Double displayLongitude, Instant lastReportAt, Instant firstCapturedAt,
                                  Instant retentionExpiresAt, boolean consented) {
    }

    /**
     * 构建接单用的同意事实：校验首点（精度/时钟窗），不落库——落库发生在接单事务内
     * （{@link #persistConsent}）。校验失败抛 60_007/60_016 族错误。
     */
    public ErrandOrder.LocationConsent buildConsentForAccept(long tenantId, PublicId orderId, int consentVersion,
                                                             String consentTextVersion, double latitude,
                                                             double longitude, int accuracyMeters,
                                                             Instant capturedAt) {
        Invariant.check(consentVersion >= 1, ErrorCode.ERRAND_LOCATION_CONSENT_REQUIRED, "缺少定位同意版本");
        Invariant.requireText(consentTextVersion, ErrorCode.ERRAND_LOCATION_CONSENT_REQUIRED,
                "缺少定位同意文本版本");
        Point point = validatePoint(latitude, longitude, accuracyMeters, capturedAt);
        return new ErrandOrder.LocationConsent(consentVersion, consentTextVersion, time.now(), point.latitude(),
                point.longitude(), point.accuracyMeters(), point.capturedAt());
    }

    /** 接单事务内调用：同意 + 首点落库（轨迹表 PK order_id，重复接单重放不重复写）。 */
    public void persistConsent(long tenantId, PublicId orderId, PublicId riderId,
                               ErrandOrder.LocationConsent consent) {
        if (locations.find(tenantId, orderId).isPresent()) {
            return;
        }
        Instant retention = time.now().plusSeconds(Duration.ofDays(thresholds.retentionDays()).toSeconds());
        ErrandLocationTrack track = ErrandLocationTrack.begin(orderId, tenantId, riderId,
                consent.consentVersion(), consent.consentTextVersion(), consent.consentedAt(),
                new Point(consent.latitude(), consent.longitude(), consent.accuracyMeters(), consent.capturedAt()),
                retention);
        locations.insert(track);
    }

    /**
     * 骑手放弃接单时作废本单的定位事实（P2-31）。
     *
     * <p>必须删行而不是标记：{@link #persistConsent} 的短路判据是"这一单已有轨迹行"，
     * 留着行会让下一位骑手的同意与首点被整段跳过，轨迹的 {@code rider_id} 继续是已离开的骑手
     * ——"谁同意了、在哪里同意"就记错了人。删除是幂等的（行不在即无事发生）。
     */
    public void discardForReleasedOrder(long tenantId, PublicId orderId) {
        locations.deleteByOrder(tenantId, orderId);
    }

    /**
     * 中转交接换人后调用（{@code ErrandHandoffService.confirm} 同一事务内）：把轨迹行的 rider_id
     * 改挂到承接骑手，否则新骑手上报定位会被"轨迹不属于当前骑手"拒掉（403）。
     *
     * <p>与放弃接单的 {@link #discardForReleasedOrder} 不同：交接不是作废履约，新骑手继承订单的全部
     * 履约事实（同意、首末点、保留期），只是上报人变了。行不在（旧骑手从未登记同意）即无事发生。
     */
    public void transferRider(long tenantId, PublicId orderId, PublicId newRiderId,
                              ErrandOrder.LocationConsent consent) {
        Objects.requireNonNull(newRiderId, "newRiderId");
        Objects.requireNonNull(consent, "consent");
        Instant retention = time.now().plusSeconds(Duration.ofDays(thresholds.retentionDays()).toSeconds());
        Point firstPoint = validatePoint(consent.latitude(), consent.longitude(), consent.accuracyMeters(),
                consent.capturedAt());
        Optional<ErrandLocationTrack> existing = locations.find(tenantId, orderId);
        if (existing.isEmpty()) {
            Invariant.check(locations.insert(ErrandLocationTrack.begin(orderId, tenantId, newRiderId,
                            consent.consentVersion(), consent.consentTextVersion(), consent.consentedAt(),
                            firstPoint, retention)),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "交接定位授权写入冲突，请重试");
            return;
        }
        existing.ifPresent(track -> {
            Invariant.check(consent.consentedAt().isAfter(track.consentedAt()),
                    ErrorCode.ERRAND_LOCATION_CONSENT_REQUIRED, "承接骑手必须在本次交接中独立授权定位");
            ErrandLocationTrack next = track.withHandoffConsent(newRiderId, consent.consentVersion(),
                    consent.consentTextVersion(), consent.consentedAt(), firstPoint, track.version() + 1);
            Invariant.check(locations.transferRider(next, track.version()),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "定位轨迹已被并发修改，请重试");
        });
    }

    /** 当前骑手定位时段仅供交接服务在事务内封存到交接事实表。 */
    public Optional<ErrandLocationTrack> currentTrackForHandoff(long tenantId, PublicId orderId) {
        return locations.find(tenantId, orderId);
    }

    /**
     * 履约期定位上报：幂等键 providerEventId 吸收重复；只接受接单骑手本人、只在接受采集的
     * 状态（ACCEPTED/PICKED_UP）接受；跳点不推进末点只标异常；网络不可用按骑手端声明落状态。
     */
    public ErrandLocationTrack recordLocation(long tenantId, PublicId orderId, PublicId reporterId,
                                              double latitude, double longitude, int accuracyMeters,
                                              Instant capturedAt, String providerEventId,
                                              boolean networkUnavailable) {
        Invariant.requireText(providerEventId, ErrorCode.VALIDATION_FAILED, "定位上报缺少 providerEventId");
        String scopedKey = ACTION_LOCATION_REPORT + ":" + orderId.value() + ":" + providerEventId;
        String fingerprint = RequestFingerprint.of(providerEventId, tenantId, orderId, reporterId,
                Double.doubleToLongBits(latitude), Double.doubleToLongBits(longitude), accuracyMeters,
                capturedAt, networkUnavailable);
        Optional<com.feige.v2.commerce.port.IdempotentCommandRepository.Claim> seen =
                idempotency.lookup(scopedKey);
        if (seen.isPresent()) {
            RequestFingerprint.requireSame(seen.get(), fingerprint);
            return locations.find(tenantId, orderId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("定位轨迹不存在: " + orderId));
        }
        Invariant.check(idempotency.tryClaim(new com.feige.v2.commerce.port.IdempotentCommandRepository.Claim(
                        scopedKey, reporterId, tenantId, ACTION_LOCATION_REPORT, orderId, time.now(), null,
                        fingerprint)),
                com.feige.v2.kernel.error.ErrorCode.EVENT_ALREADY_CONSUMED, "定位上报正在被处理");

        ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
        Invariant.check(order.riderId() != null && order.riderId().equals(reporterId), ErrorCode.ACCESS_DENIED,
                "只有接单骑手可以上报本单位置");
        Invariant.check(order.orderState() == ErrandOrderState.ACCEPTED
                        || order.orderState() == ErrandOrderState.PICKED_UP,
                ErrorCode.ERRAND_LOCATION_REJECTED, "订单不在实时采集阶段（已停止定位）");

        ErrandLocationTrack track = locations.find(tenantId, orderId)
                .orElseThrow(() -> ErrorCode.ERRAND_LOCATION_CONSENT_REQUIRED.of("骑手未完成定位同意与首点"));
        Instant now = time.now();
        if (networkUnavailable) {
            ErrandLocationTrack marked = track.withStatus(ErrandLocationStatus.NETWORK_UNAVAILABLE,
                    "RIDER_OFFLINE", track.version() + 1);
            locations.compareAndSet(marked, track.version());
            idempotency.complete(scopedKey, orderId, now);
            return marked;
        }
        Point point = validatePoint(latitude, longitude, accuracyMeters, capturedAt);
        ErrandLocationTrack next;
        if (track.lastPoint() != null
                && point.distanceMetersTo(track.lastPoint()) > jumpMetersOf(tenantId)) {
            next = track.withStatus(ErrandLocationStatus.JUMP_DETECTED, "JUMP_" + order.orderNo(),
                    track.version() + 1);
        } else {
            next = track.withPoint(point, ErrandLocationStatus.ACTIVE, null, track.version() + 1);
        }
        Invariant.check(locations.compareAndSet(next, track.version()), ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                "定位轨迹已被并发上报修改，请重试");
        idempotency.complete(scopedKey, orderId, now);
        return next;
    }

    /** 送达后停止实时采集：保留最后有效点与更新时间，状态 STOPPED。 */
    public void stopTracking(long tenantId, PublicId orderId) {
        locations.find(tenantId, orderId).ifPresent(track -> {
            if (track.status() == ErrandLocationStatus.STOPPED) {
                return;
            }
            locations.compareAndSet(
                    track.withStatus(ErrandLocationStatus.STOPPED, null, track.version() + 1), track.version());
        });
    }

    /** 摘要：参与方或管理员；坐标按展示精度取整，精确坐标不出服务端。 */
    public LocationSummary summary(long tenantId, PublicId orderId, ActiveTenant viewer) {
        ErrandOrder order = orders.findByIdInTenant(orderId, tenantId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("跑腿订单不存在: " + orderId));
        boolean participant = order.publisherId().equals(viewer.actorId())
                || (order.riderId() != null && order.riderId().equals(viewer.actorId()));
        Invariant.check(participant || viewer.role().administrative(), ErrorCode.ACCESS_DENIED,
                "只有订单参与方可以查看定位摘要");
        return authorizedSummary(tenantId, orderId);
    }

    /** 管理端先核订单归属与定位读取权限，再读取订单同意事实。 */
    public LocationSummary authorizedSummary(long tenantId, PublicId orderId) {
        return locations.find(tenantId, orderId)
                .map(track -> time.now().isBefore(track.retentionExpiresAt()) ? track : track.anonymized(track.version()))
                .map(track -> new LocationSummary(track.status().name(), track.anomalyReason(),
                        display(track.lastPoint()), displayLng(track.lastPoint()), track.lastReportAt(),
                        track.firstPoint() == null ? null : track.firstPoint().capturedAt(),
                        track.retentionExpiresAt(), true))
                .orElseGet(() -> new LocationSummary(ErrandLocationStatus.CONSENT_REQUIRED.name(), null,
                        null, null, null, null, null, false));
    }

    /** 保留到期匿名化（清理任务）：坐标删除、状态事实保留。 */
    public void anonymizeExpired() {
        com.feige.v2.kernel.pagination.CursorPage<ErrandLocationTrack> page =
                locations.findExpiredBefore(time.now(), null, 100);
        for (ErrandLocationTrack track : page.items()) {
            locations.compareAndSet(track.anonymized(track.version() + 1), track.version());
        }
    }

    /**
     * 过期扫描（STALE 标记）：生产调用方是 {@code ErrandLocationSweepWorker}
     * （feige-bootstrap，{@code @Scheduled} 默认每 60s 一轮，与超时分发器同款薄壳）。
     *
     * <p>此前本方法与 {@link #anonymizeExpired()} 都没有生产调用方，
     * 于是 {@code ErrandLocationStatus.STALE} 永远不会产生、{@code locationHealthy()} 的异常分支
     * 形同虚设（P1-8）。接线后定位异常才真正能阻断自动完结；对应的前端缺口见 P2-12
     * （骑手切后台返回必须恢复上报，否则会被自己“失联”）。
     *
     * <p>失联阈值按校（V147）而这条扫描跨校：SQL 用全局最小阈值取候选，再逐行按本校阈值裁决。
     * 游标必须翻到底——只看第一页时，还没到本校阈值的候选会把真正失联的轨迹挤出页面。
     */
    public void markStaleSweep() {
        LongFunction<ErrandOperationSettings> perTenant = operations;
        Instant now = time.now();
        Duration floor = perTenant == null ? thresholds.staleAfter()
                : Duration.ofMinutes(ErrandOperationSettings.LOCATION_STALE_MIN_MINUTES);
        Map<Long, Duration> staleAfterByTenant = new HashMap<>();
        String cursor = null;
        for (int page = 0; page < STALE_SWEEP_MAX_PAGES; page++) {
            com.feige.v2.kernel.pagination.CursorPage<ErrandLocationTrack> candidates =
                    locations.findStaleBefore(now.minus(floor), cursor, STALE_SWEEP_PAGE_SIZE);
            for (ErrandLocationTrack track : candidates.items()) {
                Duration staleAfter = perTenant == null ? floor : staleAfterByTenant.computeIfAbsent(track.tenantId(),
                        tenant -> Duration.ofMinutes(perTenant.apply(tenant).locationStaleMinutes()));
                if (track.lastReportAt().plus(staleAfter).isAfter(now)) {
                    continue;
                }
                locations.compareAndSet(
                        track.withStatus(ErrandLocationStatus.STALE, "NO_REPORT", track.version() + 1),
                        track.version());
            }
            if (!candidates.hasMore()) {
                return;
            }
            cursor = candidates.nextCursor();
        }
    }

    // ------------------------------------------------------------------ 内部

    private int jumpMetersOf(long tenantId) {
        LongFunction<ErrandOperationSettings> perTenant = operations;
        return perTenant == null ? thresholds.jumpMeters() : perTenant.apply(tenantId).locationJumpMeters();
    }

    private Point validatePoint(double latitude, double longitude, int accuracyMeters, Instant capturedAt) {
        Objects.requireNonNull(capturedAt, "capturedAt");
        // 坐标合法性是定位事实的第一道门槛（P2-20）：契约、DTO、应用层、领域层四层原先全部缺失，
        // 于是任意 double（含 NaN / ±Infinity）都能落库成"可信定位"。NaN 与 ±Infinity 会被这两个
        // 比较天然挡下（NaN 的任何比较皆为 false），无需额外分支。
        Invariant.check(latitude >= -90.0 && latitude <= 90.0, ErrorCode.ERRAND_LOCATION_REJECTED,
                "纬度超出合法范围（-90 ~ 90）");
        Invariant.check(longitude >= -180.0 && longitude <= 180.0, ErrorCode.ERRAND_LOCATION_REJECTED,
                "经度超出合法范围（-180 ~ 180）");
        Invariant.check(accuracyMeters >= 0, ErrorCode.ERRAND_LOCATION_REJECTED,
                "定位精度不能为负: " + accuracyMeters);
        Invariant.check(accuracyMeters <= thresholds.maxAccuracyMeters(), ErrorCode.ERRAND_LOCATION_REJECTED,
                "定位精度 " + accuracyMeters + "m 超过上限 " + thresholds.maxAccuracyMeters() + "m，拒绝可信采信");
        Instant now = time.now();
        Invariant.check(!capturedAt.isAfter(now.plus(thresholds.capturedAtMaxSkew()))
                        && !capturedAt.isBefore(now.minus(thresholds.capturedAtMaxSkew())),
                ErrorCode.ERRAND_LOCATION_REJECTED, "定位时刻与服务端时间偏差超限，疑似设备时间作弊");
        return new Point(latitude, longitude, accuracyMeters, capturedAt);
    }

    private static Double display(Point point) {
        return point == null ? null : round(point.latitude(), 3);
    }

    private static Double displayLng(Point point) {
        return point == null ? null : round(point.longitude(), 3);
    }

    private static double round(double value, int decimals) {
        double factor = Math.pow(10, decimals);
        return Math.round(value * factor) / factor;
    }
}
