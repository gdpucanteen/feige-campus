package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.service.PlateService;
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
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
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

    @Test
    @DisplayName("创建板块-正常应成功")
    void testCreatePlate_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        Plate plate = new Plate();
        plate.setPlateId("plate001");
        when(plateService.createPlate(any(Plate.class))).thenReturn(plate);
        CommonResult<Plate> result = controller.createPlate(new Plate(), request);
        assertEquals(200, result.getCode());
        assertEquals("板块创建成功", result.getMessage());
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
}
