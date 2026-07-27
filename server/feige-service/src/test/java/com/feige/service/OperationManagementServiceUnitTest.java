package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.operation.entity.OperationRecord;
import com.feige.service.domain.operation.mapper.AdvertisementMapper;
import com.feige.service.domain.user.service.InfoCardService;
import com.feige.service.domain.operation.mapper.OperationRecordMapper;
import com.feige.service.domain.operation.service.OperationManagementService;
import com.feige.service.domain.operation.service.impl.OperationManagementServiceImpl;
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
}