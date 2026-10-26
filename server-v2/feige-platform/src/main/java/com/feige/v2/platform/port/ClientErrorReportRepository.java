package com.feige.v2.platform.port;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 客户端错误上报端口（V120 {@code client_error_report}）。
 *
 * <p>这是一条<b>只存不处理</b>的可观测队列：服务端对上报内容不做告警/聚合/通知，
 * 写入即返回；管理端只能按截断摘要浏览并把行标记为 RESOLVED。端口因此只有三类动作：
 * 落一行、按筛选翻页浏览、把某行从 OPEN 置为 RESOLVED——没有"删除/重放/告警"方法。
 *
 * <p>租户收窄是硬约束：{@link #list} 与 {@link #markResolved} 都以 {@code tenantId}
 * 为第一谓词，校级管理员看不到别校上报；平台管理员由应用层决定是否跨校。
 */
public interface ClientErrorReportRepository {

    /** 新上报一行，返回行主键（服务端生成的 PublicId）。写入前长度/类型已在交付层截断校验过。 */
    PublicId insert(NewClientErrorReport report);

    /** 按筛选翻页浏览（按 id DESC，游标=上页最后一条 id 的十进制字符串）。 */
    CursorPage<ClientErrorReport> list(long tenantId, ClientErrorFilter filter, int limit);

    /**
     * 把 OPEN 行标记为 RESOLVED（CAS：仅当当前仍是 OPEN 才更新）。
     *
     * @return true=本次完成状态跃迁；false=行不存在 / 已被别人置为 RESOLVED（幂等，不报错）
     */
    boolean markResolved(long tenantId, PublicId id, Instant resolvedAt);

    /** 按主键取一行（限本租户）；不存在返回 empty。 */
    java.util.Optional<ClientErrorReport> findById(long tenantId, PublicId id);

    /** 新上报行的输入（已截断、类型已白名单校验）。 */
    record NewClientErrorReport(
            long tenantId,
            PublicId userId,
            String userIdMasked,
            String pagePath,
            String errorType,
            String errorMessage,
            String stackSummary,
            String networkStatus,
            long clientTime) {
    }

    /** 管理端浏览筛选；null 字段不过滤。 */
    record ClientErrorFilter(
            String errorType,
            String pagePath,
            String status,
            Instant from,
            Instant to,
            String cursorId) {
    }

    /** 上报行的读模型（不含原始堆栈，只含 stack_summary 截断列）。 */
    record ClientErrorReport(
            PublicId id,
            long tenantId,
            String userIdMasked,
            String pagePath,
            String errorType,
            String errorMessage,
            String stackSummary,
            String networkStatus,
            long clientTime,
            String status,
            Instant resolvedAt,
            Instant createdAt) {
    }
}
