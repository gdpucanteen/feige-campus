package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.operation.service.OperationManagementService;
import com.feige.web.controller.admin.AdminAdvertisementController.AdvDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AdminAdvertisementController：广告列表/创建/更新/删除 全分支
 */
class AdminAdvertisementControllerCoverage2Test {

    @Mock private OperationManagementService operationManagementService;

    private AdminAdvertisementController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new AdminAdvertisementController(operationManagementService);
    }

    private AdvDTO dto(Integer advOrder, Integer isShow, Integer advState) {
        AdvDTO dto = new AdvDTO();
        dto.setKind(1);
        dto.setShowPosition("home");
        dto.setImageUrls("http://img");
        dto.setTitle("t");
        dto.setContent("c");
        dto.setSchoolId(1);
        dto.setAdvOrder(advOrder);
        dto.setIsShow(isShow);
        dto.setAdvState(advState);
        return dto;
    }

    @Test
    void list() {
        Page<Advertisement> p = new Page<>(1, 10, 1);
        p.setRecords(java.util.List.of(new Advertisement()));
        when(operationManagementService.adminPageAdv(1, 10, 1, 0)).thenReturn(p);
        PageResult<Advertisement> r = controller.list(1, 10, 1, 0).getData();
        assertEquals(1, r.getTotal());
        assertEquals(1, r.getList().size());
    }

    @Test
    void create_withDefaults() {
        Advertisement created = new Advertisement();
        when(operationManagementService.adminCreateAdv(any())).thenReturn(created);
        AdvDTO withNulls = dto(null, null, null);
        assertSame(created, controller.create(withNulls).getData());
        AdvDTO withVals = dto(2, 0, 3);
        controller.create(withVals);
        verify(operationManagementService, times(2)).adminCreateAdv(any());
    }

    @Test
    void create_mapsFrontendAliasFields() {
        // 收尾18修复: 前端契约字段 imageUrl/linkUrl/sort/state 应正确映射到实体
        Advertisement created = new Advertisement();
        when(operationManagementService.adminCreateAdv(any())).thenReturn(created);
        AdvDTO alias = new AdvDTO();
        alias.setTitle("t");
        alias.setImageUrl("http://single");
        alias.setLinkUrl("https://link");
        alias.setSort(5);
        alias.setState(0);
        controller.create(alias);
        org.mockito.ArgumentCaptor<Advertisement> captor =
                org.mockito.ArgumentCaptor.forClass(Advertisement.class);
        verify(operationManagementService).adminCreateAdv(captor.capture());
        Advertisement adv = captor.getValue();
        assertEquals("http://single", adv.getImageUrls());
        assertEquals(5, adv.getAdvOrder().intValue());
        assertEquals(0, adv.getAdvState().intValue());
    }

    @Test
    void update_delete() {
        AdvDTO dto = dto(null, null, null);
        controller.update("a1", dto);
        verify(operationManagementService).adminUpdateAdv(eq("a1"), any());
        controller.update("a2", dto(1, 1, 1));
        controller.delete("a1");
        verify(operationManagementService).adminDeleteAdv("a1");
    }
}
