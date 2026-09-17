package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.payment.entity.UserWallet;
import com.feige.service.domain.payment.entity.UserWalletRecord;
import com.feige.service.domain.payment.mapper.UserWalletMapper;
import com.feige.service.domain.payment.mapper.UserWalletRecordMapper;
import com.feige.service.domain.payment.service.PayConfigService;
import com.feige.service.domain.payment.service.PayRecordService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.impl.UserWalletServiceImpl;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.user.mapper.VipMapper;
import com.feige.service.domain.user.service.impl.VipServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WalletVipFocusedCoverageTest extends MybatisPlusTestBase {

    @Mock private UserWalletMapper walletMapper;
    @Mock private UserWalletRecordMapper walletRecordMapper;
    @Mock private VipMapper vipMapper;
    @Mock private PayRecordService payRecordService;
    @Mock private PayConfigService payConfigService;
    @Mock private PaymentService paymentService;

    private UserWalletServiceImpl userWalletService;
    private VipServiceImpl vipService;

    @BeforeEach
    void setUp() {
        userWalletService = new UserWalletServiceImpl(walletMapper, walletRecordMapper);
        vipService = spy(new VipServiceImpl(payRecordService, payConfigService, paymentService));
        ReflectionTestUtils.setField(vipService, "baseMapper", vipMapper);
    }

    @Test
    void addBalance_recoversFromConcurrentWalletCreationAndRecordsCredit() {
        UserWallet concurrentlyCreated = new UserWallet().setId(18L).setBalance(new BigDecimal("3.00"));
        UserWallet updated = new UserWallet().setId(18L).setBalance(new BigDecimal("8.00"));
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(null, concurrentlyCreated);
        doThrow(new RuntimeException("duplicate wallet")).when(walletMapper).insert(any(UserWallet.class));
        when(walletMapper.update(isNull(), any())).thenReturn(1);
        when(walletMapper.selectById(18L)).thenReturn(updated);

        userWalletService.addBalance("user-18", new BigDecimal("5.00"), 7, "order-18", "reward");

        ArgumentCaptor<UserWalletRecord> record = ArgumentCaptor.forClass(UserWalletRecord.class);
        verify(walletRecordMapper).insert(record.capture());
        assertEquals("user-18", record.getValue().getUserId());
        assertEquals(7, record.getValue().getChangeType());
        assertEquals(new BigDecimal("5.00"), record.getValue().getAmount());
        assertEquals(new BigDecimal("8.00"), record.getValue().getBalanceAfter());
        assertEquals("order-18", record.getValue().getRelatedId());
    }

    @Test
    void addBalance_failsWhenConcurrentWalletCreationCannotBeReadBack() {
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(null, null);
        doThrow(new RuntimeException("duplicate wallet")).when(walletMapper).insert(any(UserWallet.class));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> userWalletService.addBalance("user-missing", BigDecimal.ONE, 1, "order", "credit"));

        assertEquals(500, exception.getCode());
        verify(walletMapper, never()).update(any(), any());
        verifyNoInteractions(walletRecordMapper);
    }

    @Test
    void expireVipIfNeeded_marksExpiredActiveVipWithoutTouchingUnexpiredVip() {
        Vip expired = new Vip().setId("vip-expired").setState(1)
                .setExpireTime(LocalDateTime.now().minusMinutes(1));
        doReturn(expired).when(vipService).getOne(any(Wrapper.class), eq(false));
        when(vipMapper.update(isNull(), any())).thenReturn(1);

        vipService.expireVipIfNeeded("user-expired");

        verify(vipMapper).update(isNull(), any());
        reset(vipMapper);
        Vip valid = new Vip().setId("vip-valid").setState(1)
                .setExpireTime(LocalDateTime.now().plusMinutes(1));
        doReturn(valid).when(vipService).getOne(any(Wrapper.class), eq(false));

        vipService.expireVipIfNeeded("user-valid");

        verify(vipMapper, never()).update(any(), any());
    }
}
