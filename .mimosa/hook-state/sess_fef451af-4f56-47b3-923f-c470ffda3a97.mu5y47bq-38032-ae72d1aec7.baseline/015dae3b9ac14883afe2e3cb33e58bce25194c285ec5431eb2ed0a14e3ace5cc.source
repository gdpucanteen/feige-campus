package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.errand.entity.TaskOrder;
import com.feige.service.domain.errand.entity.TaskOrderApplicant;
import com.feige.service.domain.errand.mapper.TaskOrderApplicantMapper;
import com.feige.service.domain.errand.mapper.TaskOrderMapper;
import com.feige.service.domain.errand.service.impl.TaskOrderServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TaskOrderServiceCoverageTest extends MybatisPlusTestBase {
    @Mock TaskOrderMapper mapper;
    @Mock TaskOrderApplicantMapper applicantMapper;
    private TaskOrderServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new TaskOrderServiceImpl(applicantMapper);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    void createOrderValidatesContentSetsPublisherSchoolAndPendingState() {
        TaskOrder order = new TaskOrder().setOrderContent("deliver books");
        when(mapper.insert(order)).thenReturn(1);

        TaskOrder created = service.createOrder(order, "publisher", 7L);

        assertSame(order, created);
        assertNotNull(created.getOrderId());
        assertEquals("publisher", created.getPublisherId());
        assertEquals(7, created.getSchoolId());
        assertEquals(0, created.getOrderState());
        assertNotNull(created.getCreateTime());
        verify(mapper).insert(order);
        assertThrows(BusinessException.class, () -> service.createOrder(new TaskOrder(), "publisher", null));
    }

    @Test
    void getOrderListBuildsFiltersOnlyForMeaningfulValues() {
        Page<TaskOrder> page = new Page<>(2, 10);
        when(mapper.selectPage(any(Page.class), any())).thenReturn(page);

        Page<TaskOrder> result = service.getOrderList(2, 10, 7, 1, 0, "publisher");

        assertSame(page, result);
        verify(mapper).selectPage(any(Page.class), any());
        service.getOrderList(1, 20, null, -1, -1, " ");
        verify(mapper, times(2)).selectPage(any(Page.class), any());
    }

    @Test
    void applyOrderRejectsMissingAndSelfOrdersAndUsesCasForApplicant() {
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.applyOrder("missing", "u"));

        TaskOrder own = new TaskOrder().setOrderId("o1").setPublisherId("u").setOrderState(0);
        when(mapper.selectById("o1")).thenReturn(own);
        assertThrows(BusinessException.class, () -> service.applyOrder("o1", "u"));

        TaskOrder pending = new TaskOrder().setOrderId("o2").setPublisherId("publisher").setOrderState(0);
        when(mapper.selectById("o2")).thenReturn(pending);
        when(mapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.applyOrder("o2", "applicant"));

        when(mapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        when(applicantMapper.insert(any(TaskOrderApplicant.class))).thenReturn(1);
        assertDoesNotThrow(() -> service.applyOrder("o2", "applicant"));
        verify(applicantMapper).insert(argThat((TaskOrderApplicant a) -> "o2".equals(a.getOrderId())
                && "applicant".equals(a.getApplicantId()) && a.getApplicantState() == 0));
    }

    @Test
    void finishOrderChecksOwnerStateAndCas() {
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.finishOrder("missing", "u"));

        TaskOrder order = new TaskOrder().setOrderId("o1").setPublisherId("owner").setOrderState(1);
        when(mapper.selectById("o1")).thenReturn(order);
        assertThrows(BusinessException.class, () -> service.finishOrder("o1", "other"));

        order.setOrderState(0);
        assertThrows(BusinessException.class, () -> service.finishOrder("o1", "owner"));

        order.setOrderState(1);
        when(mapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.finishOrder("o1", "owner"));
        when(mapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        assertDoesNotThrow(() -> service.finishOrder("o1", "owner"));
    }

    @Test
    void cancelOrderChecksOwnerStateAndCas() {
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.cancelOrder("missing", "u"));

        TaskOrder order = new TaskOrder().setOrderId("o1").setPublisherId("owner").setOrderState(3);
        when(mapper.selectById("o1")).thenReturn(order);
        assertThrows(BusinessException.class, () -> service.cancelOrder("o1", "other"));
        assertThrows(BusinessException.class, () -> service.cancelOrder("o1", "owner"));

        order.setOrderState(0);
        when(mapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.cancelOrder("o1", "owner"));
        when(mapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        assertDoesNotThrow(() -> service.cancelOrder("o1", "owner"));
    }
}
