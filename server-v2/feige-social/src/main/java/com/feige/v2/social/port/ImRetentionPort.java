package com.feige.v2.social.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * IM 保留期销毁端口（执行文档 §1.4/§6：保留 90 天，期满自动销毁正文与附件，不可恢复）。
 *
 * <p>销毁的事实边界：{@code body_ciphertext}、明文检索副本 {@code body_search} 与 {@code media_id}
 * 被清空、{@code destroyed_at} 落时间戳——此后任何读路径（前台会话、后台时间线、搜索、缓存）
 * 都取不回正文；只留销毁审计元数据（会话、商品、批次、时间）。撤回是"标记可见性"，
 * 销毁是"事实不可逆"，两者不是同一件事，端口不提供"软销毁"。
 * （V-04，2026-11-02：销毁 UPDATE 补清 {@code body_search}——此前只清密文正文，
 * 明文检索副本残留使"不可逆销毁"承诺落空。）
 *
 * <p>批次语义：调用方按租户 + 截止时间扫描，{@link #destroyBatch} 在同一工作单元里
 * 完成清空与审计写入，幂等由 {@code destroyed_at IS NULL} 谓词与
 * {@code uk_destroy_message(message_id)} 唯一键承担——任务重试只会得到空批次。
 */
public interface ImRetentionPort {

    /** 有到期消息的租户（按保留期各自的 cutoff 判断前，先粗筛"有未销毁过期消息"的租户）。 */
    List<Long> tenantsWithExpired(Instant now);

    /** 某租户内一批到期消息（含会话绑定的商品 ID，作为审计元数据）。 */
    RetentionBatch findExpiredBatch(long tenantId, Instant cutoff, int limit);

    /** 清空正文与附件并落销毁审计；返回实际销毁条数。 */
    int destroyBatch(RetentionBatch batch, Instant destroyedAt, String batchNo);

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
