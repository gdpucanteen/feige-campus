package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.service.SignService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 打卡签到控制器
 * 任务 #4: 迁移签到功能
 * 修复Bug#20: 业务逻辑下沉至SignService，Controller仅负责路由
 */
@Slf4j
@RestController
@RequestMapping("/v1/sign")
@RequiredArgsConstructor
@Tag(name = "签到打卡", description = "每日签到/连续签到/签到记录")
public class SignController {

    private final SignService signService;

    @Operation(summary = "每日签到")
    @PostMapping("/daily")
    public CommonResult<Map<String, Object>> dailySign(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Map<String, Object> result = signService.dailySign(userId);
        return CommonResult.ok(result, "签到成功");
    }

    @Operation(summary = "签到状态")
    @GetMapping("/status")
    public CommonResult<Map<String, Object>> status(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Map<String, Object> result = signService.getSignStatus(userId);
        return CommonResult.ok(result);
    }

    @Operation(summary = "签到历史")
    @GetMapping("/records")
    public CommonResult<?> records(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        var result = signService.pageSignRecords(page, pageSize, userId);
        return CommonResult.ok(PageResult.from(result));
    }
}
