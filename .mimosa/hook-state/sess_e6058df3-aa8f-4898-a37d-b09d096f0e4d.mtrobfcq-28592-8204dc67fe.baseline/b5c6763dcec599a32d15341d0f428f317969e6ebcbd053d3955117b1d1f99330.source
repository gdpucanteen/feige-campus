package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.payment.entity.PaymentCompensation;
import com.feige.service.domain.payment.mapper.PaymentCompensationMapper;
import com.feige.service.domain.payment.service.impl.PaymentCompensationServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentCompensationBoundaryTest extends MybatisPlusTestBase {
    @Mock PaymentCompensationMapper mapper;
    private PaymentCompensationServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new PaymentCompensationServiceImpl());
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    void recordCompensationRejectsBlankIdentityAndAmountsOutsideBounds() {
        assertThrows(BusinessException.class, () -> service.recordCompensation(" ", "u", BigDecimal.ONE, "x", null, null));
        assertThrows(BusinessException.class, () -> service.recordCompensation("o", " ", BigDecimal.ONE, "x", null, null));
        assertThrows(BusinessException.class, () -> service.recordCompensation("o", "u", null, "x", null, null));
        assertThrows(BusinessException.class, () -> service.recordCompensation("o", "u", BigDecimal.ZERO, "x", null, null));
        assertThrows(BusinessException.class, () -> service.recordCompensation("o", "u", new BigDecimal("1000000.01"), "x", null, null));
        verify(service, never()).save(any());
    }

    @Test
    void markCompensatedToleratesAlreadyProcessedRowsAndRetryHandlesMissingOrExhaustedRows() {
        doReturn(false).when(service).update(any());
        assertDoesNotThrow(() -> service.markCompensated(9L));

        doReturn(null).when(service).getById(10L);
        assertDoesNotThrow(() -> service.incrementRetryCount(10L));

        PaymentCompensation exhausted = new PaymentCompensation().setId(11L).setRetryCount(10);
        doReturn(exhausted).when(service).getById(11L);
        doReturn(true).when(service).update(any());
        assertDoesNotThrow(() -> service.incrementRetryCount(11L));
        verify(service, atLeastOnce()).update(any());
    }
}
