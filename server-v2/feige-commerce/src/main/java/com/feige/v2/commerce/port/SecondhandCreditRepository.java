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
 * 落库以 {@code (tenant, dedupe_key)} 唯一键挡重放——事件插入成功才动分值，
 * 冲突即"这条事实已计过分"，直接跳过。
 */
public interface SecondhandCreditRepository {

    /** 无行视为初始分 100（调用方决定是否足以展示）。 */
    Optional<Score> find(long tenantId, PublicId userId);

    /** 事件条数（sufficientData 判据：有过交易事实才展示分值）。 */
    long countEvents(long tenantId, PublicId userId);

    /** 管理员 360 档案读取用户的信用事件，必须同时带租户和用户条件。 */
    List<Event> findEvents(long tenantId, PublicId userId);

    /**
     * 记事件并同步分值：事件插入成功才加减分；重复事件（唯一键冲突）整体跳过。
     *
     * @return true 表示本条事实首次计分
     */
    boolean record(Event event);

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
