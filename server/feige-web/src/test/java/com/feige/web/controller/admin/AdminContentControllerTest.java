package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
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

/**
 * AdminContentController 单元测试
 * 覆盖: 帖子列表查询/更新帖子状态/折叠帖子
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("管理后台-内容管理控制器测试")
class AdminContentControllerTest {

    @Mock
    private ContentService contentService;

    @Mock
    private HttpServletRequest request;

    @InjectMocks
    private AdminContentController controller;

    // ==================== getContents ====================

    @Test
    @DisplayName("帖子列表-正常分页查询应返回数据")
    void testGetContents_success() {
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.pageContents(eq(1), eq(10), isNull(), isNull(), isNull(), eq("createTime"), isNull()))
                .thenReturn(page);

        CommonResult<PageResult<Content>> result = controller.getContents(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("帖子列表-带关键字查询")
    void testGetContents_withKeyword() {
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content(), new Content()));
        page.setTotal(2);
        when(contentService.pageContents(eq(1), eq(10), isNull(), isNull(), eq("测试"), eq("createTime"), isNull()))
                .thenReturn(page);

        CommonResult<PageResult<Content>> result = controller.getContents(1, 10, "测试", null);

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("帖子列表-按状态过滤（审核页查待审核）")
    void testGetContents_withStateFilter() {
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.pageContents(eq(1), eq(10), isNull(), isNull(), isNull(), eq("createTime"), eq(2)))
                .thenReturn(page);

        CommonResult<PageResult<Content>> result = controller.getContents(1, 10, null, 2);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("帖子列表-空结果集")
    void testGetContents_emptyResult() {
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(contentService.pageContents(anyInt(), anyInt(), any(), any(), any(), anyString(), any()))
                .thenReturn(page);

        CommonResult<PageResult<Content>> result = controller.getContents(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    // ==================== updateContentState ====================

    @Test
    @DisplayName("更新帖子状态-state=0正常应成功")
    void testUpdateContentState_stateZero_success() {
        doNothing().when(contentService).updateContentState("content001", 0);

        CommonResult<Void> result = controller.updateContentState("content001", 0);

        assertEquals(200, result.getCode());
        verify(contentService, times(1)).updateContentState("content001", 0);
    }

    @Test
    @DisplayName("更新帖子状态-state=1正常应成功")
    void testUpdateContentState_stateOne_success() {
        doNothing().when(contentService).updateContentState("content001", 1);

        CommonResult<Void> result = controller.updateContentState("content001", 1);

        assertEquals(200, result.getCode());
        verify(contentService).updateContentState("content001", 1);
    }

    @Test
    @DisplayName("更新帖子状态-state=2正常应成功")
    void testUpdateContentState_stateTwo_success() {
        doNothing().when(contentService).updateContentState("content001", 2);

        CommonResult<Void> result = controller.updateContentState("content001", 2);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("更新帖子状态-state=3正常应成功")
    void testUpdateContentState_stateThree_success() {
        doNothing().when(contentService).updateContentState("content001", 3);

        CommonResult<Void> result = controller.updateContentState("content001", 3);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("更新帖子状态-无效state=4应抛出异常")
    void testUpdateContentState_invalidState_throwException() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.updateContentState("content001", 4));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("非法的帖子状态值"));
        verify(contentService, never()).updateContentState(anyString(), anyInt());
    }

    @Test
    @DisplayName("更新帖子状态-无效state=-1应抛出异常")
    void testUpdateContentState_negativeState_throwException() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.updateContentState("content001", -1));

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        verify(contentService, never()).updateContentState(anyString(), anyInt());
    }

    // ==================== foldContent ====================

    @Test
    @DisplayName("折叠帖子-带原因应成功")
    void testFoldContent_withReason_success() {
        when(request.getAttribute("userId")).thenReturn("admin001");
        doNothing().when(contentService).foldContent("content001", "admin001", "违规内容");

        CommonResult<Void> result = controller.foldContent("content001", "违规内容", request);

        assertEquals(200, result.getCode());
        verify(contentService).foldContent("content001", "admin001", "违规内容");
    }

    @Test
    @DisplayName("折叠帖子-不带原因应成功")
    void testFoldContent_withoutReason_success() {
        when(request.getAttribute("userId")).thenReturn("admin001");
        doNothing().when(contentService).foldContent("content001", "admin001", null);

        CommonResult<Void> result = controller.foldContent("content001", null, request);

        assertEquals(200, result.getCode());
        verify(contentService).foldContent("content001", "admin001", null);
    }
}
