package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.operation.entity.Announcement;
import com.feige.service.domain.operation.service.impl.AnnouncementServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AnnouncementServiceImpl 覆盖补齐：分页筛选分支、XSS 消毒、更新白名单字段、
 * 发布/下架 CAS、删除权限、学校越权拦截
 */
class AnnouncementServiceCoverageTest extends MybatisPlusTestBase {

    private AnnouncementServiceImpl service;

    @BeforeEach
    void setUp() {
        service = Mockito.spy(new AnnouncementServiceImpl());
    }

    private Announcement announcement(String id, int schoolId) {
        Announcement a = new Announcement();
        a.setId(id);
        a.setSchoolId(schoolId);
        a.setState(0);
        a.setTitle("标题");
        a.setCreateBy("user1");
        a.setCreateTime(LocalDateTime.now());
        return a;
    }

    @Test
    @DisplayName("pageAnnouncements 全筛选分支应正常执行")
    void pageAnnouncements_allFilters() {
        doReturn(new Page<Announcement>(1, 10)).when(service)
                .page(any(Page.class), any(Wrapper.class));
        assertNotNull(service.pageAnnouncements(1, 10, 1, 1, 3));
        assertNotNull(service.pageAnnouncements(1, 10, null, null, null));
    }

    @Test
    @DisplayName("pagePublished 学校+类型筛选应正常执行")
    void pagePublished_filters() {
        doReturn(new Page<Announcement>(1, 10)).when(service)
                .page(any(Page.class), any(Wrapper.class));
        assertNotNull(service.pagePublished(1, 10, 3, 2));
        assertNotNull(service.pagePublished(1, 10, null, null));
        assertNotNull(service.pagePublished(1, 10, 0, null));
    }

    @Test
    @DisplayName("createAnnouncement 应做 XSS 消毒并写默认字段")
    void createAnnouncement_sanitizesAndSaves() {
        Announcement a = new Announcement();
        a.setTitle("<script>alert(1)</script>标题");
        a.setContent("<b>内容</b>");
        doReturn(true).when(service).save(any(Announcement.class));

        Announcement result = service.createAnnouncement(a, "admin1");
        assertFalse(result.getTitle().contains("<script>"));
        assertEquals(0, result.getState());
        assertEquals(0, result.getSortWeight());
        assertEquals("admin1", result.getCreateBy());
        assertNull(result.getId());
        verify(service).save(any(Announcement.class));
    }

    @Test
    @DisplayName("createAnnouncement 空标题应拒绝")
    void createAnnouncement_blankTitleRejected() {
        Announcement a = new Announcement();
        a.setTitle("<script>x</script>"); // 消毒后为空
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createAnnouncement(a, "admin1"));
        assertTrue(ex.getMessage().contains("标题不能为空"));
    }

    @Test
    @DisplayName("updateAnnouncement 公告不存在应拒绝")
    void updateAnnouncement_notFound() {
        doReturn(null).when(service).getById(anyString());
        assertThrows(BusinessException.class,
                () -> service.updateAnnouncement("1", new Announcement(), null));
    }

    @Test
    @DisplayName("updateAnnouncement 应只更新白名单字段")
    void updateAnnouncement_updatesAllowedFields() {
        doReturn(announcement("1", 3)).when(service).getById("1");
        doReturn(true).when(service).update(any(Wrapper.class));

        Announcement patch = new Announcement();
        patch.setTitle("<script>新标题</script>");
        patch.setContent("新内容");
        patch.setType(2);
        patch.setSchoolId(5);
        patch.setSortWeight(9);
        patch.setImageUrl("https://img/x.png");
        patch.setState(9); // 不应生效

        assertDoesNotThrow(() -> service.updateAnnouncement("1", patch, 3));
        verify(service).update(any(Wrapper.class));
    }

    @Test
    @DisplayName("updateAnnouncement 越权操作其他学校公告应拒绝")
    void updateAnnouncement_crossSchoolForbidden() {
        doReturn(announcement("1", 3)).when(service).getById("1");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateAnnouncement("1", new Announcement(), 8));
        assertTrue(ex.getMessage().contains("无权"));
    }

    @Test
    @DisplayName("publish 成功与已发布失败分支")
    void publish_branches() {
        doReturn(announcement("1", 0)).when(service).getById("1");
        doReturn(true).when(service).update(any(Wrapper.class));
        assertDoesNotThrow(() -> service.publish("1", null));

        doReturn(false).when(service).update(any(Wrapper.class));
        assertThrows(BusinessException.class, () -> service.publish("1", null));
    }

    @Test
    @DisplayName("unpublish 成功与状态不匹配失败分支")
    void unpublish_branches() {
        doReturn(announcement("1", 0)).when(service).getById("1");
        doReturn(true).when(service).update(any(Wrapper.class));
        assertDoesNotThrow(() -> service.unpublish("1", null));

        doReturn(false).when(service).update(any(Wrapper.class));
        assertThrows(BusinessException.class, () -> service.unpublish("1", null));
    }

    @Test
    @DisplayName("deleteAnnouncement 权限校验与删除")
    void deleteAnnouncement_permissions() {
        doReturn(announcement("1", 0)).when(service).getById("1");
        doReturn(true).when(service).removeById(anyString());

        // 创建者本人可删
        assertDoesNotThrow(() -> service.deleteAnnouncement("1", "user1", false, null));
        verify(service).removeById("1");
        // 非创建者非管理员拒绝
        doReturn(announcement("2", 0)).when(service).getById("2");
        assertThrows(BusinessException.class,
                () -> service.deleteAnnouncement("2", "other", false, null));
        // 管理员可删
        doReturn(announcement("2", 0)).when(service).getById("2");
        assertDoesNotThrow(() -> service.deleteAnnouncement("2", "other", true, null));
    }

    @Test
    @DisplayName("deleteAnnouncement 公告不存在应拒绝")
    void deleteAnnouncement_notFound() {
        doReturn(null).when(service).getById("1");
        assertThrows(BusinessException.class,
                () -> service.deleteAnnouncement("1", "u", false, null));
    }
}
