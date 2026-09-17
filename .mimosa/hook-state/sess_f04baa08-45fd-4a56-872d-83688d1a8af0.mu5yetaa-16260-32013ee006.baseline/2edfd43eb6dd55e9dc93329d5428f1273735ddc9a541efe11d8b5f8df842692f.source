package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.service.RemindService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 通知/提醒控制器 — 迁移自原始 RemindController
 * 原始路径: /remind/* → 新路径: /v1/remind/*
 */
@Slf4j
@RestController
@RequestMapping("/v1/remind")
@RequiredArgsConstructor
@Tag(name = "通知管理", description = "通知列表/已读/未读数量")
public class RemindController {

    private final RemindService remindService;

    @Operation(summary = "通知列表")
    @GetMapping("/page")
    public CommonResult<PageResult<Remind>> page(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = remindService.pageReminds(page, pageSize, userId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "标记已读")
    @PostMapping("/read")
    public CommonResult<Void> markAsRead(@RequestParam String remindId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        remindService.markAsRead(remindId, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "全部标记已读")
    @PostMapping("/read-all")
    public CommonResult<Void> markAllAsRead(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        remindService.markAllAsRead(userId);
        return CommonResult.ok();
    }

    @Operation(summary = "按类型查询通知")
    @GetMapping("/type")
    public CommonResult<PageResult<Remind>> pageByType(
            @RequestParam int type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = remindService.pageRemindsByType(type, page, pageSize, userId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "未读数量")
    @GetMapping("/unread")
    public CommonResult<Integer> unreadCount(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(remindService.getUnreadCount(userId));
    }

    @Operation(summary = "AA2: 删除通知")
    @DeleteMapping("/{remindId}")
    public CommonResult<Void> deleteRemind(@PathVariable String remindId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        remindService.deleteRemind(remindId, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "AA2: 批量删除通知")
    @DeleteMapping("/batch")
    public CommonResult<Void> batchDeleteReminds(@RequestBody java.util.List<String> remindIds, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        remindService.batchDeleteReminds(remindIds, userId);
        return CommonResult.ok();
    }
}
