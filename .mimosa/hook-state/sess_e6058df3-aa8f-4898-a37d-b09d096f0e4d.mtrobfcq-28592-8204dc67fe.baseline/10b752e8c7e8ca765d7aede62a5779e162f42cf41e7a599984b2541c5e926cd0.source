package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.service.BlockRecordService;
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
 * AdminBlockController 单元测试
 * 覆盖: 拉黑记录列表(带/不带过滤条件)/解除拉黑
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-拉黑管理控制器测试")
class AdminBlockControllerTest extends AdminTestBase {

    @Mock
    private BlockRecordService blockRecordService;

    @InjectMocks
    private AdminBlockController controller;

    // ==================== list ====================

    @Test
    @DisplayName("拉黑记录列表-无过滤条件查询")
    void testList_noFilters_success() {
        Page<BlockRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new BlockRecord()));
        page.setTotal(1);
        when(blockRecordService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<PageResult<BlockRecord>> result = controller.list(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("拉黑记录列表-按userId过滤查询")
    void testList_filterByUserId_success() {
        Page<BlockRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new BlockRecord()));
        page.setTotal(1);
        when(blockRecordService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<PageResult<BlockRecord>> result = controller.list(1, 10, "user001", null);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("拉黑记录列表-按targetId过滤查询")
    void testList_filterByTargetId_success() {
        Page<BlockRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new BlockRecord(), new BlockRecord()));
        page.setTotal(2);
        when(blockRecordService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<PageResult<BlockRecord>> result = controller.list(1, 10, null, "target001");

        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("拉黑记录列表-同时按userId和targetId过滤查询")
    void testList_filterByUserIdAndTargetId_success() {
        Page<BlockRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new BlockRecord()));
        page.setTotal(1);
        when(blockRecordService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<PageResult<BlockRecord>> result = controller.list(1, 10, "user001", "target001");

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
    }

    @Test
    @DisplayName("拉黑记录列表-空userId和空targetId(空字符串)不添加过滤")
    void testList_emptyStringFilters_success() {
        Page<BlockRecord> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(blockRecordService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<PageResult<BlockRecord>> result = controller.list(1, 10, "", "");

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    @Test
    @DisplayName("拉黑记录列表-空结果集")
    void testList_emptyResult() {
        Page<BlockRecord> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(blockRecordService.page(any(Page.class), any())).thenReturn(page);

        CommonResult<PageResult<BlockRecord>> result = controller.list(1, 10, null, null);

        assertEquals(200, result.getCode());
        assertEquals(0, result.getData().getTotal());
    }

    // ==================== delete ====================

    @Test
    @DisplayName("解除拉黑-正常删除应成功")
    void testDelete_success() {
        when(blockRecordService.removeById(eq("record001"))).thenReturn(true);

        CommonResult<Void> result = controller.delete("record001");

        assertEquals(200, result.getCode());
        assertEquals("已解除拉黑", result.getMessage());
        verify(blockRecordService, times(1)).removeById("record001");
    }

    @Test
    @DisplayName("解除拉黑-验证不同recordId正确传递")
    void testDelete_differentRecordId() {
        when(blockRecordService.removeById(eq("record002"))).thenReturn(true);

        CommonResult<Void> result = controller.delete("record002");

        assertEquals(200, result.getCode());
        assertEquals("已解除拉黑", result.getMessage());
        verify(blockRecordService).removeById("record002");
    }
}
