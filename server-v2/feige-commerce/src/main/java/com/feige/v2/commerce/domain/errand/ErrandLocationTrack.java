package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 定位轨迹事实：一个订单一条（同意 + 首点 + 末点 + 状态）。
 * 精确坐标只落本表；对外一律按 viewer 与配置给摘要/取整精度，不直接下发原始坐标给无关方。
 * 保留到期后坐标列由清理任务删除（匿名化保留状态事实）。
 */
public record ErrandLocationTrack(
        PublicId orderId,
        long tenantId,
        PublicId riderId,
        int consentVersion,
        String consentTextVersion,
        Instant consentedAt,
        Point firstPoint,
        Point lastPoint,
        ErrandLocationStatus status,
        String anomalyReason,
        Instant lastReportAt,
        Instant retentionExpiresAt,
        long version) {

    /** 单个定位点。坐标经服务端校验（时间窗/精度上限/参与关系）后才允许进入本表。 */
    public record Point(double latitude, double longitude, int accuracyMeters, Instant capturedAt) {

        public Point {
            if (latitude < -90 || latitude > 90) {
                throw ErrorCode.ERRAND_LOCATION_REJECTED.of("纬度越界: " + latitude);
            }
            if (longitude < -180 || longitude > 180) {
                throw ErrorCode.ERRAND_LOCATION_REJECTED.of("经度越界: " + longitude);
            }
            if (accuracyMeters < 0) {
                throw ErrorCode.ERRAND_LOCATION_REJECTED.of("定位精度非法: " + accuracyMeters);
            }
            capturedAt = Objects.requireNonNull(capturedAt, "capturedAt");
        }

        /** 两点间的粗略地表距离（米，haversine 近似；只服务跳点检测，不做地理计算）。 */
        public double distanceMetersTo(Point other) {
            double earthRadiusM = 6_371_000d;
            double dLat = Math.toRadians(other.latitude - latitude);
            double dLng = Math.toRadians(other.longitude - longitude);
            double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                    + Math.cos(Math.toRadians(latitude)) * Math.cos(Math.toRadians(other.latitude))
                    * Math.sin(dLng / 2) * Math.sin(dLng / 2);
            return 2 * earthRadiusM * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        }
    }

    public ErrandLocationTrack {
        orderId = Objects.requireNonNull(orderId, "orderId");
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "定位轨迹缺少租户归属");
        riderId = Objects.requireNonNull(riderId, "riderId");
        Invariant.check(consentVersion >= 1, ErrorCode.ERRAND_LOCATION_CONSENT_REQUIRED, "定位同意版本非法");
        consentTextVersion = Invariant.requireText(consentTextVersion, ErrorCode.VALIDATION_FAILED,
                "定位同意文本版本不能为空");
        consentedAt = Objects.requireNonNull(consentedAt, "consentedAt");
        status = Objects.requireNonNull(status, "status");
        lastReportAt = Objects.requireNonNull(lastReportAt, "lastReportAt");
        retentionExpiresAt = Objects.requireNonNull(retentionExpiresAt, "retentionExpiresAt");
    }

    public static ErrandLocationTrack begin(PublicId orderId, long tenantId, PublicId riderId, int consentVersion,
                                            String consentTextVersion, Instant consentedAt, Point firstPoint,
                                            Instant retentionExpiresAt) {
        Objects.requireNonNull(firstPoint, "firstPoint");
        return new ErrandLocationTrack(orderId, tenantId, riderId, consentVersion, consentTextVersion,
                consentedAt, firstPoint, firstPoint, ErrandLocationStatus.ACTIVE, null, firstPoint.capturedAt(),
                retentionExpiresAt, 1L);
    }

    /** 追加一个有效点：末点与状态推进；跳点检测由应用服务判定后传入 status/anomaly。 */
    public ErrandLocationTrack withPoint(Point next, ErrandLocationStatus nextStatus, String anomalyReason,
                                         long nextVersion) {
        Objects.requireNonNull(next, "next");
        return new ErrandLocationTrack(orderId, tenantId, riderId, consentVersion, consentTextVersion,
                consentedAt, firstPoint, next, nextStatus, anomalyReason, next.capturedAt(),
                retentionExpiresAt, nextVersion);
    }

    /** 只推进状态（STALE/JUMP/网络不可用），坐标保持末点不变。 */
    public ErrandLocationTrack withStatus(ErrandLocationStatus nextStatus, String anomalyReason, long nextVersion) {
        return new ErrandLocationTrack(orderId, tenantId, riderId, consentVersion, consentTextVersion,
                consentedAt, firstPoint, lastPoint, nextStatus, anomalyReason, lastReportAt,
                retentionExpiresAt, nextVersion);
    }

    /**
     * 中转交接：轨迹随订单改挂到承接骑手名下。同意事实、首末点与保留期都保留——轨迹是订单的履约事实，
     * 不是骑手的个人数据；不改挂，新骑手上报会被"轨迹不属于当前骑手"拒掉（403）。
     */
    public ErrandLocationTrack withRider(PublicId nextRiderId, long nextVersion) {
        return new ErrandLocationTrack(orderId, tenantId, Objects.requireNonNull(nextRiderId, "nextRiderId"),
                consentVersion, consentTextVersion, consentedAt, firstPoint, lastPoint, status, anomalyReason,
                lastReportAt, retentionExpiresAt, nextVersion);
    }

    /** 承接骑手重新授权时，开启其独立轨迹时段并以新同意首点开始记录。 */
    public ErrandLocationTrack withHandoffConsent(PublicId nextRiderId, int nextConsentVersion,
                                                   String nextConsentTextVersion, Instant nextConsentedAt,
                                                   Point firstPoint, long nextVersion) {
        Objects.requireNonNull(firstPoint, "firstPoint");
        return new ErrandLocationTrack(orderId, tenantId, Objects.requireNonNull(nextRiderId, "nextRiderId"),
                nextConsentVersion, nextConsentTextVersion, nextConsentedAt, firstPoint, firstPoint,
                ErrandLocationStatus.ACTIVE, null, firstPoint.capturedAt(), retentionExpiresAt, nextVersion);
    }


    /** 保留到期匿名化：坐标清空，状态事实保留（审计仍能回答"异常是否处理过"）。 */
    public ErrandLocationTrack anonymized(long nextVersion) {
        return new ErrandLocationTrack(orderId, tenantId, riderId, consentVersion, consentTextVersion,
                consentedAt, null, null, ErrandLocationStatus.STOPPED, anomalyReason, lastReportAt,
                retentionExpiresAt, nextVersion);
    }

    public boolean healthy() {
        return status.healthy();
    }
}
