package com.feige.web.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 Dashboard 统计服务接口
 *
 * BUG-P1-10修复: 将 AdminDashboardController 中的统计逻辑下沉到 Service 层，
 * Controller 仅调用 Service 方法，不再直接操作 BaseMapper。
 * BUG-P3-1修复: Controller 中不再包含业务逻辑。
 */
public interface AdminDashboardService {

    /**
     * 获取 Dashboard 统计数据
     * @return 包含 dau / todayPosts / todayComments / todayRevenue / totalUsers / totalPosts 的 Map
     */
    Map<String, Object> getDashboardStats();

    /**
     * 获取 Dashboard 趋势数据
     * @param days 统计天数（1~90）
     * @return 包含 dates / posts / comments / newUsers 的 Map
     */
    Map<String, Object> getDashboardTrend(int days);

    /**
     * 获取板块帖子分布
     * @return 每个板块的 plateId / count / plateName 列表
     */
    List<Map<String, Object>> getPlateDistribution();
}
