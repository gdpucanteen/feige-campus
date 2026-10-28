package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.push.AdminPushTask;

/**
 * {@code admin_push_task} 仓储端口（V126，GLOBAL 表）。
 *
 * <p>状态迁移一律 CAS-on-state（RUNNING 再叠加 lease_token）：多副本同时跑 worker，
 * 同一任务只有一个 CAS 赢家；租约持有者崩溃后按 runningAt 陈旧回收。
 * 统计列只做<b>增量累加</b>（{@link #addOutcomeCounts}）：worker 每批投递后在
 * 库侧 {@code delivered_count = delivered_count + ?}，不在内存里攒全量计数——
 * 租约被回收后新持有者从行内当前值继续加，不会把前一手的批次冲掉。
 */
public interface AdminPushTaskRepository {

    boolean insert(AdminPushTask task);

    Optional<AdminPushTask> findById(PublicId id);

    /** 历史列表（创建时间倒序）：校级管理员传本校 tenantId；平台管理员传 null（全部）。 */
    List<AdminPushTask> listRecent(Long tenantId, int limit);

    /** worker 领单入口：按状态取队列（created_at 升序，先来先服务）。 */
    List<AdminPushTask> listByState(String state, int limit);

    /** CAS 占单：PENDING → RUNNING（写入 lease_token / running_at / started_at）。被抢走返回 false。 */
    boolean claimForRun(PublicId id, String leaseToken, Instant now);

    /**
     * 批次进度：仅租约持有者可写。累加三列计数并推进游标；返回 false 表示租约已失效
     * （任务被回收重跑），本批结果作废、不再继续——重跑从旧游标开始，幂等由通知唯一键兜底。
     */
    boolean addOutcomeCounts(PublicId id, String leaseToken,
                             long deliveredDelta, long skippedDelta, long failedDelta,
                             PublicId newCursor, Instant now);

    /** 终态：RUNNING → DONE/FAILED（仅租约持有者可写）。 */
    boolean finish(PublicId id, String leaseToken, String state, String failureReason, Instant now);

    /**
     * 崩溃回收：RUNNING（租约已失效）→ PENDING 重新排队，清空 lease_token/running_at。
     * CAS 条件 = 行当前 lease_token 与持有者写死的 token 一致（回收方用同一 token 比对）。
     */
    boolean requeue(PublicId id, String currentLeaseToken, Instant now);
}
