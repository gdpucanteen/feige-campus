package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Inform;
import com.feige.service.domain.content.service.InformService;
import com.feige.common.utils.IdUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 举报控制器 — 迁移自原始 InformController
 * 路径: /v1/inform
 */
@Slf4j
@RestController
@RequestMapping("/v1/inform")
@RequiredArgsConstructor
@Tag(name = "举报管理", description = "提交举报/举报列表")
public class InformController {

    private final InformService informService;

    @Operation(summary = "提交举报")
    @PostMapping("/submit")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 3600, name = "inform-submit")
    public CommonResult<Void> submit(@Valid @RequestBody InformSubmitDTO dto, HttpServletRequest request) {
        // 修复Bug#21: 使用DTO防止Mass Assignment，服务端强制赋值敏感字段
        String userId = (String) request.getAttribute("userId");
        Inform inform = new Inform();
        inform.setInformId(IdUtils.generateId());
        inform.setUserId(userId);
        inform.setContentId(dto.getContentId());
        inform.setTargetId(dto.getTargetId());
        inform.setTargetText(dto.getTargetText());
        inform.setInformInfo(dto.getInformInfo());
        inform.setInformUrl(dto.getInformUrl());
        inform.setIsContent(dto.getIsContent() != null ? dto.getIsContent() : 1);
        inform.setState(0); // 待处理
        inform.setCreateTime(java.time.LocalDateTime.now());
        informService.save(inform);
        return CommonResult.ok();
    }

    @Operation(summary = "我的举报列表")
    @GetMapping("/list")
    public CommonResult<PageResult<Inform>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        var p = informService.page(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize),
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Inform>()
                        .eq(Inform::getUserId, userId)
                        .orderByDesc(Inform::getCreateTime));
        return CommonResult.ok(PageResult.from(p));
    }

    // 修复Bug#21: 举报提交DTO，防止Mass Assignment
    @Data
    public static class InformSubmitDTO {
        @NotBlank private String contentId;
        private String targetId;       // 被举报的目标ID
        private String targetText;     // 被举报的目标内容摘录
        @NotBlank private String informInfo;  // 举报理由
        private String informUrl;      // 举报证据图片URL
        private Integer isContent;     // 1=帖子举报, 0=其他
    }
}
