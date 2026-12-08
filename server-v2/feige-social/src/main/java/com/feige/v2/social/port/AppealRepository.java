package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Appeal;

/**
 * 内容治理申诉仓储端口（W2-I-P1-002 收口）：事实唯一真源在 {@code content_appeal} 表。
 *
 * <p>OPEN 唯一由生成列唯一键 uk_appeal_open 压并发；服务层顺序判重转"已有申诉"重放语义。
 * 管理端队列按 due_at 推进（超期标记由呈现层计算，不加定时任务）。
 */
public interface AppealRepository {

    /** @throws V2Exception(CONFLICT) 撞 uk_appeal_open（并发双开由调用方转重放读回） */
    void insert(Appeal appeal);

    Optional<Appeal> findById(PublicId appealId);

    /** 同目标一条 OPEN：判重入口（作者重复提交转重放读回既有 OPEN 申诉）。 */
    Optional<Appeal> findOpenByTarget(long tenantId, Appeal.TargetType targetType, PublicId targetId);

    /** 本人申诉游标列表（id 倒序）。 */
    com.feige.v2.kernel.pagination.CursorPage<Appeal> pageByAppellant(long tenantId, PublicId appellantId,
                                                                      String cursor, int limit);

    /** 管理端 OPEN 队列：due_at 升序（最紧 SLA 在前），复合游标 (due_at 微秒, id)。 */
    com.feige.v2.kernel.pagination.CursorPage<Appeal> pageOpenByDue(long tenantId, String cursor, int limit);

    /** CAS 更新（终态裁决写）：期望版本不符抛 OPTIMISTIC_LOCK_CONFLICT。 */
    void update(Appeal appeal, long expectedVersion);
}
