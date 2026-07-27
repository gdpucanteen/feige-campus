package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.payment.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 管理后台 - Dashboard 统计
 * 路径: /v1/admin/dashboard/**
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin/dashboard")
@RequiredArgsConstructor
@Tag(name = "管理后台-Dashboard", description = "Dashboard统计接口")
public class AdminDashboardController {

    private final UserService userService;
    private final ContentService contentService;
    private final CommentService commentService;
    private final PlateService plateService;
    private final PaymentService paymentService;

    @Operation(summary = "Dashboard统计数据")
    @GetMapping("/stats")
    public CommonResult<Map<String, Object>> getDashboardStats() {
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

        // 今日收入 — 修复Bug#62: 使用SQL SUM聚合替代全表拉取+内存stream
        List<Map<String, Object>> todayIncomeRows = paymentService.getBaseMapper().selectMaps(
                new QueryWrapper<PayRecord>()
                        .select("COALESCE(SUM(amount), 0) AS total")
                        .eq("pay_state", 1)
                        .ge("create_time", todayStart)
                        .lt("create_time", todayEnd));
        double todayRevenue = todayIncomeRows.isEmpty() || todayIncomeRows.get(0).get("total") == null
                ? 0 : ((Number) todayIncomeRows.get(0).get("total")).doubleValue();
        stats.put("todayRevenue", Math.round(todayRevenue * 100) / 100.0);

        // 总用户数
        stats.put("totalUsers", userService.count());
        // 总帖子数
        stats.put("totalPosts", contentService.count());

        return CommonResult.ok(stats);
    }

    @Operation(summary = "Dashboard趋势数据")
    @GetMapping("/trend")
    public CommonResult<Map<String, Object>> getDashboardTrend(
            @RequestParam(defaultValue = "7") int days) {
        // Bug修复: days参数上限验证，防止恶意请求扫描大量历史数据
        if (days <= 0) days = 7;
        if (days > 90) days = 90;
        
        // 性能修复: 原循环 N×3 次查询改为 3 次 GROUP BY 聚合查询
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

        // 3条SQL替代原来的 N×3 条
        List<Map<String, Object>> postDaily = contentService.getBaseMapper().selectMaps(
                new QueryWrapper<Content>()
                        .select("DATE(create_time) as dt, COUNT(*) as cnt")
                        .ge("create_time", rangeStart)
                        .groupBy("DATE(create_time)")
                        .orderByAsc("dt"));
        postDaily.forEach(row -> {
            String key = row.get("dt") != null ? row.get("dt").toString().substring(5) : null;
            if (key != null && postMap.containsKey(key)) {
                postMap.put(key, ((Number) row.get("cnt")).longValue());
            }
        });

        List<Map<String, Object>> commentDaily = commentService.getBaseMapper().selectMaps(
                new QueryWrapper<Comment>()
                        .select("DATE(create_time) as dt, COUNT(*) as cnt")
                        .ge("create_time", rangeStart)
                        .groupBy("DATE(create_time)")
                        .orderByAsc("dt"));
        commentDaily.forEach(row -> {
            String key = row.get("dt") != null ? row.get("dt").toString().substring(5) : null;
            if (key != null && commentMap.containsKey(key)) {
                commentMap.put(key, ((Number) row.get("cnt")).longValue());
            }
        });

        List<Map<String, Object>> userDaily = userService.getBaseMapper().selectMaps(
                new QueryWrapper<User>()
                        .select("DATE(create_time) as dt, COUNT(*) as cnt")
                        .ge("create_time", rangeStart)
                        .groupBy("DATE(create_time)")
                        .orderByAsc("dt"));
        userDaily.forEach(row -> {
            String key = row.get("dt") != null ? row.get("dt").toString().substring(5) : null;
            if (key != null && newUserMap.containsKey(key)) {
                newUserMap.put(key, ((Number) row.get("cnt")).longValue());
            }
        });

        Map<String, Object> trend = new HashMap<>();
        trend.put("dates", new ArrayList<>(postMap.keySet()));
        trend.put("posts", new ArrayList<>(postMap.values()));
        trend.put("comments", new ArrayList<>(commentMap.values()));
        trend.put("newUsers", new ArrayList<>(newUserMap.values()));
        return CommonResult.ok(trend);
    }

    @Operation(summary = "Dashboard板块分布")
    @GetMapping("/plate-distribution")
    public CommonResult<List<Map<String, Object>>> getPlateDistribution() {
        // 性能优化: 单条 GROUP BY 聚合查询，替代前端硬编码假数据
        List<Map<String, Object>> result = contentService.getBaseMapper().selectMaps(
                new QueryWrapper<Content>()
                        .select("plate_id as plateId, COUNT(*) as count")
                        .eq("content_state", 0)
                        .groupBy("plate_id")
                        .orderByDesc("count"));
        
        // Bug修复: 修复N+1查询，批量获取板块名称
        if (!result.isEmpty()) {
            List<String> plateIds = result.stream()
                    .map(row -> row.get("plateId") != null ? row.get("plateId").toString() : "")
                    .filter(id -> !id.isEmpty())
                    .distinct()
                    .toList();
            
            if (!plateIds.isEmpty()) {
                List<Plate> plates = plateService.listByIds(plateIds);
                Map<String, String> plateNameMap = plates.stream()
                        .collect(java.util.stream.Collectors.toMap(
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
        return CommonResult.ok(result);
    }
}
