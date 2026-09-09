package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.event.DomainEventPublisher;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.LikeRecord;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.user.entity.Focus;
import com.feige.service.domain.user.service.FocusService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ContentServiceDeepCoverageTest extends MybatisPlusTestBase {
    @Mock private ContentMapper contentMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private SetOperations<String, String> setOperations;
    @Mock private ListOperations<String, String> listOperations;
    @Mock private BlockRecordService blockRecordService;
    @Mock private DomainEventPublisher eventPublisher;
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

    @Test
    void publishContentSanitizesInitializesAndPublishesEvents() {
        Content content = new Content().setUserId("u1")
                .setTitle("<b>Title</b><script>alert(1)</script>")
                .setContentText("<p>Hello</p>")
                .setSchoolId(1);
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(contentSecurityService.checkText(anyString(), eq("u1"))).thenReturn(true);
        when(contentMapper.insert(any(Content.class))).thenReturn(1);

        Content result = service.publishContent(content);

        assertNotNull(result.getContentId());
        assertFalse(result.getTitle().contains("script"));
        assertEquals(0, result.getMediaType());
        assertEquals(0, result.getContentState());
        verify(messageProducer).sendAiModerationMessage(any());
        verify(messageProducer).sendEsIndexMessage(result.getContentId(), "INDEX");
        verify(eventPublisher).publish(any());
        verify(redisTemplate).expire(anyString(), any());
    }

    @Test
    void publishContentRejectsRateLimitInvalidInputAndModeration() {
        Content valid = new Content().setUserId("u1").setTitle("Title").setContentText("Text");
        when(valueOperations.increment(anyString())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.publishContent(valid));

        when(valueOperations.increment(anyString())).thenReturn(4L);
        assertThrows(BusinessException.class, () -> service.publishContent(valid));

        when(valueOperations.increment(anyString())).thenReturn(1L);
        Content blankTitle = new Content().setUserId("u1").setTitle(" ").setContentText("Text");
        assertThrows(BusinessException.class, () -> service.publishContent(blankTitle));
        Content blankText = new Content().setUserId("u1").setTitle("Title").setContentText(" ");
        assertThrows(BusinessException.class, () -> service.publishContent(blankText));

        when(contentSecurityService.checkText(anyString(), eq("u1"))).thenReturn(false);
        Content rejected = new Content().setUserId("u1").setTitle("Title").setContentText("Text");
        assertThrows(BusinessException.class, () -> service.publishContent(rejected));
    }

    @Test
    void getContentById_cacheHit_populatesViewerFlagsAndIncrementsViews() throws Exception {
        Content content = new Content();
        content.setContentId("c1");
        when(valueOperations.get("content:detail:base:c1")).thenReturn("json");
        when(objectMapper.readValue("json", Content.class)).thenReturn(content);
        when(setOperations.isMember("feige:like:content:c1", "u1")).thenReturn(true);
        when(setOperations.isMember("feige:collect:content:c1", "u1")).thenReturn(false);
        when(valueOperations.increment("feige:content:views:c1")).thenReturn(2L);

        Content result = service.getContentById("c1", "u1");

        assertSame(content, result);
        assertTrue(result.getLiked());
        assertFalse(result.getCollected());
        verify(service, never()).getOne(any());
    }

    @Test
    void getContentById_cacheMiss_readsNormalContentAndCachesIt() throws Exception {
        Content content = new Content();
        content.setContentId("c2");
        when(valueOperations.get("content:detail:base:c2")).thenReturn(null);
        doReturn(content).when(service).getOne(any());
        when(objectMapper.writeValueAsString(content)).thenReturn("json");
        when(valueOperations.increment("feige:content:views:c2")).thenReturn(1L);

        Content result = service.getContentById("c2", null);

        assertSame(content, result);
        assertFalse(result.getLiked());
        assertFalse(result.getCollected());
        verify(valueOperations).set(eq("content:detail:base:c2"), eq("json"), any());
        verify(redisTemplate).expire(eq("feige:content:views:c2"), any());
    }

    @Test
    void getContentById_missingContent_throwsNotFound() {
        when(valueOperations.get(anyString())).thenReturn(null);
        doReturn(null).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.getContentById("missing"));
    }

    @Test
    void getHomeContents_followWithoutUser_returnsEmptyPage() {
        Page<Content> result = service.getHomeContents(2, 10, 1, null, "follow", -1, null);
        assertEquals(2, result.getCurrent());
        assertEquals(10, result.getSize());
        assertEquals(0, result.getTotal());
        verify(service, never()).page(any(), any());
    }

    @Test
    void getHomeContents_followUsesCachedFollowingIds() {
        Page<Content> page = new Page<>(1, 10);
        when(setOperations.members("feige:follow:u1")).thenReturn(Set.of("u2"));
        doReturn(page).when(service).page(any(), any());

        assertSame(page, service.getHomeContents(1, 10, 1, null, "follow", -1, "u1"));
        verify(service).page(any(), any());
    }

    @Test
    void getHomeContents_followCacheMissUsesFocusService() {
        Page<Content> page = new Page<>(1, 10);
        Focus focus = new Focus();
        focus.setTid("u3");
        when(setOperations.members("feige:follow:u1")).thenReturn(Set.of());
        when(focusService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(focus));
        doReturn(page).when(service).page(any(), any());

        assertSame(page, service.getHomeContents(1, 10, 1, null, "follow", 0, "u1"));
        verify(focusService).list(any(LambdaQueryWrapper.class));
    }

    @Test
    void getHomeContents_blockCacheHitExcludesBlockedUsers() {
        Page<Content> page = new Page<>(1, 10);
        when(redisTemplate.hasKey("feige:block:list:u1")).thenReturn(true);
        when(setOperations.members("feige:block:list:u1")).thenReturn(Set.of("blocked"));
        doReturn(page).when(service).page(any(), any());

        assertSame(page, service.getHomeContents(1, 10, 1, null, "latest", -1, "u1"));
        verify(setOperations).members("feige:block:list:u1");
    }

    @Test
    void getHomeContents_blockCacheMissQueriesAndCachesEmptyList() {
        Page<Content> page = new Page<>(1, 10);
        when(redisTemplate.hasKey("feige:block:list:u1")).thenReturn(false);
        when(blockRecordService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of());
        doReturn(page).when(service).page(any(), any());

        assertSame(page, service.getHomeContents(1, 10, 1, null, null, -1, "u1"));
        verify(setOperations).add("feige:block:list:u1", "__empty_marker__");
        verify(redisTemplate).expire(eq("feige:block:list:u1"), any());
    }

    @Test
    void getHistoryContents_rejectsInvalidSchoolAndPagesValidQuery() {
        Page<Content> page = new Page<>(1, 10);
        assertEquals(0, service.getHistoryContents(1, 10, 0, null, -1, 0, "u1").getTotal());
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getHistoryContents(1, 10, 1, "hot", 0, 7, "u1"));
    }

    @Test
    void searchContents_esResultsSetTotalAndEmptyResultAreHandled() {
        Content c = new Content();
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.search(eq("key"), eq(1), eq(0), eq(2), isNull())).thenReturn(List.of(c));
        // BUG-3修复: ES 结果需经 filterVisible 以 DB 权威数据做可见性过滤，
        // 本测试聚焦 total/空结果处理口径，桩化为原样透传
        doAnswer(inv -> inv.getArgument(0)).when(service).filterVisible(anyList(), any());
        Page<Content> result = service.searchContents(1, 2, 1, "key", -1, "u1");
        assertEquals(1, result.getTotal());
        assertEquals(1, result.getRecords().size());

        when(esSearchService.search(eq("none"), eq(1), eq(0), eq(10), isNull())).thenReturn(List.of());
        Page<Content> empty = service.searchContents(1, 10, 1, "none", -1, "u1");
        assertEquals(0, empty.getTotal());

        Content fullOne = new Content();
        Content fullTwo = new Content();
        when(esSearchService.search(eq("full"), eq(1), eq(0), eq(2), isNull()))
                .thenReturn(List.of(fullOne, fullTwo));
        // 性能审计 A-P1-3/第6项: ES 命中整页不再回退 MySQL LIKE count（TEXT 大列全表扫），
        // total 改为估计值 (page-1)*pageSize + 本页条数 + 1 = 3，语义为"至少还有下一页"
        Page<Content> full = service.searchContents(1, 2, 1, "full", -1, null);
        assertEquals(3L, full.getTotal());
    }

    @Test
    void searchContents_esFailureFallsBackToMysql() {
        Page<Content> page = new Page<>(1, 10);
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.search(anyString(), anyInt(), anyInt(), anyInt(), isNull()))
                .thenThrow(new RuntimeException("es down"));
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.searchContents(1, 10, 1, "key", 0, null));
        verify(service).page(any(), any());
    }

    @Test
    void getUserContentsAndStateChangesUseTargetedUpdates() {
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getUserContents(1, 10, "u1", 0));

        Content content = new Content();
        content.setContentId("c1");
        content.setUserId("u1");
        doReturn(content).when(service).getById("c1");
        doReturn(true).when(service).update(any());
        service.updateContentState("c1", 3);
        service.updateContentState("c1", 0);
        verify(messageProducer).sendEsIndexMessage("c1", "DELETE");
        verify(messageProducer).sendEsIndexMessage("c1", "INDEX");
    }

    @Test
    void deleteContentAndFoldContentValidateOwnerAndClearCache() {
        Content content = new Content();
        content.setContentId("c1");
        content.setUserId("u1");
        doReturn(content).when(service).getById("c1");
        doReturn(true).when(service).update(any());

        service.deleteContent("c1", "u1");
        service.foldContent("c1", "admin", "moderation");
        verify(redisTemplate, atLeast(2)).delete(anyString());
        assertThrows(BusinessException.class, () -> service.deleteContent("c1", "other"));
    }

    @Test
    void likeContentNotifiesOwnerAndCancelDecrements() {
        Content content = new Content();
        content.setContentId("c1");
        content.setUserId("owner");
        content.setTitle("title");
        content.setContentType(1);
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object.class), any(Object.class))).thenReturn(1L);
        doReturn(content).when(service).getById("c1");
        when(contentMapper.update(isNull(), any())).thenReturn(1);
        service.likeContent("c1", "u1");
        verify(messageProducer).sendNotification(any());

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object.class), any(Object.class))).thenReturn(0L);
        service.likeContent("c1", "u1");
        verify(contentMapper, atLeast(2)).update(isNull(), any());
    }

    @Test
    void toggleLikeCollectAndIsCollectedExposeRedisState() {
        doNothing().when(service).likeContent("c1", "u1");
        when(setOperations.isMember("feige:like:content:c1", "u1")).thenReturn(true);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object.class), any(Object.class))).thenReturn(1L);
        assertTrue(service.toggleLike("c1", "u1"));
        assertTrue(service.toggleCollect("c1", "u1"));
        when(setOperations.isMember("feige:collect:content:c1", "u1")).thenReturn(true);
        assertTrue(service.isCollected("c1", "u1"));
    }

    @Test
    void syncLikeRecords_dirtySetPersistsAddsAndDeletes() {
        LikeRecord stale = new LikeRecord();
        stale.setId("r9");
        stale.setUserId("stale");
        when(setOperations.members("feige:like:dirty")).thenReturn(Set.of("c1"));
        when(setOperations.members("feige:like:content:c1")).thenReturn(Set.of("new-user"));
        when(setOperations.members("feige:collect:content:c1")).thenReturn(Set.of());
        // BUG-10: 同步删除 DB 前校验 Redis 键存在
        when(redisTemplate.hasKey("feige:like:content:c1")).thenReturn(true);
        when(redisTemplate.hasKey("feige:collect:content:c1")).thenReturn(true);
        when(likeRecordMapper.selectList(any())).thenReturn(List.of(stale), List.of());
        when(likeRecordMapper.insert(any(LikeRecord.class))).thenReturn(1);
        when(likeRecordMapper.deleteById("r9")).thenReturn(1);

        service.syncLikeRecordsToDb();

        verify(likeRecordMapper).insert(argThat((LikeRecord r) -> "new-user".equals(r.getUserId()) && "c1".equals(r.getContentId())));
        verify(likeRecordMapper).deleteById("r9");
        // BUG-10: 处理成功后逐个 SREM 脏标记，不再整键删除
        verify(setOperations).remove("feige:like:dirty", "c1");
    }

    @Test
    void searchByTopicAndHotTopicsHandleBlankCacheAndAggregation() {
        assertTrue(service.searchByTopicTag(1, 10, 1, " ").getRecords().isEmpty());
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.searchByTopicTag(1, 10, 1, " campus "));

        when(listOperations.range(anyString(), anyLong(), anyLong())).thenReturn(List.of("cached"));
        assertEquals(List.of("cached"), service.getHotTopicTags(1, 0));

        when(listOperations.range(anyString(), anyLong(), anyLong())).thenReturn(null);
        Content a = new Content();
        a.setTopicTags("campus,help");
        Content b = new Content();
        b.setTopicTags("campus");
        doReturn(List.of(a, b)).when(service).list(any(LambdaQueryWrapper.class));
        assertEquals(List.of("campus", "help"), service.getHotTopicTags(1, 60));
    }

    @Test
    void collectAndLikeListsPreserveAdmireOrderAndSkipMissingContent() {
        // BUG-6/7 修复后 getCollectList/getLikeList 读统一存储 bbs_like_record（LikeRecord）
        com.feige.service.domain.content.entity.LikeRecord first =
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c2");
        com.feige.service.domain.content.entity.LikeRecord second =
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c1");
        Page<com.feige.service.domain.content.entity.LikeRecord> recordPage = new Page<>(1, 10);
        recordPage.setTotal(2);
        recordPage.setRecords(List.of(first, second));
        when(likeRecordMapper.selectPage(any(), any())).thenReturn(recordPage);
        Content c1 = new Content();
        c1.setContentId("c1");
        Content c2 = new Content();
        c2.setContentId("c2");
        doReturn(List.of(c1, c2)).when(service).list(any(LambdaQueryWrapper.class));

        Page<Content> collected = service.getCollectList("u1", 1, 10);
        assertEquals(List.of(c2, c1), collected.getRecords());
        Page<Content> liked = service.getLikeList("u1", 1, 10);
        assertEquals(List.of(c2, c1), liked.getRecords());
    }

    @Test
    void topSpecialSolvedAndTopicDetailsDelegateToQueries() {
        Content content = new Content();
        content.setContentId("c1");
        content.setUserId("u1");
        doReturn(content).when(service).getById("c1");
        doReturn(true).when(service).update(any());
        service.toggleTop("c1", true);
        service.toggleSpecial("c1", false);
        service.toggleSolved("c1", "u1", true);
        assertThrows(BusinessException.class, () -> service.toggleSolved("c1", "other", true));

        doReturn(List.of(content)).when(service).list(any(LambdaQueryWrapper.class));
        assertEquals(1, service.getTopContents(0, null).size());
        Page<Content> solved = new Page<>(1, 5);
        doReturn(solved).when(service).page(any(), any());
        assertSame(solved, service.getSolvedContents(1, 5, 1));
        doReturn(1L).when(service).count(any());
        Map<String, Object> detail = service.getTopicDetail("campus", 1);
        assertEquals("campus", detail.get("tag"));
        assertEquals(1L, detail.get("postCount"));
    }

    @Test
    void homeContentsMasksAnonymousPostsAndForwardUsesAtomicUpdate() {
        Content anonymous = new Content().setContentType(2).setUserId("real-user");
        Page<Content> page = new Page<>(1, 5);
        page.setRecords(List.of(anonymous));
        doReturn(page).when(service).page(any(), any());
        Page<Content> result = service.getHomeContents(1, 5, 1, null, "hot", -1, null);
        assertEquals("anonymous", result.getRecords().get(0).getUserId());

        service.incrementForward("c1");
        verify(contentMapper).update(isNull(), any());
    }

    @Test
    void contentCacheReadFailureFallsBackToDatabaseAndClearsCacheFailures() throws Exception {
        Content content = new Content().setContentId("c3");
        when(valueOperations.get("content:detail:base:c3")).thenReturn("bad-json");
        when(objectMapper.readValue("bad-json", Content.class)).thenThrow(new RuntimeException("bad cache"));
        doReturn(content).when(service).getOne(any());
        when(objectMapper.writeValueAsString(content)).thenReturn("json");
        when(valueOperations.increment("feige:content:views:c3")).thenReturn(10L);
        doThrow(new RuntimeException("redis down")).when(redisTemplate).delete(anyString());

        assertSame(content, service.getContentById("c3"));
        verify(valueOperations).set(eq("content:detail:base:c3"), eq("json"), any());
    }

    @Test
    void publishContinuesWhenModerationAndIndexMessagesFail() {
        Content content = new Content().setUserId("u1").setTitle("Title").setContentText("Text");
        when(valueOperations.increment(anyString())).thenReturn(1L);
        when(contentSecurityService.checkText(anyString(), eq("u1"))).thenReturn(true);
        when(contentMapper.insert(any(Content.class))).thenReturn(1);
        doThrow(new IllegalStateException("moderation unavailable")).when(messageProducer)
                .sendAiModerationMessage(any());
        doThrow(new IllegalStateException("index unavailable")).when(messageProducer)
                .sendEsIndexMessage(anyString(), eq("INDEX"));

        Content result = service.publishContent(content);

        assertNotNull(result.getContentId());
        verify(contentMapper).insert(any(Content.class));
        verify(eventPublisher).publish(any());
    }

    @Test
    void contentCacheAndBlockCacheFailuresFallBackToDatabase() throws Exception {
        when(redisTemplate.hasKey("feige:block:list:u2")).thenThrow(new IllegalStateException("redis down"));
        when(blockRecordService.list(any(LambdaQueryWrapper.class)))
                .thenReturn(List.of(new BlockRecord().setTargetId("blocked")));
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getHomeContents(1, 10, 1, null, "latest", -1, "u2"));

        Content content = new Content().setContentId("c4");
        when(valueOperations.get("content:detail:base:c4")).thenReturn(null);
        doReturn(content).when(service).getOne(any());
        when(objectMapper.writeValueAsString(content)).thenThrow(new IllegalStateException("serializer down"));
        when(valueOperations.increment("feige:content:views:c4")).thenReturn(10L);
        when(contentMapper.update(isNull(), any())).thenReturn(1);
        assertSame(content, service.getContentById("c4", null));
        verify(contentMapper).update(isNull(), any());
    }

    @Test
    void topicAndLikeListsHandleCacheWriteFailuresAndEmptyRelations() {
        when(listOperations.range(anyString(), anyLong(), anyLong())).thenReturn(null);
        Content c = new Content().setTopicTags("campus,help");
        doReturn(List.of(c)).when(service).list(any(LambdaQueryWrapper.class));
        doThrow(new IllegalStateException("cache write down")).when(redisTemplate).delete(anyString());
        assertEquals(List.of("campus", "help"), service.getHotTopicTags(1, 100));

        // BUG-6/7 修复后读 bbs_like_record
        Page<com.feige.service.domain.content.entity.LikeRecord> empty = new Page<>(1, 10);
        empty.setRecords(List.of());
        when(likeRecordMapper.selectPage(any(), any())).thenReturn(empty);
        assertTrue(service.getCollectList("u1", 1, 10).getRecords().isEmpty());
        assertTrue(service.getLikeList("u1", 1, 10).getRecords().isEmpty());
    }

    @Test
    void likeSyncHandlesNullSetsAndConcurrentDuplicateInsert() {
        // BUG-10: 键必须存在才执行同步；返回值语义改为"是否处理成功"(boolean)
        when(redisTemplate.hasKey("feige:like:content:c5")).thenReturn(true);
        when(setOperations.members("feige:like:content:c5")).thenReturn(null);
        LikeRecord stale = new LikeRecord().setId("stale").setUserId("u1").setContentId("c5").setRecordType(0);
        when(likeRecordMapper.selectList(any())).thenReturn(List.of(stale));
        when(likeRecordMapper.deleteById("stale")).thenReturn(1);
        boolean deletedOk = ReflectionTestUtils.invokeMethod(service, "syncSingleContentLikeRecords", "c5", 0);
        assertTrue(deletedOk);

        when(redisTemplate.hasKey("feige:like:content:c6")).thenReturn(true);
        when(setOperations.members("feige:like:content:c6")).thenReturn(Set.of("u2"));
        when(likeRecordMapper.selectList(any())).thenReturn(List.of());
        when(likeRecordMapper.insert(any(LikeRecord.class))).thenThrow(new org.springframework.dao.DuplicateKeyException("race"));
        boolean duplicateHandled = ReflectionTestUtils.invokeMethod(service, "syncSingleContentLikeRecords", "c6", 0);
        assertTrue(duplicateHandled);
    }
}
