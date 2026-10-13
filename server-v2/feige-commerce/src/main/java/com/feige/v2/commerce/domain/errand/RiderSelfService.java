package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 骑手档案的<b>自助半区</b>：骑手本人可声明的服务区域、出行方式、在线开关与条款接受版本。
 *
 * <p>这个类型是"越权面"的结构化答案：它<b>不含</b>资质等级、审批人、停用截止时间、可服务时段
 * 任何一项（那些在 {@link RiderQualification} 里，且 V2 没有任何写它的端口方法）。
 * 因此自助用例即使写错，也没有一个 setter 能让它把 BASIC 改成 PRO。
 *
 * <p>{@code state}（契约 RiderProfile.state）不在这里：它由"有没有档案行 + approved_at +
 * suspended_until"在读取时派生（见 {@link RiderProfile#stateAt}），存一个布尔或枚举位就会
 * 出现"平台已停用而自助行仍写着 ACTIVE"的两份真源。
 *
 * <p>{@code version} 是整行（含平台半区）的乐观锁版本：两侧都递增它，因此并发时互相可见。
 */
public record RiderSelfService(
        PublicId riderId,
        long tenantId,
        List<String> serviceAreas,
        VehicleType vehicleType,
        boolean online,
        String acceptedTermsVersion,
        Instant updatedAt,
        long version) {

    public static final String AGGREGATE_TYPE = "errand_rider_profile";

    /** 契约 {@code RiderProfile.serviceAreas} 最多 20 项。 */
    private static final int MAX_AREAS = 20;

    /** 每项 ≤64 字，与契约 {@code maxLength: 64} 和 V18 列宽一致。 */
    private static final int MAX_AREA_CHARS = 64;

    /** 契约 {@code acceptedTermsVersion} 的 maxLength。 */
    private static final int MAX_TERMS_VERSION_CHARS = 32;

    public RiderSelfService {
        riderId = Objects.requireNonNull(riderId, "riderId");
        serviceAreas = List.copyOf(normalizeAreas(serviceAreas));
        acceptedTermsVersion = normalizeTerms(acceptedTermsVersion);
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt").truncatedTo(ChronoUnit.MICROS);
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "骑手档案缺少租户归属");
        Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "骑手档案版本必须从 1 起: " + version);
    }

    /**
     * 首次自助建档：版本从 1 起，且不带任何平台侧事实。
     *
     * <p>适配器会把这一条落到"资质 BASIC + 未审批 + 未停用"的行上（写死在 SQL 里，见
     * {@code RiderProfileRepository#insert}）——本记录没有那些字段可传，所以建档动作本身
     * 无法把自己审批通过。
     *
     * @param online 建档时就可以是 true：自助建档与"上线接单"出自同一次用户操作，
     *               强制先 false 再改一次会让 PUT 的语义变成"至少两次写入才生效"
     */
    public static RiderSelfService enroll(PublicId riderId, long tenantId, List<String> serviceAreas,
                                          VehicleType vehicleType, boolean online, String acceptedTermsVersion,
                                          Instant at) {
        return new RiderSelfService(riderId, tenantId, serviceAreas, vehicleType, online, acceptedTermsVersion, at,
                1L);
    }

    /** 全量替换自助档案（契约 PUT 语义）：未提交在线开关时保持原值由调用方显式传入。 */
    public RiderSelfService replace(List<String> nextAreas, VehicleType nextVehicle, Boolean nextOnline, Instant at) {
        return new RiderSelfService(riderId, tenantId, nextAreas, nextVehicle == null ? vehicleType : nextVehicle,
                nextOnline == null ? online : nextOnline, acceptedTermsVersion, at, version + 1);
    }

    /** 接受条款（提交材料的副产物）：只动条款版本，其余自助事实原样保留。 */
    public RiderSelfService acceptTerms(String termsVersion, Instant at) {
        return new RiderSelfService(riderId, tenantId, serviceAreas, vehicleType, online, termsVersion, at,
                version + 1);
    }

    /**
     * 契约字段 {@code online} 与"骑手资格"是两件事：资格由审批/停用/校园/时段/等级决定，
     * 而这里是骑手自己的开关。但自 P2-27 起它**确实产生行为**——关掉它，
     * {@code JooqRiderEligibility} 的接单判定就返回 {@code RIDER_OFFLINE}。
     * 端上的"接单中/已下线"因此是对系统行为的真实陈述，不再是装饰性标签。
     */
    public enum VehicleType {
        ON_FOOT, BICYCLE, ELECTRIC, CAR
    }

    /**
     * 区域清单归一化：CSV 是本记录的持久形态，所以逗号必须被禁掉——
     * 否则"东门,西门"这样一个区域名会把一行读出成两项，且没有人会报错。
     */
    private static List<String> normalizeAreas(List<String> areas) {
        List<String> source = areas == null ? List.of() : areas;
        Invariant.check(source.size() <= MAX_AREAS, ErrorCode.VALIDATION_FAILED,
                "服务区域最多 " + MAX_AREAS + " 项，收到 " + source.size());
        return source.stream().map(area -> {
            String normalized = area == null ? "" : area.strip();
            Invariant.check(!normalized.isEmpty(), ErrorCode.VALIDATION_FAILED, "服务区域不能是空串");
            Invariant.check(normalized.length() <= MAX_AREA_CHARS, ErrorCode.VALIDATION_FAILED,
                    "单个服务区域最多 " + MAX_AREA_CHARS + " 字，收到 " + normalized.length());
            Invariant.check(normalized.indexOf(',') < 0, ErrorCode.VALIDATION_FAILED,
                    "服务区域不能包含逗号（CSV 落库的分隔符）: " + normalized);
            return normalized;
        }).distinct().toList();
    }

    private static String normalizeTerms(String termsVersion) {
        if (termsVersion == null || termsVersion.isBlank()) {
            return null;
        }
        String normalized = termsVersion.strip();
        Invariant.check(normalized.length() <= MAX_TERMS_VERSION_CHARS, ErrorCode.VALIDATION_FAILED,
                "条款版本最多 " + MAX_TERMS_VERSION_CHARS + " 字，收到 " + normalized.length());
        return normalized;
    }
}
