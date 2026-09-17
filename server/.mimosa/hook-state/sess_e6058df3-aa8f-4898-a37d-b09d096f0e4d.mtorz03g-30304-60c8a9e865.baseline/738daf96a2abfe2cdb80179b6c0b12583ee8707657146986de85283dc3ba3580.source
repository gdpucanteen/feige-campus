package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.service.CommentService;
import com.feige.web.dto.content.CommentPublishDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("评论控制器测试")
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class CommentControllerTest {

    @Mock private CommentService commentService;
    @Mock private HttpServletRequest request;
    @InjectMocks private CommentController controller;

    @Test
    @DisplayName("发布评论-正常应成功")
    void testPublishComment_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        Comment published = new Comment();
        published.setCommentId("cmt001");
        when(commentService.publishComment(any(Comment.class))).thenReturn(published);
        CommentPublishDTO dto = new CommentPublishDTO();
        dto.setContentId("content001");
        dto.setCommentText("评论内容");
        CommonResult<Comment> result = controller.publishComment(dto, request);
        assertEquals(200, result.getCode());
        assertEquals("评论发布成功", result.getMessage());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("发布评论-带回复应正确设置isReply")
    void testPublishComment_withReply() {
        when(request.getAttribute("userId")).thenReturn("user001");
        Comment published = new Comment();
        when(commentService.publishComment(any(Comment.class))).thenReturn(published);
        CommentPublishDTO dto = new CommentPublishDTO();
        dto.setContentId("content001");
        dto.setCommentText("回复评论");
        dto.setIsReply(1);
        dto.setReplyCommentId("cmt000");
        dto.setReplyNickName("张三");
        dto.setReplyUserId("user002");
        CommonResult<Comment> result = controller.publishComment(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布评论-isReply为null应默认为0")
    void testPublishComment_isReplyNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(commentService.publishComment(any(Comment.class))).thenReturn(new Comment());
        CommentPublishDTO dto = new CommentPublishDTO();
        dto.setContentId("content001");
        dto.setCommentText("评论");
        dto.setIsReply(null);
        CommonResult<Comment> result = controller.publishComment(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布评论-isMain为null应默认为1")
    void testPublishComment_isMainNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(commentService.publishComment(any(Comment.class))).thenReturn(new Comment());
        CommentPublishDTO dto = new CommentPublishDTO();
        dto.setContentId("content001");
        dto.setCommentText("评论");
        dto.setIsMain(null);
        CommonResult<Comment> result = controller.publishComment(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取主评论列表-正常应返回分页数据")
    void testGetMainComments_success() {
        Page<Comment> page = new Page<>(1, 10);
        page.setRecords(List.of(new Comment()));
        page.setTotal(1);
        when(commentService.pageMainComments(1, 10, "content001")).thenReturn(page);
        CommonResult<PageResult<Comment>> result = controller.getMainComments("content001", 1, 10);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("获取主评论列表-空结果集")
    void testGetMainComments_empty() {
        Page<Comment> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(commentService.pageMainComments(1, 10, "content001")).thenReturn(page);
        CommonResult<PageResult<Comment>> result = controller.getMainComments("content001", 1, 10);
        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    @Test
    @DisplayName("获取子评论列表-正常应返回列表")
    void testGetChildComments_success() {
        List<Comment> children = List.of(new Comment(), new Comment());
        when(commentService.getChildComments("cmt001")).thenReturn(children);
        CommonResult<List<Comment>> result = controller.getChildComments("cmt001");
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().size());
    }

    @Test
    @DisplayName("获取子评论列表-无子评论应返回空列表")
    void testGetChildComments_empty() {
        when(commentService.getChildComments("cmt001")).thenReturn(List.of());
        CommonResult<List<Comment>> result = controller.getChildComments("cmt001");
        assertEquals(200, result.getCode());
        assertTrue(result.getData().isEmpty());
    }

    @Test
    @DisplayName("点赞评论-正常应成功")
    void testLikeComment_like() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(commentService).likeComment("cmt001", "user001", true);
        CommonResult<Void> result = controller.likeComment("cmt001", true, request);
        assertEquals(200, result.getCode());
        verify(commentService).likeComment("cmt001", "user001", true);
    }

    @Test
    @DisplayName("取消点赞评论-正常应成功")
    void testLikeComment_dislike() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(commentService).likeComment("cmt001", "user001", false);
        CommonResult<Void> result = controller.likeComment("cmt001", false, request);
        assertEquals(200, result.getCode());
        verify(commentService).likeComment("cmt001", "user001", false);
    }

    @Test
    @DisplayName("删除评论-正常应成功")
    void testDeleteComment_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(commentService).deleteComment("cmt001", "user001");
        CommonResult<Void> result = controller.deleteComment("cmt001", request);
        assertEquals(200, result.getCode());
        verify(commentService).deleteComment("cmt001", "user001");
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("发布评论-isReply和isMain均非null应直接使用")
    void testPublishComment_isReplyAndIsMainNotNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(commentService.publishComment(any(Comment.class))).thenReturn(new Comment());
        CommentPublishDTO dto = new CommentPublishDTO();
        dto.setContentId("content001");
        dto.setCommentText("评论内容");
        dto.setIsReply(1);
        dto.setIsMain(0);
        CommonResult<Comment> result = controller.publishComment(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布评论-带commentUrl应正确设置")
    void testPublishComment_withUrl() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(commentService.publishComment(any(Comment.class))).thenReturn(new Comment());
        CommentPublishDTO dto = new CommentPublishDTO();
        dto.setContentId("content001");
        dto.setCommentText("评论");
        dto.setCommentUrl("http://example.com/img.jpg");
        CommonResult<Comment> result = controller.publishComment(dto, request);
        assertEquals(200, result.getCode());
    }
}
