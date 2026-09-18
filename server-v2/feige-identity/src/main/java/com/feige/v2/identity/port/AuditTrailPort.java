package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.DomainGuard;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 审计端口：谁在何时对什么做了什么，以及是放行还是拒绝。
 *
 * <p>拒绝也必须审计——"未授权切校被拒"这类事件是攻击面探测的唯一信号来源。
 * 实现方不得把 {@code reason} 之外的自由文本（口令、令牌、签名 URL、学号）写进审计行。
 */
public interface AuditTrailPort {

    void record(Fact fact);

    default void allow(ActiveTenant actor, String action, String targetType, String targetId,
                       String reason, Instant now, String traceId) {
        record(new AuditFact(actor.actorId(), actor.role(), actor.tenantId(), action, targetType, targetId,
                reason, now, traceId, Outcome.ALLOWED));
    }

    default void deny(ActiveTenant actor, String action, String targetType, String targetId,
                      String reason, Instant now, String traceId) {
        record(new AuditFact(actor.actorId(), actor.role(), actor.tenantId(), action, targetType, targetId,
                reason, now, traceId, Outcome.DENIED));
    }

    default void recordSystem(String actorLabel, long tenantId, String action, String targetType, String targetId,
                              String reason, Instant now, String traceId, Outcome outcome) {
        record(new SystemActorFact(actorLabel, tenantId, action, targetType, targetId, reason, now, traceId,
                outcome));
    }

    enum Outcome { ALLOWED, DENIED }

    /**
     * @param targetId 被操作对象的 PublicId 或租户 ID 字符串；绝不传口令、令牌或材料 URL
     */
    sealed interface Fact permits AuditFact, SystemActorFact {
        String action();

        Instant occurredAt();

        Outcome outcome();
    }

    record AuditFact(PublicId actorId,
                     ActorRole role,
                     long tenantId,
                     String action,
                     String targetType,
                     String targetId,
                     String reason,
                     Instant occurredAt,
                     String traceId,
                     Outcome outcome) implements Fact {

        public AuditFact {
            Objects.requireNonNull(actorId, "actorId");
            Objects.requireNonNull(occurredAt, "occurredAt");
            Objects.requireNonNull(outcome, "outcome");
            DomainGuard.requireText(action, ErrorCode.VALIDATION_FAILED, "审计动作");
            DomainGuard.requireText(targetType, ErrorCode.VALIDATION_FAILED, "审计对象类型");
            DomainGuard.requireMaxLength(reason == null ? "" : reason, 500, ErrorCode.VALIDATION_FAILED, "审计原因");
        }
    }

    /** 定时任务等无登录态的执行者：actorId 不存在，但必须有可读的执行者标签，否则审计里会出现"没人做过这件事"。 */
    record SystemActorFact(String actorLabel,
                           long tenantId,
                           String action,
                           String targetType,
                           String targetId,
                           String reason,
                           Instant occurredAt,
                           String traceId,
                           Outcome outcome) implements Fact {

        public SystemActorFact {
            DomainGuard.requireText(actorLabel, ErrorCode.VALIDATION_FAILED, "系统执行者标签");
            Objects.requireNonNull(occurredAt, "occurredAt");
            Objects.requireNonNull(outcome, "outcome");
        }
    }
}
