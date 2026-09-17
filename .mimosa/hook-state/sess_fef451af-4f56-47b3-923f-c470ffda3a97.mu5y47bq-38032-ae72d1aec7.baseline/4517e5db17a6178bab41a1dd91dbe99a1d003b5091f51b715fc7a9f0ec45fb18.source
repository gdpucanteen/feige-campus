package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandRiderMapper;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.errand.service.RiderBalanceRecordService;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.impl.WalletServiceImpl;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WalletServiceCoverageTest extends MybatisPlusTestBase {
    @Mock private ErrandRiderService riderService;
    @Mock private ErrandRiderMapper riderMapper;
    @Mock private RiderBalanceRecordService recordService;
    @Mock private UserWalletService userWalletService;
    @Mock private WeChatPayConfig payConfig;
    @Mock private PayRecordMapper payRecordMapper;
    @Mock private UserService userService;
    @Mock private StringRedisTemplate redisTemplate;
    private WalletServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new WalletServiceImpl(riderService, recordService, userWalletService,
                payConfig, payRecordMapper, userService, redisTemplate);
        when(riderService.getBaseMapper()).thenReturn(riderMapper);
    }

    @Test
    void addIncome_updatesBalanceAndWritesRecord() {
        ErrandRider rider = new ErrandRider().setId("r1").setBalance(new BigDecimal("10"));
        ErrandRider updated = new ErrandRider().setId("r1").setBalance(new BigDecimal("15"));
        when(riderService.getRiderByUserId("u1")).thenReturn(rider, updated);
        when(riderMapper.update(isNull(), any())).thenReturn(1);

        service.addIncome("u1", "order1", new BigDecimal("5"), "delivery");

        verify(riderMapper).update(isNull(), any());
        verify(recordService).save(argThat(record -> record.getUserId().equals("u1")
                && record.getAmount().compareTo(new BigDecimal("5")) == 0
                && record.getBalanceAfter().compareTo(new BigDecimal("15")) == 0));
    }

    @Test
    void addIncome_rejectsMissingRiderAndFailedUpdate() {
        assertThrows(BusinessException.class,
                () -> service.addIncome("u1", "o1", BigDecimal.ZERO, "x"));
        when(riderService.getRiderByUserId("u1")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.addIncome("u1", "o1", BigDecimal.ONE, "x"));

        ErrandRider rider = new ErrandRider().setId("r1");
        when(riderService.getRiderByUserId("u2")).thenReturn(rider);
        when(riderMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class,
                () -> service.addIncome("u2", "o2", BigDecimal.ONE, "x"));
        verify(recordService, never()).save(any());
    }

    @Test
    void adjustBalance_successAndRejectsNegativeResult() {
        ErrandRider rider = new ErrandRider().setId("r1").setBalance(new BigDecimal("10"));
        when(riderService.getRiderByUserId("u1")).thenReturn(rider, rider);
        when(riderMapper.update(isNull(), any())).thenReturn(1);

        service.adjustBalance("u1", new BigDecimal("2"), "manual", "admin");
        verify(recordService).save(argThat(record -> record.getChangeType() == 4
                && record.getAmount().compareTo(new BigDecimal("2")) == 0));

        assertThrows(BusinessException.class,
                () -> service.adjustBalance("u1", new BigDecimal("-11"), "bad", "admin"));
    }

    @Test
    void restoreRiderBalance_updatesAndRecordsOrRejectsFailure() {
        assertThrows(BusinessException.class,
                () -> service.restoreRiderBalance("u1", BigDecimal.ZERO, null));
        when(riderService.getRiderByUserId("u1")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.restoreRiderBalance("u1", BigDecimal.ONE, null));

        ErrandRider rider = new ErrandRider().setId("r1");
        when(riderService.getRiderByUserId("u2")).thenReturn(rider, rider);
        when(riderMapper.update(isNull(), any())).thenReturn(1);
        service.restoreRiderBalance("u2", BigDecimal.ONE, null);
        verify(recordService).save(argThat(record -> record.getChangeType() == 6
                && record.getDescription() != null));
    }
}
