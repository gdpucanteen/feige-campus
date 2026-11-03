package com.feige.v2.social.port;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;

/**
 * 举报仓储端口。
 *
 * <p>重复举报由 (reporter, targetType, targetId) 唯一索引挡掉，只留一条"重复"痕迹；
 * 折叠阈值按<b>去重后的举报人数</b>计算，否则一个人可以刷出折叠。
 */
public interface ReportRepository {

    /** @return empty 表示该举报人已对同一目标举报过 */
    Optional<Report> insertIfNew(Report report);

    Optional<Report> findById(PublicId reportId);

    /**
     * 按 ID 批量回读（PMX-P1-12）：通知列表一页里出现的举报行一次查完，渲染循环内不得逐条问。
     * 租户是硬谓词——结论只在举报自己的学校里可读，跨校 ID 一律不出现在结果里。
     * 入参规模由上游分页上限（通知页 ≤100）钳制。
     */
    List<Report> findByIds(long tenantId, java.util.Collection<PublicId> reportIds);

    void update(Report report);

    long distinctReporters(PublicId targetId, ReactionTargetType targetType);

    List<Report> pendingFor(PublicId targetId, ReactionTargetType targetType, int limit);

    /**
     * 管理端举报队列：本校、按状态集合过滤、UUIDv7 时间倒序游标分页。
     * 状态集合参数支持"待处理 + 已折叠"一页看全（裁决工作台的两个入口），
     * 游标是记录 ID 的排它下界（与全站列表口径一致）。
     */
    CursorPage<Report> pageByState(long tenantId, Collection<Report.Status> states, String cursor, int limit);

    /**
     * 举报人视角的结果列表：本校 + 本人，按记录 ID 时间倒序、排它游标。
     * 举报人只能看到自己提交的举报（含自动折叠与人工裁决结果及理由）。
     */
    CursorPage<Report> pageByReporter(long tenantId, PublicId reporterId, String cursor, int limit);
}
