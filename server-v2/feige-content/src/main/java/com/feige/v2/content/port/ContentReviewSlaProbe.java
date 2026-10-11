package com.feige.v2.content.port;

/**
 * 人工审核 SLA 超时探针：OBSERVABILITY.md §3.7 那条 Gauge 的数据源。
 *
 * <p>口径与"运营概况卡片上的已超时数"共用同一个 SQL 谓词
 * （{@code com.feige.v2.infrastructure.db.content.ContentReviewSlaSql}）：卡片说 0 条而告警说
 * 3 条（或反过来）时没有任何东西会发现，所以这里不允许有第二份写法。
 *
 * <p>整表聚合、<b>不带租户谓词</b>：与 {@code EventBacklogProbe} 同一口径——积压监控是平台
 * 全局视角，租户维度的观察一律走 SQL 对账（OBSERVABILITY §3 命名规则禁止 {@code tenantId}
 * 进 label）。计数只喂 Gauge 与告警阈值，不参与任何业务判定。
 */
public interface ContentReviewSlaProbe {

    /**
     * 已超出人工审核 SLA（送审后 4 小时，{@code Content.REVIEW_SLA}）仍未出结论的条数。
     * 读 0 的两种含义——"没有待审超时"与"探针没跑起来"——由发射侧（Gauge 的
     * keep-last-snapshot 语义）区分，本方法只回答前者。
     */
    long overdueReviewCount();
}
