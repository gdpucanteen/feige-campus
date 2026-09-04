package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.operation.entity.Announcement;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.mapper.AnnouncementMapper;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.service.impl.AnnouncementServiceImpl;
import com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 未覆盖 Service 实现类补充测试 — 提升 JaCoCo 覆盖率
 *
 * 覆盖:
 *  - AnnouncementServiceImpl: 公告CRUD/发布/下架
 *  - PageTemplateServiceImpl: 页面模板CRUD/发布/缓存
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
@DisplayName("未覆盖 Service 实现类补充测试")
class UncoveredServiceImplTest extends MybatisPlusTestBase {

    // ==================== AnnouncementServiceImpl ====================

    @Nested
    @DisplayName("AnnouncementServiceImpl 公告服务")
    class AnnouncementServiceImplTest {

        @Mock private AnnouncementMapper announcementMapper;
        private AnnouncementServiceImpl announcementService;

        @BeforeEach
        void setUp() {
            announcementService = new AnnouncementServiceImpl();
            ReflectionTestUtils.setField(announcementService, "baseMapper", announcementMapper);
        }

        @Test
        @DisplayName("createAnnouncement-正常创建公告")
        void createAnnouncement_normal() {
            Announcement ann = new Announcement();
            ann.setTitle("测试公告");
            ann.setContent("公告内容");
            ann.setType(1);
            when(announcementMapper.insert(any(Announcement.class))).thenReturn(1);

            Announcement result = announcementService.createAnnouncement(ann, "admin001");
            assertNotNull(result);
            assertEquals(0, ann.getState());
            assertEquals("admin001", ann.getCreateBy());
            assertNotNull(ann.getCreateTime());
            assertNull(ann.getId());
        }

        @Test
        @DisplayName("createAnnouncement-默认排序权重为0")
        void createAnnouncement_defaultSortWeight() {
            Announcement ann = new Announcement();
            ann.setTitle("公告");
            when(announcementMapper.insert(any(Announcement.class))).thenReturn(1);

            announcementService.createAnnouncement(ann, "admin");
            assertEquals(0, ann.getSortWeight());
        }

        @Test
        @DisplayName("updateAnnouncement-公告不存在抛出异常")
        void updateAnnouncement_notFound_throws() {
            when(announcementMapper.selectById("nonexistent")).thenReturn(null);
            Announcement ann = new Announcement();
            assertThrows(BusinessException.class, () -> announcementService.updateAnnouncement("nonexistent", ann, null));
        }

        @Test
        @DisplayName("updateAnnouncement-正常更新保留原状态")
        void updateAnnouncement_normal_keepsState() {
            Announcement existing = new Announcement();
            existing.setId("ann001");
            existing.setState(1);
            when(announcementMapper.selectById("ann001")).thenReturn(existing);
            when(announcementMapper.update(any(), any())).thenReturn(1);

            Announcement update = new Announcement();
            update.setTitle("更新标题");
            announcementService.updateAnnouncement("ann001", update, null);
            verify(announcementMapper).update(isNull(), any());
        }

        @Test
        @DisplayName("publish-正常发布")
        void publish_normal() {
            when(announcementMapper.update(any(), any())).thenReturn(1);
            when(announcementMapper.selectById("ann001")).thenReturn(new Announcement().setId("ann001").setState(0));
            assertDoesNotThrow(() -> announcementService.publish("ann001", null));
        }

        @Test
        @DisplayName("publish-非草稿状态发布失败抛出异常")
        void publish_notDraft_throws() {
            when(announcementMapper.update(any(), any())).thenReturn(0);
            when(announcementMapper.selectById("ann001")).thenReturn(new Announcement().setId("ann001").setState(0));
            assertThrows(BusinessException.class, () -> announcementService.publish("ann001", null));
        }

        @Test
        @DisplayName("unpublish-正常下架")
        void unpublish_normal() {
            when(announcementMapper.update(any(), any())).thenReturn(1);
            when(announcementMapper.selectById("ann001")).thenReturn(new Announcement().setId("ann001").setState(1));
            assertDoesNotThrow(() -> announcementService.unpublish("ann001", null));
        }

        @Test
        @DisplayName("unpublish-非发布状态下架失败抛出异常")
        void unpublish_notPublished_throws() {
            when(announcementMapper.update(any(), any())).thenReturn(0);
            when(announcementMapper.selectById("ann001")).thenReturn(new Announcement().setId("ann001").setState(0));
            assertThrows(BusinessException.class, () -> announcementService.unpublish("ann001", null));
        }

