package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.LikeRecord;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.*;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.user.service.FocusService;
import com.feige.service.mq.MessageProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentServiceBranchCoverageTest extends MybatisPlusTestBase {
    @Mock ContentMapper mapper;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;
    @Mock SetOperations<String, String> sets;
    @Mock BlockRecordService blocks;
    @Mock com.feige.common.event.DomainEventPublisher events;
    @Mock EsSearchService search;
    @Mock LikeRecordMapper likes;
    @Mock MessageProducer producer;
    @Mock ContentSecurityService security;
    @Mock FocusService focus;
    @Mock AdmireService admire;
    @Mock BusinessMetrics metrics;
    @Mock com.feige.service.domain.content.service.TopicService topicService;
    @Mock com.feige.service.domain.user.service.UserService userService;
    private ContentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new ContentServiceImpl(redis, blocks, events, search, likes, new ObjectMapper(), producer, security, focus, admire, topicService, userService, metrics));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().when(redis.opsForSet()).thenReturn(sets);
    }

    @Test
    void detailMasksAnonymousAndMetricIsRecorded() {
        Content anonymous = new Content().setContentId("c1").setContentType(2).setUserId("owner");
        // BUG-15: getContentDetail 改为无副作用读取，直接走 loadContentBase(getOne)
        doReturn(anonymous).when(service).getOne(any());
        assertEquals("anonymous", service.getContentDetail("c1").getUserId());
        verify(metrics).incrementContentViewed();
    }

    @Test
    void homeContentsHandlesEmptyFollowAndAllSortBranches() {
        when(sets.members("feige:follow:u1")).thenReturn(Set.of());
        when(focus.list(any(LambdaQueryWrapper.class))).thenReturn(List.of());
        assertEquals(0, service.getHomeContents(1, 10, 1, null, "follow", -1, "u1").getTotal());
        Page<Content> page = new Page<>(1, 10);
        doReturn(page).when(service).page(any(), any());
        when(redis.hasKey("feige:block:list:u1")).thenReturn(true);
        when(sets.members("feige:block:list:u1")).thenReturn(Set.of("blocked"));
        assertSame(page, service.getHomeContents(1, 10, 1, "plate", "essence", 1, "u1"));
        assertSame(page, service.getHomeContents(1, 10, 1, null, "hot", -1, null));
    }

    @Test
    void cacheAndDatabaseMissBranchesAndLikeRateLimitAreExplicit() {
        when(values.get("content:detail:base:c1")).thenReturn(null);
        doReturn(null).when(service).getOne(any());
        assertThrows(BusinessException.class, () -> service.getContentById("c1", "u1"));
        when(values.increment(anyString())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.likeContent("c1", "u1"));
        when(values.increment(anyString())).thenReturn(31L);
        assertThrows(BusinessException.class, () -> service.likeContent("c1", "u1"));
    }

    @Test
    void stateChangesRejectMissingContentAndContainMessagingFailures() {
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.deleteContent("missing", "u1"));
        assertThrows(BusinessException.class, () -> service.updateContentState("missing", 0));
        Content content = new Content().setContentId("c1").setUserId("u1");
        doReturn(content).when(service).getById("c1");
        doReturn(true).when(service).update(any());
        doThrow(new IllegalStateException("mq down")).when(producer).sendEsIndexMessage(anyString(), anyString());
        assertDoesNotThrow(() -> service.updateContentState("c1", 3));
        assertDoesNotThrow(() -> service.deleteContent("c1", "u1"));
    }

    @Test
    void contentQueriesAndStateFlagsReturnRealResults() {
        Page<Content> page = new Page<>(1, 10);
        page.setTotal(2);
        doReturn(page).when(service).page(any(), any());
        assertSame(page, service.getUserContents(1, 10, "u1", 1));
        assertSame(page, service.getSolvedContents(1, 10, 0));
        assertSame(page, service.pageContents(1, 10, 3, 1, "term", "latest"));

        Content top = new Content().setContentId("c1").setUserId("u1");
        doReturn(List.of(top)).when(service).list(any(LambdaQueryWrapper.class));
        assertSame(top, service.getTopContents(1, "plate").get(0));
        when(service.count(any())).thenReturn(2L);
        Map<String, Object> topic = service.getTopicDetail("java", 1);
        assertEquals("java", topic.get("tag"));
        assertEquals(2L, topic.get("postCount"));
        assertSame(top, ((List<?>) topic.get("recentPosts")).get(0));
    }

    @Test
    void contentFlagsToggleAndEnforceOwner() {
        Content owned = new Content().setContentId("c1").setUserId("owner");
        doReturn(owned).when(service).getById("c1");
        doReturn(true).when(service).update(any());
        service.toggleTop("c1", true);
        service.toggleSpecial("c1", false);
        service.toggleSolved("c1", "owner", true);
        service.incrementForward("c1");
        verify(producer, times(3)).sendEsIndexMessage(eq("c1"), eq("INDEX"));

        Content foreign = new Content().setContentId("c2").setUserId("other");
        doReturn(foreign).when(service).getById("c2");
        assertThrows(BusinessException.class, () -> service.toggleSolved("c2", "owner", false));
    }

    @Test
    void flagOperationsRejectMissingContentAndDoNotRollbackForIndexDeliveryFailure() {
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.toggleTop("missing", true));
        assertThrows(BusinessException.class, () -> service.toggleSpecial("missing", true));
        assertThrows(BusinessException.class, () -> service.toggleSolved("missing", "owner", true));
        verify(service, never()).update(any());

        Content owned = new Content().setContentId("c1").setUserId("owner");
        doReturn(owned).when(service).getById("c1");
        doReturn(true).when(service).update(any());
        doThrow(new IllegalStateException("broker unavailable")).when(producer)
                .sendEsIndexMessage(eq("c1"), eq("INDEX"));

        assertDoesNotThrow(() -> service.toggleTop("c1", false));
        assertDoesNotThrow(() -> service.toggleSpecial("c1", true));
        assertDoesNotThrow(() -> service.toggleSolved("c1", "owner", false));
        verify(service, times(3)).update(any());
    }

    @Test
    void dirtyRecordSyncPersistsRedisMembersAndAlwaysClearsProcessedMarker() {
        when(sets.members("feige:like:dirty")).thenReturn(Set.of("c1"));
        when(sets.members("feige:like:content:c1")).thenReturn(Set.of("u1"));
        when(sets.members("feige:collect:content:c1")).thenReturn(Set.of());
        // BUG-10: 同步删除 DB 前校验 Redis 键存在
        when(redis.hasKey("feige:like:content:c1")).thenReturn(true);
        when(redis.hasKey("feige:collect:content:c1")).thenReturn(true);
        when(likes.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(), List.of());
        when(likes.insert(any(LikeRecord.class))).thenReturn(1);

        service.syncLikeRecordsToDb();

        verify(likes).insert(argThat((LikeRecord record) -> "c1".equals(record.getContentId())
                && "u1".equals(record.getUserId()) && record.getRecordType() == 0));
        // BUG-10: 处理成功后逐个 SREM 脏标记成员，不再整键 DELETE
        verify(sets).remove("feige:like:dirty", "c1");
        verify(redis, never()).delete("feige:like:dirty");
    }

    @Test
    void missingKeyWithTombstoneIsLegitEmptyAndDeletesGhostDbRecords() {
        // V2复审修复(V2-D2-02): 最后一个点赞者取消 → Redis Set 键自动删除，但有清空墓碑键
        // → 判定为"合法清空"，按空集对账，DB 中已取消的记录（幽灵数据）应被删除
        when(sets.members("feige:like:dirty")).thenReturn(Set.of("c1"));
        when(redis.hasKey("feige:like:content:c1")).thenReturn(false);
        when(redis.hasKey("feige:like:empty:c1")).thenReturn(true);
        when(redis.hasKey("feige:collect:content:c1")).thenReturn(true);
        when(sets.members("feige:collect:content:c1")).thenReturn(Set.of());
        LikeRecord ghost = new LikeRecord().setId("lr1").setContentId("c1").setUserId("u1").setRecordType(0);
        when(likes.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(ghost), List.of());

        service.syncLikeRecordsToDb();

        // 幽灵记录被清理，脏标记正常移除
        verify(likes).deleteById("lr1");
        verify(sets).remove("feige:like:dirty", "c1");
    }

    @Test
    void missingKeyWithoutTombstoneKeepsDirtyMarkerAndSkipsDbDeletion() {
        // V2复审修复(V2-D2-02): 键不存在且无墓碑 → 疑似 Redis 数据丢失，
        // 跳过 DB 删除且返回 false（脏标记保留，持续告警待人工核查）
        when(sets.members("feige:like:dirty")).thenReturn(Set.of("c2"));
        when(redis.hasKey("feige:like:content:c2")).thenReturn(false);
        when(redis.hasKey("feige:like:empty:c2")).thenReturn(false);

        service.syncLikeRecordsToDb();

        verify(likes, never()).deleteById(any());
        verify(likes, never()).delete(any(LambdaQueryWrapper.class));
        // 点赞方向失败 → 脏标记保留（下轮继续告警）
        verify(sets, never()).remove("feige:like:dirty", "c2");
    }

    @Test
    void collectAndLikeListsPreserveInteractionOrderAndOmitRemovedContent() {
        // BUG-6/7 修复后 getCollectList/getLikeList 读统一存储 bbs_like_record（LikeRecord）
        Page<com.feige.service.domain.content.entity.LikeRecord> collectPage = new Page<>(1, 10, 3);
        collectPage.setRecords(List.of(
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c2"),
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("gone"),
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c1")));
        Page<com.feige.service.domain.content.entity.LikeRecord> likePage = new Page<>(1, 10, 2);
        likePage.setRecords(List.of(
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c1"),
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c2")));
        when(likes.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(collectPage, likePage);
        Content first = new Content().setContentId("c1");
        Content second = new Content().setContentId("c2");
        doReturn(List.of(first, second)).when(service).list(any(LambdaQueryWrapper.class));

        Page<Content> collected = service.getCollectList("u1", 1, 10);
        Page<Content> liked = service.getLikeList("u1", 1, 10);

        assertEquals(List.of("c2", "c1"), collected.getRecords().stream().map(Content::getContentId).toList());
        assertEquals(3L, collected.getTotal());
        assertEquals(List.of("c1", "c2"), liked.getRecords().stream().map(Content::getContentId).toList());
        assertEquals(2L, liked.getTotal());
    }

    @Test
    void collectionStatusUsesRedisAndCachedDetailUpdatesViews() throws Exception {
        // V2复审修复(V2-D2-02): toggle 脚本新增墓碑键参数(KEYS[2]/ARGV[2])，varargs 两个参数
        when(redis.execute(any(), anyList(), any(), any())).thenReturn(1L);
        assertTrue(service.toggleCollect("c1", "u1"));
        when(sets.isMember("feige:collect:content:c1", "u1")).thenReturn(true);
        assertTrue(service.isCollected("c1", "u1"));

        when(values.get("content:detail:base:c1")).thenReturn(
                "{\"contentId\":\"c1\",\"contentType\":1,\"userId\":\"owner\"}");
        when(values.increment("feige:content:views:c1")).thenReturn(1L);
        when(sets.isMember("feige:like:content:c1", "u1")).thenReturn(true);
        when(sets.isMember("feige:collect:content:c1", "u1")).thenReturn(false);
        Content cached = service.getContentById("c1", "u1");
        assertEquals("c1", cached.getContentId());
        assertTrue(cached.getLiked());
        assertFalse(cached.getCollected());
        verify(redis).expire(eq("feige:content:views:c1"), any());
    }

    @Test
    void followHomeWithoutUserReturnsEmptyPage() {
        Page<Content> empty = service.getHomeContents(2, 8, 1, null, "follow", -1, null);
        assertEquals(2, empty.getCurrent());
        assertEquals(8, empty.getSize());
        assertEquals(0, empty.getTotal());
    }
}
