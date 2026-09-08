package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.enums.ContentState;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.content.entity.Inform;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.InformService;
import com.feige.common.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.MockedStatic;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("举报控制器测试")
class InformControllerTest {

    @InjectMocks
    private InformController informController;

    @Mock
    private InformService informService;

    @Mock
    private ContentService contentService;

    @Mock
    private HttpServletRequest request;

    private InformController.InformSubmitDTO buildValidDTO() {
        InformController.InformSubmitDTO dto = new InformController.InformSubmitDTO();
        dto.setContentId("content001");
        dto.setTargetId("target001");
        dto.setTargetText("违规内容");
        dto.setInformInfo("色情低俗");
        dto.setInformUrl("http://example.com/evidence.jpg");
        dto.setIsContent(1);
        return dto;
    }

    private void setAdminContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void setUserContext() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("正常场景 - 提交举报成功")
    void testSubmit_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        try (MockedStatic<SecurityUtils> mockSecurity = mockStatic(SecurityUtils.class)) {
            mockSecurity.when(SecurityUtils::getCurrentSchoolId).thenReturn(1L);

            CommonResult<Void> result = informController.submit(buildValidDTO(), request);

            assertEquals(200, result.getCode());
            verify(informService).save(any(Inform.class));
        }
    }

    @Test
    @DisplayName("正常场景 - 提交举报时schoolId为null")
    void testSubmit_schoolIdNull() {
        when(request.getAttribute("userId")).thenReturn("user001");
        try (MockedStatic<SecurityUtils> mockSecurity = mockStatic(SecurityUtils.class)) {
            mockSecurity.when(SecurityUtils::getCurrentSchoolId).thenReturn(null);

            InformController.InformSubmitDTO dto = buildValidDTO();
            dto.setIsContent(null);

            CommonResult<Void> result = informController.submit(dto, request);

            assertEquals(200, result.getCode());
            verify(informService).save(any(Inform.class));
        }
    }

    @Test
    @DisplayName("正常场景 - 我的举报列表")
    void testList_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform>(1, 10);
        when(informService.page(any(), any())).thenReturn(page);

        CommonResult<?> result = informController.list(1, 10, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 管理后台举报列表(带state和schoolId过滤)")
    void testAdminPage_withFilters() {
        setAdminContext();
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform>(1, 10);
        when(informService.page(any(), any())).thenReturn(page);

        CommonResult<?> result = informController.adminPage(1, 10, 0, 1, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("权限校验 - 非管理员访问举报列表抛出FORBIDDEN")
    void testAdminPage_notAdmin_throwsForbidden() {
        setUserContext();
        assertThrows(BusinessException.class, () ->
                informController.adminPage(1, 10, null, null, request));
    }

    @Test
    @DisplayName("正常场景 - 管理员处理举报(举报成立，内容下架)")
    void testHandle_reportConfirmed_contentTakedown() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        Inform inform = new Inform();
        inform.setInformId("inf001");
        inform.setContentId("content001");
        inform.setIsContent(1);
        when(informService.getById("inf001")).thenReturn(inform);
        doNothing().when(informService).handleInform("inf001", 1, "admin001");
        doNothing().when(contentService).updateContentState("content001", ContentState.TAKEN_DOWN.getCode());

        CommonResult<Void> result = informController.handle("inf001", 1, "违规内容", request);

        assertEquals(200, result.getCode());
        verify(contentService).updateContentState("content001", ContentState.TAKEN_DOWN.getCode());
    }

    @Test
    @DisplayName("正常场景 - 管理员处理举报(举报不成立，内容不下架)")
    void testHandle_reportRejected_noTakedown() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        Inform inform = new Inform();
        inform.setInformId("inf001");
        inform.setContentId("content001");
        inform.setIsContent(1);
        when(informService.getById("inf001")).thenReturn(inform);
        doNothing().when(informService).handleInform("inf001", 0, "admin001");

        CommonResult<Void> result = informController.handle("inf001", 0, "无违规", request);

        assertEquals(200, result.getCode());
        verify(contentService, never()).updateContentState(any(), anyInt());
    }

    @Test
    @DisplayName("边界条件 - 处理不存在的举报记录")
    void testHandle_notFound_throwsException() {
        setAdminContext();
        when(informService.getById("inf999")).thenReturn(null);

        assertThrows(BusinessException.class, () ->
                informController.handle("inf999", 1, null, request));
    }

    @Test
    @DisplayName("正常场景 - 处理举报联动内容下架失败不影响举报处理")
    void testHandle_takedownFails_doesNotAffectReport() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        Inform inform = new Inform();
        inform.setInformId("inf001");
        inform.setContentId("content001");
        inform.setIsContent(1);
        when(informService.getById("inf001")).thenReturn(inform);
        doNothing().when(informService).handleInform("inf001", 1, "admin001");
        doThrow(new RuntimeException("内容不存在")).when(contentService).updateContentState("content001", ContentState.TAKEN_DOWN.getCode());

        CommonResult<Void> result = informController.handle("inf001", 1, null, request);

        assertEquals(200, result.getCode());
    }

    // ==================== 补充分支覆盖 ====================

    @Test
    @DisplayName("adminPage - state为null不添加过滤")
    void testAdminPage_stateNull() {
        setAdminContext();
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform>(1, 10);
        when(informService.page(any(), any())).thenReturn(page);

        CommonResult<?> result = informController.adminPage(1, 10, null, 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("adminPage - state为负数不添加过滤")
    void testAdminPage_stateNegative() {
        setAdminContext();
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform>(1, 10);
        when(informService.page(any(), any())).thenReturn(page);

        CommonResult<?> result = informController.adminPage(1, 10, -1, 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("adminPage - schoolId为null不添加过滤")
    void testAdminPage_schoolIdNull() {
        setAdminContext();
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform>(1, 10);
        when(informService.page(any(), any())).thenReturn(page);

        CommonResult<?> result = informController.adminPage(1, 10, 0, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("adminPage - schoolId为0或负数不添加过滤")
    void testAdminPage_schoolIdZeroOrNegative() {
        setAdminContext();
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform>(1, 10);
        when(informService.page(any(), any())).thenReturn(page);

        CommonResult<?> result = informController.adminPage(1, 10, 0, 0, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("handle - isContent为0不联动下架")
    void testHandle_isContentZero() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        Inform inform = new Inform();
        inform.setInformId("inf001");
        inform.setContentId("content001");
        inform.setIsContent(0); // 非内容举报
        when(informService.getById("inf001")).thenReturn(inform);
        doNothing().when(informService).handleInform("inf001", 1, "admin001");

        CommonResult<Void> result = informController.handle("inf001", 1, null, request);
        assertEquals(200, result.getCode());
        verify(contentService, never()).updateContentState(any(), anyInt());
    }

    @Test
    @DisplayName("handle - contentId为null不联动下架")
    void testHandle_contentIdNull() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        Inform inform = new Inform();
        inform.setInformId("inf001");
        inform.setContentId(null); // 无关联内容
        inform.setIsContent(1);
        when(informService.getById("inf001")).thenReturn(inform);
        doNothing().when(informService).handleInform("inf001", 1, "admin001");

        CommonResult<Void> result = informController.handle("inf001", 1, null, request);
        assertEquals(200, result.getCode());
        verify(contentService, never()).updateContentState(any(), anyInt());
    }

    @Test
    @DisplayName("handle - 非管理员抛出FORBIDDEN")
    void testHandle_notAdmin_throwsForbidden() {
        setUserContext();
        assertThrows(BusinessException.class, () ->
                informController.handle("inf001", 1, null, request));
    }

    @Test
    @DisplayName("requireAdmin - 无认证信息抛出FORBIDDEN")
    void testRequireAdmin_noAuth_throwsForbidden() {
        SecurityContextHolder.clearContext();
        assertThrows(BusinessException.class, () ->
                informController.adminPage(1, 10, null, null, request));
    }

    @Test
    @DisplayName("requireAdmin - 认证信息authority为null抛出FORBIDDEN")
    void testRequireAdmin_nullAuthorities_throwsForbidden() {
        Authentication auth = new UsernamePasswordAuthenticationToken("admin", null, null);
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertThrows(BusinessException.class, () ->
                informController.adminPage(1, 10, null, null, request));
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("handle - 联动下架contentService抛异常不影响举报处理")
    void testHandle_contentServiceError_noException() {
        setAdminContext();
        when(request.getAttribute("userId")).thenReturn("admin001");
        Inform inform = new Inform();
        inform.setIsContent(1);
        inform.setContentId("content001");
        when(informService.getById("inf001")).thenReturn(inform);
        doNothing().when(informService).handleInform("inf001", 1, "admin001");
        doThrow(new RuntimeException("DB不可用")).when(contentService).updateContentState("content001", ContentState.TAKEN_DOWN.getCode());

        CommonResult<Void> result = informController.handle("inf001", 1, null, request);
        assertEquals(200, result.getCode());
    }
}
