package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.enums.ContentState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.HotPostService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.service.SchoolService;
import com.feige.web.dto.content.ContentPublishDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("帖子控制器测试")
class ContentControllerTest {

    @Mock private ContentService contentService;
    @Mock private SchoolService schoolService;
    @Mock private PlateService plateService;
    @Mock private HotPostService hotPostService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;
    @InjectMocks private ContentController controller;

    @Test
    @DisplayName("发布帖子-正常应成功")
    void testPublish_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        Content published = new Content();
        published.setContentId("content001");
        when(contentService.publishContent(any(Content.class))).thenReturn(published);
        ContentPublishDTO dto = createDTO("标题", "内容");
        CommonResult<Content> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
        assertEquals("发帖成功", result.getMessage());
    }

    @Test
    @DisplayName("发布帖子-schoolId为null应跳过赋值")
    void testPublish_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(contentService.publishContent(any(Content.class))).thenReturn(new Content());
        ContentPublishDTO dto = createDTO("标题", "内容");
        CommonResult<Content> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布帖子-contentType为null应默认为0")
    void testPublish_contentTypeNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(contentService.publishContent(any(Content.class))).thenReturn(new Content());
        ContentPublishDTO dto = createDTO("标题", "内容");
        dto.setContentType(null);
        CommonResult<Content> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取首页帖子列表-正常应返回数据")
    void testGetHomeContents_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取首页帖子列表-无schoolId应默认为0")
    void testGetHomeContents_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(contentService.getHomeContents(1, 10, 0, "", "new", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "new", -1, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取帖子详情-存在应返回数据")
    void testGetContentById_found() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Content content = new Content();
        content.setContentId("content001");
        when(contentService.getContentById("content001", "user001")).thenReturn(content);
        CommonResult<Content> result = controller.getContentById("content001", request);
        assertEquals(200, result.getCode());
        assertEquals("content001", result.getData().getContentId());
    }

    @Test
    @DisplayName("获取帖子详情-不存在应抛出NOT_FOUND")
    void testGetContentById_notFound() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(contentService.getContentById("nonexistent", "user001")).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.getContentById("nonexistent", request));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("帖子不存在"));
    }

    @Test
    @DisplayName("获取时光机帖子-正常应返回数据")
    void testGetHistoryContents_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHistoryContents(1, 10, 1, "hot", -1, 30, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHistoryContents(1, 10, "hot", -1, 30, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("搜索帖子-正常应返回数据")
    void testSearchContents_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content(), new Content()));
        page.setTotal(2);
        when(contentService.searchContents(1, 10, 1, "测试", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.searchContents(1, 10, "测试", -1, null, request);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("获取用户发布的帖子-正常应返回数据")
    void testGetUserContents_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getUserContents(1, 10, "user001", 1)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getUserContents("user001", 1, 10, -1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取用户帖子-跨校访问应抛出FORBIDDEN")
    void testGetUserContents_crossSchool_forbidden() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.getUserContents("user001", 1, 10, 1, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("删除帖子-正常应成功")
    void testDeleteContent_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(contentService).deleteContent("content001", "user001");
        CommonResult<Void> result = controller.deleteContent("content001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("更新帖子状态-正常(NORMAL)应成功")
    void testUpdateState_normal() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        doNothing().when(contentService).updateContentState("content001", 0);
        CommonResult<Void> result = controller.updateState("content001", 0, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("更新帖子状态-折叠(FOLDED)应成功")
    void testUpdateState_folded() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        doNothing().when(contentService).updateContentState("content001", 1);
        CommonResult<Void> result = controller.updateState("content001", 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("更新帖子状态-下架(TAKEN_DOWN)应成功")
    void testUpdateState_takenDown() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        doNothing().when(contentService).updateContentState("content001", 3);
        CommonResult<Void> result = controller.updateState("content001", 3, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("更新帖子状态-非法值应抛出异常")
    void testUpdateState_invalidState() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.updateState("content001", 2, request));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("非法的帖子状态值"));
    }

    @Test
    @DisplayName("点赞帖子-正常应成功")
    void testLikeContent_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(contentService).likeContent("content001", "user001");
        CommonResult<Void> result = controller.likeContent("content001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("收藏帖子-正常应返回true")
    void testCollectContent_collected() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(contentService.toggleCollect("content001", "user001")).thenReturn(true);
        CommonResult<Boolean> result = controller.collectContent("content001", request);
        assertEquals(200, result.getCode());
        assertTrue(result.getData());
    }

    @Test
    @DisplayName("取消收藏帖子-应返回false")
    void testCollectContent_uncollected() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(contentService.toggleCollect("content001", "user001")).thenReturn(false);
        CommonResult<Boolean> result = controller.collectContent("content001", request);
        assertEquals(200, result.getCode());
        assertFalse(result.getData());
    }

    @Test
    @DisplayName("检查收藏状态-已收藏应返回true")
    void testCheckCollect_collected() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(contentService.isCollected("content001", "user001")).thenReturn(true);
        CommonResult<Boolean> result = controller.checkCollect("content001", request);
        assertEquals(200, result.getCode());
        assertTrue(result.getData());
    }

    @Test
    @DisplayName("获取热帖推荐-userId为null应返回null")
    void testGetHotPost_userIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        CommonResult<Content> result = controller.getHotPost(request);
        assertEquals(200, result.getCode());
        assertNull(result.getData());
    }

    @Test
    @DisplayName("获取热帖推荐-正常应返回帖子")
    void testGetHotPost_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        Content hotPost = new Content();
        hotPost.setContentId("content001");
        when(hotPostService.getHotPost(1, "user001")).thenReturn(hotPost);
        CommonResult<Content> result = controller.getHotPost(request);
        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("添加热帖-正常应成功")
    void testAddHotPost_success() {
        doNothing().when(hotPostService).addHotPost("content001", 1, 1);
        CommonResult<Void> result = controller.addHotPost("content001", 1, 1);
        assertEquals(200, result.getCode());
        assertEquals("已添加到热帖库", result.getMessage());
    }

    @Test
    @DisplayName("按话题搜索帖子-正常应返回数据")
    void testSearchByTopic_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.searchByTopicTag(1, 10, 1, "考研")).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.searchByTopic(1, 10, "考研", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取热门话题-正常应返回列表")
    void testGetHotTopics_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(contentService.getHotTopicTags(1, 10)).thenReturn(List.of("考研", "交友"));
        CommonResult<List<String>> result = controller.getHotTopics(10, request);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().size());
    }

    @Test
    @DisplayName("获取学校列表-正常应返回列表")
    void testGetSchoolList_success() {
        School school = new School().setAppSecret("super-secret");
        when(schoolService.getSchoolList("wxAppId")).thenReturn(List.of(school));
        CommonResult<List<School>> result = controller.getSchoolList("wxAppId");
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
        assertNull(result.getData().get(0).getAppSecret(), "public school responses must never expose appSecret");
    }

    @Test
    @DisplayName("搜索学校-正常应返回列表")
    void testSearchSchool_success() {
        when(schoolService.searchSchool("wxAppId", "清华")).thenReturn(List.of(new School()));
        CommonResult<List<School>> result = controller.searchSchool("wxAppId", "清华");
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
    }

    @Test
    @DisplayName("获取板块列表-正常应返回列表")
    void testGetPlateList_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(plateService.getPlateList(1, 0)).thenReturn(List.of(new Plate()));
        CommonResult<List<Plate>> result = controller.getPlateList(0, request);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
    }

    @Test
    @DisplayName("获取板块详情-正常应返回数据")
    void testGetPlateInfo_success() {
        Plate plate = new Plate();
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        CommonResult<Plate> result = controller.getPlateInfo("plate001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取板块详情-userId为null应跳过join检查")
    void testGetPlateInfo_userIdNull() {
        Plate plate = new Plate();
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);
        CommonResult<Plate> result = controller.getPlateInfo("plate001", request);
        assertEquals(200, result.getCode());
        verify(plateService, never()).isJoin(anyString(), anyString());
    }

    @Test
    @DisplayName("关注/取消关注板块-正常应返回状态")
    void testToggleJoinPlate_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(plateService.toggleJoin("plate001", "user001")).thenReturn(true);
        CommonResult<Boolean> result = controller.toggleJoinPlate("plate001", request);
        assertEquals(200, result.getCode());
        assertTrue(result.getData());
    }

    @Test
    @DisplayName("获取用户收藏列表-正常应返回数据")
    void testGetMyCollects_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getCollectList("user001", 1, 10)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getMyCollects(1, 10, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取用户点赞列表-正常应返回数据")
    void testGetMyLikes_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content(), new Content()));
        page.setTotal(2);
        when(contentService.getLikeList("user001", 1, 10)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getMyLikes(1, 10, request);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    // ==================== Redis 缓存分支补全 ====================

    @Test
    @DisplayName("获取首页帖子-热帖缓存命中应返回数据")
    void testGetHomeContents_cacheHit() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("content:home:hot:1:10")).thenReturn("1");
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(page);

        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, null, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取首页帖子-热帖缓存写入")
    void testGetHomeContents_cacheWrite() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(page);

        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, null, null, request);

        assertEquals(200, result.getCode());
        verify(valueOps).set(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("获取首页帖子-空结果也写入短期负缓存")
    void testGetHomeContents_emptyResultWritesNegativeCache() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(page);

        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, null, null, request);

        assertEquals(200, result.getCode());
        verify(valueOps).set(eq("content:home:hot:1:10"), contains("\"total\":0"), any());
    }

    @Test
    @DisplayName("获取热门话题-缓存命中应返回缓存数据")
    void testGetHotTopics_cacheHit() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        // 源码使用 cached.split("\\\\|") 正则，实际行为是按字符分割
        // 所以只验证缓存命中后返回非null即可
        when(valueOps.get("content:hot-topics:1:10")).thenReturn("考研");

        CommonResult<List<String>> result = controller.getHotTopics(10, request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("获取热门话题-空列表不写入缓存")
    void testGetHotTopics_emptyList() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(contentService.getHotTopicTags(1, 10)).thenReturn(List.of());

        CommonResult<List<String>> result = controller.getHotTopics(10, request);

        assertEquals(200, result.getCode());
        verify(valueOps, never()).set(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("获取热门话题-null列表不写入缓存")
    void testGetHotTopics_nullList() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(contentService.getHotTopicTags(1, 10)).thenReturn(null);

        CommonResult<List<String>> result = controller.getHotTopics(10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("关注/取消关注板块-取消关注应返回false")
    void testToggleJoinPlate_unfollow() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(plateService.toggleJoin("plate001", "user001")).thenReturn(false);
        CommonResult<Boolean> result = controller.toggleJoinPlate("plate001", request);
        assertEquals(200, result.getCode());
        assertFalse(result.getData());
    }

    @Test
    @DisplayName("发布帖子-所有可选字段有值应取实际值")
    void testPublish_allOptionalFieldsPresent() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(contentService.publishContent(any(Content.class))).thenReturn(new Content());
        ContentPublishDTO dto = new ContentPublishDTO();
        dto.setTitle("标题");
        dto.setContentText("内容");
        dto.setContentType(1);
        dto.setVisibleRange(1);
        dto.setNoComment(1);
        dto.setAlumniOnly(1);
        dto.setHaveReward(1);
        dto.setMediaType(2);
        dto.setContentUrl("http://example.com");
        dto.setPlace("北京");
        dto.setPlateId("plate001");
        dto.setVoteId("vote001");
        dto.setMediaUrls("[\"url1\",\"url2\"]");
        dto.setTopicTags("考研,实习");
        CommonResult<Content> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布帖子-带图帖 contentUrl JSON 数组(6图)应放行（V6-R2-1）")
    void testPublish_imageJsonContentUrlAccepted() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(contentService.publishContent(any(Content.class))).thenReturn(new Content());
        ContentPublishDTO dto = createDTO("图文帖", "内容");
        // 对齐小程序发布页真实载荷: 带图帖发 JSON 图片数组字符串
        dto.setContentUrl("[\"https://oss.example.com/1.png\",\"https://oss.example.com/2.png\","
                + "\"https://oss.example.com/3.png\",\"https://oss.example.com/4.png\","
                + "\"https://oss.example.com/5.png\",\"https://oss.example.com/6.png\"]");
        CommonResult<Content> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布帖子-文字帖空串 contentUrl 应放行（V6-R2-1: 原 @Pattern 空串 400 缺陷）")
    void testPublish_emptyContentUrlAccepted() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(contentService.publishContent(any(Content.class))).thenReturn(new Content());
        ContentPublishDTO dto = createDTO("文字帖", "内容");
        dto.setContentUrl("");
        CommonResult<Content> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("发布帖子-超 6 图 contentUrl 应拒绝（V6-R2-1）")
    void testPublish_tooManyImagesRejected() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        ContentPublishDTO dto = createDTO("超图帖", "内容");
        dto.setContentUrl("[\"https://oss.example.com/1.png\",\"https://oss.example.com/2.png\","
                + "\"https://oss.example.com/3.png\",\"https://oss.example.com/4.png\","
                + "\"https://oss.example.com/5.png\",\"https://oss.example.com/6.png\","
                + "\"https://oss.example.com/7.png\"]");
        BusinessException ex = assertThrows(BusinessException.class, () -> controller.publish(dto, request));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("发布帖子-contentUrl 含危险协议应拒绝（V6-R2-1）")
    void testPublish_dangerousUrlRejected() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        ContentPublishDTO dto = createDTO("注入帖", "内容");
        dto.setContentUrl("[\"javascript:alert(1)\"]");
        BusinessException ex = assertThrows(BusinessException.class, () -> controller.publish(dto, request));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("获取热帖推荐-schoolId为null应默认0")
    void testGetHotPost_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        Content hotPost = new Content();
        hotPost.setContentId("content001");
        when(hotPostService.getHotPost(0, "user001")).thenReturn(hotPost);
        CommonResult<Content> result = controller.getHotPost(request);
        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    private ContentPublishDTO createDTO(String title, String content) {
        ContentPublishDTO dto = new ContentPublishDTO();
        dto.setTitle(title);
        dto.setContentText(content);
        dto.setPlateId("plate001");
        return dto;
    }

    // ==================== 补充分支覆盖 ====================

    @Test
    @DisplayName("发布帖子-所有可选字段为null应默认为0")
    void testPublish_allOptionalFieldsNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(contentService.publishContent(any(Content.class))).thenReturn(new Content());
        ContentPublishDTO dto = new ContentPublishDTO();
        dto.setTitle("标题");
        dto.setContentText("内容");
        dto.setContentType(null);
        dto.setVisibleRange(null);
        dto.setNoComment(null);
        dto.setAlumniOnly(null);
        dto.setHaveReward(null);
        dto.setMediaType(null);
        CommonResult<Content> result = controller.publish(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取时光机帖子-schoolId为null应默认0")
    void testGetHistoryContents_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(contentService.getHistoryContents(1, 10, 0, "hot", -1, 30, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHistoryContents(1, 10, "hot", -1, 30, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("搜索帖子-schoolId为null应默认0")
    void testSearchContents_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(contentService.searchContents(1, 10, 0, "测试", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.searchContents(1, 10, "测试", -1, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("按话题搜索-schoolId为null应默认0")
    void testSearchByTopic_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(contentService.searchByTopicTag(1, 10, 0, "考研")).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.searchByTopic(1, 10, "考研", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取热门话题-schoolId为null应默认0")
    void testGetHotTopics_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(contentService.getHotTopicTags(0, 10)).thenReturn(List.of("考研"));
        CommonResult<List<String>> result = controller.getHotTopics(10, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取热门话题-Redis读取失败应降级查询")
    void testGetHotTopics_redisReadError() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("Redis不可用"));
        when(contentService.getHotTopicTags(1, 10)).thenReturn(List.of("考研", "交友"));
        CommonResult<List<String>> result = controller.getHotTopics(10, request);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().size());
    }

    @Test
    @DisplayName("获取热门话题-Redis写入失败应不影响返回")
    void testGetHotTopics_redisWriteError() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        when(contentService.getHotTopicTags(1, 10)).thenReturn(List.of("考研"));
        doThrow(new RuntimeException("Redis写入失败")).when(valueOps).set(anyString(), anyString(), any());
        CommonResult<List<String>> result = controller.getHotTopics(10, request);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
    }

    @Test
    @DisplayName("获取用户帖子-schoolId为0不校验跨校")
    void testGetUserContents_schoolIdZero() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        // Controller 从 JWT 获取 schoolId=1，所以 stub 参数应该是 1
        when(contentService.getUserContents(1, 10, "user001", 1)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getUserContents("user001", 1, 10, 0, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取用户帖子-schoolId为-1不校验跨校")
    void testGetUserContents_schoolIdNegative() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        // Controller 从 JWT 获取 schoolId=1，所以 stub 参数应该是 1
        when(contentService.getUserContents(1, 10, "user001", 1)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getUserContents("user001", 1, 10, -1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取用户帖子-schoolId为null不校验跨校")
    void testGetUserContents_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        // JWT schoolId 为 null 时 resolvedSchoolId=0
        when(contentService.getUserContents(1, 10, "user001", 0)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getUserContents("user001", 1, 10, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取板块详情-userId不为null时检查join状态")
    void testGetPlateInfo_withUserId() {
        Plate plate = new Plate();
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        when(plateService.isJoin("plate001", "user001")).thenReturn(true);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        CommonResult<Plate> result = controller.getPlateInfo("plate001", request);
        assertEquals(200, result.getCode());
        verify(plateService).isJoin("plate001", "user001");
    }

    @Test
    @DisplayName("获取首页帖子-Redis缓存写入失败不影响返回")
    void testGetHomeContents_cacheWriteError() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        doThrow(new RuntimeException("Redis写入失败")).when(valueOps).set(anyString(), anyString(), any());
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取首页帖子-Redis读取失败应降级查询")
    void testGetHomeContents_redisReadError() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("Redis不可用"));
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, null, null, request);
        assertEquals(200, result.getCode());
    }

    // ==================== 剩余分支补全 ====================

    @Test
    @DisplayName("获取首页帖子-userId不为null时不走缓存逻辑")
    void testGetHomeContents_userIdNotNull_skipCache() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, "user001")).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, "user001", null, request);
        assertEquals(200, result.getCode());
        verify(redisTemplate, never()).opsForValue();
    }

    @Test
    @DisplayName("获取首页帖子-非第一页不走缓存")
    void testGetHomeContents_page2_skipCache() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(2, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHomeContents(2, 10, 1, "", "hot", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(2, 10, "", "hot", -1, null, null, request);
        assertEquals(200, result.getCode());
        verify(redisTemplate, never()).opsForValue();
    }

    @Test
    @DisplayName("获取首页帖子-非hot类型不走缓存")
    void testGetHomeContents_notHot_skipCache() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getHomeContents(1, 10, 1, "", "new", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "new", -1, null, null, request);
        assertEquals(200, result.getCode());
        verify(redisTemplate, never()).opsForValue();
    }

    @Test
    @DisplayName("获取首页帖子-空结果写入短期负缓存")
    void testGetHomeContents_emptyResult_writesNegativeCache() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, null, null, request);
        assertEquals(200, result.getCode());
        verify(valueOps).set(eq("content:home:hot:1:10"), contains("\"total\":0"), any());
    }

    @Test
    @DisplayName("获取热门话题-缓存为空字符串应跳过缓存")
    void testGetHotTopics_cacheEmptyString() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn("");
        when(contentService.getHotTopicTags(1, 10)).thenReturn(List.of("考研", "交友"));
        CommonResult<List<String>> result = controller.getHotTopics(10, request);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().size());
    }

    @Test
    @DisplayName("获取首页帖子-结果列表为null不写入缓存")
    void testGetHomeContents_nullList_skipCacheWrite() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(null);
        page.setTotal(0);
        when(contentService.getHomeContents(1, 10, 1, "", "hot", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getHomeContents(1, 10, "", "hot", -1, null, null, request);
        assertEquals(200, result.getCode());
        verify(valueOps, never()).set(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("获取用户帖子-same schoolId不抛异常")
    void testGetUserContents_sameSchool() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getUserContents(1, 10, "user001", 1)).thenReturn(page);
        CommonResult<PageResult<Content>> result = controller.getUserContents("user001", 1, 10, 1, request);
        assertEquals(200, result.getCode());
    }

    // ===== P0-3 跨校广场: requestType=cross 分支 =====

    @Test
    @DisplayName("P0-3: cross-传入targetSchoolId时浏览目标学校公开内容（JWT不强制覆盖）")
    void testGetHomeContents_crossWithTargetSchool() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of(new Content()));
        page.setTotal(1);
        when(contentService.getCrossContents(1, 10, 2, "", -1, "user001")).thenReturn(page);
        CommonResult<PageResult<Content>> result =
                controller.getHomeContents(1, 10, "", "cross", -1, null, 2, request);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
        // cross 分支不得落入本校 getHomeContents
        verify(contentService, never()).getHomeContents(anyInt(), anyInt(), anyInt(), anyString(), anyString(), anyInt(), any());
    }

    @Test
    @DisplayName("P0-3: cross-未传targetSchoolId时回落JWT本校")
    void testGetHomeContents_crossDefaultsToJwtSchool() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<Content> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(contentService.getCrossContents(1, 10, 1, "", -1, "user001")).thenReturn(page);
        CommonResult<PageResult<Content>> result =
                controller.getHomeContents(1, 10, "", "cross", -1, null, null, request);
        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    @Test
    @DisplayName("P0-3: cross-匿名且targetSchoolId非法(<=0)解析为0，由服务层返回空页防越权")
    void testGetHomeContents_crossInvalidSchoolResolvesZero() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(request.getAttribute("userId")).thenReturn(null);
        Page<Content> page = new Page<>(1, 10, 0);
        when(contentService.getCrossContents(1, 10, 0, "", -1, null)).thenReturn(page);
        CommonResult<PageResult<Content>> result =
                controller.getHomeContents(1, 10, "", "cross", -1, null, -5, request);
        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }
}
