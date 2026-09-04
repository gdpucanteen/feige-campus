package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.operation.service.OperationManagementService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AdminAdvertisementController 单元测试
 * 覆盖: 广告列表/新增/更新/删除
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-广告管理控制器测试")
class AdminAdvertisementControllerTest {

    @Mock
    private OperationManagementService operationManagementService;

    @InjectMocks
    private AdminAdvertisementController controller;

    // ==================== list ====================

    @Test
    @DisplayName("广告列表-正常分页查询应返回数据")
    void testList_success() {
        Page<Advertisement> page = new Page<>(1, 10);
        page.setRecords(List.of(new Advertisement()));
        page.setTotal(1);
        when(operationManagementService.adminPageAdv(eq(1), eq(10), isNull(), isNull())).thenReturn(page);

        CommonResult<PageResult<Advertisement>> result = controller.list(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("广告列表-带schoolId和state查询")
    void testList_withSchoolIdAndState() {
        Page<Advertisement> page = new Page<>(1, 10);
        page.setRecords(List.of(new Advertisement(), new Advertisement()));
        page.setTotal(2);
        when(operationManagementService.adminPageAdv(eq(1), eq(10), eq(1), eq(1))).thenReturn(page);

        CommonResult<PageResult<Advertisement>> result = controller.list(1, 10, 1, 1);

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("广告列表-空结果集")
    void testList_emptyResult() {
        Page<Advertisement> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(operationManagementService.adminPageAdv(anyInt(), anyInt(), any(), any())).thenReturn(page);

        CommonResult<PageResult<Advertisement>> result = controller.list(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    @Test
    @DisplayName("广告列表-第2页查询应返回正确分页数据")
    void testList_secondPage() {
        Page<Advertisement> page = new Page<>(2, 10);
        page.setRecords(List.of(new Advertisement()));
        page.setTotal(11);
        when(operationManagementService.adminPageAdv(eq(2), eq(10), isNull(), isNull())).thenReturn(page);

        CommonResult<PageResult<Advertisement>> result = controller.list(2, 10, null, null);

        assertEquals(200, result.getCode());
        assertEquals(11, result.getData().getTotal());
        assertEquals(1, result.getData().getList().size());
    }

    // ==================== create ====================

    @Test
    @DisplayName("新增广告-正常创建应返回数据")
    void testCreate_success() {
        AdminAdvertisementController.AdvDTO adv = new AdminAdvertisementController.AdvDTO();
        adv.setTitle("测试广告");
        Advertisement saved = new Advertisement();
        saved.setId("adv001");
        saved.setTitle("测试广告");
        when(operationManagementService.adminCreateAdv(any(Advertisement.class))).thenReturn(saved);

        CommonResult<Advertisement> result = controller.create(adv);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals("adv001", result.getData().getId());
        assertEquals("创建成功", result.getMessage());
    }

    @Test
    @DisplayName("新增广告-验证Service调用参数")
    void testCreate_verifyServiceCall() {
        AdminAdvertisementController.AdvDTO adv = new AdminAdvertisementController.AdvDTO();
        adv.setTitle("新广告");
        Advertisement saved = new Advertisement();
        saved.setId("adv002");
        saved.setTitle("新广告");
        when(operationManagementService.adminCreateAdv(any(Advertisement.class))).thenReturn(saved);

        CommonResult<Advertisement> result = controller.create(adv);

        assertEquals(200, result.getCode());
        verify(operationManagementService, times(1)).adminCreateAdv(any(Advertisement.class));
    }

    // ==================== update ====================

    @Test
    @DisplayName("更新广告-正常更新应成功")
    void testUpdate_success() {
        AdminAdvertisementController.AdvDTO adv = new AdminAdvertisementController.AdvDTO();
        adv.setTitle("更新广告");
        doNothing().when(operationManagementService).adminUpdateAdv(eq("adv001"), any(Advertisement.class));

        CommonResult<Void> result = controller.update("adv001", adv);

        assertEquals(200, result.getCode());
        assertEquals("更新成功", result.getMessage());
        verify(operationManagementService, times(1)).adminUpdateAdv(eq("adv001"), any(Advertisement.class));
    }

    // ==================== delete ====================

    @Test
    @DisplayName("删除广告-正常删除应成功")
    void testDelete_success() {
        doNothing().when(operationManagementService).adminDeleteAdv("adv001");

        CommonResult<Void> result = controller.delete("adv001");

        assertEquals(200, result.getCode());
        assertEquals("删除成功", result.getMessage());
        verify(operationManagementService, times(1)).adminDeleteAdv("adv001");
    }
}
