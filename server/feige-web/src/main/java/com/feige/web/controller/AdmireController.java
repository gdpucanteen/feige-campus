package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 点赞控制器 — 迁移自原始 AdmireController
 * 原始路径: /admire/* → 新路径: /v1/admire/*
 */
@Slf4j
@RestController
@RequestMapping("/v1/admire")
@RequiredArgsConstructor
@Tag(name = "点赞管理", description = "点赞/点踩/查询状态")
public class AdmireController {

    private final AdmireService admireService;

    @Operation(summary = "点赞/取消点赞")
    @PostMapping("/like")
    @RateLimit(key = "user", limit = 30, window = 60, name = "admire-like")
    public CommonResult<Void> like(
            @RequestParam String targetId,
            @RequestParam(defaultValue = "1") int isContent,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        admireService.toggleLike(targetId, userId, isContent);
        return CommonResult.ok();
    }

    @Operation(summary = "点踩/取消点踩")
    @PostMapping("/dislike")
    @RateLimit(key = "user", limit = 30, window = 60, name = "admire-dislike")
    public CommonResult<Void> dislike(
            @RequestParam String targetId,
            @RequestParam(defaultValue = "1") int isContent,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        admireService.toggleDislike(targetId, userId, isContent);
        return CommonResult.ok();
    }

    @Operation(summary = "检查点赞状态")
    @GetMapping("/check")
    public CommonResult<Boolean> check(
            @RequestParam String targetId,
            @RequestParam(defaultValue = "1") int isContent,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(admireService.isLiked(targetId, userId, isContent));
    }
}