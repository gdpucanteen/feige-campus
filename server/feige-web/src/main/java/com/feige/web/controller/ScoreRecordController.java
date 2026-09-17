package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.ScoreRecord;
import com.feige.service.domain.social.service.ScoreRecordService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 积分控制器 — 迁移自原始 ScoreController
 * 原始路径: /score/* → 新路径: /v1/score/*
 *
 * 安全修复:
 * 移除公开的addScore接口（原接口允许任意用户自行增加积分，存在严重刷分漏洞）
 * 积分变动只能由系统内部业务逻辑触发（签到/发帖/评论等）
 */
@Slf4j
@RestController
@RequestMapping("/v1/score")
@RequiredArgsConstructor
@Tag(name = "积分管理", description = "积分记录/余额查询")
public class ScoreRecordController {

    private final ScoreRecordService scoreRecordService;

    @Operation(summary = "积分记录")
    @GetMapping("/records")
    public CommonResult<PageResult<ScoreRecord>> records(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = scoreRecordService.pageScoreRecords(page, pageSize, userId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "查询余额")
    @GetMapping("/balance")
    public CommonResult<Integer> balance(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(scoreRecordService.getUserScore(userId));
    }
}
