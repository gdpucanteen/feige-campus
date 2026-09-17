package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Topic;
import com.feige.service.domain.content.service.TopicService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * P2: 管理后台 - 话题运营
 * 路径: /v1/admin/topics/**
 */
@RestController
@RequestMapping("/v1/admin/topics")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-话题运营", description = "话题列表/官方标记/启停")
public class AdminTopicController {

    private final TopicService topicService;

    @Operation(summary = "话题列表(含停用, 按帖数倒序)")
    @GetMapping
    public CommonResult<PageResult<Topic>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword) {
        Page<Topic> p = topicService.pageForAdmin(page, pageSize, keyword);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "设置/取消官方话题")
    @PutMapping("/{topicId}/official")
    @RateLimit(key = "user", limit = 20, window = 60, name = "admin-topic-official")
    public CommonResult<Void> setOfficial(
            @PathVariable String topicId,
            @RequestParam boolean isOfficial) {
        topicService.setOfficial(topicId, isOfficial);
        return CommonResult.ok();
    }

    @Operation(summary = "启用/停用话题")
    @PutMapping("/{topicId}/state")
    @RateLimit(key = "user", limit = 20, window = 60, name = "admin-topic-state")
    public CommonResult<Void> setState(
            @PathVariable String topicId,
            @RequestParam int state) {
        topicService.setState(topicId, state);
        return CommonResult.ok();
    }
}
