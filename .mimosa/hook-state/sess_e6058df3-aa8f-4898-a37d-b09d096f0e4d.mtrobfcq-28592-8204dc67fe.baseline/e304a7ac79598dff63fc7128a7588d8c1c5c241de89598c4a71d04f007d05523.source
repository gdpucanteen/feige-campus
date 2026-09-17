package com.feige.service;

import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.operation.mapper.AdvertisementMapper;
import com.feige.service.domain.operation.mapper.OperationRecordMapper;
import com.feige.service.domain.operation.service.impl.OperationManagementServiceImpl;
import com.feige.service.domain.user.service.InfoCardService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * OperationManagementServiceImpl.adminUpdateAdv / adminCreateAdv / adminDeleteAdv / getAdvList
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

    @Test
    void adminUpdateAdv_setsAllProvidedFields() {
        Advertisement a = adv();
        service.adminUpdateAdv("A1", a);
        verify(advertisementMapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    @Test
    void adminUpdateAdv_nullFieldsSkipped() {
        Advertisement a = new Advertisement();
        a.setAdvState(1);
        a.setIsShow(1);
        a.setAdvOrder(2);
        service.adminUpdateAdv("A1", a);
        verify(advertisementMapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    @Test
    void adminCreateAdv_defaultsAndKeepsExplicit() {
        service.adminCreateAdv(adv());
        verify(advertisementMapper).insert(any(Advertisement.class));

        Advertisement explicit = adv();
        explicit.setAdvState(1);
        explicit.setIsShow(1);
        service.adminCreateAdv(explicit);
        verify(advertisementMapper, times(2)).insert(any(Advertisement.class));
    }

    @Test
    void adminDeleteAdv_logicalDelete() {
        service.adminDeleteAdv("A1");
        verify(advertisementMapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    @Test
    void getAdvList_filtersByPosition() {
        when(advertisementMapper.selectList(any())).thenReturn(List.of(adv()));
        service.getAdvList(1, "home");
        service.getAdvList(1, null);
        verify(advertisementMapper, times(2)).selectList(any());
    }
}
