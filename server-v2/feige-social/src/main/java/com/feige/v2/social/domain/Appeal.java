package com.feige.v2.social.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容治理申诉聚合（W2-I-P1-002 收口）：作者对被治理目标（内容 HIDDEN/collapsed、
 * 评论举报折叠）提交申诉，管理端裁决成立（反转治理）或维持（终态留档）。
 *
 * <p>状态机：OPEN → UPHELD/REJECTED，终态不可翻转（服务层+聚合双守卫）。OPEN 唯一由
 * 生成列唯一键（uk_appeal_open）压并发，服务层顺序判重转"已有申诉"重放语义。
 * SLA：due_at = 提交 + 7 天（PM 拍板），管理端按 due_at 推进队列。
 */
public final class Appeal {

    /** 裁决 SLA（PM 决策：7 天）。 */
    public static final Duration DECISION_SLA = Duration.ofDays(7);

    public enum TargetType {
        CONTENT, COMMENT
    }

    public enum Status {
        OPEN, UPHELD, REJECTED
    }

    private final PublicId appealId;
    private final long tenantId;
    private final TargetType targetType;
    private final PublicId targetId;
    private final PublicId appellantId;
    /** 提交时目标的治理状态快照（HIDDEN/COLLAPSED/HIDDEN_BY_REPORT…），裁决追溯用。 */
    private final String originalState;
    private final String reason;
    private Status status;
    private PublicId decidedBy;
    private Instant decidedAt;
    private String decisionReason;
    private final Instant dueAt;
    private final Instant createdAt;
    private Instant updatedAt;
    private long version;

    Appeal(PublicId appealId, long tenantId, TargetType targetType, PublicId targetId,
           PublicId appellantId, String originalState, String reason, Status status,
           PublicId decidedBy, Instant decidedAt, String decisionReason,
           Instant dueAt, Instant createdAt, Instant updatedAt, long version) {
        this.appealId = Objects.requireNonNull(appealId, "appealId");
        this.tenantId = tenantId;
        this.targetType = Objects.requireNonNull(targetType, "targetType");
        this.targetId = Objects.requireNonNull(targetId, "targetId");
        this.appellantId = Objects.requireNonNull(appellantId, "appellantId");
        this.originalState = Objects.requireNonNull(originalState, "originalState");
        this.reason = Objects.requireNonNull(reason, "reason");
        this.status = Objects.requireNonNull(status, "status");
        // 裁决事实（2026-11-19 修复）：三个参数此前从未赋值——restore 重建时被静默丢弃，
        // 裁决后的列表/详情读回全部丢失 decidedAt/decisionReason（decide() 的内存态修改
        // 掩盖了这条构造器缺陷，任何跨请求的读回即现形）。
        this.decidedBy = decidedBy;
        this.decidedAt = decidedAt;
        this.decisionReason = decisionReason;
        this.dueAt = Objects.requireNonNull(dueAt, "dueAt");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = updatedAt == null ? createdAt : updatedAt;
        this.version = version;
    }

    /** 作者提交申诉（OPEN，SLA 固化）。理由 2~500 码点（与举报 detail 同级口径）。 */
    public static Appeal open(PublicId appealId, long tenantId, TargetType targetType, PublicId targetId,
                              PublicId appellantId, String originalState, String reason, Instant now) {
        return new Appeal(appealId, tenantId, targetType, targetId, appellantId, originalState,
                requireReason(reason), Status.OPEN, null, null, null,
                now.plus(DECISION_SLA), now, null, 1L);
    }

    /** 存储重建：信任记录（列校验在仓储映射层）。 */
    public static Appeal restore(PublicId appealId, long tenantId, TargetType targetType, PublicId targetId,
                                 PublicId appellantId, String originalState, String reason, Status status,
                                 PublicId decidedBy, Instant decidedAt, String decisionReason,
                                 Instant dueAt, Instant createdAt, Instant updatedAt, long version) {
        return new Appeal(appealId, tenantId, targetType, targetId, appellantId, originalState, reason,
                status, decidedBy, decidedAt, decisionReason, dueAt, createdAt, updatedAt, version);
    }

    /** 裁决（终态守卫）：upheld=true 成立（反转治理）/false 维持原判。 */
    public void decide(boolean upheld, PublicId deciderId, String reason, Instant now) {
        if (status != Status.OPEN) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of(
                    "申诉已裁决（" + status + "），不可再次裁决");
        }
        requireReason(reason);
        this.status = upheld ? Status.UPHELD : Status.REJECTED;
        this.decidedBy = Objects.requireNonNull(deciderId, "deciderId");
        this.decidedAt = now;
        this.decisionReason = reason;
        this.updatedAt = now;
        this.version++;
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("申诉/裁决理由不能为空");
        }
        String trimmed = reason.trim();
        if (trimmed.codePointCount(0, trimmed.length()) < 2
                || trimmed.codePointCount(0, trimmed.length()) > 500) {
            throw ErrorCode.VALIDATION_FAILED.of("申诉/裁决理由必须为 2~500 码点");
        }
        return trimmed;
    }

    // ---------------------------------------------------------------- getters

    public PublicId id() {
        return appealId;
    }

    public long tenantId() {
        return tenantId;
    }

    public TargetType targetType() {
        return targetType;
    }

    public PublicId targetId() {
        return targetId;
    }

    public PublicId appellantId() {
        return appellantId;
    }

    public String originalState() {
        return originalState;
    }

    public String reason() {
        return reason;
    }

    public Status status() {
        return status;
    }

    public Optional<PublicId> decidedBy() {
        return Optional.ofNullable(decidedBy);
    }

    public Optional<Instant> decidedAt() {
        return Optional.ofNullable(decidedAt);
    }

    public Optional<String> decisionReason() {
        return Optional.ofNullable(decisionReason);
    }

    public Instant dueAt() {
        return dueAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}