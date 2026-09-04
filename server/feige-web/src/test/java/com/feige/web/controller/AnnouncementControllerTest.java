package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.operation.entity.Announcement;
import com.feige.service.domain.operation.service.AnnouncementService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("公告管理控制器测试")
class AnnouncementControllerTest {

    @InjectMocks
    private AnnouncementController announcementController;

    @Mock
    private AnnouncementService announcementService;

    @Mock
    private HttpServletRequest request;

    @Test
    @DisplayName("正常场景 - 获取已发布公告列表(公开)")
    void testListPublished_success() {
        when(request.getAttribute("schoolId")).thenReturn(null);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Announcement>(1, 10);
        when(announcementService.pagePublished(1, 10, null, null)).thenReturn(page);

        CommonResult<?> result = announcementController.listPublished(1, 10, null, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 获取已发布公告列表(schoolId从JWT获取)")
    void testListPublished_schoolIdFromJwt() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Announcement>(1, 10);
        when(announcementService.pagePublished(1, 10, 1, null)).thenReturn(page);

        CommonResult<?> result = announcementController.listPublished(1, 10, 2, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 创建公告")
    void testCreate_success() {
        when(request.getAttribute("userId")).thenReturn("admin001");
        Announcement ann = new Announcement();
        ann.setId("ann001");
        when(announcementService.createAnnouncement(any(), eq("admin001"))).thenReturn(ann);

        AnnouncementController.AnnouncementRequest req = new AnnouncementController.AnnouncementRequest();
        req.setTitle("系统升级公告");
        req.setContent("今晚23:00-24:00系统维护");

        CommonResult<Announcement> result = announcementController.create(req, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 更新公告")
    void testUpdate_success() {
        doNothing().when(announcementService).updateAnnouncement(eq("ann001"), any(), isNull());

        AnnouncementController.AnnouncementRequest req = new AnnouncementController.AnnouncementRequest();
        req.setTitle("更新公告");
        req.setContent("内容更新");

        CommonResult<Void> result = announcementController.update("ann001", req, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 发布公告")
    void testPublish_success() {
        doNothing().when(announcementService).publish("ann001", null);

        CommonResult<Void> result = announcementController.publish("ann001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 下架公告")
    void testUnpublish_success() {
        doNothing().when(announcementService).unpublish("ann001", null);

        CommonResult<Void> result = announcementController.unpublish("ann001", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 删除公告")
    void testDelete_success() {
        doNothing().when(announcementService).deleteAnnouncement(eq("ann001"), anyString(), anyBoolean(), isNull());

        HttpServletRequest mockRequest = mock(HttpServletRequest.class);
        when(mockRequest.getAttribute("userId")).thenReturn("admin001");
        CommonResult<Void> result = announcementController.delete("ann001", mockRequest);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 管理端公告列表(含草稿)")
    void testAdminList_success() {
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Announcement>(1, 10);
        when(announcementService.pageAnnouncements(1, 10, null, null, null)).thenReturn(page);

        CommonResult<?> result = announcementController.adminList(1, 10, null, null, request);

        assertEquals(200, result.getCode());
    }
}
