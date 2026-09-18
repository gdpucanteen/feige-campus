package com.feige.v2.platform.port;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 跨校统计端口：只读 {@code cross_tenant_analytics_view}（分类 CROSS_TENANT_READ_MODEL）。
 *
 * <p>主执行文档 附录A §7：跨校聚合只能通过本端口，不得通过给普通业务表加"去掉 tenant_id 条件"实现。
 * 因此这里没有任意 SQL 入口，只有"日期 + 学校白名单 + 指标名"的读取，
 * 且学校列是**显式返回列**而非隐式收窄条件。
 */
public interface CrossTenantReadGateway {

    /** @param tenantIds 已显式授权的学校集合；空集合表示不返回任何数据（而不是返回全部） */
    List<CrossMetric> metrics(LocalDate from, LocalDate to, List<Long> tenantIds, String metric);

    /** 指标字典：管理端下拉只允许出现这里登记的指标。 */
    List<String> availableMetrics();

    record CrossMetric(LocalDate metricDate, long tenantId, String metric, BigDecimal value) {
    }
}
