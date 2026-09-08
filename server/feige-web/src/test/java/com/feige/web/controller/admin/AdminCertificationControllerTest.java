package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.user.entity.UserSchool;
import com.feige.service.domain.user.service.UserSchoolService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AdminCertificationController 单元测试
 * 覆盖: 认证申请列表(分页) + 详情(含不存在) + 审核通过 + 审核驳回(含默认原因)
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("管理后台-认证审核控制器测试")
class AdminCertificationControllerTest {

    @Mock
    private UserSchoolService userSchoolService;

    @InjectMocks
    private AdminCertificationController controller;

    // ==================== list ====================

    @Test
    @DisplayName("认证列表-正常分页查询应返回数据")
    void testList_success() {
        Page<UserSchool> page = new Page<>(1, 10);
        page.setRecords(List.of(new UserSchool()));
        page.setTotal(1);
        when(userSchoolService.pageVerificationsForAdmin(1, 10, null, null)).thenReturn(page);

        CommonResult<PageResult<com.feige.web.vo.AdminCertificationVO>> result = controller.list(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("认证列表-带schoolId筛选")
    void testList_withSchoolId() {
        Page<UserSchool> page = new Page<>(1, 10);
        page.setRecords(List.of(new UserSchool(), new UserSchool()));
        page.setTotal(2);
        when(userSchoolService.pageVerificationsForAdmin(1, 10, 1, null)).thenReturn(page);

        CommonResult<PageResult<com.feige.web.vo.AdminCertificationVO>> result = controller.list(1, 10, 1, null);

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("认证列表-带state筛选")
    void testList_withState() {
        Page<UserSchool> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(userSchoolService.pageVerificationsForAdmin(1, 10, null, 0)).thenReturn(page);

        CommonResult<PageResult<com.feige.web.vo.AdminCertificationVO>> result = controller.list(1, 10, null, 0);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    @Test
    @DisplayName("认证列表-同时带schoolId和state筛选")
    void testList_withSchoolIdAndState() {
        Page<UserSchool> page = new Page<>(1, 10);
        page.setRecords(List.of(new UserSchool()));
        page.setTotal(1);
        when(userSchoolService.pageVerificationsForAdmin(1, 10, 2, 1)).thenReturn(page);

        CommonResult<PageResult<com.feige.web.vo.AdminCertificationVO>> result = controller.list(1, 10, 2, 1);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    // ==================== detail ====================

    @Test
    @DisplayName("认证详情-正常应返回记录(含管理端可见的idCardUrl)")
    void testDetail_success() {
        UserSchool record = new UserSchool();
        record.setId("cert001");
        record.setUserId("user001");
        record.setState(0);
        record.setIdCardUrl("https://oss.example.com/idcard.jpg");
        when(userSchoolService.getVerificationDetailForAdmin("cert001")).thenReturn(record);

        CommonResult<com.feige.web.vo.AdminCertificationVO> result = controller.detail("cert001");

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals("cert001", result.getData().getId());
        assertEquals("user001", result.getData().getUserId());
        // 收尾修复: 管理端VO必须携带证件照URL
        assertEquals("https://oss.example.com/idcard.jpg", result.getData().getIdCardUrl());
    }

    @Test
    @DisplayName("认证详情-不存在应抛出NOT_FOUND异常")
    void testDetail_notFound() {
        when(userSchoolService.getVerificationDetailForAdmin("nonexistent")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.detail("nonexistent"));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("认证记录不存在"));
    }

    // ==================== approve ====================

    @Test
    @DisplayName("审核通过-正常应成功")
    void testApprove_success() {
        doNothing().when(userSchoolService).reviewVerification("cert001", true, null);

        CommonResult<Void> result = controller.approve("cert001");

        assertEquals(200, result.getCode());
        assertEquals("审核已通过", result.getMessage());
        verify(userSchoolService).reviewVerification("cert001", true, null);
    }

    @Test
    @DisplayName("审核通过-不同ID应正确路由")
    void testApprove_differentId() {
        doNothing().when(userSchoolService).reviewVerification("cert002", true, null);

        CommonResult<Void> result = controller.approve("cert002");

        assertEquals(200, result.getCode());
        verify(userSchoolService).reviewVerification("cert002", true, null);
    }

    // ==================== reject ====================

    @Test
    @DisplayName("审核驳回-带原因应成功")
    void testReject_withReason() {
        doNothing().when(userSchoolService).reviewVerification("cert001", false, "材料不齐全");

        CommonResult<Void> result = controller.reject("cert001", "材料不齐全");

        assertEquals(200, result.getCode());
        assertEquals("审核已驳回", result.getMessage());
        verify(userSchoolService).reviewVerification("cert001", false, "材料不齐全");
    }

    @Test
    @DisplayName("审核驳回-不带原因应使用默认原因")
    void testReject_withoutReason() {
        doNothing().when(userSchoolService).reviewVerification("cert001", false, "不符合认证条件");

        CommonResult<Void> result = controller.reject("cert001", null);

        assertEquals(200, result.getCode());
        verify(userSchoolService).reviewVerification("cert001", false, "不符合认证条件");
    }

    @Test
    @DisplayName("审核驳回-空白原因应使用默认原因")
    void testReject_blankReason() {
        doNothing().when(userSchoolService).reviewVerification("cert001", false, "不符合认证条件");

        CommonResult<Void> result = controller.reject("cert001", "   ");

        assertEquals(200, result.getCode());
        verify(userSchoolService).reviewVerification("cert001", false, "不符合认证条件");
    }
}
