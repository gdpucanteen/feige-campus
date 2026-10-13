package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 骑手档案的完整读视图：自助半区 + 平台半区，两个半区各自独立演进，合在同一条行记录上。
 *
 * <p>本类型只出现在<b>读</b>路径。写路径的入参是 {@link RiderSelfService}（没有平台字段可传），
 * 因此"读到的对象"与"能写的对象"不是同一个类型，这是刻意的：
 * 否则任何一次 {@code save(profile)} 都会顺手把平台半区按内存里的旧值覆盖回去。
 *
 * <p>{@link #stateAt(Instant)} 是派生的：库里没有任何一列表达"骑手当前处于什么阶段"，
 * 因为停用是带截止时刻的时间事实、审批是 {@code approved_at} 是否非空的事实，
 * 再存一个 state 列就等于给同一件事第二个真源。
 */
public record RiderProfile(RiderSelfService selfService, RiderQualification qualification) {

    public static final String AGGREGATE_TYPE = RiderSelfService.AGGREGATE_TYPE;

    public RiderProfile {
        selfService = Objects.requireNonNull(selfService, "selfService");
        qualification = Objects.requireNonNull(qualification, "qualification");
    }

    /** 契约 {@code RiderProfile.userId}。 */
    public PublicId riderId() {
        return selfService.riderId();
    }

    public long tenantId() {
        return selfService.tenantId();
    }

    /** 整行乐观锁版本（自助侧与平台侧共用同一列，因此两侧写入互相可见）。 */
    public long version() {
        return selfService.version();
    }

    /**
     * 骑手生命周期阶段（契约 {@code RiderProfile.state}）。
     *
     * <p>契约另有一个 {@code NONE}，含义是"还没有档案行"——V2 由 {@code GET /errand/riders/me}
     * 的 404 分支表达，因此这里不产出 NONE：一个永远取不到的枚举值会让后来人以为存在
     * "空档案行"这种状态并去写它。
     */
    public enum State {
        PENDING, ACTIVE, SUSPENDED, DENIED
    }

    /** 判定顺序即语义优先级：被驳回 → 待审；停用期内 → 停用；否则可接单。 */
    public State stateAt(Instant at) {
        if (qualification.denied()) {
            return State.DENIED;
        }
        if (!qualification.approved()) {
            return State.PENDING;
        }
        return qualification.suspendedAt(at) ? State.SUSPENDED : State.ACTIVE;
    }
}
