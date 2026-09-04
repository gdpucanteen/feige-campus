package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.Vote;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.social.entity.CheckRecord;
import com.feige.service.domain.social.service.CheckRecordService;
import com.feige.service.domain.content.service.VoteService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("辅助功能控制器测试")
class AuxiliaryControllerTest {

    @InjectMocks
    private AuxiliaryController auxiliaryController;

    @Mock
    private CheckRecordService checkRecordService;

    @Mock
    private BlockRecordService blockRecordService;

    @Mock
    private VoteService voteService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 提交内容审核成功")
    void testCheckContent_success() {
        when(request.getAttribute("userId")).thenReturn("admin001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        CheckRecord checkRecord = new CheckRecord();
        when(checkRecordService.checkContent("content001", "admin001", 1))
                .thenReturn(checkRecord);

        CommonResult<?> result = auxiliaryController.checkContent("content001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - userId为null时审核抛出UNAUTHORIZED")
    void testCheckContent_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () ->
                auxiliaryController.checkContent("content001", request));
    }

    @Test
    @DisplayName("正常场景 - 拉黑用户")
    void testToggleBlock_block() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(blockRecordService.toggleBlock("user001", "user002")).thenReturn(true);

        CommonResult<Boolean> result = auxiliaryController.toggleBlock("user002", request);

        assertEquals(200, result.getCode());
        assertTrue(result.getData());
    }

    @Test
    @DisplayName("正常场景 - 取消拉黑用户")
    void testToggleBlock_unblock() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(blockRecordService.toggleBlock("user001", "user002")).thenReturn(false);

        CommonResult<Boolean> result = auxiliaryController.toggleBlock("user002", request);

        assertEquals(200, result.getCode());
        assertFalse(result.getData());
    }

    @Test
    @DisplayName("正常场景 - 检查是否已拉黑(已拉黑)")
    void testIsBlocked_true() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(blockRecordService.isBlocked("user001", "user002")).thenReturn(true);

        CommonResult<Boolean> result = auxiliaryController.isBlocked("user002", request);

        assertEquals(200, result.getCode());
        assertTrue(result.getData());
    }

    @Test
    @DisplayName("边界条件 - 检查是否已拉黑(未拉黑)")
    void testIsBlocked_false() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(blockRecordService.isBlocked("user001", "user002")).thenReturn(false);

        CommonResult<Boolean> result = auxiliaryController.isBlocked("user002", request);

        assertEquals(200, result.getCode());
        assertFalse(result.getData());
    }

    @Test
    @DisplayName("正常场景 - 获取帖子投票选项")
    void testGetVotes_success() {
        when(voteService.getVotesByContentId("content001"))
                .thenReturn(java.util.List.of());

        CommonResult<?> result = auxiliaryController.getVotes("content001");

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 投票成功")
    void testVote_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(voteService).vote("vote001", "user001");

        CommonResult<Void> result = auxiliaryController.vote("vote001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 创建投票")
    void testCreateVote_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        Vote vote = new Vote();
        when(voteService.createVote("content001", 0, "选项1,选项2,选项3", 7))
                .thenReturn(vote);

        CommonResult<?> result = auxiliaryController.createVote("content001", 0, "选项1,选项2,选项3", 7, request);

        assertEquals(200, result.getCode());
    }

    // ==================== userId为null分支测试 ====================

    @Test
    @DisplayName("权限校验 - 拉黑用户userId为null时抛出UNAUTHORIZED")
    void testToggleBlock_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () ->
                auxiliaryController.toggleBlock("user002", request));
    }

    @Test
    @DisplayName("权限校验 - 检查拉黑userId为null时抛出UNAUTHORIZED")
    void testIsBlocked_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () ->
                auxiliaryController.isBlocked("user002", request));
    }

    @Test
    @DisplayName("权限校验 - 投票userId为null时抛出UNAUTHORIZED")
    void testVote_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () ->
                auxiliaryController.vote("vote001", request));
    }

    @Test
    @DisplayName("权限校验 - 创建投票userId为null时抛出UNAUTHORIZED")
    void testCreateVote_userIdNull_throwsException() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () ->
                auxiliaryController.createVote("content001", 0, "选项1", 7, request));
    }
}
