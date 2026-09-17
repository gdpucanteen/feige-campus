package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.service.LotteryService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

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
    public CommonResult<String> createLottery(@Valid @RequestBody LotteryCreateRequest req,
                                               HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // BUG-011: 使用 DTO + @Valid 替代 Map<String, Object>，自动校验入参
        // SEC修复: schoolId 从 JWT 获取，不回退到客户端值，防止跨校创建
        Integer schoolId = requiredSchoolId(request);

        String lotteryId = lotteryService.createLottery(userId, req.getContentId(), schoolId,
                req.getTitle(), req.getDescription(), req.getJoinCondition(),
                req.getMinParticipants(), req.getDeadline(), req.getPrizes());
        return CommonResult.ok(lotteryId, "创建抽奖活动成功");
    }

    @Data
    public static class LotteryCreateRequest {
        private String contentId;
        private Integer schoolId;
        @NotBlank(message = "标题不能为空")
        private String title;
        private String description;
        private String joinCondition;
        private Integer minParticipants;
        private String deadline;
        private List<Map<String, Object>> prizes;
    }

    @Operation(summary = "用户参与抽奖")
    @PostMapping("/participate")
    @RateLimit(key = "user", limit = 5, window = 60, name = "lottery-participate")
    public CommonResult<Void> participate(@RequestParam String lotteryId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        lotteryService.participate(lotteryId, userId, requiredSchoolId(request));
        return CommonResult.ok(null, "参与成功");
    }

    @Operation(summary = "手动开奖")
    @PostMapping("/draw")
    @RateLimit(key = "user", limit = 2, window = 60, name = "lottery-draw")
    public CommonResult<Map<String, Object>> drawLottery(@RequestParam String lotteryId,
                                                           HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Map<String, Object> result = lotteryService.drawLottery(lotteryId, userId, requiredSchoolId(request));
        return CommonResult.ok(result, "开奖成功");
    }

    @Operation(summary = "根据帖子ID获取抽奖详情")
    @GetMapping("/detail/byContent")
    public CommonResult<Map<String, Object>> getLotteryByContentId(@RequestParam String contentId,
                                                                    HttpServletRequest request) {
        return CommonResult.ok(lotteryService.getLotteryByContentId(contentId, requiredSchoolId(request)));
    }

    @Operation(summary = "获取奖项列表及中奖名单")
    @GetMapping("/prizes")
    public CommonResult<List<?>> getPrizesWithWinners(@RequestParam String lotteryId, HttpServletRequest request) {
        return CommonResult.ok(lotteryService.getPrizes(lotteryId, requiredSchoolId(request)));
    }

    @Operation(summary = "取消抽奖活动")
    @PostMapping("/cancel")
    @RateLimit(key = "user", limit = 3, window = 60, name = "lottery-cancel")
    public CommonResult<Void> cancelLottery(@RequestParam String lotteryId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        lotteryService.cancelLottery(lotteryId, userId, requiredSchoolId(request));
        return CommonResult.ok(null, "取消成功");
    }

    @Operation(summary = "检查用户是否已参与")
    @GetMapping("/checkParticipated")
    public CommonResult<Map<String, Object>> checkParticipated(@RequestParam String lotteryId,
                                                                 HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        boolean participated = lotteryService.checkParticipated(lotteryId, userId, requiredSchoolId(request));
        Map<String, Object> data = new HashMap<>();
        data.put("participated", participated);
        return CommonResult.ok(data);
    }

    // ==================== V41: 自动开奖 + 领奖核销 ====================

    @Operation(summary = "查询我的抽奖结果(是否中奖/领奖核销码，仅本人可见)")
    @GetMapping("/my-result")
    public CommonResult<Map<String, Object>> getMyResult(@RequestParam String lotteryId,
                                                          HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // V41: 中奖者本人查看核销码；存量无码记录服务层懒生成回写
        return CommonResult.ok(lotteryService.getMyResult(lotteryId, userId, requiredSchoolId(request)));
    }

    @Operation(summary = "中奖名单(仅创建者/管理员，供核销对账；不含核销码)")
    @GetMapping("/{lotteryId}/winners")
    public CommonResult<List<?>> getWinners(@PathVariable String lotteryId,
                                             HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // V41: 校验码不回传名单接口；平台管理员(schoolId=0)允许跨校，非管理员走租户校验
        return CommonResult.ok(lotteryService.getWinners(lotteryId, userId, optionalSchoolId(request)));
    }

    @Operation(summary = "领奖核销(创建者/管理员按中奖者出示的核销码核销)")
    @PostMapping("/prize/{recordId}/verify")
    @RateLimit(key = "user", limit = 30, window = 60, name = "lottery-prize-verify")
    public CommonResult<Map<String, Object>> verifyPrize(@PathVariable String recordId,
                                                          @Valid @RequestBody PrizeVerifyRequest req,
                                                          HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // V41: 权限=抽奖创建者本人或管理员（对齐 V37 活动核销口径），CAS 防重复核销
        Map<String, Object> result = lotteryService.verifyPrizeByCode(recordId, req.getCode(), userId);
        return CommonResult.ok(result, "核销成功");
    }

    /** V41: 领奖核销请求体 */
    @Data
    public static class PrizeVerifyRequest {
        @NotBlank(message = "核销码不能为空")
        private String code;
    }

    private static Integer requiredSchoolId(HttpServletRequest request) {
        Integer schoolId = optionalSchoolId(request);
        if (schoolId == null || schoolId <= 0) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "无法获取学校信息，请重新登录");
        }
        return schoolId;
    }

    /** V41: 宽松解析 — 平台管理员 JWT schoolId=0/缺失时返回 null（由服务层按管理员口径放行） */
    private static Integer optionalSchoolId(HttpServletRequest request) {
        Object value = request.getAttribute("schoolId");
        Integer schoolId = null;
        if (value instanceof Number number) {
            schoolId = number.intValue();
        } else if (value instanceof String text) {
            try {
                schoolId = Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                // handled by the validation below
            }
        }
        if (schoolId != null && schoolId <= 0) {
            return null;
        }
        return schoolId;
    }
}
