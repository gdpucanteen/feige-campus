package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.operation.entity.Announcement;
import com.feige.service.domain.operation.service.impl.AnnouncementServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AnnouncementServiceImpl 剩余缺口覆盖
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AnnouncementServiceCoverage2Test extends MybatisPlusTestBase {
    @Mock private BaseMapper<Announcement> mapper;

    private AnnouncementServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new AnnouncementServiceImpl());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    private Announcement ann(String id) {
        return new Announcement() {{
            setId(id);
            setTitle("t");
            setContent("c");
            setType(1);
            setSchoolId(1);
            setState(0);
            setSortWeight(2);
            setImageUrl("img");
            setCreateBy("u1");
        }};
    }

    @Test
    void pageAnnouncements_branches() {
        doReturn(new Page<Announcement>(1, 10)).when(service).page(any(Page.class), any(Wrapper.class));
        service.pageAnnouncements(1, 10, null, null, null);
        service.pageAnnouncements(1, 10, 1, 0, 0);
        service.pageAnnouncements(1, 10, 2, 1, 5);
        verify(service, times(3)).page(any(Page.class), any(Wrapper.class));
    }

    @Test
    void pagePublished_branches() {
        doReturn(new Page<Announcement>(1, 10)).when(service).page(any(Page.class), any(Wrapper.class));
        service.pagePublished(1, 10, null, null);
        service.pagePublished(1, 10, 0, 1);
        service.pagePublished(1, 10, 3, null);
        verify(service, times(3)).page(any(Page.class), any(Wrapper.class));
    }

    @Test
    void createAnnouncement_fullAndEmptyTitle() {
        Announcement a = ann(null);
        a.setTitle("<script>alert(1)</script>Hello<b>World</b>");
        a.setContent("<img src=x onerror=alert(1)>Body");
        a.setSortWeight(null);
        service.createAnnouncement(a, "u9");
        verify(mapper).insert(a);
        assertEquals(Integer.valueOf(0), a.getState());
        assertEquals(Integer.valueOf(0), a.getSortWeight());
        assertEquals("u9", a.getCreateBy());
        assertNotNull(a.getCreateTime());

        Announcement b = ann(null);
        b.setTitle(null);
        b.setContent(null);
        assertThrows(BusinessException.class, () -> service.createAnnouncement(b, "u9"));
    }

    @Test
    void updateAnnouncement_branches() {
        Announcement existing = ann("a1");
        doReturn(existing).when(service).getById("a1");

        // 未找到
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.updateAnnouncement("missing", new Announcement(), 1));

        // 越权
        doReturn(existing).when(service).getById("a1");
        assertThrows(BusinessException.class,
                () -> service.updateAnnouncement("a1", new Announcement().setTitle("x"), 2));

        // 全字段
        Announcement upd = new Announcement();
        upd.setTitle("<b>new</b>");
        upd.setContent("<p>new content</p>");
        upd.setType(3);
        upd.setSchoolId(5);
        upd.setSortWeight(9);
        upd.setImageUrl("img2");
        doReturn(true).when(service).update(any(Wrapper.class));
        service.updateAnnouncement("a1", upd, 1);

        // 部分字段 + schoolId 0 不拦截
        doReturn(true).when(service).update(any(Wrapper.class));
        service.updateAnnouncement("a1", new Announcement().setTitle("only"), 0);
        verify(service, times(2)).update(any(Wrapper.class));
    }

    @Test
    void publish_branches() {
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.publish("missing", 1));

        Announcement existing = ann("a1");
        doReturn(existing).when(service).getById("a1");
        assertThrows(BusinessException.class, () -> service.publish("a1", 2));

        doReturn(false).when(service).update(any(Wrapper.class));
        assertThrows(BusinessException.class, () -> service.publish("a1", 1));

        doReturn(true).when(service).update(any(Wrapper.class));
        service.publish("a1", 1);
        service.publish("a1", null);
        verify(service, times(3)).update(any(Wrapper.class));
    }

    @Test
    void unpublish_branches() {
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.unpublish("missing", 1));

        Announcement existing = ann("a1");
        doReturn(existing).when(service).getById("a1");
        assertThrows(BusinessException.class, () -> service.unpublish("a1", 2));

        doReturn(false).when(service).update(any(Wrapper.class));
        assertThrows(BusinessException.class, () -> service.unpublish("a1", 1));

        doReturn(true).when(service).update(any(Wrapper.class));
        service.unpublish("a1", 1);
        service.unpublish("a1", 0);
        verify(service, times(3)).update(any(Wrapper.class));
    }

    @Test
    void deleteAnnouncement_branches() {
        doReturn(null).when(service).getById("missing");
        assertThrows(BusinessException.class, () -> service.deleteAnnouncement("missing", "u1", true, 1));

        Announcement existing = ann("a1");
        doReturn(existing).when(service).getById("a1");
        assertThrows(BusinessException.class, () -> service.deleteAnnouncement("a1", "u1", true, 2));

        // 非管理员且非创建者
        doReturn(existing).when(service).getById("a1");
        assertThrows(BusinessException.class, () -> service.deleteAnnouncement("a1", "other", false, 1));

        // 创建者删除
        doReturn(existing).when(service).getById("a1");
        service.deleteAnnouncement("a1", "u1", false, 1);
        verify(service).removeById("a1");

        // 管理员删除（createBy 为 null 也放行）
        Announcement noCreator = ann("a2");
        noCreator.setCreateBy(null);
        doReturn(noCreator).when(service).getById("a2");
        service.deleteAnnouncement("a2", "x", true, 1);
        verify(service, times(2)).removeById(anyString());
    }

    @Test
    void assertSchoolAccess_noRestrictionCases() {
        // R07-BUG-7修复: 全局公告(schoolId=0)对学校管理员(操作者 schoolId=5)必须拒绝，
        // 防止篡改全局公告内容或把它改挂到自己学校
        Announcement global = ann("g");
        global.setSchoolId(0);
        doReturn(global).when(service).getById("g");
        doReturn(true).when(service).update(any(Wrapper.class));
        assertThrows(BusinessException.class,
                () -> service.updateAnnouncement("g", new Announcement().setTitle("x"), 5));
        assertThrows(BusinessException.class, () -> service.publish("g", 5));
        assertThrows(BusinessException.class, () -> service.unpublish("g", 5));
        assertThrows(BusinessException.class, () -> service.deleteAnnouncement("g", "u1", true, 5));

        // 平台级管理员（操作者 schoolId 为空/0）仍可操作全局公告
        doReturn(true).when(service).update(any(Wrapper.class));
        service.updateAnnouncement("g", new Announcement().setTitle("x"), null);
        service.updateAnnouncement("g", new Announcement().setTitle("x"), 0);
        service.publish("g", null);
        service.deleteAnnouncement("g", "u1", true, 0);

        // R07-BUG-7: 学校管理员更新自己学校公告时，传入的归属变更被忽略（不抛异常，但不改归属）
        Announcement own = ann("a1"); // schoolId=1
        doReturn(own).when(service).getById("own");
        Announcement patch = new Announcement().setTitle("t").setSchoolId(9); // 试图改挂到 9
        service.updateAnnouncement("own", patch, 1);
        // update 调用计数: g(null) + g(0) + publish(g,null) + own = 4
        verify(service, times(4)).update(any(Wrapper.class));
    }
}
