package com.feige.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.enums.ContentState;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.user.service.FocusService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * P2-3: 创作者中心 — 作者侧数据面板
 * 路径: /v1/creator/stats
 */
@RestController
@RequestMapping("/v1/creator")
@RequiredArgsConstructor
@Tag(name = "创作者中心", description = "创作者数据统计")
public class CreatorController {

    private final ContentService contentService;
    private final FocusService focusService;

    @Operation(summary = "我的创作数据（总量+热门作品）")
    @GetMapping("/stats")
    @RateLimit(key = "user", limit = 30, window = 60, name = "creator-stats")
    public CommonResult<Map<String, Object>> stats(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            return CommonResult.ok(Map.of());
        }

        // 本人全部正常状态帖子（含待审/折叠不统计，仅统计可见与下架外内容）
        List<Content> posts = contentService.list(new LambdaQueryWrapper<Content>()
                .eq(Content::getUserId, userId)
                .ne(Content::getContentState, ContentState.TAKEN_DOWN.getCode())
                .select(Content::getContentId, Content::getTitle, Content::getReadNum,
                        Content::getUpNum, Content::getCommentNum, Content::getForwardNum,
                        Content::getIsSpecial, Content::getCreateTime));

        long totalRead = 0;
        long totalUp = 0;
        long totalComment = 0;
        long totalForward = 0;
        for (Content c : posts) {
            totalRead += c.getReadNum();
            totalUp += c.getUpNum();
            totalComment += c.getCommentNum();
            totalForward += c.getForwardNum();
        }

        // 热门作品 top5（按点赞）
        List<Map<String, Object>> topPosts = posts.stream()
                .sorted((a, b) -> Long.compare(b.getUpNum(), a.getUpNum()))
                .limit(5)
                .map(c -> {
                    Map<String, Object> row = new HashMap<>();
                    row.put("contentId", c.getContentId());
                    row.put("title", c.getTitle());
                    row.put("readNum", c.getReadNum());
                    row.put("upNum", c.getUpNum());
                    row.put("commentNum", c.getCommentNum());
                    row.put("isSpecial", c.getIsSpecial());
                    return row;
                })
                .toList();

        Map<String, Object> result = new HashMap<>();
        result.put("postCount", posts.size());
        result.put("totalRead", totalRead);
        result.put("totalUp", totalUp);
        result.put("totalComment", totalComment);
        result.put("totalForward", totalForward);
        result.put("followerCount", focusService.getFollowerCount(userId));
        result.put("topPosts", topPosts);
        return CommonResult.ok(result);
    }
}
