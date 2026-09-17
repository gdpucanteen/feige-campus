package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.payment.entity.UserWallet;
import com.feige.service.domain.payment.entity.UserWalletRecord;
import com.feige.service.domain.payment.mapper.UserWalletMapper;
import com.feige.service.domain.payment.mapper.UserWalletRecordMapper;
import com.feige.service.domain.payment.service.impl.UserWalletServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * UserWalletServiceImpl：getOrCreateWallet 并发兜底、addBalance/freezeBalance/unfreezeBalance/confirmFrozenOut 全分支
 */
class UserWalletServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private UserWalletMapper walletMapper;
    @Mock private UserWalletRecordMapper recordMapper;

    private UserWalletServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new UserWalletServiceImpl(walletMapper, recordMapper);
    }

    private UserWallet wallet(Long id) {
        return new UserWallet().setId(id).setUserId("u1")
                .setBalance(BigDecimal.TEN).setFrozenBalance(BigDecimal.valueOf(3));
    }

    @Test
    void getBalance_branches() {
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(null);
        assertEquals(BigDecimal.ZERO, service.getBalance("u1"));
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(new UserWallet().setBalance(null));
        assertEquals(BigDecimal.ZERO, service.getBalance("u1"));
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(wallet(1L));
        assertEquals(BigDecimal.TEN, service.getBalance("u1"));
    }

    @Test
    void addBalance_branches() {
        assertThrows(BusinessException.class, () -> service.addBalance("u1", null, 1, "r", "d"));
        assertThrows(BusinessException.class, () -> service.addBalance("u1", BigDecimal.ZERO, 1, "r", "d"));
        // 新建钱包 + 更新成功
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(null);
        when(walletMapper.insert(argThat((org.mockito.ArgumentMatcher<UserWallet>) w -> w instanceof UserWallet))).thenReturn(1);
        when(walletMapper.update(isNull(), any())).thenReturn(1);
        when(walletMapper.selectById(1L)).thenReturn(wallet(1L));
        service.addBalance("u1", BigDecimal.valueOf(5), 1, "r", "d");
        verify(recordMapper).insert(any(UserWalletRecord.class));
        // 更新失败 → 异常
        when(walletMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.addBalance("u1", BigDecimal.valueOf(5), 1, "r", "d"));
    }

    @Test
    void addBalance_updatedNull_balanceZero() {
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(wallet(1L));
        when(walletMapper.update(isNull(), any())).thenReturn(1);
        when(walletMapper.selectById(1L)).thenReturn(null);
        service.addBalance("u1", BigDecimal.valueOf(5), 1, "r", "d");
        verify(recordMapper).insert(argThat((org.mockito.ArgumentMatcher<UserWalletRecord>) r -> BigDecimal.ZERO.compareTo(r.getBalanceAfter()) == 0));
    }

    @Test
    void getOrCreateWallet_concurrentFallback() {
        // 首次 selectOne null → insert 抛异常 → 重查返回钱包
        AtomicInteger n = new AtomicInteger();
        when(walletMapper.selectOne(any(), eq(false))).thenAnswer(inv -> n.getAndIncrement() == 0 ? null : wallet(1L));
        doThrow(new RuntimeException("dup key")).when(walletMapper).insert(any(UserWallet.class));
        when(walletMapper.update(isNull(), any())).thenReturn(1);
        when(walletMapper.selectById(1L)).thenReturn(wallet(1L));
        service.addBalance("u1", BigDecimal.valueOf(5), 1, "r", "d");
        verify(recordMapper).insert(any(UserWalletRecord.class));

        // insert 抛异常且重查仍 null → 抛业务异常
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.addBalance("u1", BigDecimal.valueOf(5), 1, "r", "d"));
    }

    @Test
    void freezeBalance_branches() {
        assertThrows(BusinessException.class, () -> service.freezeBalance("u1", BigDecimal.ZERO));
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(wallet(1L));
        when(walletMapper.update(isNull(), any())).thenReturn(0);
        assertFalse(service.freezeBalance("u1", BigDecimal.valueOf(5)));
        when(walletMapper.update(isNull(), any())).thenReturn(1);
        assertTrue(service.freezeBalance("u1", BigDecimal.valueOf(5)));
    }

    @Test
    void unfreezeBalance_branches() {
        service.unfreezeBalance("u1", BigDecimal.ZERO); // 直接返回
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(wallet(1L));
        when(walletMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.unfreezeBalance("u1", BigDecimal.valueOf(2)));
        when(walletMapper.update(isNull(), any())).thenReturn(1);
        service.unfreezeBalance("u1", BigDecimal.valueOf(2));
    }

    @Test
    void confirmFrozenOut_branches() {
        service.confirmFrozenOut("u1", BigDecimal.ZERO, "r", "d"); // 直接返回
        when(walletMapper.selectOne(any(), eq(false))).thenReturn(wallet(1L));
        when(walletMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.confirmFrozenOut("u1", BigDecimal.valueOf(2), "r", "d"));
        when(walletMapper.update(isNull(), any())).thenReturn(1);
        when(walletMapper.selectById(1L)).thenReturn(wallet(1L));
        service.confirmFrozenOut("u1", BigDecimal.valueOf(2), "r", "d");
        verify(recordMapper).insert(any(UserWalletRecord.class));
    }
}
