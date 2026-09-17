package com.feige.web.controller;

import com.feige.common.enums.ContentState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Inform;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.InformService;
import com.feige.common.security.SecurityUtils;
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
    private final ContentService contentService;
    // P2-8: 举报处理结果通知举报人
    private final com.feige.service.mq.MessageProducer messageProducer;
    // P2-8b: 举报成立扣除被举报人信用分 — 可缺省依赖
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.user.service.UserCreditService userCreditService;

    @Operation(summary = "提交举报")
    @PostMapping("/submit")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 3600, name = "inform-submit")
    public CommonResult<Void> submit(@Valid @RequestBody InformSubmitDTO dto, HttpServletRequest request) {
        // T4.4修复: 使用DTO防止Mass Assignment，服务端强制赋值敏感字段
        String userId = (String) request.getAttribute("userId");
        Inform inform = new Inform();
        inform.setInformId(IdUtils.generateOrderedId());
        inform.setUserId(userId);
        inform.setContentId(dto.getContentId());
        inform.setTargetId(dto.getTargetId());
        inform.setTargetText(dto.getTargetText());
        inform.setInformInfo(dto.getInformInfo());
        inform.setInformUrl(dto.getInformUrl());
        inform.setIsContent(dto.getIsContent() != null ? dto.getIsContent() : 1);
        inform.setState(0); // 待处理
        // 修复: 设置schoolId以支持多校区隔离过滤
        Long schoolId = SecurityUtils.getCurrentSchoolId();
        if (schoolId != null) {
            inform.setSchoolId(schoolId.intValue());
        }
        inform.setCreateTime(java.time.LocalDateTime.now());
        inform.setUpdateTime(java.time.LocalDateTime.now());
        informService.save(inform);
        log.info("举报提交成功: informId={}, targetId={}, userId={}", inform.getInformId(), inform.getTargetId(), userId);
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

    @Operation(summary = "管理后台-举报列表（分页）")
    @GetMapping("/page")
    public CommonResult<PageResult<Inform>> adminPage(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer state,
            @RequestParam(required = false) Integer schoolId,
            HttpServletRequest request) {
        // 管理后台接口需要管理员权限
        requireAdmin();
        var queryWrapper = new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Inform>()
                .orderByDesc(Inform::getCreateTime);
        if (state != null && state >= 0) {
            queryWrapper.eq(Inform::getState, state);
        }
        if (schoolId != null && schoolId > 0) {
            queryWrapper.eq(Inform::getSchoolId, schoolId);
        }
        var p = informService.page(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize),
                queryWrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "管理后台-处理举报")
    @PostMapping("/{informId}/handle")
    public CommonResult<Void> handle(
            @PathVariable String informId,
            @RequestParam int state,
            @RequestParam(required = false) String rejectReason,
            HttpServletRequest request) {
        // 管理后台接口需要管理员权限
        requireAdmin();
        String handlerId = (String) request.getAttribute("userId");

        // T4.4修复: 使用 InformService.handleInform（CAS防护），并联动内容下架
        Inform inform = informService.getById(informId);
        if (inform == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "举报记录不存在");
        }

        informService.handleInform(informId, state, handlerId);

        // T4.4修复: 举报确认后联动内容下架（state=1 表示举报成立，内容下架）
        if (state == 1 && inform.getIsContent() == 1 && inform.getContentId() != null) {
            try {
                contentService.updateContentState(inform.getContentId(), ContentState.TAKEN_DOWN.getCode());
                log.info("举报处理联动内容下架: informId={}, contentId={}, handler={}", informId, inform.getContentId(), handlerId);
            } catch (Exception e) {
                log.error("举报联动内容下架失败: informId={}, contentId={}, err={}", informId, inform.getContentId(), e.getMessage());
            }
        }

        // P2-8b: 举报成立联动被举报人信用分 -10（跨过先审后发/禁发阈值后自动生效）
        if (state == 1 && userCreditService != null
                && inform.getInformedUserId() != null && !inform.getInformedUserId().isEmpty()) {
            userCreditService.adjust(inform.getInformedUserId(), -10, "report_confirmed:" + informId);
        }

        // P2-8: 治理透明化 — 处理结果通知举报人（失败不影响处理主流程）
        try {
            String reporterId = inform.getUserId();
            if (reporterId != null && !reporterId.isEmpty()) {
                String title = state == 1 ? "你的举报已处理" : "你的举报已核实完毕";
                String content = state == 1
                        ? "感谢你的举报，经核实情况属实，相关内容已处理。"
                        : "感谢你的举报，经核实暂未发现违规，欢迎继续监督社区。";
                messageProducer.sendNotification(com.feige.service.mq.NotificationMessage.builder()
                        .type(com.feige.service.mq.NotificationMessage.NotificationType.SYSTEM)
                        .toUserId(reporterId)
                        .title(title)
                        .content(content)
                        .bizId(inform.getContentId())
                        .build());
            }
        } catch (Exception e) {
            log.warn("举报结果通知举报人失败: informId={}, err={}", informId, e.getMessage());
        }
        return CommonResult.ok(null, "处理成功");
    }

    // T4.4修复: 举报提交DTO，防止Mass Assignment
    @Data
    public static class InformSubmitDTO {
        private String contentId;       // 关联内容ID（可为空）
        @NotBlank private String targetId;       // 被举报的目标ID
        private String targetText;     // 被举报的目标内容摘录
        @NotBlank private String informInfo;  // 举报理由
        private String informUrl;      // 举报证据图片URL
        private Integer isContent;     // 1=帖子举报, 0=其他
    }

    /**
     * T4.4: 提取管理员权限校验为公共方法
     */
    private void requireAdmin() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null ||
                auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }
}
