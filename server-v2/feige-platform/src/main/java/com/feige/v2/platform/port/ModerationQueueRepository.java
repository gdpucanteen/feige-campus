package com.feige.v2.platform.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.moderation.ModerationItem;

/**
 * {@code moderation_queue_item} 仓储端口。
 *
 * <p>列对应（V7__community_operation_course_ai.sql）：{@code id / tenant_id / target_type / target_id /
 * policy_code / machine_decision / reviewer_id / decision / decided_at / reason / state / created_at / version}。
 * 审核决策必须能追溯到具体审核人与时间，因此 {@link #update} 只接受携带 reviewer 与 decidedAt 的完整行，
 * 并以 version 做 CAS —— 两名审核员同时处理同一条时后提交者必须失败重读。
 */
public interface ModerationQueueRepository {

    /** @return false 表示同 {@code (target_type, target_id, policy_code)} 已在队列中（重复送审） */
    boolean insert(ModerationItem item);

    Optional<ModerationItem> findById(PublicId id);

    /** 同一目标的待办项：媒体/内容侧用这个判断"是否已在审核中"，避免重复入队。 */
    Optional<ModerationItem> findOpenByTarget(String targetType, PublicId targetId);

    boolean update(ModerationItem item, long expectedVersion);

    /** 待办队列分页；{@code machineDecision} 为 null 表示全部。REVIEW 优先于人工兜底。 */
    CursorPage<ModerationItem> listOpen(long tenantId, ModerationItem.Machine machineDecision, PublicId cursor, int limit);

    /**
     * 按审核对象类型过滤的待办队列分页。
     *
     * <p>与 {@link #listOpen} 的差别只在多一个 {@code targetType} 谓词，**必须由 SQL 承担**：
     * 审核台是"媒体待审"这类**单域队列**，若在内存里先取页再过滤，页大小会被非目标类型的
     * 条目挤占（一页 20 条里 19 条是内容、只捞出 1 条媒体），翻页还会跳过目标行。
     *
     * @param targetType  审核对象类型（如 {@code MEDIA} / {@code CONTENT}），非空
     * @param machineDecision 机审结论过滤，null 表示全部
     */
    CursorPage<ModerationItem> listOpenByTargetType(long tenantId, String targetType,
                                                    ModerationItem.Machine machineDecision,
                                                    PublicId cursor, int limit);

    long countOpen(long tenantId);

    /** 已终结项审计查询（状态迁移历史用）。 */
    List<ModerationItem> historyOf(String targetType, PublicId targetId, int limit);
}
