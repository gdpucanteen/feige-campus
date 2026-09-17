package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.HotPostLibrary;
import com.feige.service.domain.content.mapper.HotPostLibraryMapper;
import com.feige.service.domain.content.mapper.HotPostUserMapper;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.impl.HotPostServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * HotPostService 覆盖补齐：下架过滤、异常跳过、addHotPost 全参数校验、
 * getHotPostLibraryDetail 明细映射、setHotPostActive 上下架
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class HotPostServiceCoverageTest extends MybatisPlusTestBase {

    @Mock private HotPostLibraryMapper hotPostLibraryMapper;
    @Mock private HotPostUserMapper hotPostUserMapper;
    @Mock private ContentService contentService;

    private HotPostServiceImpl hotPostService;

    @BeforeEach
    void setUp() {
        hotPostService = new HotPostServiceImpl(hotPostLibraryMapper, hotPostUserMapper, contentService);
    }

    private HotPostLibrary lib(String contentId) {
        HotPostLibrary l = new HotPostLibrary();
        l.setId("id-" + contentId);
        l.setContentId(contentId);
        l.setSchoolId(1);
        l.setWeight(3);
        return l;
    }

    private Content content(String contentId, int state) {
        Content c = new Content();
        c.setContentId(contentId);
        c.setContentState(state);
        c.setTitle("标题-" + contentId);
        c.setUserId("u1");
        c.setUpNum(10);
        return c;
    }

    // ==================== getHotPost 过滤逻辑 ====================

    @Test
    @DisplayName("getHotPost 应过滤已删除/下架帖子(状态非0跳过)")
    void getHotPost_filtersNonActiveContent() {
        HotPostLibrary l1 = lib("c1");
        HotPostLibrary l2 = lib("c2");
        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(l1, l2));
        when(contentService.getById("c1")).thenReturn(content("c1", 3)); // 已下架
        when(contentService.getById("c2")).thenReturn(content("c2", 0));
        when(hotPostUserMapper.selectList(any())).thenReturn(List.of());

        Content result = hotPostService.getHotPost(1, "user001");
        assertNotNull(result);
        assertEquals("c2", result.getContentId());
    }

    @Test
    @DisplayName("getHotPost 帖子查询为null(已删除)时应跳过该条目")
    void getHotPost_contentFetchExceptionSkipped() {
        HotPostLibrary l1 = lib("c1");
        HotPostLibrary l2 = lib("c2");
        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(l1, l2));
        // BUG-15 修复后走 getById，已删除帖子返回 null 而非抛异常
        when(contentService.getById("c1")).thenReturn(null);
        when(contentService.getById("c2")).thenReturn(content("c2", 0));
        when(hotPostUserMapper.selectList(any())).thenReturn(List.of());

        Content result = hotPostService.getHotPost(1, "user001");
        assertEquals("c2", result.getContentId());
    }

    @Test
    @DisplayName("getHotPost 过滤后无可用帖子返回 null")
    void getHotPost_allFilteredOutReturnsNull() {
        HotPostLibrary l1 = lib("c1");
        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(l1));
        when(contentService.getById("c1")).thenReturn(content("c1", 1)); // 折叠状态

        assertNull(hotPostService.getHotPost(1, "user001"));
    }

    // ==================== addHotPost 参数校验 ====================

    @Test
    @DisplayName("addHotPost 空 contentId 应拒绝")
    void addHotPost_blankContentIdRejected() {
        assertThrows(BusinessException.class, () -> hotPostService.addHotPost("  ", 1, 10));
        assertThrows(BusinessException.class, () -> hotPostService.addHotPost(null, 1, 10));
    }

    @Test
    @DisplayName("addHotPost 非正 schoolId 应拒绝")
    void addHotPost_invalidSchoolIdRejected() {
        assertThrows(BusinessException.class, () -> hotPostService.addHotPost("c1", 0, 10));
        assertThrows(BusinessException.class, () -> hotPostService.addHotPost("c1", -1, 10));
    }

    @Test
    @DisplayName("addHotPost 权重越界应拒绝")
    void addHotPost_weightOutOfRangeRejected() {
        assertThrows(BusinessException.class, () -> hotPostService.addHotPost("c1", 1, 1001));
        assertThrows(BusinessException.class, () -> hotPostService.addHotPost("c1", 1, -1));
    }

    @Test
    @DisplayName("addHotPost 帖子查询异常直接向上传播（不再包装，全局异常处理器兜底）")
    void addHotPost_contentFetchThrowsNotFound() {
        // BUG-15: 改用无副作用的 getById 后不再吞掉/包装查询异常，原样向上抛出
        when(contentService.getById("c1")).thenThrow(new RuntimeException("gone"));
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> hotPostService.addHotPost("c1", 1, 10));
        assertEquals("gone", ex.getMessage());
    }

    @Test
    @DisplayName("addHotPost 帖子为 null 视为不存在")
    void addHotPost_contentNullNotFound() {
        when(contentService.getById("c1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> hotPostService.addHotPost("c1", 1, 10));
    }

    @Test
    @DisplayName("addHotPost 帖子已删除状态应拒绝")
    void addHotPost_deletedContentRejected() {
        when(contentService.getById("c1")).thenReturn(content("c1", 3));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> hotPostService.addHotPost("c1", 1, 10));
        assertTrue(ex.getMessage().contains("已删除"));
    }

    @Test
    @DisplayName("addHotPost 正常入库应写入权重与激活状态")
    void addHotPost_successPersistsWeight() {
        when(contentService.getById("c1")).thenReturn(content("c1", 0));
        when(hotPostLibraryMapper.selectCount(any())).thenReturn(0L);

        assertDoesNotThrow(() -> hotPostService.addHotPost("c1", 1, 42));
        verify(hotPostLibraryMapper).insert(argThat((HotPostLibrary e) ->
                "c1".equals(e.getContentId()) && e.getWeight() == 42 && e.getIsActive() == 1));
    }

    // ==================== getHotPostLibraryDetail ====================

    @Test
    @DisplayName("getHotPostLibraryDetail 空库返回空列表")
    void detail_emptyLibraryReturnsEmpty() {
        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of());
        assertTrue(hotPostService.getHotPostLibraryDetail(1).isEmpty());
    }

    @Test
    @DisplayName("getHotPostLibraryDetail 应映射帖子标题等信息")
    void detail_mapsContentInfo() {
        HotPostLibrary l1 = lib("c1");
        l1.setWeight(9);
        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(l1));
        when(contentService.listByIds(List.of("c1"))).thenReturn(List.of(content("c1", 0)));

        List<Map<String, Object>> rows = hotPostService.getHotPostLibraryDetail(1);
        assertEquals(1, rows.size());
        assertEquals("c1", rows.get(0).get("contentId"));
        assertEquals(9, rows.get(0).get("weight"));
        assertEquals("标题-c1", rows.get(0).get("title"));
    }

    @Test
    @DisplayName("getHotPostLibraryDetail 帖子缺失时行仍返回基础字段")
    void detail_missingContentKeepsRow() {
        HotPostLibrary l1 = lib("c1");
        when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(l1));
        when(contentService.listByIds(anyList())).thenReturn(List.of());

        List<Map<String, Object>> rows = hotPostService.getHotPostLibraryDetail(1);
        assertEquals(1, rows.size());
        assertEquals("c1", rows.get(0).get("contentId"));
        assertNull(rows.get(0).get("title"));
    }

    // ==================== setHotPostActive ====================

    @Test
    @DisplayName("setHotPostActive 记录不存在应抛异常")
    void setActive_notFoundThrows() {
        when(hotPostLibraryMapper.selectById("no-such")).thenReturn(null);
        assertThrows(BusinessException.class, () -> hotPostService.setHotPostActive("no-such", true));
    }

    @Test
    @DisplayName("setHotPostActive 下架应更新激活状态为0")
    void setActive_takeDownUpdatesState() {
        HotPostLibrary l = lib("c1");
        l.setIsActive(1);
        when(hotPostLibraryMapper.selectById("id-c1")).thenReturn(l);

        hotPostService.setHotPostActive("id-c1", false);
        verify(hotPostLibraryMapper).updateById(argThat((HotPostLibrary e) -> e.getIsActive() == 0));
    }

    @Test
    @DisplayName("setHotPostActive 上架应更新激活状态为1")
    void setActive_putUpUpdatesState() {
        HotPostLibrary l = lib("c1");
        l.setIsActive(0);
        when(hotPostLibraryMapper.selectById("id-c1")).thenReturn(l);

        hotPostService.setHotPostActive("id-c1", true);
        verify(hotPostLibraryMapper).updateById(argThat((HotPostLibrary e) -> e.getIsActive() == 1));
    }
}
