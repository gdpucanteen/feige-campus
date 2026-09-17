package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentService;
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
    private final ContentService contentService; // 收尾10修复: 下架/恢复/删除评论需同步帖子 commentNum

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
        Comment comment = commentService.getById(commentId);
        if (comment == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "评论不存在");
        }
        // 收尾10修复: 管理员下架/恢复与用户侧发布/删除保持同一计数口径 —
        // commentState=0 才计入帖子 commentNum（见 CommentServiceImpl），
        // 下架(→3)递减、恢复(→0)递增，子评论同步调整主评论 childrenNum。
        Integer prevState = comment.getCommentState();
        if (prevState != null && prevState == state) {
            return CommonResult.ok(); // 状态未变化，幂等返回，不重复调整计数
        }
        boolean success = commentService.update(
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Comment>()
                .eq(Comment::getCommentId, commentId)
                .eq(Comment::getCommentState, prevState) // CAS: 前置状态未变才生效，防并发重复加减
                .set(Comment::getCommentState, state)
                .set(Comment::getUpdateTime, java.time.LocalDateTime.now())
        );
        if (!success) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.CONFLICT, "评论状态已变更，请刷新后重试");
        }
        boolean wasVisible = Integer.valueOf(0).equals(prevState);
        boolean willVisible = state == 0;
        if (wasVisible != willVisible) {
            adjustCommentCounts(comment, willVisible ? 1 : -1);
        }
        return CommonResult.ok();
    }

    @Operation(summary = "删除评论(管理)")
    @DeleteMapping("/{commentId}")
    public CommonResult<Void> deleteComment(@PathVariable String commentId) {
        // P1-8修复: 管理员删除评论不经过 deleteComment（会校验作者权限），
        // 直接更新评论状态为已删除(3)
        // 收尾10修复: 与用户侧删除口径一致 — CAS 仅在正常态(0)生效并递减计数，
        // 重复删除/已下架评论不再重复扣减 commentNum/childrenNum。
        Comment comment = commentService.getById(commentId);
        if (comment == null) {
            return CommonResult.ok(); // 与原行为一致：不存在时静默成功
        }
        boolean updated = commentService.update(
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Comment>()
                .eq(Comment::getCommentId, commentId)
                .eq(Comment::getCommentState, 0) // 仅正常状态可删除，CAS 防重复扣减
                .set(Comment::getCommentState, 3)
                .set(Comment::getUpdateTime, java.time.LocalDateTime.now())
        );
        if (updated) {
            adjustCommentCounts(comment, -1);
        }
        return CommonResult.ok();
    }

    /**
     * 收尾10修复: 同步帖子 commentNum 与主评论 childrenNum（对齐 CommentServiceImpl 既有 CAS 逻辑）。
     * commentNum 使用 GREATEST(0, ...) 防负数；子评论按 replyCommentId 调整主评论 childrenNum。
     */
    private void adjustCommentCounts(Comment comment, int delta) {
        if (delta == 0) {
            return;
        }
        if (delta > 0) {
            contentService.update(
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                    .eq(Content::getContentId, comment.getContentId())
                    .setSql("commentNum = commentNum + {0}", delta));
        } else {
            contentService.update(
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Content>()
                    .eq(Content::getContentId, comment.getContentId())
                    .setSql("commentNum = GREATEST(0, commentNum + {0})", delta));
        }
        if (comment.getIsMain() == 0
                && StringUtils.hasText(comment.getReplyCommentId())) {
            commentService.updateChildrenNum(comment.getReplyCommentId(), delta);
        }
    }
}
