package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.service.PlateService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.lang.reflect.Method;
import org.springframework.web.bind.annotation.RequestBody;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("板块控制器测试")
class PlateControllerTest {

    @Mock private PlateService plateService;
    @InjectMocks private PlateController controller;
    private SecurityContext originalContext;

    @BeforeEach void saveContext() { originalContext = SecurityContextHolder.getContext(); }
    @AfterEach void restoreContext() { SecurityContextHolder.setContext(originalContext); }

    private void setAdminContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(ctx);
    }

    private void setUserContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                "user", null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        SecurityContextHolder.setContext(ctx);
    }

    private void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void setNullAuthoritiesContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        Authentication auth = mock(Authentication.class);
        when(auth.getAuthorities()).thenReturn(null);
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
    }

    @Test
    @DisplayName("创建板块必须从 JSON request body 绑定")
    void createPlate_requiresRequestBodyBinding() throws Exception {
        Method method = PlateController.class.getDeclaredMethod("createPlate", Plate.class, HttpServletRequest.class);
        assertTrue(java.util.Arrays.stream(method.getParameterAnnotations()[0])
                        .anyMatch(annotation -> annotation.annotationType() == RequestBody.class));
    }

    @Test
    @DisplayName("创建板块-普通用户应进入待审核")
    void testCreatePlate_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        Plate plate = new Plate();
        plate.setPlateId("plate001");
        when(plateService.createPlate(any(Plate.class))).thenReturn(plate);
        // P2: 测试上下文无 ROLE_ADMIN → 走普通用户待审核分支
        setNullAuthoritiesContext();
        CommonResult<Plate> result = controller.createPlate(new Plate(), request);
        assertEquals(200, result.getCode());
        assertEquals("板块创建成功，审核通过后上线", result.getMessage());
        // P2: 普通用户创建强制待审核(2)，客户端不可伪造
        org.mockito.ArgumentCaptor<Plate> captor = org.mockito.ArgumentCaptor.forClass(Plate.class);
        org.mockito.Mockito.verify(plateService).createPlate(captor.capture());
        assertEquals(2, captor.getValue().getPlateState());
        clearContext();
    }

    @Test
    @DisplayName("创建板块-管理员直接上线")
    void testCreatePlate_adminGoesLive() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("admin001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        Plate plate = new Plate();
        plate.setPlateId("plate002");
        when(plateService.createPlate(any(Plate.class))).thenReturn(plate);
        // P2: 管理员上下文 → 直接上线(0)
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        Authentication auth = mock(Authentication.class);
        org.mockito.Mockito.doReturn(java.util.Collections.singletonList(
                (org.springframework.security.core.GrantedAuthority) () -> "ROLE_ADMIN"))
                .when(auth).getAuthorities();
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
        CommonResult<Plate> result = controller.createPlate(new Plate(), request);
        assertEquals(200, result.getCode());
        assertEquals("板块创建成功", result.getMessage());
        org.mockito.ArgumentCaptor<Plate> captor = org.mockito.ArgumentCaptor.forClass(Plate.class);
        org.mockito.Mockito.verify(plateService).createPlate(captor.capture());
        assertEquals(0, captor.getValue().getPlateState());
        clearContext();
    }

    @Test
    @DisplayName("创建板块-schoolId为null应跳过赋值")
    void testCreatePlate_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(plateService.createPlate(any(Plate.class))).thenReturn(new Plate());
        CommonResult<Plate> result = controller.createPlate(new Plate(), request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取板块列表-正常应返回数据")
    void testGetPlateList_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(plateService.getPlateList(1, 0)).thenReturn(List.of(new Plate()));
        CommonResult<List<Plate>> result = controller.getPlateList(1, 0, request);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
    }

    @Test
    @DisplayName("获取板块列表-跨校应抛出FORBIDDEN")
    void testGetPlateList_crossSchool() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.getPlateList(1, 0, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("获取板块详情-正常应返回数据")
    void testGetPlateInfo_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Plate plate = new Plate();
        plate.setSchoolId(1);
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        CommonResult<Plate> result = controller.getPlateInfo("plate001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("鑾峰彇鎴戠殑鏉垮潡-浠庡綋鍓嶇敤鎴峰睘鎬ц姹傛湇鍔?")
    void testGetMyPlates_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(plateService.getMyPlates("user001")).thenReturn(List.of(new Plate().setPlateId("p1")));

        CommonResult<List<Plate>> result = controller.getMyPlates(request);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
        verify(plateService).getMyPlates("user001");
    }

    @Test
    @DisplayName("鑾峰彇鎴戠殑鏉垮潡-鏈櫥褰曟椂鎷掔粷")
    void testGetMyPlates_requiresLogin() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class, () -> controller.getMyPlates(request));

        assertEquals(ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
        verifyNoInteractions(plateService);
    }

    @Test
    @DisplayName("获取板块详情-跨校应抛出FORBIDDEN")
    void testGetPlateInfo_crossSchool() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        Plate plate = new Plate();
        plate.setSchoolId(1);
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        assertThrows(BusinessException.class,
                () -> controller.getPlateInfo("plate001", request));
    }

    @Test
    @DisplayName("关注板块-正常应返回true")
    void testToggleJoin_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(plateService.toggleJoin("plate001", "user001")).thenReturn(true);
        CommonResult<Boolean> result = controller.toggleJoin("plate001", request);
        assertTrue(result.getData());
    }

    @Test
    @DisplayName("取消关注板块-应返回false")
    void testToggleJoin_unjoin() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(plateService.toggleJoin("plate001", "user001")).thenReturn(false);
        CommonResult<Boolean> result = controller.toggleJoin("plate001", request);
        assertFalse(result.getData());
    }

    @Test
    @DisplayName("分页查询板块-管理员应成功")
    void testPagePlates_admin_success() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        Page<Plate> page = new Page<>(1, 10);
        page.setRecords(List.of(new Plate()));
        page.setTotal(1);
        when(plateService.pagePlates(1, 10, null, null)).thenReturn(page);
        CommonResult<PageResult<Plate>> result = controller.pagePlates(1, 10, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("更新板块-管理员应成功")
    void testUpdatePlate_admin_success() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(plateService.updateById(any(Plate.class))).thenReturn(true);
        CommonResult<Plate> result = controller.updatePlate("plate001", new Plate(), request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("删除板块-管理员应成功")
    void testDeletePlate_admin_success() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        Plate plate = new Plate();
        plate.setSchoolId(1);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        when(plateService.removeById("plate001")).thenReturn(true);
        CommonResult<Void> result = controller.deletePlate("plate001", request);
        assertEquals(200, result.getCode());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("获取板块列表-jwtSchoolId为null应放行")
    void testGetPlateList_jwtSchoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(plateService.getPlateList(1, 0)).thenReturn(List.of(new Plate()));
        CommonResult<List<Plate>> result = controller.getPlateList(1, 0, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取板块详情-板块不存在应返回null")
    void testGetPlateInfo_plateNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(plateService.getPlateInfo("plate999")).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.getPlateInfo("plate999", request));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("获取板块详情-板块schoolId为null应放行")
    void testGetPlateInfo_plateSchoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        Plate plate = new Plate();
        plate.setSchoolId(null);
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        CommonResult<Plate> result = controller.getPlateInfo("plate001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取板块详情-jwtSchoolId为null应放行")
    void testGetPlateInfo_jwtSchoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Plate plate = new Plate();
        plate.setSchoolId(1);
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        CommonResult<Plate> result = controller.getPlateInfo("plate001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("分页查询板块-非管理员应抛出FORBIDDEN")
    void testPagePlates_notAdmin() {
        setUserContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.pagePlates(1, 10, null, null, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("分页查询板块-无认证信息应抛出FORBIDDEN")
    void testPagePlates_noAuth() {
        clearContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.pagePlates(1, 10, null, null, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("分页查询板块-auth.getAuthorities为null应抛出FORBIDDEN")
    void testPagePlates_nullAuthorities() {
        setNullAuthoritiesContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.pagePlates(1, 10, null, null, request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("更新板块-非管理员应抛出FORBIDDEN")
    void testUpdatePlate_notAdmin() {
        setUserContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.updatePlate("plate001", new Plate(), request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("更新板块-管理员schoolId为null应跳过赋值")
    void testUpdatePlate_schoolIdNull() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(plateService.updateById(any(Plate.class))).thenReturn(true);
        CommonResult<Plate> result = controller.updatePlate("plate001", new Plate(), request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("删除板块-非管理员应抛出FORBIDDEN")
    void testDeletePlate_notAdmin() {
        setUserContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.deletePlate("plate001", request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("删除板块-板块不存在应直接删除")
    void testDeletePlate_plateNull() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(plateService.getPlateInfo("plate999")).thenReturn(null);
        when(plateService.removeById("plate999")).thenReturn(true);
        CommonResult<Void> result = controller.deletePlate("plate999", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("删除板块-板块schoolId为null应直接删除")
    void testDeletePlate_plateSchoolIdNull() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        Plate plate = new Plate();
        plate.setSchoolId(null);
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        when(plateService.removeById("plate001")).thenReturn(true);
        CommonResult<Void> result = controller.deletePlate("plate001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("删除板块-jwtSchoolId为null应放行删除")
    void testDeletePlate_jwtSchoolIdNull() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Plate plate = new Plate();
        plate.setSchoolId(1);
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        when(plateService.removeById("plate001")).thenReturn(true);
        CommonResult<Void> result = controller.deletePlate("plate001", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("删除板块-跨校删除应抛出FORBIDDEN")
    void testDeletePlate_crossSchool() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        Plate plate = new Plate();
        plate.setSchoolId(1);
        when(plateService.getPlateInfo("plate001")).thenReturn(plate);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.deletePlate("plate001", request));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("无权删除"));
    }
}
