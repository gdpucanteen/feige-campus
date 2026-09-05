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
import com.feige.web.util.RequestAttributes;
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
    // 注意: 转发端点 POST /{contentId}/forward 和已解决标记 PUT /{contentId}/solve
    // 以及 GET /solved 列表端点已在 ContentController 中定义，
    // 此处不再重复定义，避免 Spring MVC 路径冲突。
    // ContentEnhancedController 仅保留话题相关端点，路径以 /topics 开头。

    // ============ P3-19: 转发帖子(含评论) ============
    // 此端点与 ContentController 的 POST /{contentId}/forward 冲突，
    // 改为独立路径 /{contentId}/forward-with-comment 以避免路径冲突
    @Operation(summary = "[P3-19] 转发帖子(含评论内容)")
    @PostMapping("/{contentId}/forward-with-comment")
    public CommonResult<com.feige.service.domain.content.entity.Content> forwardContentWithComment(
            @PathVariable String contentId,
            @RequestParam(required = false) String comment,
            HttpServletRequest request) {
        String userId = SecurityUtils.getCurrentUserId();
        Object schoolIdObj = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(schoolIdObj);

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

        // CURR-P2-9修复: 递增原帖转发数下沉到ContentService
        contentService.incrementForward(contentId);

        return CommonResult.ok(result, "转发成功");
    }

    // ============ P3-21: 话题深度运营 ============

    @Operation(summary = "[P3-21] 获取话题详情(按ID)")
    @GetMapping("/topics/detail/{topicId}")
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
