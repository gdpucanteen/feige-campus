package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.service.CheckRecordService;
import com.feige.service.domain.content.service.VoteService;
import com.feige.service.domain.content.service.BlockRecordService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AuxiliaryController：内容审核/拉黑/投票 全分支（含 userId 缺失拒绝）
 */
class AuxiliaryControllerCoverage2Test {

    @Mock private CheckRecordService checkRecordService;
    @Mock private BlockRecordService blockRecordService;
    @Mock private VoteService voteService;
    @Mock private ContentService contentService;
    @Mock private HttpServletRequest request;

    private AuxiliaryController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        // BUG-4修复: createVote 需要内容归属校验，构造器新增 contentService 依赖
        controller = new AuxiliaryController(checkRecordService, blockRecordService, voteService, contentService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(2);
    }

    @Test
    void checkContent() {
        when(checkRecordService.checkContent("c1", "u1", 2)).thenReturn(new com.feige.service.domain.social.entity.CheckRecord());
        assertNotNull(controller.checkContent("c1", request).getData());
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.checkContent("c1", request));
    }

    @Test
    void toggleBlock_andIsBlocked() {
        when(blockRecordService.toggleBlock("u1", "t1")).thenReturn(true);
        assertTrue(controller.toggleBlock("t1", request).getData());
        when(blockRecordService.isBlocked("u1", "t1")).thenReturn(false);
        assertFalse(controller.isBlocked("t1", request).getData());
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.toggleBlock("t1", request));
        assertThrows(BusinessException.class, () -> controller.isBlocked("t1", request));
    }

    @Test
    void votes() {
        when(voteService.getVotesByContentId("c1")).thenReturn(List.of(new com.feige.service.domain.content.entity.Vote()));
        assertEquals(1, ((List<?>) controller.getVotes("c1").getData()).size());
        when(voteService.getVotedVoteIds("c1", "u1")).thenReturn(List.of("v1"));
        assertEquals(1, ((List<?>) controller.getMyVotes("c1", request).getData()).size());
        controller.vote("v1", request);
        verify(voteService).vote("v1", "u1");
        com.feige.service.domain.content.entity.Vote created = new com.feige.service.domain.content.entity.Vote();
        // BUG-4修复: createVote 前需通过帖主归属校验
        com.feige.service.domain.content.entity.Content owned = new com.feige.service.domain.content.entity.Content();
        owned.setUserId("u1");
        when(contentService.getContentDetail("c1")).thenReturn(owned);
        when(voteService.createVote("c1", 1, "A", 7)).thenReturn(created);
        assertSame(created, controller.createVote("c1", 1, "A", 7, request).getData());
        when(request.getAttribute("userId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.getMyVotes("c1", request));
        assertThrows(BusinessException.class, () -> controller.vote("v1", request));
        assertThrows(BusinessException.class, () -> controller.createVote("c1", 1, "A", 7, request));
    }
}
