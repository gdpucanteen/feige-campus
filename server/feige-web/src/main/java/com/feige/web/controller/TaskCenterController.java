package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.service.TaskProgressService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * P1-5: 每日任务中心
 * 路径: /v1/task/**
 */
@RestController
@RequestMapping("/v1/task")
@RequiredArgsConstructor
@Tag(name = "每日任务", description = "任务列表/领取奖励")
public class TaskCenterController {

    private final TaskProgressService taskProgressService;

    @Operation(summary = "每日任务列表（含进度与领取状态）")
    @GetMapping("/daily")
    @RateLimit(key = "user", limit = 30, window = 60, name = "task-daily")
    public CommonResult<List<Map<String, Object>>> dailyTasks(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            return CommonResult.ok(List.of());
        }
        return CommonResult.ok(taskProgressService.getDailyTasks(userId));
    }

    @Operation(summary = "领取任务奖励")
    @PostMapping("/{taskCode}/claim")
    @RateLimit(key = "user", limit = 10, window = 60, name = "task-claim")
    public CommonResult<Map<String, Object>> claim(
            @PathVariable String taskCode,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        int rewarded = taskProgressService.claim(userId, taskCode);
        return CommonResult.ok(Map.of("reward", rewarded), "领取成功");
    }
}
