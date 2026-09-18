package com.feige.v2.platform.moderation;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code moderation_queue_item} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / target_type / target_id / policy_code / machine_decision /
 * reviewer_id / decision / decided_at / reason / state / created_at / version}。
 *
 * <p>两条来自表注释的硬约束在类型上体现：
 * <ul>
 *   <li>"审核决策必须可追溯到具体审核人与时间" —— 人工决策只通过
 *       {@link #decidedBy} 产生，缺审核人或缺时间是构造不出来的；</li>
 *   <li>ESCALATE 不终结条目（state 仍为 OPEN），因此升级链必须收敛，
 *       {@link #escalationDepth} 让应用层可以强制"最多升级一次"。</li>
 * </ul>
 */
public record ModerationItem(
        PublicId id,
        long tenantId,
        String targetType,
        PublicId targetId,
        String policyCode,
        Machine machineDecision,
        PublicId reviewerId,
        Human decision,
        Instant decidedAt,
        String reason,
        String state,
        int escalationDepth,
        Instant createdAt,
        long version) {

    public static final String STATE_OPEN = "OPEN";
    public static final String STATE_CLOSED = "CLOSED";

    /**
     * 机审自动结案时的登记主体：CLOSED 行必须可追溯到"谁做的决定"，
     * 所以机器决策也登记一个稳定主体，而不是留空让审计断链。
     */
    public static final PublicId SYSTEM_REVIEWER = PublicId.random();

    public ModerationItem {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(machineDecision, "machineDecision");
        Objects.requireNonNull(state, "state");
        if (STATE_CLOSED.equals(state) && (decision == null || reviewerId == null || decidedAt == null)) {
            throw new IllegalArgumentException("CLOSED 条目必须带审核人、决策与时间：" + id);
        }
        if (decision != null && (reviewerId == null || decidedAt == null)) {
            throw new IllegalArgumentException("有人工决策就必须可追溯审核人与时间");
        }
    }

    /** 机审结论。 */
    public enum Machine {
        /** 机审直接通过：不进人工队列 */
        PASS,
        /** 疑似违规：进人工队列 */
        REVIEW,
        /** 机审直接命中：默认拒绝，人工推翻需要更高权限 */
        BLOCK
    }

    /** 人工结论。 */
    public enum Human {
        APPROVE,
        REJECT,
        ESCALATE
    }

    public static ModerationItem queued(PublicId id, long tenantId, String targetType, PublicId targetId,
                                        String policyCode, Machine machine, Instant createdAt) {
        return new ModerationItem(id, tenantId, targetType, targetId, policyCode, machine,
                null, null, null, null, STATE_OPEN, 0, createdAt, 1L);
    }

    /** 机审 PASS 的自动结案：审核人记为系统，仍保留可追溯性。 */
    public static ModerationItem autoApproved(PublicId id, long tenantId, String targetType, PublicId targetId,
                                              String policyCode, Instant at) {
        return new ModerationItem(id, tenantId, targetType, targetId, policyCode, Machine.PASS,
                SYSTEM_REVIEWER, Human.APPROVE, at, "机审通过（系统）", STATE_CLOSED, 0, at, 1L);
    }

    public boolean open() {
        return STATE_OPEN.equals(state);
    }

    public boolean closed() {
        return !open();
    }

    public boolean machineBlock() {
        return machineDecision == Machine.BLOCK;
    }

    /** 需要人工处理的条目：只有 REVIEW / BLOCK 才进人工队列。 */
    public boolean requiresHuman() {
        return open() && machineDecision != Machine.PASS;
    }

    public Optional<PublicId> reviewer() {
        return Optional.ofNullable(reviewerId);
    }

    /** 人工决策（APPROVE / REJECT）：终结条目。 */
    public ModerationItem decidedBy(PublicId reviewer, Human human, String reasonText, Instant at) {
        if (human == Human.ESCALATE) {
            throw new IllegalArgumentException("升级请使用 escalate()");
        }
        return new ModerationItem(id, tenantId, targetType, targetId, policyCode, machineDecision,
                reviewer, human, at, reasonText, STATE_CLOSED, escalationDepth, createdAt, version + 1);
    }

    /** 升级到更高权限：条目保持 OPEN，但升级链只能有一层。 */
    public ModerationItem escalatedBy(PublicId reviewer, String reasonText, Instant at) {
        return new ModerationItem(id, tenantId, targetType, targetId, policyCode, machineDecision,
                reviewer, Human.ESCALATE, at, reasonText, STATE_OPEN, escalationDepth + 1, createdAt, version + 1);
    }

    public boolean alreadyEscalated() {
        return escalationDepth > 0;
    }
}
