package com.feige.v2.platform.operation;

import java.util.List;

/**
 * 跨校统计的指标字典：唯一权威来源。
 *
 * <p>为什么要有这份常量而不是"从视图里 distinct 出来"：空视图（新库、刚上线、
 * 还没跑过派生）时 distinct 结果为空，管理端下拉为空、服务侧校验把所有指标判成
 * "未登记"，形成"没数据就读不到指标、没指标就派生不出数据"的死循环。字典必须先于
 * 数据存在，视图只负责承载数值。
 *
 * <p>口径边界：这里只登记**按天按校可数的行为计数**，不登记任何金额/转化/GMV 类指标——
 * 金额口径依赖财务对账规则，不属于本模型能单方面定义的范围。
 */
public final class CrossTenantMetricCatalog {

    /** 内容发布数：当天新建且未软删的内容条数。 */
    public static final String CONTENT_CREATED = "content_created";

    /** 评论数：当天新建的评论条数。 */
    public static final String COMMENT_CREATED = "comment_created";

    /** 跑腿订单数：当天新建的跑腿订单条数。 */
    public static final String ERRAND_ORDER_CREATED = "errand_order_created";

    /** 二手订单数：当天新建的二手订单条数。 */
    public static final String SECONDHAND_ORDER_CREATED = "secondhand_order_created";

    /** 管理端下拉与校验共用的指标清单（顺序即下拉顺序）。 */
    public static final List<String> METRICS = List.of(
            CONTENT_CREATED, COMMENT_CREATED, ERRAND_ORDER_CREATED, SECONDHAND_ORDER_CREATED);

    private CrossTenantMetricCatalog() {
    }
}
