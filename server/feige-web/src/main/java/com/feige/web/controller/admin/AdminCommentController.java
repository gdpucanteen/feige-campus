package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.service.CommentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

/**
 * P1-8: 管理后台 - 评论管理
 * 路径: /v1/admin/comments/**
 *
 * 功能: 按帖子/用户/状态筛选评论，下架/恢复评论
 */
@RestController
@RequestMapping("/v1/admin/comments")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "管理后台-评论管理", description = "评论管理接口")
public class AdminCommentController {

    private final CommentService commentService;

    @Operation(summary = "评论列表(管理)")
    @GetMapping
    public CommonResult<PageResult<Comment>> getComments(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String contentId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) Integer state,
            @RequestParam(required = false) String keyword
    ) {
        LambdaQueryWrapper<Comment> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(contentId)) {
            wrapper.eq(Comment::getContentId, contentId);
        }
        if (StringUtils.hasText(userId)) {
            wrapper.eq(Comment::getUserId, userId);
        }
        if (state != null) {
            wrapper.eq(Comment::getCommentState, state);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(Comment::getCommentText, keyword);
        }
        wrapper.orderByDesc(Comment::getCreateTime);
        Page<Comment> p = commentService.page(new Page<>(page, pageSize), wrapper);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "更新评论状态(下架/恢复)")
    @PutMapping("/{commentId}/state")
    public CommonResult<Void> updateCommentState(
            @PathVariable String commentId,
            @RequestParam int state
    ) {
        // 0=正常, 3=已删除(下架)
        if (state != 0 && state != 3) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.VALIDATION_ERROR, "非法的评论状态值");
        }
        // SEC修复: CAS原子更新，校验评论存在性，避免对不存在的评论静默成功
        boolean success = commentService.update(
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Comment>()
                .eq(Comment::getCommentId, commentId)
                .set(Comment::getCommentState, state)
                .set(Comment::getUpdateTime, java.time.LocalDateTime.now())
        );
        if (!success) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "评论不存在");
        }
        return CommonResult.ok();
    }

    @Operation(summary = "删除评论(管理)")
    @DeleteMapping("/{commentId}")
    public CommonResult<Void> deleteComment(@PathVariable String commentId) {
        // P1-8修复: 管理员删除评论不经过 deleteComment（会校验作者权限），
        // 直接更新评论状态为已删除(3)
        commentService.update(
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Comment>()
                .eq(Comment::getCommentId, commentId)
                .set(Comment::getCommentState, 3)
                .set(Comment::getUpdateTime, java.time.LocalDateTime.now())
        );
        return CommonResult.ok();
    }
}
