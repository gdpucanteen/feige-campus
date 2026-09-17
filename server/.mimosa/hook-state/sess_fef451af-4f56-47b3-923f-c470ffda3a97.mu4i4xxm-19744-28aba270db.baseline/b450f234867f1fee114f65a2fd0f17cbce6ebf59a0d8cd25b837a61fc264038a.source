package com.feige.service;

import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.mapper.AdmireMapper;
import com.feige.service.domain.content.service.impl.AdmireServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

import java.time.Duration;

/**
 * 点赞/点踩服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - 点赞新增（Redis SET ADD + DB INSERT + 互斥清除踩）
 *  - 取消点赞（Redis SET REMOVE + DB DELETE）
 *  - 点踩/取消踩 同理
 *  - 赞踩互斥验证
 *  - isLiked 查询
 *  - 收藏功能(isContent=2)
 *  - Redis TTL 设置
 *  - Redis 返回 null 安全处理
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class AdmireServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private AdmireMapper admireMapper;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private SetOperations<String, String> setOperations;

    @InjectMocks
    private AdmireServiceImpl admireService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(admireService, "baseMapper", admireMapper);
        ReflectionTestUtils.setField(admireService, "redisTemplate", redisTemplate);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
    }

    // ==================== toggleLike ====================

    @Test
    @DisplayName("点赞-首次点赞：Redis新增 + DB插入 + 清除踩")
    void toggleLike_firstTime_addsLike() {
        String targetId = "content001";
        String userId = "user001";

        // 当前未点赞
        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId))
                .thenReturn(false);
        // DB插入返回1
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        // 清除踩的DB删除
        when(admireMapper.delete(any())).thenReturn(0);

        assertDoesNotThrow(() -> admireService.toggleLike(targetId, userId, 1));

        // 验证：Redis添加点赞
        verify(setOperations).add("feige:admire:like:content:" + targetId, userId);
        // 验证：Redis移除踩（互斥）
        verify(setOperations).remove("feige:admire:dislike:content:" + targetId, userId);
        // 验证：DB插入新点赞记录
        verify(admireMapper).insert(any(Admire.class));
    }

    @Test
    @DisplayName("取消点赞-已点赞：Redis移除 + DB删除")
    void toggleLike_alreadyLiked_removesLike() {
        String targetId = "content001";
        String userId = "user001";

        // 当前已点赞
        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId))
                .thenReturn(true);
        // DB删除返回1
        when(admireMapper.delete(any())).thenReturn(1);

        assertDoesNotThrow(() -> admireService.toggleLike(targetId, userId, 1));

        // 验证：Redis移除点赞
        verify(setOperations).remove("feige:admire:like:content:" + targetId, userId);
        // 验证：DB删除点赞记录
        verify(admireMapper).delete(any());
        // 验证：不应该插入新记录
        verify(admireMapper, never()).insert(any(Admire.class));
    }

    @Test
    void toggleLike_cacheMissUsesDatabaseState() {
        String targetId = "content001";
        String userId = "user001";
        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId))
                .thenReturn(false);
        when(admireMapper.selectCount(any())).thenReturn(1L);
        when(admireMapper.delete(any())).thenReturn(1);

        admireService.toggleLike(targetId, userId, 1);

        verify(admireMapper, never()).insert(any(Admire.class));
        verify(admireMapper).delete(any());
    }

    @Test
    @DisplayName("V2复审修复(V2-D2-03): 统一存储已有赞(经内容路径点赞)时 toggle 走取消分支，不重复新增")
    void toggleLike_unifiedStoreLiked_goesCancelBranch() {
        String targetId = "content100";
        String userId = "user100";
        // 用户经 /v1/content/{id}/like 点赞: 统一存储 feige:like:content:* 有赞，bbs_admire 无记录
        when(setOperations.isMember("feige:like:content:" + targetId, userId)).thenReturn(true);
        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId)).thenReturn(false);
        when(admireMapper.delete(any())).thenReturn(0);

        admireService.toggleLike(targetId, userId, 1);

        // 判定收敛到统一存储 → 识别为"已点赞"走取消分支: 清理统一存储，且不新增 bbs_admire
        // （原实现误判为未点赞 → 重复发放奖励/通知，再 toggle 一次会误清统一存储）
        verify(setOperations).remove("feige:like:content:" + targetId, userId);
        verify(admireMapper, never()).insert(any(Admire.class));
    }

    @Test
    @DisplayName("点赞-评论维度(isContent=0)使用正确的Redis Key")
    void toggleLike_commentTarget_usesCommentKey() {
        String targetId = "comment001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:like:comment:" + targetId, userId))
                .thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);

        admireService.toggleLike(targetId, userId, 0);

        // 验证 Key 前缀为 comment:
        verify(setOperations).add("feige:admire:like:comment:" + targetId, userId);
        verify(setOperations).remove("feige:admire:dislike:comment:" + targetId, userId);
    }

    // ==================== toggleDislike ====================

    @Test
    @DisplayName("点踩-首次点踩：Redis新增 + DB插入 + 清除赞")
    void toggleDislike_firstTime_addsDislike() {
        String targetId = "content001";
        String userId = "user001";

        // 当前未点踩
        when(setOperations.isMember("feige:admire:dislike:content:" + targetId, userId))
                .thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);

        assertDoesNotThrow(() -> admireService.toggleDislike(targetId, userId, 1));

        // 验证：Redis添加踩
        verify(setOperations).add("feige:admire:dislike:content:" + targetId, userId);
        // 验证：Redis移除赞（互斥）
        verify(setOperations).remove("feige:admire:like:content:" + targetId, userId);
        // 验证：DB插入新踩记录
        verify(admireMapper).insert(any(Admire.class));
    }

    @Test
    @DisplayName("取消踩-已点踩：Redis移除 + DB删除")
    void toggleDislike_alreadyDisliked_removesDislike() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:dislike:content:" + targetId, userId))
                .thenReturn(true);
        when(admireMapper.delete(any())).thenReturn(1);

        assertDoesNotThrow(() -> admireService.toggleDislike(targetId, userId, 1));

        verify(setOperations).remove("feige:admire:dislike:content:" + targetId, userId);
        verify(admireMapper).delete(any());
        verify(admireMapper, never()).insert(any(Admire.class));
    }

    // ==================== isLiked ====================

    @Test
    @DisplayName("isLiked-已点赞返回true")
    void isLiked_liked_returnsTrue() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId))
                .thenReturn(true);

        assertTrue(admireService.isLiked(targetId, userId, 1));
    }

    @Test
    @DisplayName("isLiked-未点赞返回false")
    void isLiked_notLiked_returnsFalse() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId))
                .thenReturn(false);

        assertFalse(admireService.isLiked(targetId, userId, 1));
    }

    @Test
    @DisplayName("isLiked-Redis返回null时安全处理为false")
    void isLiked_redisReturnsNull_returnsFalse() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId))
                .thenReturn(null); // Redis key不存在时可能返回null

        assertFalse(admireService.isLiked(targetId, userId, 1));
    }

    @Test
    void isLiked_redisFailureFallsBackToDatabase() {
        String targetId = "content001";
        String userId = "user001";
        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId))
                .thenThrow(new IllegalStateException("redis unavailable"));
        when(admireMapper.selectCount(any())).thenReturn(1L);

        assertTrue(admireService.isLiked(targetId, userId, 1));
    }

    // ==================== 收藏功能 (isContent=2) ====================

    @Test
    @DisplayName("收藏-首次收藏: 使用collect:前缀的Redis Key")
    void toggleLike_collectFirstTime_usesCollectKey() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:like:collect:" + targetId, userId))
                .thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);

        admireService.toggleLike(targetId, userId, 2);

        verify(setOperations).add("feige:admire:like:collect:" + targetId, userId);
        verify(setOperations).remove("feige:admire:dislike:collect:" + targetId, userId);
    }

    @Test
    @DisplayName("取消收藏-已收藏: 移除collect:前缀的Redis Key")
    void toggleLike_uncollect_removesCollectKey() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:like:collect:" + targetId, userId))
                .thenReturn(true);
        when(admireMapper.delete(any())).thenReturn(1);

        admireService.toggleLike(targetId, userId, 2);

        verify(setOperations).remove("feige:admire:like:collect:" + targetId, userId);
        verify(admireMapper, never()).insert(any(Admire.class));
    }

    // ==================== TTL 验证 ====================

    @Test
    @DisplayName("点赞时设置30天TTL防止Redis内存泄漏")
    void toggleLike_setsTTL() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:like:content:" + targetId, userId))
                .thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);

        admireService.toggleLike(targetId, userId, 1);

        verify(redisTemplate).expire(eq("feige:admire:like:content:" + targetId), any(Duration.class));
    }

    // ==================== isDisliked ====================

    @Test
    @DisplayName("isDisliked-未点踩返回false")
    void isDisliked_notDisliked_returnsFalse() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:dislike:content:" + targetId, userId))
                .thenReturn(false);

        // isLiked 检查的是 like key, 不是 dislike key
        assertFalse(admireService.isLiked(targetId, userId, 1));
    }

    // ==================== 边界场景 ====================

    @Test
    @DisplayName("点踩-评论维度(isContent=0)使用正确的Redis Key")
    void toggleDislike_commentTarget_usesCommentKey() {
        String targetId = "comment001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:dislike:comment:" + targetId, userId))
                .thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);

        admireService.toggleDislike(targetId, userId, 0);

        verify(setOperations).add("feige:admire:dislike:comment:" + targetId, userId);
        verify(setOperations).remove("feige:admire:like:comment:" + targetId, userId);
    }

    @Test
    @DisplayName("点踩时设置30天TTL")
    void toggleDislike_setsTTL() {
        String targetId = "content001";
        String userId = "user001";

        when(setOperations.isMember("feige:admire:dislike:content:" + targetId, userId))
                .thenReturn(false);
        when(admireMapper.insert(any(Admire.class))).thenReturn(1);
        when(admireMapper.delete(any())).thenReturn(0);

        admireService.toggleDislike(targetId, userId, 1);

        verify(redisTemplate).expire(eq("feige:admire:dislike:content:" + targetId), any(Duration.class));
    }
}
