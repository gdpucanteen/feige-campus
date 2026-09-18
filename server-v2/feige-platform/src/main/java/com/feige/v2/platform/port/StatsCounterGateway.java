package com.feige.v2.platform.port;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code stats_counter} 读模型端口（V6）。
 *
 * <p>表注释即规则："计数由事实表异步对账派生，禁止读改写"。因此本端口**不提供**
 * {@code UPDATE value = value + 1} 语义的方法给业务侧：
 * <ul>
 *   <li>{@link #increment} 只允许用于 append-only 事实的增量投影（实现内部以原子 SQL 完成，
 *       应用层读不到当前值，因此不存在读改写窗口）；</li>
 *   <li>{@link #recompute} 用事实派生出的绝对值覆盖读模型，是聚合修正的唯一入口。</li>
 * </ul>
 * 列对应：{@code tenant_id / subject_type / subject_id / metric / value / updated_at}，
 * 主键 {@code (tenant_id, subject_id, metric)}。
 */
public interface StatsCounterGateway {

    void increment(long tenantId, String subjectType, PublicId subjectId, String metric, long delta);

    /** 由事实派生的绝对值写入（幂等：重复重算结果一致）。 */
    void recompute(long tenantId, String subjectType, PublicId subjectId, String metric, long value);

    long value(long tenantId, String subjectType, PublicId subjectId, String metric);

    Map<PublicId, Long> values(long tenantId, String subjectType, Collection<PublicId> subjectIds, String metric);

    /** 对账任务读取：跨租户按 subject_type 全量扫描（GLOBAL 视角，只给平台侧任务用）。 */
    List<CounterRow> scan(long tenantId, String subjectType, PublicId cursor, int limit);

    record CounterRow(long tenantId, String subjectType, PublicId subjectId, String metric, long value) {
    }
}
