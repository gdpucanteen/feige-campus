package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.service.CheckRecordService;
import com.feige.service.domain.content.service.VoteService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 辅助功能控制器（合并版）
 * 迁移旧系统: CheckRecordController + BlockRecordController + LotteryController(投票部分)
 * 签到/审核/拉黑/投票
 */
@Slf4j
@RestController
@RequestMapping("/v1/auxiliary")
@RequiredArgsConstructor
@Tag(name = "辅助功能", description = "审核/拉黑/投票")
public class AuxiliaryController {

    private final CheckRecordService checkRecordService;
    private final BlockRecordService blockRecordService;
    private final VoteService voteService;
    private final ContentService contentService; // BUG-4(P2)修复: 投票归属校验需要查帖子

    // ============ 审核 ============

    @Operation(summary = "提交内容审核")
    @PostMapping("/check")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<?> checkContent(
            @RequestParam String contentId,
            HttpServletRequest request) {
        // Bug Fix: userId从JWT获取，不接受客户端传入（IDOR修复）
        // 安全修复: 仅管理员可调用内容审核接口
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // SEC-AUX-01修复: schoolId从JWT获取，不接受客户端传入，防止跨校数据篡改
        Object jwtSchoolId = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(jwtSchoolId);
        return CommonResult.ok(checkRecordService.checkContent(contentId, userId, schoolId));
    }

    // ============ 拉黑 ============

    @Operation(summary = "拉黑/取消拉黑用户")
    @PostMapping("/block/toggle")
    public CommonResult<Boolean> toggleBlock(
            @RequestParam String targetId,
            HttpServletRequest request) {
        // Bug Fix: userId从JWT获取（IDOR修复）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return CommonResult.ok(blockRecordService.toggleBlock(userId, targetId));
    }

    @Operation(summary = "检查是否已拉黑")
    @GetMapping("/block/check")
    public CommonResult<Boolean> isBlocked(
            @RequestParam String targetId,
            HttpServletRequest request) {
        // Bug Fix: userId从JWT获取（IDOR修复）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return CommonResult.ok(blockRecordService.isBlocked(userId, targetId));
    }

    // ============ 投票 ============

    @Operation(summary = "获取帖子投票选项")
    @GetMapping("/vote/{contentId}")
    public CommonResult<?> getVotes(@PathVariable String contentId) {
        return CommonResult.ok(voteService.getVotesByContentId(contentId));
    }

    @Operation(summary = "查询当前用户在该帖子的投票记录")
    @GetMapping("/vote/mine/{contentId}")
    public CommonResult<?> getMyVotes(
            @PathVariable String contentId,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return CommonResult.ok(voteService.getVotedVoteIds(contentId, userId));
    }

    @Operation(summary = "投票")
    @PostMapping("/vote/{voteId}")
    @RateLimit(key = "user", limit = 10, window = 60, name = "vote")
    public CommonResult<Void> vote(
            @PathVariable String voteId,
            HttpServletRequest request) {
        // Bug Fix: userId从JWT获取（IDOR修复）
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        voteService.vote(voteId, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "创建投票")
    @PostMapping("/vote/create")
    @RateLimit(key = "user", limit = 5, window = 300, name = "vote-create")
    public CommonResult<?> createVote(
            @RequestParam String contentId,
            @RequestParam(defaultValue = "0") int isMultiple,
            @RequestParam String optionText,
            @RequestParam(defaultValue = "7") int deadlineDays,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // BUG-4(P2)修复: 创建投票必须校验 contentId 归属 — 原实现 userId 取出后未使用，
        // 任意用户可对他人帖子挂载任意投票（钓鱼选项/垃圾内容），对不存在 contentId
        // 也会产生悬挂数据。现校验: 帖子存在 且 调用者为帖主或管理员。
        Content content = contentService.getContentDetail(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean isAdmin = auth != null && auth.getAuthorities() != null &&
                auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin && !userId.equals(content.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅帖子作者可创建投票");
        }
        return CommonResult.ok(voteService.createVote(contentId, isMultiple, optionText, deadlineDays));
    }
}
