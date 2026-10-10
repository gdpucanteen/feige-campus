package com.feige.v2.identity.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 学校（租户）。
 *
 * <p>{@code schoolId} 沿用 contracts 里 {@code ActiveTenant.tenantId} 的 long 形态；
 * 对外暴露的其余标识（管理员、账号、认证记录）仍走 {@link PublicId}。
 *
 * <p>{@code latitude}/{@code longitude}（V78）：校区坐标，供注册页选校区与小程序
 * "定位到校"就近检测。NULL = 未配置坐标，客户端按"无坐标不参与就近检测"降级，
 * 不伪装成 (0, 0)。
 */
public record School(
        long schoolId,
        PublicId aggregateId,
        String name,
        SchoolStatus status,
        String encryptedDomainSuffix,
        Instant createdAt,
        Instant updatedAt,
        long version,
        MemberSwitchPolicy memberSwitchPolicy,
        BigDecimal latitude,
        BigDecimal longitude) {

    /**
     * 会员切校策略（V69）：LOCKED = 学生绑定本校后禁止切出（一个学校的学生不应来回看
     * 别的学校）；管理角色不受限。ALLOWED 保持既有行为，存量行由 V69 默认值带出。
     */
    public enum MemberSwitchPolicy {
        ALLOWED, LOCKED
    }

    public School {
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        DomainGuard.requireMaxLength(name, 64, ErrorCode.VALIDATION_FAILED, "学校名称");
        if (schoolId <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("学校 ID 必须为正: " + schoolId);
        }
        if (version < 1) {
            throw new IllegalStateException("School version 必须 >= 1");
        }
        if (memberSwitchPolicy == null) {
            // V69 之前的调用方/测试不感知该字段：归一为既有行为，不逼每个构造点改签名。
            memberSwitchPolicy = MemberSwitchPolicy.ALLOWED;
        }
        if (latitude != null && latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0) {
            throw ErrorCode.VALIDATION_FAILED.of("纬度超出 [-90, 90]: " + latitude);
        }
        if (longitude != null && longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0) {
            throw ErrorCode.VALIDATION_FAILED.of("经度超出 [-180, 180]: " + longitude);
        }
        // 与 DECIMAL(9,6) 列同刻度归一：入库/读回/合并比较都用同一把尺，浮点字面量不再抖动。
        latitude = latitude == null ? null : latitude.setScale(6, RoundingMode.HALF_UP);
        longitude = longitude == null ? null : longitude.setScale(6, RoundingMode.HALF_UP);
    }

    public static School open(long schoolId, PublicId aggregateId, String name, String domainSuffix, Instant now) {
        return open(schoolId, aggregateId, name, domainSuffix, MemberSwitchPolicy.LOCKED, now);
    }

    /**
     * 开学（新建校区）。产品默认 LOCKED：新校区按"绑定即锁定"交付，要放开由管理端显式改。
     */
    public static School open(long schoolId, PublicId aggregateId, String name, String domainSuffix,
                              MemberSwitchPolicy memberSwitchPolicy, Instant now) {
        return open(schoolId, aggregateId, name, domainSuffix, memberSwitchPolicy, null, null, now);
    }

    /**
     * 开学（新建校区，V78 带坐标）：坐标可空，直接随首版聚合落库——insert 要求 fresh version，
     * 不能靠 withCoordinates 事后补（那会把新校区凭空顶到 v2）。
     */
    public static School open(long schoolId, PublicId aggregateId, String name, String domainSuffix,
                              MemberSwitchPolicy memberSwitchPolicy, BigDecimal latitude, BigDecimal longitude,
                              Instant now) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(memberSwitchPolicy, "memberSwitchPolicy");
        return new School(schoolId, aggregateId, name.trim(), SchoolStatus.ACTIVE, domainSuffix, now, now, 1L,
                memberSwitchPolicy, latitude, longitude);
    }

    public School changeStatus(SchoolStatus next, PublicId operatorId, String reason, Instant now) {
        DomainGuard.requireNotNull(next, ErrorCode.VALIDATION_FAILED, "学校状态");
        DomainGuard.requireNotNull(operatorId, ErrorCode.VALIDATION_FAILED, "操作者");
        DomainGuard.requireText(reason, ErrorCode.VALIDATION_FAILED, "状态变更原因");
        return new School(schoolId, aggregateId, name, next, encryptedDomainSuffix, createdAt, now, version + 1,
                memberSwitchPolicy, latitude, longitude);
    }

    /** 切校策略调整：与状态变更同样走版本 CAS。 */
    public School changeMemberSwitchPolicy(MemberSwitchPolicy next, Instant now) {
        DomainGuard.requireNotNull(next, ErrorCode.VALIDATION_FAILED, "切校策略");
        // 传参数 next 而不是字段 memberSwitchPolicy：传字段等于"改了个寂寞"，
        // 管理端切 LOCKED 永远落回 ALLOWED（V78 单测抓到的真实缺陷）。
        return new School(schoolId, aggregateId, name, status, encryptedDomainSuffix, createdAt, now, version + 1,
                next, latitude, longitude);
    }

    /**
     * 坐标调整（V78）：与状态变更同样走版本 CAS。两个分量都按传入值整体生效
     * （null = 清除/留空）；"只改一个分量"的合并语义由应用服务负责。
     */
    public School withCoordinates(BigDecimal latitude, BigDecimal longitude, Instant now) {
        Objects.requireNonNull(now, "now");
        return new School(schoolId, aggregateId, name, status, encryptedDomainSuffix, createdAt, now, version + 1,
                memberSwitchPolicy, latitude, longitude);
    }

    /** LOCKED 时非管理角色禁止切出本校。 */
    public boolean memberSwitchLocked() {
        return memberSwitchPolicy == MemberSwitchPolicy.LOCKED;
    }

    public void requireAcceptsWrites() {
        DomainGuard.requireState(status.acceptsWrites(), ErrorCode.TENANT_DISABLED,
                "学校 " + schoolId + " 当前状态 " + status + " 不接受写入");
    }

    public boolean active() {
        return status == SchoolStatus.ACTIVE;
    }
}
