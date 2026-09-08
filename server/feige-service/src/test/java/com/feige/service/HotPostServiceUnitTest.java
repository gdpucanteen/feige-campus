package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.HotPostLibrary;
import com.feige.service.domain.content.entity.HotPostUser;
import com.feige.service.domain.content.mapper.HotPostLibraryMapper;
import com.feige.service.domain.content.mapper.HotPostUserMapper;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.impl.HotPostServiceImpl;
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

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 热帖推荐服务单元测试
 *
 * 覆盖核心业务逻辑:
 *  - getHotPost: userId为null/热帖库为空/有候选/全部推送完重置/正常返回
 *  - addHotPost: 重复添加拒绝/正常添加
 *  - getHotPostLibrary: 查询热帖库
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class HotPostServiceUnitTest extends MybatisPlusTestBase {

    @Mock private HotPostLibraryMapper hotPostLibraryMapper;
    @Mock private HotPostUserMapper hotPostUserMapper;
    @Mock private ContentService contentService;

    private HotPostServiceImpl hotPostService;

    @BeforeEach
    void setUp() {
        hotPostService = new HotPostServiceImpl(hotPostLibraryMapper, hotPostUserMapper, contentService);
        Content content = new Content();
        content.setContentState(0);
        // BUG-15 修复后热帖过滤改用无副作用的 getById
        lenient().when(contentService.getById(anyString())).thenReturn(content);
    }

    // ==================== getHotPost ====================

    @Nested
    @DisplayName("getHotPost 获取热帖推荐")
    class GetHotPostTests {

        @Test
        @DisplayName("userId为null时返回null")
        void nullUserId_returnsNull() {
            Content result = hotPostService.getHotPost(1, null);
            assertNull(result);
        }

        @Test
        @DisplayName("热帖库为空时返回null")
        void emptyLibrary_returnsNull() {
            when(hotPostLibraryMapper.selectList(any())).thenReturn(Collections.emptyList());

            Content result = hotPostService.getHotPost(1, "user001");
            assertNull(result);
        }

        @Test
        @DisplayName("有候选热帖(用户未推送过): 返回帖子内容+记录推送")
        void hasCandidates_success() {
            HotPostLibrary lib = new HotPostLibrary();
            lib.setContentId("content001");
            lib.setSchoolId(1);

            when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(lib));
            when(hotPostUserMapper.selectList(any())).thenReturn(Collections.emptyList()); // 未推送过

            Content content = new Content();
            content.setContentId("content001");
            content.setContentState(0);
            when(contentService.getById("content001")).thenReturn(content);

            Content result = hotPostService.getHotPost(1, "user001");

            assertNotNull(result);
            assertEquals("content001", result.getContentId());
            verify(hotPostUserMapper).insert(any(HotPostUser.class));
        }

        @Test
        @DisplayName("全部推送完: 重置用户记录后重新选择")
        void allPushed_resetAndRetry() {
            HotPostLibrary lib1 = new HotPostLibrary();
            lib1.setContentId("content001");
            HotPostLibrary lib2 = new HotPostLibrary();
            lib2.setContentId("content002");

            HotPostUser pushed1 = new HotPostUser();
            pushed1.setContentId("content001");
            HotPostUser pushed2 = new HotPostUser();
            pushed2.setContentId("content002");

            when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(lib1, lib2));
            when(hotPostUserMapper.selectList(any())).thenReturn(List.of(pushed1, pushed2)); // 全部已推送
            Content resetContent = new Content().setContentState(0);
            when(contentService.getById(anyString())).thenReturn(resetContent);

            Content result = hotPostService.getHotPost(1, "user001");

            assertNotNull(result);
            // 验证重置：删除用户推送记录
            verify(hotPostUserMapper).delete(any());
        }
    }

    // ==================== addHotPost ====================

    @Nested
    @DisplayName("addHotPost 添加热帖")
    class AddHotPostTests {

        @Test
        @DisplayName("重复添加时抛出异常")
        void duplicate_throwsException() {
            when(hotPostLibraryMapper.selectCount(any())).thenReturn(1L);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> hotPostService.addHotPost("content001", 1, 10));
            assertTrue(ex.getMessage().contains("已在热帖库"));
        }

        @Test
        @DisplayName("正常添加: 初始化字段+插入")
        void normalAdd_success() {
            when(hotPostLibraryMapper.selectCount(any())).thenReturn(0L);
            when(hotPostLibraryMapper.insert(any(HotPostLibrary.class))).thenReturn(1);

            assertDoesNotThrow(() -> hotPostService.addHotPost("content001", 1, 10));
            verify(hotPostLibraryMapper).insert(any(HotPostLibrary.class));
        }
    }

    // ==================== getHotPostLibrary ====================

    @Test
    @DisplayName("getHotPostLibrary: 查询指定学校的热帖库")
    void getHotPostLibrary_success() {
        HotPostLibrary lib = new HotPostLibrary();
        lib.setContentId("content001");
        lib.setSchoolId(1);

        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(lib));

        List<HotPostLibrary> result = hotPostService.getHotPostLibrary(1);

        assertNotNull(result);
        assertEquals(1, result.size());
    }

    @Test
    @DisplayName("getHotPostLibrary: 无热帖时返回空列表")
    void getHotPostLibrary_empty() {
        when(hotPostLibraryMapper.selectList(any())).thenReturn(Collections.emptyList());

        List<HotPostLibrary> result = hotPostService.getHotPostLibrary(1);
        assertTrue(result.isEmpty());
    }

    // ==================== getHotPost 边界场景 ====================

    @Test
    @DisplayName("getHotPost-用户已推送部分热帖: 返回未推送的")
    void getHotPost_partialPushed_returnsUnpushed() {
        HotPostLibrary lib1 = new HotPostLibrary();
        lib1.setContentId("content001");
        HotPostLibrary lib2 = new HotPostLibrary();
        lib2.setContentId("content002");

        HotPostUser pushed = new HotPostUser();
        pushed.setContentId("content001"); // 已推送过content001

        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(lib1, lib2));
        when(hotPostUserMapper.selectList(any())).thenReturn(List.of(pushed)); // 只推送过1个
        Content content = new Content();
        content.setContentId("content002");
        content.setContentState(0);
        when(contentService.getById("content002")).thenReturn(content);

        Content result = hotPostService.getHotPost(1, "user001");
        assertNotNull(result);
        assertEquals("content002", result.getContentId());
        verify(hotPostUserMapper).insert(any(HotPostUser.class));
    }

    @Test
    @DisplayName("getHotPost-schoolId为0时正常查询")
    void getHotPost_schoolIdZero_success() {
        when(hotPostLibraryMapper.selectList(any())).thenReturn(Collections.emptyList());

        Content result = hotPostService.getHotPost(0, "user001");
        assertNull(result);
    }

    // ==================== addHotPost 边界场景 ====================

    @Test
    @DisplayName("addHotPost-权重为0时正常添加")
    void addHotPost_zeroWeight_success() {
        when(hotPostLibraryMapper.selectCount(any())).thenReturn(0L);
        when(hotPostLibraryMapper.insert(any(HotPostLibrary.class))).thenReturn(1);

        assertDoesNotThrow(() -> hotPostService.addHotPost("content001", 1, 0));
        verify(hotPostLibraryMapper).insert(any(HotPostLibrary.class));
    }

    @Test
    @DisplayName("addHotPost-负权重时拒绝")
    void addHotPost_negativeWeight_success() {
        assertThrows(BusinessException.class, () -> hotPostService.addHotPost("content001", 1, -5));
    }

    // ==================== getHotPostLibrary 边界场景 ====================

    @Test
    @DisplayName("getHotPostLibrary-多所学校的热帖库(查指定学校)")
    void getHotPostLibrary_specificSchool() {
        HotPostLibrary lib1 = new HotPostLibrary();
        lib1.setContentId("c1");
        lib1.setSchoolId(1);
        HotPostLibrary lib2 = new HotPostLibrary();
        lib2.setContentId("c2");
        lib2.setSchoolId(2);

        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(lib1)); // 只返回学校1的

        List<HotPostLibrary> result = hotPostService.getHotPostLibrary(1);
        assertEquals(1, result.size());
        assertEquals("c1", result.get(0).getContentId());
    }
}
