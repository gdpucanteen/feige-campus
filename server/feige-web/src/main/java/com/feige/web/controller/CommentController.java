package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.service.CommentService;
import com.feige.web.dto.content.CommentPublishDTO;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 评论控制器 — 迁移自原始 CommentController
 * 原始路径: /comment/* → 新路径: /v1/comment/*
 */
@Slf4j
@RestController
@RequestMapping("/v1/comment")
@RequiredArgsConstructor
@Tag(name = "评论管理", description = "评论发布/查询/点赞/删除")
public class CommentController {

    private final CommentService commentService;

    @Operation(summary = "发布评论")
    @PostMapping("/publish")
    @RateLimit(key = "user", limit = 10, window = 60, name = "comment-publish")
    public CommonResult<Comment> publishComment(@Valid @RequestBody CommentPublishDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // S5修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        Comment comment = new Comment();
        comment.setContentId(dto.getContentId());
        comment.setCommentText(dto.getCommentText());
        comment.setCommentUrl(dto.getCommentUrl());
        comment.setReplyCommentId(dto.getReplyCommentId());
        comment.setIsReply(dto.getIsReply() != null ? dto.getIsReply() : 0);
        comment.setReplyNickName(dto.getReplyNickName());
        comment.setReplyUserId(dto.getReplyUserId());
        comment.setIsMain(dto.getIsMain() != null ? dto.getIsMain() : 1);
        // 服务端强制赋值，客户端不可控
        comment.setUserId(userId);
        comment.setChildrenNum(0);
        comment.setUpNum(0);
        comment.setDownNum(0);
        comment.setInformNum(0);
        comment.setCommentState(0);
        Comment result = commentService.publishComment(comment);
        return CommonResult.ok(result, "评论发布成功");
    }

    /** 保留旧的 Java 调用签名，兼容内部调用方。 */
    public CommonResult<PageResult<Comment>> getMainComments(String contentId, int page, int pageSize) {
        var p = commentService.pageMainComments(page, pageSize, contentId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取帖子的主评论列表")
    @GetMapping("/main/{contentId}")
    public CommonResult<PageResult<Comment>> getMainComments(
            @PathVariable String contentId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            jakarta.servlet.http.HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = org.springframework.util.StringUtils.hasText(userId)
                ? commentService.pageMainComments(page, pageSize, contentId, "new", userId)
                : commentService.pageMainComments(page, pageSize, contentId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取子评论列表")
    @GetMapping("/child/{commentId}")
    public CommonResult<List<Comment>> getChildComments(@PathVariable String commentId) {
        return CommonResult.ok(commentService.getChildComments(commentId));
    }

    @Operation(summary = "点赞/取消点赞评论")
    @PostMapping("/{commentId}/like")
    @com.feige.web.security.RateLimit(key = "user", limit = 30, window = 60, name = "like-comment")
    public CommonResult<Void> likeComment(
            @PathVariable String commentId,
            @RequestParam(defaultValue = "true") boolean isLike,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        commentService.likeComment(commentId, userId, isLike);
        return CommonResult.ok();
    }

    @Operation(summary = "删除评论")
    @DeleteMapping("/{commentId}")
    public CommonResult<Void> deleteComment(@PathVariable String commentId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        commentService.deleteComment(commentId, userId);
        return CommonResult.ok();
    }
}
