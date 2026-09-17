package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.service.ErrandRiderService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
@DisplayName("跑腿骑手控制器测试")
class ErrandRiderControllerTest {

    @Mock private ErrandRiderService errandRiderService;
    @InjectMocks private ErrandRiderController controller;

    private SecurityContext originalContext;

    @BeforeEach
    void saveContext() {
        originalContext = SecurityContextHolder.getContext();
    }

    @AfterEach
    void restoreContext() {
        SecurityContextHolder.setContext(originalContext);
    }

    private void setAdminContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
    }

    private void setUserContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
    }

    private void setNoAuthContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        SecurityContextHolder.setContext(ctx);
    }

    @Test
    @DisplayName("申请骑手-正常应成功")
    void testApplyRider_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1L);
        ErrandRider rider = new ErrandRider();
        rider.setId("rider001");
        when(errandRiderService.applyRider(any(ErrandRider.class), eq("user001"))).thenReturn(rider);
        ErrandRiderController.RiderApplyDTO input = new ErrandRiderController.RiderApplyDTO();
        input.setRealName("张三");
        CommonResult<ErrandRider> result = controller.applyRider(input, request);
        assertEquals(200, result.getCode());
        assertEquals("申请成功", result.getMessage());
    }

    @Test
    @DisplayName("申请骑手-schoolId为null应跳过")
    void testApplyRider_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(errandRiderService.applyRider(any(ErrandRider.class), eq("user001"))).thenReturn(new ErrandRider());
        ErrandRiderController.RiderApplyDTO input = new ErrandRiderController.RiderApplyDTO();
        input.setRealName("张三");
        CommonResult<ErrandRider> result = controller.applyRider(input, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取骑手信息-正常应返回数据")
    void testGetRiderInfo_found() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        ErrandRider rider = new ErrandRider();
        rider.setId("rider001");
        when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);
        CommonResult<ErrandRider> result = controller.getRiderInfo(request);
        assertEquals(200, result.getCode());
        assertEquals("rider001", result.getData().getId());
    }

    @Test
    @DisplayName("获取骑手信息-不存在应返回null")
    void testGetRiderInfo_notFound() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user002");
        when(errandRiderService.getRiderByUserId("user002")).thenReturn(null);
        CommonResult<ErrandRider> result = controller.getRiderInfo(request);
        assertEquals(200, result.getCode());
        assertNull(result.getData());
    }

    @Test
    @DisplayName("骑手列表-管理员应成功")
    void testPageRiders_admin_success() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        Page<ErrandRider> page = new Page<>(1, 10);
        page.setRecords(List.of(new ErrandRider()));
        page.setTotal(1);
        when(errandRiderService.pageRiders(1, 10, null, null, null)).thenReturn(page);
        CommonResult<PageResult<ErrandRider>> result = controller.pageRiders(1, 10, null, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("骑手列表-非管理员应抛出异常")
    void testPageRiders_notAdmin_forbidden() {
        setUserContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.pageRiders(1, 10, null, null, null, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("骑手列表-无认证应抛出异常")
    void testPageRiders_noAuth_forbidden() {
        setNoAuthContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.pageRiders(1, 10, null, null, null, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("审核骑手-管理员应成功")
    void testAuditRider_admin_success() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        doNothing().when(errandRiderService).auditRider("rider001", 1, "材料齐全");
        CommonResult<Void> result = controller.auditRider("rider001", 1, "材料齐全", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("审核骑手-非管理员应抛出异常")
    void testAuditRider_notAdmin_forbidden() {
        setUserContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        assertThrows(BusinessException.class,
                () -> controller.auditRider("rider001", 1, null, request));
    }

    @Test
    @DisplayName("封禁/解封骑手-管理员应成功")
    void testToggleBan_admin_success() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        doNothing().when(errandRiderService).toggleBan("rider001");
        CommonResult<Void> result = controller.toggleBan("rider001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("封禁/解封骑手-非管理员应抛出异常")
    void testToggleBan_notAdmin_forbidden() {
        setUserContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        assertThrows(BusinessException.class,
                () -> controller.toggleBan("rider001", request));
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("骑手列表-authorities为null应抛出异常")
    void testPageRiders_nullAuthorities_forbidden() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        Authentication auth = mock(Authentication.class);
        when(auth.getAuthorities()).thenReturn(null);
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
        HttpServletRequest request = mock(HttpServletRequest.class);
        assertThrows(BusinessException.class,
                () -> controller.pageRiders(1, 10, null, null, null, request));
    }

    @Test
    @DisplayName("公开收入排行会限制分页参数并仅暴露排名所需字段")
    void testRanking_clampsPageAndMapsPublicFields() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn("12");
        ErrandRider rider = new ErrandRider();
        rider.setUserId("rider-user");
        rider.setTotalIncome(new java.math.BigDecimal("128.50"));
        rider.setTotalOrders(9);
        rider.setRating(4.8D);
        Page<ErrandRider> page = new Page<>(1, 50);
        page.setRecords(List.of(rider));
        page.setTotal(51);
        when(errandRiderService.pageRiders(1, 50, 12, 1, 0)).thenReturn(page);

        CommonResult<PageResult<Map<String, Object>>> result = controller.ranking(0, 99, request);

        assertEquals(200, result.getCode());
        assertEquals(51, result.getData().getTotal());
        assertEquals(1, result.getData().getPage());
        assertEquals(50, result.getData().getPageSize());
        assertTrue(result.getData().isHasMore());
        Map<String, Object> publicRider = result.getData().getList().getFirst();
        assertEquals("rider-user", publicRider.get("userId"));
        assertEquals(new java.math.BigDecimal("128.50"), publicRider.get("totalIncome"));
        assertEquals(9, publicRider.get("totalOrders"));
        assertEquals(4.8D, publicRider.get("rating"));
        assertEquals(4, publicRider.size());
        verify(errandRiderService).pageRiders(1, 50, 12, 1, 0);
    }

    @Test
    @DisplayName("公开收入排行接受最小有效分页并在学校缺失时查询全局排行")
    void testRanking_usesProvidedPageAndEmptyResult() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn("not-a-school-id");
        Page<ErrandRider> page = new Page<>(3, 1);
        page.setRecords(List.of());
        page.setTotal(0);
        when(errandRiderService.pageRiders(3, 1, null, 1, 0)).thenReturn(page);

        CommonResult<PageResult<Map<String, Object>>> result = controller.ranking(3, 1, request);

        assertEquals(200, result.getCode());
        assertTrue(result.getData().getList().isEmpty());
        assertFalse(result.getData().isHasMore());
        verify(errandRiderService).pageRiders(3, 1, null, 1, 0);
    }
}
