package com.feige.v2.platform.port;

import java.time.LocalDate;
import java.util.List;

/**
 * 跨校读模型的派生端口（写侧）：把事实表里按天按校的计数重算进
 * {@code cross_tenant_analytics_view}。
 *
 * <p>与 {@link CrossTenantReadGateway} 严格读写分离：读端口挂只读 DSL，写端口只
 * 用于派生任务（管理端显式触发）。派生是**幂等重算**——先删窗口内的旧行再按事实表
 * 重写，同一窗口重复执行结果一致，不做增量累加（累加会把"当天数据被删/改"永久固化）。
 */
public interface CrossTenantRollupGateway {

    /** 已登记的指标名（与 {@link com.feige.v2.platform.operation.CrossTenantMetricCatalog} 一致）。 */
    List<String> metrics();

    /**
     * 重算并回写指定窗口、指定学校集合的指标。
     *
     * @param tenantIds 显式授权集合；空集合不写任何行（防御"忘传白名单就全量重算"）
     * @return 实际写入的视图行数
     */
    int rebuild(LocalDate from, LocalDate to, List<Long> tenantIds);
}
