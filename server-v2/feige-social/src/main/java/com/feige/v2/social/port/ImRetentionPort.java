package com.feige.v2.social.port;

import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * IM 保留期销毁端口（执行文档 §1.4/§6：保留 90 天，期满自动销毁正文与附件，不可恢复）。
 *
 * <p>销毁的事实边界：{@code body_ciphertext} 与 {@code media_id}
 * 被清空、{@code destroyed_at} 落时间戳——数据库消息读路径无法恢复正文；
 * 对象存储附件实体仍需独立销毁事实和重试。只留销毁审计元数据（会话、商品、批次、时间）。撤回是"标记可见性"，
 * 销毁是"事实不可逆"，两者不是同一件事，端口不提供"软销毁"。
 * （V217：搜索副本已从 schema 删除，销毁只需清密文正文及附件关联。）
 *
 * <p>批次语义：调用方按租户 + 截止时间扫描，{@link #destroyBatch} 在同一工作单元里
 * 完成清空与审计写入，幂等由 {@code destroyed_at IS NULL} 谓词与
 * {@code uk_destroy_message(message_id)} 唯一键承担——任务重试只会得到空批次。
 */
public interface ImRetentionPort {

    /** 有到期消息的租户（按保留期各自的 cutoff 判断前，先粗筛"有未销毁过期消息"的租户）。 */
    List<Long> tenantsWithExpired(Instant now);

    /** 某租户内一批到期消息（含会话绑定的商品 ID，作为审计元数据）。 */
    RetentionBatch findExpiredBatch(long tenantId, Scope scope, Instant cutoff, Instant now, int limit);

    enum Scope { FORUM, SECONDHAND }

    /** 清空正文与附件关联并落销毁审计；不表示附件对象字节已删除。 */
    int destroyBatch(RetentionBatch batch, Instant destroyedAt, String batchNo);

    /** 多副本按租约认领销毁事务留下的附件回收任务。 */
    List<AttachmentRetirement> claimAttachmentRetirements(Instant now, Duration lease, int limit);

    /** 仅当前租约持有者可完成任务；媒体字节失败时保留任务或媒体行供重试。 */
    boolean completeAttachmentRetirement(PublicId messageId, PublicId token, Instant now);

    /** 失败后按持久尝试次数延后重试；过期或非当前租约令牌不得改写任务。 */
    boolean deferAttachmentRetirement(PublicId messageId, PublicId token, Instant now, Duration delay);

    record AttachmentRetirement(PublicId messageId, long tenantId, PublicId mediaId, PublicId token, int attempts) {
        public AttachmentRetirement {
            if (attempts < 1) throw new IllegalArgumentException("attempts must be positive");
        }
    }

    record RetentionBatch(long tenantId, List<ExpiredMessage> messages) {

        public RetentionBatch {
            Objects.requireNonNull(messages, "messages");
            messages = List.copyOf(messages);
        }

        public boolean isEmpty() {
            return messages.isEmpty();
        }
    }

    record ExpiredMessage(PublicId messageId, PublicId conversationId, PublicId listingId) {

        public ExpiredMessage {
            Objects.requireNonNull(messageId, "messageId");
            Objects.requireNonNull(conversationId, "conversationId");
        }
    }
}
