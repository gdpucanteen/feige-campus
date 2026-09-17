package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.LikeRecord;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.user.service.FocusService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ContentServiceImpl 剩余缺口覆盖
 * 覆盖: publishContent 话题/图片机审分支、getHomeContents 关注流与排序分支、
 *       getBlockedUserIds 缓存命中/异常降级、getContentById 可见范围、
 *       searchContents ES 过滤后为空、likeContent 限流/匿名/通知异常、
 *       pageContents(状态版)、sync 任务 SCAN 降级、getContentDetail 匿名
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ContentServiceImplCoverage2Test extends MybatisPlusTestBase {
    @Mock private ContentMapper contentMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private SetOperations<String, String> setOperations;
    @Mock private ListOperations<String, String> listOperations;
    @Mock private BlockRecordService blockRecordService;
    @Mock private com.feige.common.event.DomainEventPublisher eventPublisher;
    @Mock private EsSearchService esSearchService;
    @Mock private LikeRecordMapper likeRecordMapper;
    @Mock private ObjectMapper objectMapper;
    @Mock private MessageProducer messageProducer;
    @Mock private ContentSecurityService contentSecurityService;
    @Mock private FocusService focusService;
    @Mock private AdmireService admireService;
    @Mock private com.feige.service.domain.content.service.TopicService topicService;
    @Mock private com.feige.service.domain.user.service.UserService userService;
    @Mock private BusinessMetrics businessMetrics;

    private ContentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new ContentServiceImpl(redisTemplate, blockRecordService, eventPublisher,
                esSearchService, likeRecordMapper, objectMapper, messageProducer,
                contentSecurityService, focusService, admireService, topicService, userService, businessMetrics));
        ReflectionTestUtils.setField(service, "baseMapper", contentMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        lenient().when(redisTemplate.opsForList()).thenReturn(listOperations);
    }

    private Content validContent() {
        return new Content().setUserId("u1").setTitle("Title").setContentText("Text").setSchoolId(1);
    }

    @Test
    void publishContent_topicTagsLoopSkipsBlankAndLogsFailure() {
        Content content = validContent().setTopicTags("campus, ,work");
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(contentSecurityService.checkText(anyString(), eq("u1"))).thenReturn(true);
        when(contentMapper.insert(any(Content.class))).thenReturn(1);
        doThrow(new IllegalStateException("topic down")).when(topicService).incrementPostCount(eq("work"));
        service.publishContent(content);
        verify(topicService).incrementPostCount("campus");
        verify(topicService).incrementPostCount("work");
    }

    @Test
    void publishContent_imageAsyncModerationWithJsonUrls() throws Exception {
        Content content = validContent().setMediaType(1).setContentUrl("[\"https://a.png\",\"\"]");
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(contentSecurityService.checkText(anyString(), eq("u1"))).thenReturn(true);
        when(contentMapper.insert(any(Content.class))).thenReturn(1);
        when(objectMapper.readValue(anyString(), any(com.fasterxml.jackson.core.type.TypeReference.class)))
                .thenReturn(List.of("https://a.png", ""));
        service.publishContent(content);
        verify(contentSecurityService).checkImageAsync("https://a.png", "content", content.getContentId(), "u1");
    }

    @Test
    void publishContent_imageUrlParseFailureIsSwallowed() throws Exception {
        Content content = validContent().setMediaType(1).setContentUrl("bad-json");
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(contentSecurityService.checkText(anyString(), eq("u1"))).thenReturn(true);
        when(contentMapper.insert(any(Content.class))).thenReturn(1);
        when(objectMapper.readValue(anyString(), any(com.fasterxml.jackson.core.type.TypeReference.class)))
                .thenThrow(new RuntimeException("parse fail"));
        service.publishContent(content);
        verify(contentSecurityService, never()).checkImageAsync(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void getHomeContents_followRedisExceptionFallsBackToDbAndEmpty() {
        when(setOperations.members("feige:follow:u1")).thenThrow(new IllegalStateException("redis down"));
        when(focusService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of());
        Page<Content> result = service.getHomeContents(1, 10, 1, null, "follow", -1, "u1");
        assertEquals(0, result.getTotal());
    }

    @Test
    void getHomeContents_followDbListPopulatesAndQueries() {
        com.feige.service.domain.user.entity.Focus focus = new com.feige.service.domain.user.entity.Focus();
        focus.setTid("u3");
        when(setOperations.members("feige:follow:u1")).thenReturn(Set.of());
        when(focusService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(focus));
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getHomeContents(1, 10, 1, null, "follow", -1, "u1"));
    }

    @Test
    void getHomeContents_plateAndContentTypeAndSortBranches() {
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getHomeContents(1, 10, 1, "p1", "recommend", 1, "u1"));
        assertSame(page, service.getHomeContents(1, 10, 1, null, "essence", -1, null));
        assertSame(page, service.getHomeContents(1, 10, 1, "", "latest", -1, null));
    }

    @Test
    void getHomeContents_rewardFiltersAtDatabaseLevel() {
        Page<Content> page = new Page<>(1, 20);
        doAnswer(invocation -> {
            LambdaQueryWrapper<Content> wrapper = invocation.getArgument(1);
            String sql = wrapper.getSqlSegment();
            assertTrue(sql.contains("haveReward"), "悬赏流必须在数据库层按 haveReward=1 筛选: " + sql);
            return page;
        }).when(service).page(any(Page.class), any(LambdaQueryWrapper.class));

        assertSame(page, service.getHomeContents(1, 20, 1, null, "reward", -1, null));
    }

    @Test
    void getBlockedUserIds_cacheHitWithMembers() {
        when(redisTemplate.hasKey("feige:block:list:u1")).thenReturn(true);
        when(setOperations.members("feige:block:list:u1")).thenReturn(Set.of("b1", "b2"));
        @SuppressWarnings("unchecked")
        List<String> blocked = ReflectionTestUtils.invokeMethod(service, "getBlockedUserIds", "u1");
        assertEquals(2, blocked.size());
        assertTrue(blocked.containsAll(List.of("b1", "b2")));
    }

    @Test
    void getHomeContents_blockedCacheWritesRealList() {
        when(redisTemplate.hasKey("feige:block:list:u1")).thenReturn(false);
        when(blockRecordService.list(any(LambdaQueryWrapper.class)))
                .thenReturn(List.of(new com.feige.service.domain.content.entity.BlockRecord().setTargetId("b1")));
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getHomeContents(1, 10, 1, null, null, -1, "u1"));
        verify(setOperations).add("feige:block:list:u1", "b1");
        verify(redisTemplate).expire(eq("feige:block:list:u1"), any());
    }

    @Test
    void getContentById_visibleRangeRestrictsNonAuthor() {
        Content content = new Content().setContentId("c1").setUserId("owner").setVisibleRange(1);
        when(valueOperations.get("content:detail:base:c1")).thenReturn(null);
        doReturn(content).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.getContentById("c1", "other"));
        // 作者本人可访问
        when(valueOperations.get("content:detail:base:c1")).thenReturn(null);
        doReturn(content).when(service).getOne(any());
        assertSame(content, service.getContentById("c1", "owner"));
    }

    @Test
    void getContentById_viewCountNullSkipsSync() {
        Content content = new Content().setContentId("c1").setUserId("u1").setVisibleRange(0);
        when(valueOperations.get("content:detail:base:c1")).thenReturn(null);
        doReturn(content).when(service).getOne(any());
        when(valueOperations.increment("feige:content:views:c1")).thenReturn(null);
        assertSame(content, service.getContentById("c1", null));
        verify(contentMapper, never()).update(any(), any());
    }

    @Test
    void searchContents_esFilteredEmptyReturnsEmptyPage() {
        Content restricted = new Content().setVisibleRange(1).setUserId("owner");
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.search(eq("key"), eq(1), eq(0), eq(10), isNull())).thenReturn(List.of(restricted));
        Page<Content> result = service.searchContents(1, 10, 1, "key", -1, "other");
        assertEquals(0, result.getTotal());
    }

    @Test
    void searchContents_esResultSizeEqualsPageSizeCountsTotal() {
        Content a = new Content();
        Content b = new Content();
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.search(eq("key"), eq(1), eq(0), eq(2), isNull())).thenReturn(List.of(a, b));
        // BUG-3修复: ES 结果需经 filterVisible 以 DB 权威数据做可见性过滤，
        // 本测试聚焦 total 统计口径，桩化为原样透传
        doAnswer(inv -> inv.getArgument(0)).when(service).filterVisible(anyList(), any());
        // 性能审计 A-P1-3/第6项: ES 命中整页不再回退 MySQL LIKE count（TEXT 大列全表扫），
        // total 改为估计值 (page-1)*pageSize + 本页条数 + 1 = 3，语义为"至少还有下一页"
        Page<Content> result = service.searchContents(1, 2, 1, "key", -1, null);
        assertEquals(3L, result.getTotal());
    }

    @Test
    void searchContents_esUnavailableGoesMysql() {
        when(esSearchService.isAvailable()).thenReturn(false);
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.searchContents(1, 10, 1, "key", 0, "u1"));
        verify(businessMetrics).incrementContentSearch("mysql");
    }

    @Test
    void likeContent_rateLimitRejects() {
        when(valueOperations.increment(anyString())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.likeContent("c1", "u1"));
        when(valueOperations.increment(anyString())).thenReturn(999L);
        assertThrows(BusinessException.class, () -> service.likeContent("c1", "u1"));
    }

    @Test
    void likeContent_anonymousSkipsNotification() {
        Content anonymous = new Content().setContentId("c1").setUserId("owner").setContentType(2);
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object.class), any(Object.class))).thenReturn(1L);
        doReturn(anonymous).when(service).getById("c1");
        service.likeContent("c1", "u1");
        verify(messageProducer, never()).sendNotification(any());
    }

    @Test
    void likeContent_notificationFailureSwallowed() {
        Content content = new Content().setContentId("c1").setUserId("owner").setContentType(1).setTitle("t");
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object.class), any(Object.class))).thenReturn(1L);
        doReturn(content).when(service).getById("c1");
        doThrow(new IllegalStateException("notify down")).when(messageProducer).sendNotification(any());
        service.likeContent("c1", "u1");
        verify(messageProducer).sendNotification(any());
    }

    @Test
    void likeContent_cancelPathDecrements() {
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object.class), any(Object.class))).thenReturn(0L);
        service.likeContent("c1", "u1");
        verify(contentMapper, atLeastOnce()).update(isNull(), any());
    }

    @Test
    void pageContents_adminStateVariant() {
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.pageContents(1, 10, null, null, "kw", "latest", 3));
        assertSame(page, service.pageContents(1, 10, null, null, null, "latest", null));
    }

    @Test
    void toggleLikeAndIsCollected() {
        doNothing().when(service).likeContent("c1", "u1");
        when(setOperations.isMember("feige:like:content:c1", "u1")).thenReturn(true);
        assertTrue(service.toggleLike("c1", "u1"));
        when(setOperations.isMember("feige:collect:content:c1", "u1")).thenReturn(true);
        assertTrue(service.isCollected("c1", "u1"));
    }

    @Test
    void foldAndDeleteAndStateMissingContentThrow() {
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.foldContent("missing", "a", "r"));
        assertThrows(BusinessException.class, () -> service.deleteContent("missing", "a"));
        assertThrows(BusinessException.class, () -> service.updateContentState("missing", 3));
        assertThrows(BusinessException.class, () -> service.toggleTop("missing", true));
        assertThrows(BusinessException.class, () -> service.toggleSpecial("missing", true));
    }

    @Test
    void toggleTopSpecial_sendIndexFailureSwallowed() {
        Content content = new Content().setContentId("c1").setUserId("u1");
        doReturn(content).when(service).getById("c1");
        doThrow(new IllegalStateException("es down")).when(messageProducer).sendEsIndexMessage(anyString(), eq("INDEX"));
        service.toggleTop("c1", true);
        service.toggleSpecial("c1", true);
        verify(messageProducer, atLeast(2)).sendEsIndexMessage("c1", "INDEX");
    }

    @Test
    void syncLikeRecordsToDb_dirtyEmptyFallsBackToScan() {
        when(setOperations.members("feige:like:dirty")).thenReturn(Set.of());
        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(false);
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        service.syncLikeRecordsToDb();
        verify(redisTemplate, times(2)).scan(any(ScanOptions.class));
    }

    @Test
    void syncLikeRecordsToDb_scanExceptionSwallowed() {
        when(setOperations.members("feige:like:dirty")).thenReturn(null);
        when(redisTemplate.scan(any(ScanOptions.class))).thenThrow(new IllegalStateException("scan down"));
        service.syncLikeRecordsToDb();
    }

    @Test
    void syncRedisSetToDb_withDirtyKeysInsertsAndDeletes() {
        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, true, false);
        when(cursor.next()).thenReturn("feige:like:content:c1");
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        // BUG-10修复: 键不存在时跳过同步（保护备份记录），需桩化键存在
        when(redisTemplate.hasKey("feige:like:content:c1")).thenReturn(true);
        when(setOperations.members("feige:like:content:c1")).thenReturn(Set.of("uNew"));
        LikeRecord stale = new LikeRecord().setId("r1").setUserId("uOld").setContentId("c1").setRecordType(0);
        when(likeRecordMapper.selectList(any())).thenReturn(List.of(stale));
        when(likeRecordMapper.insert(any(LikeRecord.class))).thenReturn(1);
        when(likeRecordMapper.delete(any())).thenReturn(1);
        int synced = ReflectionTestUtils.invokeMethod(service, "syncRedisSetToDb", "feige:like:content:", 0);
        assertTrue((int) synced >= 2);
    }

    @Test
    void syncRedisSetToDb_emptyKeysReturnsZero() {
        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(false);
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        int synced = ReflectionTestUtils.invokeMethod(service, "syncRedisSetToDb", "feige:like:content:", 0);
        assertEquals(0, synced);
    }

    @Test
    void getContentDetail_masksAnonymousAuthor() {
        Content anonymous = new Content().setContentId("c1").setUserId("real").setContentType(2);
        // BUG-15: getContentDetail 改为无副作用读取，直接走 loadContentBase(getOne)
        doReturn(anonymous).when(service).getOne(any());
        Content result = service.getContentDetail("c1");
        assertEquals("anonymous", result.getUserId());
        verify(businessMetrics).incrementContentViewed();
    }

    @Test
    void getHotTopicTags_cacheHitAndWriteFailurePaths() {
        when(listOperations.range(anyString(), anyLong(), anyLong())).thenReturn(List.of("campus"));
        assertEquals(List.of("campus"), service.getHotTopicTags(1, 0));
        // 缓存 miss + 写缓存异常
        when(listOperations.range(anyString(), anyLong(), anyLong())).thenReturn(null);
        Content a = new Content().setTopicTags("campus,help");
        Content b = new Content().setTopicTags("campus");
        doReturn(List.of(a, b)).when(service).list(any(LambdaQueryWrapper.class));
        doThrow(new IllegalStateException("cache down")).when(redisTemplate).delete(anyString());
        assertEquals(List.of("campus", "help"), service.getHotTopicTags(1, 50));
    }

    @Test
    void getCollectList_emptyAdmireReturnsEmpty() {
        // BUG-6 修复后 getCollectList 读 bbs_like_record（LikeRecord）
        Page<com.feige.service.domain.content.entity.LikeRecord> empty = new Page<>(1, 10);
        empty.setRecords(List.of());
        when(likeRecordMapper.selectPage(any(), any())).thenReturn(empty);
        assertTrue(service.getCollectList("u1", 1, 10).getRecords().isEmpty());
    }
}