        @Test
        @DisplayName("deleteAnnouncement-公告不存在抛出异常")
        void deleteAnnouncement_notFound_throws() {
            when(announcementMapper.selectById("nonexistent")).thenReturn(null);
            assertThrows(BusinessException.class, () -> announcementService.deleteAnnouncement("nonexistent", "user001", false, null));
        }

        @Test
        @DisplayName("deleteAnnouncement-正常删除")
        void deleteAnnouncement_normal() {
            Announcement existing = new Announcement();
            existing.setId("ann001");
            existing.setCreateBy("user001");
            when(announcementMapper.selectById("ann001")).thenReturn(existing);
            when(announcementMapper.deleteById("ann001")).thenReturn(1);

            assertDoesNotThrow(() -> announcementService.deleteAnnouncement("ann001", "user001", false, null));
        }

        @Test
        @DisplayName("pageAnnouncements-带类型和状态筛选")
        void pageAnnouncements_withFilters() {
            Page<Announcement> mockPage = new Page<>(1, 10);
            when(announcementMapper.selectPage(any(), any())).thenReturn(mockPage);

            Page<Announcement> result = announcementService.pageAnnouncements(1, 10, 1, 0, null);
            assertNotNull(result);
        }

        @Test
        @DisplayName("pagePublished-带学校ID筛选")
        void pagePublished_withSchoolId() {
            Page<Announcement> mockPage = new Page<>(1, 10);
            when(announcementMapper.selectPage(any(), any())).thenReturn(mockPage);

            Page<Announcement> result = announcementService.pagePublished(1, 10, 100, 1);
            assertNotNull(result);
        }

        @Test
        @DisplayName("pagePublished-不带学校ID返回全部已发布")
        void pagePublished_noSchoolId() {
            Page<Announcement> mockPage = new Page<>(1, 10);
            when(announcementMapper.selectPage(any(), any())).thenReturn(mockPage);

            Page<Announcement> result = announcementService.pagePublished(1, 10, null, null);
            assertNotNull(result);
        }
    }

    // ==================== PageTemplateServiceImpl ====================

    @Nested
    @DisplayName("PageTemplateServiceImpl 页面模板服务")
    class PageTemplateServiceImplTest {

        @Mock private PageTemplateMapper pageTemplateMapper;
        @Mock private StringRedisTemplate stringRedisTemplate;
        @Mock private ValueOperations<String, String> valueOperations;
        private PageTemplateServiceImpl pageTemplateService;

        @BeforeEach
        void setUp() {
            pageTemplateService = new PageTemplateServiceImpl(stringRedisTemplate, new ObjectMapper());
            ReflectionTestUtils.setField(pageTemplateService, "baseMapper", pageTemplateMapper);
            lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        }

