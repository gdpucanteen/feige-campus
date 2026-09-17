package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.constant.CommonConstants;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * T1: 管理后台API — 统计仪表盘 + 内容管理
 *
 * 功能:
 * 1. 平台概览统计（用户数、帖子数、评论数、今日新增）
 * 2. 内容审核管理（批量审核、删除、下架）
 * 3. 用户管理（封禁、解禁）
 * 4. Redis 实时在线数
 */
@Slf4j
@RestController
@RequestMapping("/v1/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台", description = "管理员统计与管理接口")
public class AdminController {

    private final ContentService contentService;
    private final UserService userService;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /**
     * 平台概览统计
     */
    @Operation(summary = "平台概览统计")
    @GetMapping("/dashboard")
    public CommonResult<Map<String, Object>> dashboard() {
        Map<String, Object> stats = new HashMap<>();

        try {
            // 用户总数
            long userCount = userService.count();
            stats.put("userCount", userCount);

            // 帖子总数
            long contentCount = contentService.count();
            stats.put("contentCount", contentCount);

            // 今日新增帖子
            LocalDateTime todayStart = LocalDateTime.now().toLocalDate().atStartOfDay();
            long todayContentCount = contentService.count(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Content>()
                            .ge(Content::getCreateTime, todayStart));
            stats.put("todayContentCount", todayContentCount);

            // Redis 在线用户数（通过 WebSocket session 估算）
            try {
                String onlineStr = redisTemplate.opsForValue().get("ws:online_count");
                stats.put("onlineCount", onlineStr != null ? Integer.parseInt(onlineStr) : 0);
            } catch (Exception e) {
                stats.put("onlineCount", 0);
            }

            // 今日活跃用户（从 Redis HyperLogLog 读取）
            try {
                String todayKey = "active_users:" + LocalDateTime.now().format(DATE_FMT);
                Long activeCount = redisTemplate.opsForHyperLogLog().size(todayKey);
                stats.put("todayActiveUsers", activeCount != null ? activeCount : 0);
            } catch (Exception e) {
                stats.put("todayActiveUsers", 0);
            }

            // 埋点事件数（今日）
            try {
                String analyticsKey = "analytics:events:" + LocalDateTime.now().format(DATE_FMT).replace("-", "");
                Long eventCount = redisTemplate.opsForList().size(analyticsKey);
                stats.put("todayEventCount", eventCount != null ? eventCount : 0);
            } catch (Exception e) {
                stats.put("todayEventCount", 0);
            }

        } catch (Exception e) {
            log.error("获取平台统计失败: {}", e.getMessage());
        }

        return CommonResult.ok(stats);
    }

    /**
     * 批量审核内容（通过/拒绝/下架）
     */
    @Operation(summary = "批量审核内容")
    @PutMapping("/content/review")
    public CommonResult<Void> reviewContent(
            @RequestBody Map<String, Object> payload
    ) {
        try {
            // 使用 TypeReference 实现类型安全的反序列化，消除 unchecked 警告
            List<String> contentIds = objectMapper.convertValue(
                    payload.get("contentIds"), new TypeReference<List<String>>() {});
            Integer state = objectMapper.convertValue(
                    payload.get("state"), Integer.class); // 0=通过, 2=下架, 3=删除

            if (contentIds == null || contentIds.isEmpty() || state == null) {
                return CommonResult.fail(400, "参数错误");
            }

            for (String contentId : contentIds) {
                Content content = new Content();
                content.setContentId(contentId);
                content.setContentState(state);
                contentService.updateById(content);

                // 清除相关缓存
                redisTemplate.delete("content:home:1");
                redisTemplate.delete("content:detail:" + contentId);
            }

            log.info("批量审核内容: ids={}, state={}", contentIds, state);
        } catch (Exception e) {
            log.error("批量审核失败: {}", e.getMessage());
            return CommonResult.fail(500, "操作失败");
        }

        return CommonResult.ok();
    }

    /**
     * 用户封禁/解禁
     */
    @Operation(summary = "用户封禁/解禁")
    @PutMapping("/user/state")
    public CommonResult<Void> updateUserState(
            @RequestParam String userId,
            @RequestParam Integer state // 0=正常, 1=禁言, 2=封禁
    ) {
        try {
            User user = new User();
            user.setUserId(userId);
            user.setUserState(state);
            userService.updateById(user);

            // 清除用户缓存
            redisTemplate.delete("user:public:" + userId);

            // 如果封禁，清除其登录 token
            if (state == 2) {
                // Use the canonical key shared with UserService so banned users
                // cannot continue refreshing an already-issued session.
                redisTemplate.delete(CommonConstants.REFRESH_TOKEN_KEY + userId);
            }

            log.info("用户状态变更: userId={}, state={}", userId, state);
        } catch (Exception e) {
            log.error("用户状态变更失败: {}", e.getMessage());
            return CommonResult.fail(500, "操作失败");
        }

        return CommonResult.ok();
    }

    /**
     * 获取待审核内容列表
     */
    @Operation(summary = "获取待审核内容列表")
    @GetMapping("/content/pending")
    public CommonResult<Object> pendingContent(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize
    ) {
        try {
            // 查询 contentState = 1 (待审核) 的内容
            var wrapper = new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Content>();
            wrapper.eq(Content::getContentState, 1)
                   .orderByDesc(Content::getCreateTime);
            var result = contentService.page(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize), wrapper);
            return CommonResult.ok(result);
        } catch (Exception e) {
            log.error("获取待审核内容失败: {}", e.getMessage());
            return CommonResult.fail(500, "查询失败");
        }
    }
}
