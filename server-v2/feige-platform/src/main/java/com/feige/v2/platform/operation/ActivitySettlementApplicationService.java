package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.ActivityRepository;
import com.feige.v2.platform.port.ActivitySignupRepository;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 活动结算封账（V161，契约 {@code POST /api/v2/admin/activities/{activityId}/settle}）。
 *
 * <p><b>结算表达什么</b>：一场报名型活动在 {@code end_at} 之后，管理员确认"这场活动办完了"，
 * 活动从 OPEN/FULL/CLOSED 落到 SETTLED，同时把报名/候补/签到/取消/失效/待支付六类计数固定成
 * 回执与审计里的封账快照。它不是"再收一次钱"：票款在报名支付成功时已经通过
 * {@code ActivityTicketPaymentSupport} 进学校收入户，取消已走原路全额退款；本用例只封账，
 * 不虚构资金划转，也不把"看起来结算了、钱没动"写进任何一行。
 *
 * <p><b>为什么有四道闸</b>：
 * <ol>
 *   <li>必须 {@code now >= endsAt}——提前结算会让仍在进行的活动失去报名/签到能力；</li>
 *   <li>必须没有 PENDING_PAYMENT 锁座——那些座位随时可能变成有效票，封账不能把"可能"当成"没有"；</li>
 *   <li>CANCELLED 不能结算——取消已逐笔作废并发起退款，两份互斥事实不能叠加；</li>
 *   <li>已 SETTLED 幂等返回现状，不推进版本、不重复记账。</li>
 * </ol>
 *
 * <p>调用方必须把本用例放在事务里（控制器 {@code unitOfWork.inTransaction}）：状态 CAS 与审计要么同成，
 * 要么同败。
 */
public class ActivitySettlementApplicationService {

    private final ActivityRepository activities;
    private final ActivitySignupRepository signups;
    private final OperationAuditGateway audit;
    private final TimeProvider time;

    public ActivitySettlementApplicationService(ActivityRepository activities, ActivitySignupRepository signups,
                                                OperationAuditGateway audit, TimeProvider time) {
        this.activities = Objects.requireNonNull(activities, "activities");
        this.signups = Objects.requireNonNull(signups, "signups");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 封账回执：结算后的活动 + 六类报名计数。 */
    public record SettlementReceipt(Activity activity, ActivitySignupRepository.SignupCounts counts) {
    }

    public SettlementReceipt settle(ActiveTenant tenant, PublicId id) {
        Objects.requireNonNull(tenant, "tenant");
        requireAdmin(tenant);
        Instant now = time.now();
        Activity current = byId(tenant, id);
        ActivitySignupRepository.SignupCounts counts = signups.countsOf(tenant.tenantId(), id);
        if (Activity.STATE_SETTLED.equals(current.state())) {
            // 重试/双击/网络丢包后的重放：返回同一份封账事实，不重复写审计、不推进版本
            return new SettlementReceipt(current, counts);
        }
        require(!Activity.STATE_CANCELLED.equals(current.state()), ErrorCode.CONFLICT,
                "已取消活动不可结算（取消已作废报名并发起退款）");
        require(!Activity.STATE_DRAFT.equals(current.state()), ErrorCode.CONFLICT,
                "未开放活动不可结算，当前 state=" + current.state());
        require(!now.isBefore(current.endsAt()), ErrorCode.CONFLICT,
                "活动尚未结束，不能结算（结束时刻 " + current.endsAt() + "）");
        require(counts.pendingPayment() == 0, ErrorCode.CONFLICT,
                "仍有 " + counts.pendingPayment() + " 笔待支付锁座，需等待支付确认或锁座超时后再结算");
        Activity next = current.settled(now);
        if (!activities.updateState(next, current.version())) {
            throw ErrorCode.CONFLICT.of("活动已被他人修改，请刷新后重试");
        }
        audit.append(new OperationAuditGateway.OperationAuditEntry(PublicId.random(), tenant.tenantId(),
                tenant.actorId(), tenant.role(), AdminAuditService.SensitiveAction.ACTIVITY_SETTLE.actionCode(),
                "activity", next.id(),
                "state=" + current.state() + " signedUp=" + current.signedUpCount() + " counts=" + summary(counts),
                "state=" + next.state() + " settledAt=" + next.settledAt() + " counts=" + summary(counts),
                null, null, null, null, now, OperationAuditGateway.Outcome.ALLOWED));
        return new SettlementReceipt(next.withVersion(current.version() + 1), counts);
    }

    private Activity byId(ActiveTenant tenant, PublicId id) {
        Activity activity = activities.findById(id)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("活动不存在: " + id));
        tenant.requireSameTenant(activity.tenantId());
        return activity;
    }

    private static String summary(ActivitySignupRepository.SignupCounts counts) {
        return "{signedUp=" + counts.signedUp() + ",checkedIn=" + counts.checkedIn()
                + ",waitlisted=" + counts.waitlisted() + ",cancelled=" + counts.cancelled()
                + ",expired=" + counts.expired() + ",pendingPayment=" + counts.pendingPayment() + "}";
    }

    private static void requireAdmin(ActiveTenant tenant) {
        if (!tenant.isAdmin()) {
            throw ErrorCode.ACCESS_DENIED.of("执行 活动结算 需要管理员角色");
        }
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }
}
