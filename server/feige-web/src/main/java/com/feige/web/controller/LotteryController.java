package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.service.LotteryService;
import com.feige.web.security.RateLimit;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * 抽奖功能控制器 — 迁移自旧系统 LotteryController
 * 路径: /v1/lottery
 *
 * 重构: Controller 不再直注 Mapper，全部经 LotteryService 调用
 */
@Slf4j
@RestController
@RequestMapping("/v1/lottery")
@RequiredArgsConstructor
@Tag(name = "抽奖", description = "抽奖活动创建/参与/开奖")
public class LotteryController {

    private final LotteryService lotteryService;

    @Operation(summary = "创建抽奖活动")
    @PostMapping("/create")
    @RateLimit(key = "user", limit = 3, window = 60, name = "lottery-create")
    public CommonResult<String> createLottery(@RequestBody Map<String, Object> requestData,
                                               HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        String contentId = (String) requestData.get("contentId");
        Integer schoolId = (Integer) requestData.get("schoolId");
        String title = (String) requestData.get("title");
        String description = (String) requestData.get("description");
        String joinCondition = (String) requestData.get("joinCondition");
        Integer minParticipants = (Integer) requestData.get("minParticipants");
        String deadlineStr = (String) requestData.get("deadline");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> prizesData = (List<Map<String, Object>>) requestData.get("prizes");

        String lotteryId = lotteryService.createLottery(userId, contentId, schoolId,
                title, description, joinCondition, minParticipants, deadlineStr, prizesData);
        return CommonResult.ok(lotteryId, "创建抽奖活动成功");
    }

    @Operation(summary = "用户参与抽奖")
    @PostMapping("/participate")
    @RateLimit(key = "user", limit = 5, window = 60, name = "lottery-participate")
    public CommonResult<Void> participate(@RequestParam String lotteryId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        lotteryService.participate(lotteryId, userId);
        return CommonResult.ok(null, "参与成功");
    }

    @Operation(summary = "手动开奖")
    @PostMapping("/draw")
    @RateLimit(key = "user", limit = 2, window = 60, name = "lottery-draw")
    public CommonResult<Map<String, Object>> drawLottery(@RequestParam String lotteryId,
                                                           HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Map<String, Object> result = lotteryService.drawLottery(lotteryId, userId);
        return CommonResult.ok(result, "开奖成功");
    }

    @Operation(summary = "根据帖子ID获取抽奖详情")
    @GetMapping("/detail/byContent")
    public CommonResult<Map<String, Object>> getLotteryByContentId(@RequestParam String contentId) {
        return CommonResult.ok(lotteryService.getLotteryByContentId(contentId));
    }

    @Operation(summary = "获取奖项列表及中奖名单")
    @GetMapping("/prizes")
    public CommonResult<List<?>> getPrizesWithWinners(@RequestParam String lotteryId) {
        return CommonResult.ok(lotteryService.getPrizes(lotteryId));
    }

    @Operation(summary = "取消抽奖活动")
    @PostMapping("/cancel")
    @RateLimit(key = "user", limit = 3, window = 60, name = "lottery-cancel")
    public CommonResult<Void> cancelLottery(@RequestParam String lotteryId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        lotteryService.cancelLottery(lotteryId, userId);
        return CommonResult.ok(null, "取消成功");
    }

    @Operation(summary = "检查用户是否已参与")
    @GetMapping("/checkParticipated")
    public CommonResult<Map<String, Object>> checkParticipated(@RequestParam String lotteryId,
                                                                 HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        boolean participated = lotteryService.checkParticipated(lotteryId, userId);
        Map<String, Object> data = new HashMap<>();
        data.put("participated", participated);
        return CommonResult.ok(data);
    }
}
