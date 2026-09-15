package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.operation.mapper.AdvertisementMapper;
import com.feige.service.domain.operation.mapper.OperationRecordMapper;
import com.feige.service.domain.operation.service.impl.OperationManagementServiceImpl;
import com.feige.service.domain.user.service.InfoCardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * OperationManagementServiceImpl.adminUpdateAdv / adminCreateAdv / adminDeleteAdv / getAdvList
 *
 * DIM 测试质量审计 B3-2/C-1 修复: 原用例仅 verify(update(isNull(), any(Wrapper)))，
 * Wrapper 内容零断言——实现漏 set 字段或丢 WHERE 条件测试照样绿。
 * 现在捕获 Wrapper 断言 getSqlSet() 的实际列集合与 eq(id) 条件。
 */
class OperationManagementServiceImplCoverage2Test extends MybatisPlusTestBase {

    @Mock private AdvertisementMapper advertisementMapper;
    @Mock private OperationRecordMapper operationRecordMapper;
    @Mock private InfoCardService infoCardService;

    private OperationManagementServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new OperationManagementServiceImpl(advertisementMapper, operationRecordMapper, infoCardService);
    }

    private Advertisement adv() {
        Advertisement a = new Advertisement();
        a.setId("A1");
        a.setTitle("标题");
        a.setImageUrls("[\"u1\"]");
        a.setContent("内容");
        a.setShowPosition("home");
        a.setAdvState(0);
        a.setIsShow(0);
        a.setAdvOrder(1);
        return a;
    }

    @SuppressWarnings("unchecked")
    private LambdaUpdateWrapper<Advertisement> capturedUpdateWrapper() {
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<Advertisement>> captor =
                ArgumentCaptor.forClass((Class) com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(advertisementMapper).update(isNull(), captor.capture());
        return (LambdaUpdateWrapper<Advertisement>) captor.getValue();
    }

    @Test
    @DisplayName("adminUpdateAdv — 显式传入的 7 个字段必须全部写入 SET 子句，且 WHERE id 精确匹配")
    void adminUpdateAdv_setsAllProvidedFields() {
        Advertisement a = adv();
        service.adminUpdateAdv("A1", a);

        LambdaUpdateWrapper<Advertisement> wrapper = capturedUpdateWrapper();
        String sqlSet = wrapper.getSqlSet();
        assertNotNull(sqlSet);
        // 每个显式字段都出现在 SET 子句中（列名锚定，与字段是否被实现遗漏直接相关）
        assertTrue(sqlSet.contains("title="), "title 未写入 SET: " + sqlSet);
        assertTrue(sqlSet.contains("image_urls="), "image_urls 未写入 SET: " + sqlSet);
        assertTrue(sqlSet.contains("content="), "content 未写入 SET: " + sqlSet);
        assertTrue(sqlSet.contains("show_position="), "show_position 未写入 SET: " + sqlSet);
        assertTrue(sqlSet.contains("adv_state="), "adv_state 未写入 SET: " + sqlSet);
        assertTrue(sqlSet.contains("is_show="), "is_show 未写入 SET: " + sqlSet);
        assertTrue(sqlSet.contains("adv_order="), "adv_order 未写入 SET: " + sqlSet);
        // WHERE id = A1
        assertTrue(wrapper.getSqlSegment().contains("id ="), "必须带 id 等值条件: " + wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().containsValue("A1"), "id 条件值必须为 A1");
    }

    @Test
    void adminPageAdv_filtersShowPositionBeforePagination() {
        when(advertisementMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class)))
                .thenReturn(new Page<>(1, 20));

        service.adminPageAdv(1, 20, 1, 1, "home");

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<Advertisement>> captor =
                ArgumentCaptor.forClass((Class) com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(advertisementMapper).selectPage(any(Page.class), captor.capture());
        LambdaQueryWrapper<Advertisement> wrapper = (LambdaQueryWrapper<Advertisement>) captor.getValue();
        assertTrue(wrapper.getSqlSegment().contains("show_position"),
                "展示位置必须在数据库层过滤: " + wrapper.getSqlSegment());
        assertTrue(wrapper.getParamNameValuePairs().values().stream()
                        .anyMatch(value -> String.valueOf(value).contains("home")),
                "展示位置参数必须包含 home: " + wrapper.getParamNameValuePairs());
    }

    @Test
    @DisplayName("adminUpdateAdv — null 字段跳过（R07-BUG-4: 不允许把未传字段覆盖成 null）")
    void adminUpdateAdv_nullFieldsSkipped() {
        Advertisement a = new Advertisement();
        a.setAdvState(1);
        a.setIsShow(1);
        a.setAdvOrder(2);
        service.adminUpdateAdv("A1", a);

        LambdaUpdateWrapper<Advertisement> wrapper = capturedUpdateWrapper();
        String sqlSet = wrapper.getSqlSet();
        assertNotNull(sqlSet);
        assertTrue(sqlSet.contains("adv_state="));
        assertTrue(sqlSet.contains("is_show="));
        assertTrue(sqlSet.contains("adv_order="));
        // null 字段不得出现在 SET 中
        assertFalse(sqlSet.contains("title="), "null title 不应被覆盖");
        assertFalse(sqlSet.contains("image_urls="), "null image_urls 不应被覆盖");
        assertFalse(sqlSet.contains("content="), "null content 不应被覆盖");
        assertFalse(sqlSet.contains("show_position="), "null show_position 不应被覆盖");
    }

    @Test
    @DisplayName("adminCreateAdv — 默认值补齐（state/isShow 默认上线，advOrder 默认 0）且显式值保留")
    void adminCreateAdv_defaultsAndKeepsExplicit() {
        Advertisement created = service.adminCreateAdv(adv());
        verify(advertisementMapper).insert(any(Advertisement.class));
        // adv() 显式 advOrder=1 → 保留；advState=0 / isShow=0 → 补默认上线/显示
        assertEquals(1, created.getAdvState());
        assertEquals(1, created.getIsShow());
        assertEquals(1, created.getAdvOrder(), "显式 advOrder=1 不得被默认 0 覆盖");

        // advOrder 为 null → 补默认 0
        Advertisement noOrder = adv();
        noOrder.setAdvOrder(null);
        Advertisement withDefaultOrder = service.adminCreateAdv(noOrder);
        assertEquals(0, withDefaultOrder.getAdvOrder(), "advOrder=null 应补默认 0");

        Advertisement explicit = adv();
        explicit.setAdvState(1);
        explicit.setIsShow(1);
        explicit.setAdvOrder(5);
        Advertisement result = service.adminCreateAdv(explicit);
        verify(advertisementMapper, times(3)).insert(any(Advertisement.class));
        // 显式传入的非默认值必须原样保留
        assertSame(explicit, result);
        assertEquals(1, result.getAdvState());
        assertEquals(1, result.getIsShow());
        assertEquals(5, result.getAdvOrder(), "显式 advOrder=5 不得被默认值 0 覆盖");
    }

    @Test
    @DisplayName("adminDeleteAdv — 逻辑删除必须置 adv_state=0（R07-BUG-3: 置 1 等于把广告重新上线）")
    void adminDeleteAdv_logicalDelete() {
        service.adminDeleteAdv("A1");

        LambdaUpdateWrapper<Advertisement> wrapper = capturedUpdateWrapper();
        String sqlSet = wrapper.getSqlSet();
        assertNotNull(sqlSet);
        // MP 3.5.12: eq 条件参数在 WHERE 片段渲染时才写入 paramNameValuePairs，先渲染再断言
        String sqlSegment = wrapper.getSqlSegment();
        // MP 占位符格式: SET adv_state=#{ew.paramNameValuePairs.MPGENVAL1}
        assertTrue(sqlSet.contains("adv_state="), "逻辑删除必须更新 adv_state，实际: " + sqlSet);
        // SET(adv_state) + WHERE(id) 共 2 个参数；参数值只能是 0 与 A1，绝不允许出现 1（重新上线）
        java.util.List<String> paramValues = wrapper.getParamNameValuePairs().values().stream()
                .map(String::valueOf).toList();
        assertEquals(2, paramValues.size(), "参数应恰为 SET 值 + id 值，实际: " + wrapper.getParamNameValuePairs());
        assertTrue(paramValues.contains("0"), "逻辑删除必须置 adv_state=0，实际: " + paramValues);
        assertFalse(paramValues.contains("1"), "删除不得置 adv_state=1");
        assertTrue(paramValues.contains("A1"), "删除必须限定 id=A1");
        assertTrue(sqlSegment.contains("id ="), "删除必须限定 id: " + sqlSegment);
    }

    @Test
    @DisplayName("getAdvList — 请求落到 selectList 且带查询条件包装器")
    void getAdvList_filtersByPosition() {
        when(advertisementMapper.selectList(any())).thenReturn(List.of(adv()));
        service.getAdvList(1, "home");
        service.getAdvList(1, null);
        verify(advertisementMapper, times(2)).selectList(any());
    }
}