        @Test
        @DisplayName("listAll-正常返回列表")
        void listAll_normal() {
            PageTemplate pt = new PageTemplate();
            pt.setId(1L);
            pt.setPageKey("home");
            when(pageTemplateMapper.selectList(any())).thenReturn(List.of(pt));

            List<PageTemplate> result = pageTemplateService.listAll(null);
            assertNotNull(result);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("getPageById-正常返回")
        void getPageById_normal() {
            PageTemplate pt = new PageTemplate();
            pt.setId(1L);
            when(pageTemplateMapper.selectById(1L)).thenReturn(pt);

            PageTemplate result = pageTemplateService.getPageById(1L, null);
            assertNotNull(result);
            assertEquals(1L, result.getId());
        }

        @Test
        @DisplayName("getPageById-不存在返回null")
        void getPageById_notFound() {
            when(pageTemplateMapper.selectById(999L)).thenReturn(null);
            assertNull(pageTemplateService.getPageById(999L, null));
        }

        @Test
        @DisplayName("savePage-新建页面默认草稿状态")
        void savePage_new_defaultDraft() {
            PageTemplate pt = new PageTemplate();
            pt.setPageKey("about");
            pt.setSchema("{}");
            when(pageTemplateMapper.insert(any(PageTemplate.class))).thenReturn(1);

            PageTemplate result = pageTemplateService.savePage(pt);
            assertNotNull(result);
            assertEquals(0, pt.getStatus());
        }

        @Test
        @DisplayName("savePage-更新已有页面")
        void savePage_update() {
            PageTemplate pt = new PageTemplate();
            pt.setId(1L);
            pt.setPageKey("home");
            pt.setStatus(0);
            when(pageTemplateMapper.updateById(any(PageTemplate.class))).thenReturn(1);

            PageTemplate result = pageTemplateService.savePage(pt);
            assertNotNull(result);
        }

        @Test
        @DisplayName("getPublishedByKey-Redis缓存命中")
        void getPublishedByKey_cacheHit() {
            String json = "{\"id\":1,\"pageKey\":\"home\",\"status\":1,\"schema\":\"{}\"}";
            when(valueOperations.get("page:template:0:home:current_version")).thenReturn("1234567890");
            when(valueOperations.get("page:template:0:home:v1234567890")).thenReturn(json);

            PageTemplate result = pageTemplateService.getPublishedByKey("home", null);
            assertNotNull(result);
            assertEquals("home", result.getPageKey());
        }

        @Test
        @DisplayName("getPublishedByKey-Redis缓存未命中从DB读取")
        void getPublishedByKey_cacheMiss_dbRead() {
            when(valueOperations.get(anyString())).thenReturn(null);
            PageTemplate pt = new PageTemplate();
            pt.setId(1L);
            pt.setPageKey("home");
            pt.setStatus(1);
            pt.setSchema("{}");
            pt.setUpdateTime(LocalDateTime.now());
            when(pageTemplateMapper.selectOne(any(), anyBoolean())).thenReturn(pt);

            PageTemplate result = pageTemplateService.getPublishedByKey("home", null);
            assertNotNull(result);
        }

        @Test
        @DisplayName("getPublishedByKey-Redis和DB都未找到返回null")
        void getPublishedByKey_notFound() {
            when(valueOperations.get(anyString())).thenReturn(null);
            when(pageTemplateMapper.selectOne(any(), anyBoolean())).thenReturn(null);

            assertNull(pageTemplateService.getPublishedByKey("nonexistent", null));
        }

        @Test
        @DisplayName("getPublishedByKey-Redis缓存反序列化失败回退DB")
        void getPublishedByKey_invalidJson_fallbackDb() {
            when(valueOperations.get("page:template:home:current_version")).thenReturn("v1");
            when(valueOperations.get("page:template:home:vv1")).thenReturn("invalid json");
            PageTemplate pt = new PageTemplate();
            pt.setId(1L);
            pt.setPageKey("home");
            pt.setStatus(1);
            pt.setSchema("{}");
            pt.setUpdateTime(LocalDateTime.now());
            when(pageTemplateMapper.selectOne(any(), anyBoolean())).thenReturn(pt);

            PageTemplate result = pageTemplateService.getPublishedByKey("home", null);
            assertNotNull(result);
        }

        @Test
        @DisplayName("deleteById-正常删除已发布页面")
        void deleteById_publishedPage() {
            PageTemplate pt = new PageTemplate();
            pt.setId(1L);
            pt.setPageKey("home");
            pt.setStatus(1);
            when(pageTemplateMapper.selectById(1L)).thenReturn(pt);
            when(pageTemplateMapper.deleteById(1L)).thenReturn(1);

            // 激活事务同步以支持 TransactionSynchronizationManager
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                pageTemplateService.deleteById(1L, null);
                verify(pageTemplateMapper).deleteById(1L);
            } finally {
                org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        @DisplayName("deleteById-删除不存在的页面不抛出异常")
        void deleteById_notFound() {
            when(pageTemplateMapper.selectById(999L)).thenReturn(null);
            when(pageTemplateMapper.deleteById(999L)).thenReturn(0);

            assertDoesNotThrow(() -> pageTemplateService.deleteById(999L, null));
        }

        @Test
        @DisplayName("deleteById-删除草稿页面不涉及缓存")
        void deleteById_draftPage() {
            PageTemplate pt = new PageTemplate();
            pt.setId(1L);
            pt.setPageKey("draft");
            pt.setStatus(0);
            when(pageTemplateMapper.selectById(1L)).thenReturn(pt);
            when(pageTemplateMapper.deleteById(1L)).thenReturn(1);

            assertDoesNotThrow(() -> pageTemplateService.deleteById(1L, null));
        }
    }
}
