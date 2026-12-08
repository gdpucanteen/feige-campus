package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

import com.feige.v2.kernel.id.PublicId;

/** 批量读取已成功落库的历史匿名内容提醒事实；只供调度器计算重试时间和次数。 */
public interface LegacyNoticeHistoryRepository {

    Map<NoticeTarget, History> findHistory(Collection<NoticeTarget> targets);

    record NoticeTarget(long tenantId, PublicId recipientId, String targetType,
                        String templateKey, PublicId targetId, Long disposalPolicyRevision) {
        public NoticeTarget(long tenantId, PublicId recipientId, String targetType, String templateKey,
                            PublicId targetId) {
            this(tenantId, recipientId, targetType, templateKey, targetId, null);
        }

        public NoticeTarget withDisposalPolicy(long revision) {
            return new NoticeTarget(tenantId, recipientId, targetType, templateKey, targetId, revision);
        }
    }

    record History(int sentCount, Instant firstSentAt, Instant lastSentAt) { }
}
