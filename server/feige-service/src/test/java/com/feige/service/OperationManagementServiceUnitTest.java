package com.feige.service;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.operation.entity.OperationRecord;
import com.feige.service.domain.operation.mapper.AdvertisementMapper;
import com.feige.service.domain.user.service.InfoCardService;
import com.feige.service.domain.operation.mapper.OperationRecordMapper;
import com.feige.service.domain.operation.service.OperationManagementService;
import com.feige.service.domain.operation.service.impl.OperationManagementServiceImpl;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 运营管理服务单元测试
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class OperationManagementServiceUnitTest {

    @BeforeAll
    static void initMybatisPlus() {
        // 初始化 MyBatis-Plus Lambda 缓存，防止 LambdaUpdateWrapper 报 can not find lambda cache
        org.apache.ibatis.session.Configuration configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        org.apache.ibatis.builder.MapperBuilderAssistant assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, Advertisement.class);
        TableInfoHelper.initTableInfo(assistant, OperationRecord.class);
    }

    @Mock
    private AdvertisementMapper advertisementMapper;
    @Mock
    private OperationRecordMapper operationRecordMapper;
    @Mock
    private InfoCardService infoCardService;

    @InjectMocks
    private OperationManagementServiceImpl operationManagementService;

    @BeforeEach
    void setUp() {
    }

    // ==================== getAdvList ====================

    @Test
    @DisplayName("getAdvList-获取广告列表成功")
    void getAdvList_success() {
        List<Advertisement> ads = Arrays.asList(new Advertisement(), new Advertisement());

        when(advertisementMapper.selectList(any())).thenReturn(ads);

        List<Advertisement> result = operationManagementService.getAdvList(1, "home");

        assertNotNull(result);
        assertEquals(2, result.size());
        verify(advertisementMapper).selectList(any());
    }

    @Test
    @DisplayName("getAdvList-不指定位置获取所有广告")
    void getAdvList_noPosition_returnsAll() {
        List<Advertisement> ads = Collections.singletonList(new Advertisement());

        when(advertisementMapper.selectList(any())).thenReturn(ads);

        List<Advertisement> result = operationManagementService.getAdvList(1, null);

        assertNotNull(result);
        assertEquals(1, result.size());
        verify(advertisementMapper).selectList(any());
    }

    // ==================== getOperationRecords ====================

    @Test
    @DisplayName("getOperationRecords-分页查询操作记录")
    void getOperationRecords_success() {
        Page<OperationRecord> page = new Page<>();
        page.setRecords(Collections.singletonList(new OperationRecord()));

        when(operationRecordMapper.selectPage(any(), any())).thenReturn(page);

        Page<OperationRecord> result = operationManagementService.getOperationRecords(1, 1, 10);

        assertNotNull(result);
        assertFalse(result.getRecords().isEmpty());
        verify(operationRecordMapper).selectPage(any(), any());
    }

    // ==================== getInfoCards ====================

    @Test
    @DisplayName("getInfoCards-获取信息卡片列表")
    void getInfoCards_success() {
        List<InfoCard> cards = Arrays.asList(new InfoCard(), new InfoCard());

        when(infoCardService.listBySchool(any(), any())).thenReturn(cards);

        List<InfoCard> result = operationManagementService.getInfoCards(1, 1);

        assertNotNull(result);
        assertEquals(2, result.size());
        verify(infoCardService).listBySchool(any(), any());
    }

    @Test
    @DisplayName("getInfoCards-不指定类型获取所有卡片")
    void getInfoCards_noKind_returnsAll() {
        List<InfoCard> cards = Collections.singletonList(new InfoCard());

        when(infoCardService.listBySchool(any(), any())).thenReturn(cards);

        List<InfoCard> result = operationManagementService.getInfoCards(1, null);

        assertNotNull(result);
        assertEquals(1, result.size());
        verify(infoCardService).listBySchool(any(), any());
    }

    // ==================== 补充用例 ≥10 ====================

    @Test
    @DisplayName("getAdvById-正常返回广告")
    void getAdvById_normal_returnsAdv() {
        Advertisement adv = new Advertisement();
        adv.setId("adv001");
        // R07-BUG-12: 仅上线且显示的广告对 C 端可见
        adv.setAdvState(1);
        adv.setIsShow(1);
        when(advertisementMapper.selectById("adv001")).thenReturn(adv);
        Advertisement result = operationManagementService.getAdvById("adv001");
        assertNotNull(result);
        assertEquals("adv001", result.getId());
    }

    @Test
    @DisplayName("getAdvById-已下架广告对C端不可见")
    void getAdvById_offShelf_returnsNull() {
        Advertisement adv = new Advertisement();
        adv.setId("adv002");
        adv.setAdvState(0); // 已下架
        adv.setIsShow(1);
        when(advertisementMapper.selectById("adv002")).thenReturn(adv);
        assertNull(operationManagementService.getAdvById("adv002"));
    }

    @Test
    @DisplayName("getAdvById-已隐藏(isShow=0)广告对C端不可见")
    void getAdvById_hidden_returnsNull() {
        Advertisement adv = new Advertisement();
        adv.setId("adv003");
        adv.setAdvState(1);
        adv.setIsShow(0);
        when(advertisementMapper.selectById("adv003")).thenReturn(adv);
        assertNull(operationManagementService.getAdvById("adv003"));
    }

    @Test
    @DisplayName("getAdvById-不存在返回null")
    void getAdvById_notFound_returnsNull() {
        when(advertisementMapper.selectById("nonexistent")).thenReturn(null);
        assertNull(operationManagementService.getAdvById("nonexistent"));
    }

    @Test
    @DisplayName("getAdvList-空列表")
    void getAdvList_empty_returnsEmptyList() {
        when(advertisementMapper.selectList(any())).thenReturn(Collections.emptyList());
        List<Advertisement> result = operationManagementService.getAdvList(1, "home");
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("adminCreateAdv-正常创建广告")
    void adminCreateAdv_normal_success() {
        Advertisement adv = new Advertisement();
        adv.setTitle("新广告");
        when(advertisementMapper.insert(any(Advertisement.class))).thenReturn(1);
        Advertisement result = operationManagementService.adminCreateAdv(adv);
        assertNotNull(result);
        assertEquals(1, result.getAdvState());
        assertEquals(1, result.getIsShow());
    }

    @Test
    @DisplayName("adminPageAdv-分页查询广告")
    void adminPageAdv_normal_success() {
        Page<Advertisement> page = new Page<>();
        page.setRecords(Collections.singletonList(new Advertisement()));
        when(advertisementMapper.selectPage(any(), any())).thenReturn(page);
        Page<Advertisement> result = operationManagementService.adminPageAdv(1, 10, 1, 1);
        assertNotNull(result);
        assertFalse(result.getRecords().isEmpty());
    }

    @Test
    @DisplayName("adminDeleteAdv-正常删除广告")
    void adminDeleteAdv_normal_success() {
        when(advertisementMapper.deleteById("adv001")).thenReturn(1);
        assertDoesNotThrow(() -> operationManagementService.adminDeleteAdv("adv001"));
    }

    @Test
    @DisplayName("adminDeleteAdv-删除应置为下架态(adv_state=0)而非上线态")
    @SuppressWarnings("unchecked")
    void adminDeleteAdv_setsOffShelfState() {
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper<Advertisement>> captor =
                org.mockito.ArgumentCaptor.forClass(
                        (Class<com.baomidou.mybatisplus.core.conditions.Wrapper<Advertisement>>) (Class<?>) com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        operationManagementService.adminDeleteAdv("adv001");
        verify(advertisementMapper).update(isNull(), captor.capture());
        var wrapper = (com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Advertisement>) captor.getValue();
        var params = wrapper.getParamNameValuePairs();
        // R07-BUG-3: 1=正常/上线, 0=下架 — 删除必须置 0，且不得出现 1
        assertTrue(params.containsValue(0));
        assertFalse(params.containsValue(1));
        assertTrue(wrapper.getSqlSet().contains("adv_state"));
    }

    @Test
    @DisplayName("adminUpdateAdv-正常更新广告")
    void adminUpdateAdv_normal_success() {
        Advertisement adv = new Advertisement();
        adv.setTitle("更新广告");
        when(advertisementMapper.updateById(any(Advertisement.class))).thenReturn(1);
        assertDoesNotThrow(() -> operationManagementService.adminUpdateAdv("adv001", adv));
    }
}