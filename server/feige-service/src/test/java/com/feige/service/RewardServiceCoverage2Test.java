package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.entity.Reward;
import com.feige.service.domain.social.mapper.RewardMapper;
import com.feige.service.domain.social.service.impl.RewardServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * RewardServiceImpl：createReward 全分支 / getRewardByContentId
 */
class RewardServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private ContentService contentService;
    @Mock private CommentService commentService;
    @Mock private RewardMapper rewardMapper;

    private RewardServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = spy(new RewardServiceImpl(contentService, commentService));
        ReflectionTestUtils.setField(service, "baseMapper", rewardMapper);
        doReturn(true).when(service).save(any(Reward.class));
    }

    @Test
    void createReward_validations() {
        assertThrows(BusinessException.class, () -> service.createReward(new Reward(), "u1"));
        assertThrows(BusinessException.class, () -> service.createReward(new Reward().setContentId("c1"), ""));
        assertThrows(BusinessException.class, () -> service.createReward(new Reward().setContentId("c1"), "u1"));
        assertThrows(BusinessException.class, () -> service.createReward(
                new Reward().setContentId("c1").setRewardNumber(0), "u1"));
        assertThrows(BusinessException.class, () -> service.createReward(
                new Reward().setContentId("c1").setRewardNumber(10000), "u1"));
        // 帖子不存在 / 已删除
        when(contentService.getContentById("c1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.createReward(
                new Reward().setContentId("c1").setRewardNumber(5), "u1"));
        when(contentService.getContentById("c1")).thenReturn(new Content().setContentId("c1").setContentState(1));
        assertThrows(BusinessException.class, () -> service.createReward(
                new Reward().setContentId("c1").setRewardNumber(5), "u1"));
    }

    @Test
    void createReward_success_withXssClean() {
        // BUG-12修复: 校验帖子归属 — 帖子必须属于当前用户；一帖一悬赏查重需通过
        when(contentService.getContentById("c1")).thenReturn(
                new Content().setContentId("c1").setContentState(0).setUserId("u1"));
        doReturn(0L).when(service).count(any());
        Reward reward = new Reward().setContentId("c1").setRewardNumber(5)
                .setRewardAllocation("<script>alert(1)</script>ok");
        Reward result = service.createReward(reward, "u1");
        assertFalse(result.getRewardAllocation().contains("<script>"));
        assertEquals("u1", result.getUserId());
        assertEquals(0, result.getRewardState());
        verify(service).save(result);
        verify(contentService).update(any());
    }

    @Test
    void getRewardByContentId() {
        // BUG-12修复: getOne 改为两参 (wrapper, false) 不抛多行异常版本
        doReturn(null).when(service).getOne(any(), anyBoolean());
        assertNull(service.getRewardByContentId("c1"));
        Reward r = new Reward().setContentId("c1");
        doReturn(r).when(service).getOne(any(), anyBoolean());
        assertSame(r, service.getRewardByContentId("c1"));
    }
}
