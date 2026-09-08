package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.event.DomainEventPublisher;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.LikeRecord;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.user.service.FocusService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentServiceRedisSyncDeepCoverageTest extends MybatisPlusTestBase {
    @Mock ContentMapper contentMapper;
    @Mock StringRedisTemplate redisTemplate;
    @Mock ValueOperations<String, String> values;
    @Mock SetOperations<String, String> sets;
    @Mock BlockRecordService blockRecordService;
    @Mock DomainEventPublisher eventPublisher;
    @Mock EsSearchService esSearchService;
    @Mock LikeRecordMapper likeRecordMapper;
    @Mock ObjectMapper objectMapper;
    @Mock MessageProducer messageProducer;
    @Mock ContentSecurityService contentSecurityService;
    @Mock FocusService focusService;
    @Mock AdmireService admireService;
    @Mock com.feige.service.domain.content.service.TopicService topicService;
    @Mock com.feige.service.domain.user.service.UserService userService;
    @Mock BusinessMetrics businessMetrics;

    private ContentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new ContentServiceImpl(redisTemplate, blockRecordService, eventPublisher,
                esSearchService, likeRecordMapper, objectMapper, messageProducer,
                contentSecurityService, focusService, admireService, topicService, userService, businessMetrics));
        ReflectionTestUtils.setField(service, "baseMapper", contentMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(values);
        lenient().when(redisTemplate.opsForSet()).thenReturn(sets);
        // BUG-10: 同步删除 DB 记录前校验 Redis 键存在；SCAN 到的键默认视为存在
        lenient().when(redisTemplate.hasKey(anyString())).thenReturn(true);
    }

    @Test
    void scanFallbackSynchronizesRedisOnlyUsersAndDeletesStaleDatabaseRows() {
        Cursor<String> likes = cursor("feige:like:content:c1");
        Cursor<String> collects = cursor("feige:collect:content:c2");
        when(sets.members("feige:like:dirty")).thenReturn(Set.of());
        when(redisTemplate.scan(any())).thenReturn(likes, collects);
        when(sets.members("feige:like:content:c1")).thenReturn(Set.of("new-user", ""));
        when(sets.members("feige:collect:content:c2")).thenReturn(Set.of("collector"));

        LikeRecord staleLike = new LikeRecord().setId("old-like").setUserId("stale").setContentId("c1").setRecordType(0);
        LikeRecord staleCollect = new LikeRecord().setId("old-collect").setUserId("old").setContentId("c2").setRecordType(1);
        when(likeRecordMapper.selectList(any())).thenReturn(List.of(staleLike), List.of(staleCollect));
        when(likeRecordMapper.insert(any(LikeRecord.class))).thenReturn(1);
        when(likeRecordMapper.delete(any(LambdaQueryWrapper.class))).thenReturn(1);

        service.syncLikeRecordsToDb();

        verify(likeRecordMapper).insert(argThat((LikeRecord record) -> "new-user".equals(record.getUserId())
                && "c1".equals(record.getContentId()) && record.getRecordType() == 0));
        verify(likeRecordMapper).insert(argThat((LikeRecord record) -> "collector".equals(record.getUserId())
                && "c2".equals(record.getContentId()) && record.getRecordType() == 1));
        verify(likeRecordMapper, times(2)).delete(any(LambdaQueryWrapper.class));
        verify(redisTemplate, times(2)).scan(any());
    }

    @Test
    void scanFailureIsContainedAndBlockCacheFailureFallsBackToDatabase() {
        when(sets.members("feige:like:dirty")).thenReturn(Set.of());
        when(redisTemplate.scan(any())).thenThrow(new IllegalStateException("scan unavailable"));
        assertDoesNotThrow(() -> service.syncLikeRecordsToDb());

        when(redisTemplate.hasKey("feige:block:list:u1")).thenThrow(new IllegalStateException("redis unavailable"));
        BlockRecord blocked = new BlockRecord().setTargetId("blocked");
        when(blockRecordService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(blocked));
        Content content = new Content().setContentType(1);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Content>(1, 10);
        page.setRecords(List.of(content));
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getHomeContents(1, 10, 1, null, "latest", -1, "u1"));
        verify(blockRecordService).list(any(LambdaQueryWrapper.class));
    }

    @Test
    void scanFallbackTreatsConcurrentDuplicateAsIdempotentWhileRemovingStaleRows() {
        Cursor<String> likes = cursor("feige:like:content:c1");
        when(redisTemplate.scan(any())).thenReturn(likes);
        when(sets.members("feige:like:content:c1")).thenReturn(Set.of("already-inserted"));
        LikeRecord stale = new LikeRecord().setId("stale").setUserId("removed-user")
                .setContentId("c1").setRecordType(0);
        when(likeRecordMapper.selectList(any())).thenReturn(List.of(stale));
        when(likeRecordMapper.insert(any(LikeRecord.class)))
                .thenThrow(new DuplicateKeyException("concurrent insert"));
        when(likeRecordMapper.delete(any(LambdaQueryWrapper.class))).thenReturn(1);

        Integer synchronizedRows = ReflectionTestUtils.invokeMethod(service, "syncRedisSetToDb",
                "feige:like:content:", 0);

        assertEquals(1, synchronizedRows,
                "only the stale database record is a completed synchronization change");
        verify(likeRecordMapper).delete(any(LambdaQueryWrapper.class));
    }

    @Test
    void viewCounterAtSyncBoundaryUpdatesDatabaseAndCacheClearHandlesRedisErrors() throws Exception {
        Content content = new Content().setContentId("c1").setUserId("owner");
        when(values.get("content:detail:base:c1")).thenReturn(null);
        doReturn(content).when(service).getOne(any());
        when(objectMapper.writeValueAsString(content)).thenReturn("{}");
        when(values.increment("feige:content:views:c1")).thenReturn(10L);
        service.getContentById("c1", null);
        verify(contentMapper).update(isNull(), any());

        doThrow(new IllegalStateException("redis down")).when(redisTemplate).delete(anyString());
        doReturn(content).when(service).getById("c1");
        assertDoesNotThrow(() -> service.deleteContent("c1", "owner"));
    }

    @SuppressWarnings("unchecked")
    private Cursor<String> cursor(String key) {
        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn(key);
        return cursor;
    }
}
