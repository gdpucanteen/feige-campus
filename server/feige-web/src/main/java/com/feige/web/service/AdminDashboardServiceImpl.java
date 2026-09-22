package com.feige.web.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 管理后台 Dashboard 统计服务实现
 *
 * BUG-P1-10修复: 将 AdminDashboardController 中的统计逻辑（含 selectMaps 聚合查询）
 * 全部下沉到 Service 层，Controller 仅调用 Service 方法。
 * BUG-P3-1修复: Controller 中不再包含业务逻辑。
 *
 * 说明: 聚合查询（GROUP BY / SUM）通过 IService.getBaseMapper().selectMaps() 执行，
 * 因为现有 Service 接口未暴露聚合查询方法，且受文件归属约束不可修改 Service 接口。
 * 此处封装在 Service 层中，保持 Controller 职责单一。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminDashboardServiceImpl implements AdminDashboardService {

    private final UserService userService;
    private final ContentService contentService;
    private final CommentService commentService;
    private final PlateService plateService;
    private final PaymentService paymentService;
    // P2: 健康度指标依赖（可缺省，单测无需注入）
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.content.service.InformService informService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;

    @Override
    public Map<String, Object> getDashboardStats() {
        Map<String, Object> stats = new HashMap<>();
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        LocalDateTime todayEnd = todayStart.plusDays(1);

        // 今日DAU: 今天有登录记录的用户数
        long dau = userService.count(new LambdaQueryWrapper<User>()
                .ge(User::getLastLoginTime, todayStart)
                .lt(User::getLastLoginTime, todayEnd));
        stats.put("dau", dau);

        // 今日发帖数
        long todayPosts = contentService.count(new LambdaQueryWrapper<Content>()
                .ge(Content::getCreateTime, todayStart)
                .lt(Content::getCreateTime, todayEnd));
        stats.put("todayPosts", todayPosts);

        // 今日评论数
        long todayComments = commentService.count(new LambdaQueryWrapper<Comment>()
                .ge(Comment::getCreateTime, todayStart)
                .lt(Comment::getCreateTime, todayEnd));
        stats.put("todayComments", todayComments);

        // P1修复: 统计金额用 BigDecimal 替代 double，防止浮点精度丢失
        java.math.BigDecimal todayRevenue = sumPaymentAmount(todayStart, todayEnd);
        stats.put("todayRevenue", todayRevenue.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());

        // 总用户数
        stats.put("totalUsers", userService.count());
        // 总帖子数
        stats.put("totalPosts", contentService.count());
        // 管理端"数据分析"页的三张卡在读 totalComments / todayNewUsers / totalPosts，
        // 而这份 map 里前两个键从来不存在 ⇒ 卡片恒显示 0（前端还写成 totalContents）。
        // 补齐口径与上面的 today* 一族一致：按 createTime 取今日半开区间。
        stats.put("totalComments", commentService.count());
        stats.put("todayNewUsers", userService.count(new LambdaQueryWrapper<User>()
                .ge(User::getCreateTime, todayStart)
                .lt(User::getCreateTime, todayEnd)));

        // ============ P2: 健康度指标（治理闭环可观测） ============
        // 待审核帖子数（contentState=2，含低信用先审后发与 AI 转人工）
        stats.put("pendingReviewContents", contentService.count(new LambdaQueryWrapper<Content>()
                .eq(Content::getContentState, com.feige.common.enums.ContentState.PENDING_REVIEW.getCode())));
        // 待处理举报数（state=0）
        stats.put("pendingInforms", informService != null
                ? informService.count(new LambdaQueryWrapper<com.feige.service.domain.content.entity.Inform>()
                        .eq(com.feige.service.domain.content.entity.Inform::getState, 0))
                : 0L);
        // 人工审核队列积压（AI 转人工 Redis 队列深度；Redis 异常时降级为 -1）
        long reviewQueueDepth = -1;
        try {
            Long size = redisTemplate.opsForList().size("feige:review:manual:queue");
            reviewQueueDepth = size != null ? size : 0;
        } catch (Exception e) {
            log.warn("读取人工审核队列深度失败: {}", e.getMessage());
        }
        stats.put("manualReviewQueueDepth", reviewQueueDepth);

        return stats;
    }

    @Override
    public Map<String, Object> getDashboardTrend(int days) {
        // 参数校验，防止恶意请求扫描大量历史数据
        if (days <= 0) days = 7;
        if (days > 90) days = 90;

        // 性能优化: 原循环 N×3 次查询改为 3 次 GROUP BY 聚合查询
        LocalDate startDate = LocalDate.now().minusDays(days - 1);
        LocalDateTime rangeStart = startDate.atStartOfDay();

        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MM-dd");
        // 初始化日期序列，确保无数据的天也显示 0
        Map<String, Long> postMap = new LinkedHashMap<>();
        Map<String, Long> commentMap = new LinkedHashMap<>();
        Map<String, Long> newUserMap = new LinkedHashMap<>();
        for (int i = days - 1; i >= 0; i--) {
            String key = LocalDate.now().minusDays(i).format(fmt);
            postMap.put(key, 0L);
            commentMap.put(key, 0L);
            newUserMap.put(key, 0L);
        }

        // 聚合查询
        fillDailyCounts(postMap, countContentByDate(rangeStart), fmt);
        fillDailyCounts(commentMap, countCommentByDate(rangeStart), fmt);
        fillDailyCounts(newUserMap, countUserByDate(rangeStart), fmt);

        Map<String, Object> trend = new HashMap<>();
        trend.put("dates", new ArrayList<>(postMap.keySet()));
        trend.put("posts", new ArrayList<>(postMap.values()));
        trend.put("comments", new ArrayList<>(commentMap.values()));
        trend.put("newUsers", new ArrayList<>(newUserMap.values()));
        return trend;
    }

    @Override
    public List<Map<String, Object>> getPlateDistribution() {
        List<Map<String, Object>> result = countContentByPlate();

        // 修复N+1查询，批量获取板块名称
        if (!result.isEmpty()) {
            List<String> plateIds = result.stream()
                    .map(row -> row.get("plateId") != null ? row.get("plateId").toString() : "")
                    .filter(id -> !id.isEmpty())
                    .distinct()
                    .toList();

            if (!plateIds.isEmpty()) {
                List<Plate> plates = plateService.listByIds(plateIds);
                Map<String, String> plateNameMap = plates.stream()
                        .collect(Collectors.toMap(
                                Plate::getPlateId,
                                plate -> plate.getName() != null ? plate.getName() : "未知",
                                (v1, v2) -> v1));

                for (Map<String, Object> row : result) {
                    String plateId = row.get("plateId") != null ? row.get("plateId").toString() : "";
                    row.put("plateName", plateNameMap.getOrDefault(plateId, "未知"));
                }
            } else {
                for (Map<String, Object> row : result) {
                    row.put("plateName", "未知");
                }
            }
        }
        return result;
    }

    // ============ 私有数据访问方法 ============

    /**
     * P1修复: 查询指定时间范围内的支付金额总和 — 返回 BigDecimal 替代 double
     */
    private java.math.BigDecimal sumPaymentAmount(LocalDateTime start, LocalDateTime end) {
        List<Map<String, Object>> rows = paymentService.getBaseMapper().selectMaps(
                new QueryWrapper<PayRecord>()
                        .select("COALESCE(SUM(amount), 0) AS total")
                        .eq("pay_state", 1)
                        .ge("create_time", start)
                        .lt("create_time", end));
        return rows.isEmpty() || rows.get(0).get("total") == null
                ? java.math.BigDecimal.ZERO : new java.math.BigDecimal(rows.get(0).get("total").toString());
    }

    /**
     * 按日期统计帖子数
     */
    private List<Map<String, Object>> countContentByDate(LocalDateTime rangeStart) {
        return contentService.getBaseMapper().selectMaps(
                new QueryWrapper<Content>()
                        .select("DATE(create_time) as dt, COUNT(*) as cnt")
                        .ge("create_time", rangeStart)
                        .groupBy("DATE(create_time)")
                        .orderByAsc("dt"));
    }

    /**
     * 按日期统计评论数
     */
    private List<Map<String, Object>> countCommentByDate(LocalDateTime rangeStart) {
        return commentService.getBaseMapper().selectMaps(
                new QueryWrapper<Comment>()
                        .select("DATE(create_time) as dt, COUNT(*) as cnt")
                        .ge("create_time", rangeStart)
                        .groupBy("DATE(create_time)")
                        .orderByAsc("dt"));
    }

    /**
     * 按日期统计新用户数
     */
    private List<Map<String, Object>> countUserByDate(LocalDateTime rangeStart) {
        return userService.getBaseMapper().selectMaps(
                new QueryWrapper<User>()
                        .select("DATE(create_time) as dt, COUNT(*) as cnt")
                        .ge("create_time", rangeStart)
                        .groupBy("DATE(create_time)")
                        .orderByAsc("dt"));
    }

    /**
     * 按板块统计帖子数
     */
    private List<Map<String, Object>> countContentByPlate() {
        return contentService.getBaseMapper().selectMaps(
                new QueryWrapper<Content>()
                        .select("plate_id as plateId, COUNT(*) as count")
                        .eq("content_state", 0)
                        .groupBy("plate_id")
                        .orderByDesc("count"));
    }

    /**
     * 将按日期聚合的查询结果填充到目标Map中
     */
    private void fillDailyCounts(Map<String, Long> target, List<Map<String, Object>> rows,
                                  DateTimeFormatter fmt) {
        rows.forEach(row -> {
            String key = row.get("dt") != null ? row.get("dt").toString().substring(5) : null;
            if (key != null && target.containsKey(key)) {
                target.put(key, ((Number) row.get("cnt")).longValue());
            }
        });
    }
}
