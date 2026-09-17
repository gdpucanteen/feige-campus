package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.service.ReactionService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * P1-10: 帖子表情回应
 * 路径: /v1/reaction/**
 */
@RestController
@RequestMapping("/v1/reaction")
@RequiredArgsConstructor
@Tag(name = "表情回应", description = "帖子多emoji回应")
public class ReactionController {

    private final ReactionService reactionService;

    @Operation(summary = "切换表情回应（同表情再点取消）")
    @PostMapping("/{contentId}")
    @RateLimit(key = "user", limit = 20, window = 60, name = "reaction-toggle")
    public CommonResult<Map<String, Object>> toggle(
            @PathVariable String contentId,
            @RequestParam String emoji,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        reactionService.toggle(contentId, userId, emoji);
        return CommonResult.ok(reactionService.summary(contentId, userId));
    }

    @Operation(summary = "回应汇总（各表情计数+我的选择）")
    @GetMapping("/{contentId}")
    public CommonResult<Map<String, Object>> summary(
            @PathVariable String contentId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(reactionService.summary(contentId, userId));
    }
}
