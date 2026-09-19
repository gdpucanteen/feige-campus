package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 骑手自助提交的一份资质材料（{@code errand_rider_document} 的一行）。
 *
 * <p>本记录只持有<b>媒体对象引用</b>：材料图片本体在媒体上下文里，走独立 ACL，只有签名 URL 可见
 * （与 {@code student_verification.evidence_object_key} 同一口径）。把图片字节或 URL 抄进交易域
 * 就会造出第二个 ACL 出口——签名过期、跨校可读这些问题都得重解一遍。
 *
 * <p>撤回不删行：{@link State#WITHDRAWN} + {@code withdrawnAt} 保留"曾经提交过哪一份材料"的事实，
 * 供审批追溯；重新提交同一类型则整行替换（{@link #resubmit}），因此 {@code (riderId, type)} 的
 * 唯一一行永远表示该类型的当前记录。
 */
public record RiderDocument(
        PublicId riderId,
        long tenantId,
        Type type,
        PublicId mediaId,
        State state,
        Instant submittedAt,
        Instant withdrawnAt,
        Instant updatedAt,
        long version) {

    public RiderDocument {
        riderId = Objects.requireNonNull(riderId, "riderId");
        type = Objects.requireNonNull(type, "type");
        mediaId = Objects.requireNonNull(mediaId, "mediaId");
        state = Objects.requireNonNull(state, "state");
        submittedAt = micros(Objects.requireNonNull(submittedAt, "submittedAt"));
        withdrawnAt = withdrawnAt == null ? null : micros(withdrawnAt);
        updatedAt = micros(Objects.requireNonNull(updatedAt, "updatedAt"));
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "骑手材料缺少租户归属");
        Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "骑手材料版本必须从 1 起: " + version);
        Invariant.check(state == State.SUBMITTED || withdrawnAt != null, ErrorCode.VALIDATION_FAILED,
                "已撤回的材料必须带撤回时刻");
        Invariant.check(state != State.SUBMITTED || withdrawnAt == null, ErrorCode.VALIDATION_FAILED,
                "在投材料不得带撤回时刻");
    }

    /** 首次提交某类材料。 */
    public static RiderDocument submit(PublicId riderId, long tenantId, Type type, PublicId mediaId, Instant at) {
        return new RiderDocument(riderId, tenantId, type, mediaId, State.SUBMITTED, at, null, at, 1L);
    }

    public boolean submitted() {
        return state == State.SUBMITTED;
    }

    /** 换一份材料重投：状态回到 SUBMITTED、撤回时刻清空、版本递增（调用方带旧版本做 CAS）。 */
    public RiderDocument resubmit(PublicId newMediaId, Instant at) {
        return new RiderDocument(riderId, tenantId, type, newMediaId, State.SUBMITTED, at, null, at, version + 1);
    }

    /** 撤回：只改状态与撤回时刻，媒体引用与提交时刻保留原值，否则历史事实就断了。 */
    public RiderDocument withdraw(Instant at) {
        Invariant.check(state == State.SUBMITTED, ErrorCode.CONFLICT, "该类型材料已是撤回态: " + type);
        return new RiderDocument(riderId, tenantId, type, mediaId, State.WITHDRAWN, submittedAt, at, at,
                version + 1);
    }

    /** 契约 {@code RiderEligibility.submittedDocuments} 与提交请求里 {@code documents[].type} 的取值集合。 */
    public enum Type {
        STUDENT_CARD, ID_CARD, HEALTH_CODE, VEHICLE_LICENSE
    }

    public enum State {
        SUBMITTED, WITHDRAWN
    }

    /** DATETIME(6) 只有微秒精度：构造期归零，内存值与库值从此相等。 */
    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
