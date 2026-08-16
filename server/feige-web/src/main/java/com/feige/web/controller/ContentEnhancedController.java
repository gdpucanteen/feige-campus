package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.content.entity.Topic;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.TopicService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * P3: 体验增强控制器
 *
 * P3-18: 表情回应
 * P3-19: 转发/引用
 * P3-20: 已解决标记
 * P3-21: 话题深度运营
 */
@Slf4j
@RestController
@RequestMapping("/v1/content")
@RequiredArgsConstructor
@Tag(name = "体验增强", description = "表情回应/转发/已解决/话题运营")
public class ContentEnhancedController {

    private final ContentService contentService;
    private final TopicService topicService;

    // ============ P3-19: 转发/引用 ============

    @Operation(summary = "[P3-19] 转发帖子")
    @PostMapping("/{contentId}/forward")
    public CommonResult<com.feige.service.domain.content.entity.Content> forwardContent(
            @PathVariable String contentId,
            @RequestParam(required = false) String comment,
            HttpServletRequest request) {
        String userId = SecurityUtils.getCurrentUserId();
        Object schoolIdObj = request.getAttribute("schoolId");
        int schoolId = schoolIdObj != null ? ((Number) schoolIdObj).intValue() : 0;

        var original = contentService.getContentDetail(contentId);
        if (original == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "原帖不存在");
        }

        // 创建转发帖
        var forwardContent = new com.feige.service.domain.content.entity.Content();
        forwardContent.setUserId(userId);
        forwardContent.setSchoolId(schoolId);
        forwardContent.setPlateId(original.getPlateId());
        String title = "转发: " + original.getTitle();
        if (title.length() > 100) title = title.substring(0, 100);
        forwardContent.setTitle(title);
        String contentText = (comment != null && !comment.isEmpty() ? comment + "\n\n" : "")
                + "原帖作者: " + (original.getUserId().equals("anonymous") ? "匿名用户" : original.getUserId()) + "\n"
                + "原帖标题: " + original.getTitle() + "\n"
                + "原帖内容: " + (original.getContentText().length() > 500
                        ? original.getContentText().substring(0, 500) + "..."
                        : original.getContentText());
        forwardContent.setContentText(contentText);
        forwardContent.setContentType(3); // 3=转发帖
        forwardContent.setContentState(0);
        forwardContent.setUpNum(0);
        forwardContent.setDownNum(0);
        forwardContent.setCommentNum(0);
        forwardContent.setForwardNum(0);
        forwardContent.setRealReadNum(0);
        forwardContent.setReadNum(0);
        forwardContent.setInformNum(0);
        forwardContent.setMediaType(0);
        forwardContent.setIsTop(0);
        forwardContent.setIsSolved(0);

        var result = contentService.publishContent(forwardContent);

        // 递增原帖转发数
        contentService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<com.feige.service.domain.content.entity.Content>()
                .eq(com.feige.service.domain.content.entity.Content::getContentId, contentId)
                .setSql("forwardNum = forwardNum + 1"));

        return CommonResult.ok(result, "转发成功");
    }

    // ============ P3-20: 已解决标记 ============

    @Operation(summary = "[P3-20] 标记帖子为已解决")
    @PutMapping("/{contentId}/solve")
    public CommonResult<Void> markSolved(
            @PathVariable String contentId,
            HttpServletRequest request) {
        String userId = SecurityUtils.getCurrentUserId();
        // 只允许帖子作者标记已解决
        var content = contentService.getContentDetail(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        if (!userId.equals(content.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有作者可以标记已解决");
        }
        contentService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<com.feige.service.domain.content.entity.Content>()
                .eq(com.feige.service.domain.content.entity.Content::getContentId, contentId)
                .set(com.feige.service.domain.content.entity.Content::getIsSolved, 1)
                .set(com.feige.service.domain.content.entity.Content::getUpdateTime, java.time.LocalDateTime.now()));
        return CommonResult.ok(null, "已标记为已解决");
    }

    @Operation(summary = "[P3-20] 获取已解决帖子列表（知识库）")
    @GetMapping("/solved")
    public CommonResult<Object> getSolvedContents(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String plateId,
            HttpServletRequest request) {
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = jwtSchoolId != null ? ((Number) jwtSchoolId).intValue() : 0;
        var wrapper = new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.feige.service.domain.content.entity.Content>()
                .eq(com.feige.service.domain.content.entity.Content::getContentState, 0)
                .eq(com.feige.service.domain.content.entity.Content::getSchoolId, schoolId)
                .eq(com.feige.service.domain.content.entity.Content::getIsSolved, 1);
        if (plateId != null && !plateId.isEmpty()) {
            wrapper.eq(com.feige.service.domain.content.entity.Content::getPlateId, plateId);
        }
        wrapper.orderByDesc(com.feige.service.domain.content.entity.Content::getUpdateTime);
        var p = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<com.feige.service.domain.content.entity.Content>(page, pageSize);
        return CommonResult.ok(com.feige.common.result.PageResult.from(contentService.page(p, wrapper)));
    }

    // ============ P3-21: 话题深度运营 ============

    @Operation(summary = "[P3-21] 获取话题详情")
    @GetMapping("/topics/{topicId}")
    public CommonResult<Topic> getTopicDetail(@PathVariable String topicId) {
        Topic topic = topicService.getById(topicId);
        if (topic == null || topic.getState() != 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "话题不存在");
        }
        return CommonResult.ok(topic);
    }

    @Operation(summary = "[P3-21] 按话题名称获取详情（自动创建）")
    @GetMapping("/topics/by-name")
    public CommonResult<Topic> getTopicByName(@RequestParam String name) {
        Topic topic = topicService.getOrCreateByName(name);
        return CommonResult.ok(topic);
    }

    @Operation(summary = "[P3-21] 订阅/取消订阅话题")
    @PostMapping("/topics/{topicId}/subscribe")
    public CommonResult<Boolean> toggleSubscribeTopic(
            @PathVariable String topicId,
            HttpServletRequest request) {
        String userId = SecurityUtils.getCurrentUserId();
        boolean subscribed = topicService.toggleSubscribe(topicId, userId);
        return CommonResult.ok(subscribed, subscribed ? "订阅成功" : "取消订阅成功");
    }

    @Operation(summary = "[P3-21] 检查话题订阅状态")
    @GetMapping("/topics/{topicId}/subscribed")
    public CommonResult<Boolean> isSubscribed(
            @PathVariable String topicId,
            HttpServletRequest request) {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(topicService.isSubscribed(topicId, userId));
    }

    @Operation(summary = "[P3-21] 热门话题列表")
    @GetMapping("/topics/hot")
    public CommonResult<List<Topic>> getHotTopics(@RequestParam(defaultValue = "10") int limit) {
        return CommonResult.ok(topicService.getHotTopics(limit));
    }

    @Operation(summary = "[P3-21] 官方话题列表")
    @GetMapping("/topics/official")
    public CommonResult<List<Topic>> getOfficialTopics() {
        return CommonResult.ok(topicService.getOfficialTopics());
    }

    @Operation(summary = "[P3-21] 用户订阅的话题列表")
    @GetMapping("/topics/my-subscriptions")
    public CommonResult<List<Topic>> getMySubscribedTopics(HttpServletRequest request) {
        String userId = SecurityUtils.getCurrentUserId();
        return CommonResult.ok(topicService.getUserSubscribedTopics(userId));
    }
}
