package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手信用分仓储：100 分制、交易事件驱动、处理幂等。
 *
 * <p>口径（执行文档 §1.5）：信用分与买家评价分开展示；事件消费至少一次，
 * 落库以 {@code (tenant, dedupe_key)} 唯一键挡重放。应用服务在同一事务内
 * 登记待应用事件、CAS 分值和标记完成；只有已提交的完成事件才允许跳过重放。
 */
public interface SecondhandCreditRepository {

    /** 无行视为初始分 100（调用方决定是否足以展示）。 */
    Optional<Score> find(long tenantId, PublicId userId);

    /** 事件条数（sufficientData 判据：有过交易事实才展示分值）。 */
    long countEvents(long tenantId, PublicId userId);

    /** 管理员 360 档案读取用户的信用事件，必须同时带租户和用户条件。 */
    List<Event> findEvents(long tenantId, PublicId userId);

    /** 档案有界明细：数据库直接限制最新事件数量，不先加载全量再截断。 */
    List<Event> findRecentEvents(long tenantId, PublicId userId, int limit);

    /**
     * 登记待应用事件，或读取同一 dedupeKey 下尚未完成的事件。
     *
     * <p>必须在调用方事务内执行。新插入与重放未完成事件都返回库中的事件事实；
     * 已完成事件返回空。重复投递即使携带不同 delta，也只能使用首次入库的事实。
     */
    Optional<Event> begin(Event event);

    /** 当前读并锁定分值行，避免 MySQL RR 快照让 CAS 失败后的重读一直看到旧版本。 */
    default Optional<Score> findForUpdate(long tenantId, PublicId userId) {
        return find(tenantId, userId);
    }

    /** 只允许待应用事件完成；分值 CAS 成功后与分值变化同事务提交。 */
    boolean markApplied(long tenantId, String dedupeKey, Instant at);

    /** @param newScore 已按 [0,100] 收敛后的新分值，CAS 在 (tenant,user) 行上执行 */
    boolean updateScore(long tenantId, PublicId userId, long expectedVersion, int newScore, Instant at);

    record Score(PublicId userId, int score, long version, Instant updatedAt) {

        public Score {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(updatedAt, "updatedAt");
            Invariant.check(score >= 0 && score <= 100, ErrorCode.VALIDATION_FAILED,
                    "信用分必须落在 0~100: " + score);
            Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "信用分版本必须从 1 起: " + version);
        }

        public static Score initial(PublicId userId) {
            return new Score(userId, 100, 1, Instant.EPOCH);
        }
    }

    record Event(PublicId eventId, long tenantId, PublicId userId, int delta, String reasonCode,
                 String sourceType, String sourceRef, String dedupeKey, int ruleVersion, Instant occurredAt) {

        public Event {
            Objects.requireNonNull(eventId, "eventId");
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(reasonCode, "reasonCode");
            Objects.requireNonNull(sourceType, "sourceType");
            Objects.requireNonNull(sourceRef, "sourceRef");
            Objects.requireNonNull(dedupeKey, "dedupeKey");
            Objects.requireNonNull(occurredAt, "occurredAt");
            Invariant.check(delta != 0, ErrorCode.VALIDATION_FAILED, "信用分事件 delta 不得为 0");
            Invariant.check(!reasonCode.isBlank(), ErrorCode.VALIDATION_FAILED, "信用分事件必须写明原因码");
        }
    }
}
