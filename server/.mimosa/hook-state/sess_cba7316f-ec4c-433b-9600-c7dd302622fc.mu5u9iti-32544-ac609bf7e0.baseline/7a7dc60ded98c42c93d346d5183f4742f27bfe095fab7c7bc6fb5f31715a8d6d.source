package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.errand.mapper.ErrandRiderMapper;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.errand.service.RiderBalanceRecordService;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.impl.WalletServiceImpl;
import com.feige.service.domain.user.service.UserService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WalletServiceAdditionalCoverageTest extends MybatisPlusTestBase {
    @Mock ErrandRiderService riderService;
    @Mock ErrandRiderMapper riderMapper;
    @Mock RiderBalanceRecordService records;
    @Mock UserWalletService userWallet;
    @Mock WeChatPayConfig payConfig;
    @Mock PayRecordMapper payRecords;
    @Mock UserService users;
    @Mock StringRedisTemplate redis;
    private WalletServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new WalletServiceImpl(riderService, records, userWallet, payConfig, payRecords, users, redis);
        lenient().when(riderService.getBaseMapper()).thenReturn(riderMapper);
    }

    @Test
    void getBalanceTreatsNullBalanceAsZero() {
        when(riderService.getRiderByUserId("u")).thenReturn(new ErrandRider().setBalance(null));
        assertEquals(BigDecimal.ZERO, service.getBalance("u"));
    }

    @Test
    void adjustBalanceRejectsCasFailureAndMissingRider() {
        when(riderService.getRiderByUserId("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.adjustBalance("missing", BigDecimal.ONE, "x", "a"));

        ErrandRider rider = new ErrandRider().setId("r").setBalance(new BigDecimal("10"));
        when(riderService.getRiderByUserId("u")).thenReturn(rider);
        when(riderMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.adjustBalance("u", new BigDecimal("-2"), "x", "a"));
        verify(records, never()).save(any());
    }

    @Test
    void incomeTotalDelegatesToRecordService() {
        when(records.sumIncomeByUser("u")).thenReturn(new BigDecimal("12.50"));
        assertEquals(new BigDecimal("12.50"), service.getIncomeTotal("u"));
        verify(records).sumIncomeByUser("u");
    }

    @Test
    void withdrawRejectsDailyLimitAndUnavailableRedisBeforeMutatingBalance() {
        ErrandRider rider = new ErrandRider().setId("r").setAuditState(1).setIsBanned(0)
                .setBalance(new BigDecimal("100"));
        when(riderService.getRiderByUserId("u")).thenReturn(rider);
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(), any(), any()))
                .thenReturn(-1L);
        BusinessException limited = assertThrows(BusinessException.class,
                () -> service.withdraw("u", BigDecimal.ONE, "daily"));
        assertEquals(com.feige.common.result.ErrorCode.WITHDRAW_LIMIT.getCode(), limited.getCode());
        verify(riderMapper, never()).update(isNull(), any());

        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(), any(), any()))
                .thenReturn(null);
        BusinessException unavailable = assertThrows(BusinessException.class,
                () -> service.withdraw("u", BigDecimal.ONE, "redis"));
        assertEquals(com.feige.common.result.ErrorCode.SERVICE_UNAVAILABLE.getCode(), unavailable.getCode());
    }

    @Test
    void withdrawRejectsMissingUnapprovedBannedAndInsufficientRidersBeforeQuotaReservation() {
        assertThrows(BusinessException.class, () -> service.withdraw("missing", BigDecimal.ONE, "x"));

        when(riderService.getRiderByUserId("unapproved"))
                .thenReturn(new ErrandRider().setId("r1").setAuditState(0).setIsBanned(0).setBalance(new BigDecimal("10")));
        assertThrows(BusinessException.class, () -> service.withdraw("unapproved", BigDecimal.ONE, "x"));

        when(riderService.getRiderByUserId("banned"))
                .thenReturn(new ErrandRider().setId("r2").setAuditState(1).setIsBanned(1).setBalance(new BigDecimal("10")));
        assertThrows(BusinessException.class, () -> service.withdraw("banned", BigDecimal.ONE, "x"));

        when(riderService.getRiderByUserId("poor"))
                .thenReturn(new ErrandRider().setId("r3").setAuditState(1).setIsBanned(0).setBalance(new BigDecimal("0.50")));
        assertThrows(BusinessException.class, () -> service.withdraw("poor", BigDecimal.ONE, "x"));
        verify(redis, never()).execute(any(), anyList(), any(), any(), any());
    }

    @Test
    void withdrawHandlesEligibilityChangesAndCasDebitFailure() {
        ErrandRider approved = new ErrandRider().setId("r").setAuditState(1).setIsBanned(0)
                .setBalance(new BigDecimal("100"));
        when(riderService.getRiderByUserId("u")).thenReturn(approved,
                new ErrandRider().setId("r").setAuditState(0).setBalance(new BigDecimal("100")));
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(), any(), any()))
                .thenReturn(100L);
        BusinessException changed = assertThrows(BusinessException.class,
                () -> service.withdraw("u", BigDecimal.ONE, "changed"));
        assertEquals(com.feige.common.result.ErrorCode.VALIDATION_ERROR.getCode(), changed.getCode());

        when(riderService.getRiderByUserId("u")).thenReturn(approved, approved);
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(), any(), any()))
                .thenReturn(100L);
        when(riderMapper.update(isNull(), any())).thenReturn(0);
        BusinessException cas = assertThrows(BusinessException.class,
                () -> service.withdraw("u", BigDecimal.ONE, "cas"));
        assertEquals(com.feige.common.result.ErrorCode.INSUFFICIENT_BALANCE.getCode(), cas.getCode());
        verify(payRecords, never()).insert(any(com.feige.service.domain.payment.entity.PayRecord.class));
    }

    @Test
    void rollbackWithdrawRestoresRecordAndContinuesWhenRedisFails() {
        when(riderMapper.update(isNull(), any())).thenReturn(0);
        doThrow(new IllegalStateException("redis unavailable"))
                .when(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any());

        assertDoesNotThrow(() -> service.rollbackWithdraw("r", "WD-1", BigDecimal.ONE,
                "withdraw:daily:key", 100L));
        verify(payRecords).update(isNull(), any());
    }

    @Test
    void rollbackWithdrawRestoresBalanceAndRunsRedisCompensation() {
        when(riderMapper.update(isNull(), any())).thenReturn(1);
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any()))
                .thenReturn(100L);

        service.rollbackWithdraw("r", "WD-1", BigDecimal.ONE, "withdraw:daily:key", 100L);

        verify(riderMapper).update(isNull(), any());
        verify(payRecords).update(isNull(), any());
        verify(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class),
                eq(java.util.List.of("withdraw:daily:key")), eq("100"));
    }

    @Test
    void adjustBalanceNegativeSuccessAndRestoreFailureAreRecordedOrRejected() {
        ErrandRider rider = new ErrandRider().setId("r").setBalance(new BigDecimal("10"));
        when(riderService.getRiderByUserId("u")).thenReturn(rider,
                new ErrandRider().setId("r").setBalance(new BigDecimal("7")));
        when(riderMapper.update(isNull(), any())).thenReturn(1);
        service.adjustBalance("u", new BigDecimal("-3"), null, "admin");
        verify(records).save(argThat(record -> record.getChangeType() == 4
                && record.getAmount().compareTo(new BigDecimal("-3")) == 0
                && record.getDescription().contains("admin")));

        when(riderService.getRiderByUserId("restore")).thenReturn(rider);
        when(riderMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class,
                () -> service.restoreRiderBalance("restore", BigDecimal.ONE, "failed"));
    }

    @Test
    void rankingAndRecordPagesDelegateWithOptionalSchoolScope() {
        when(riderService.page(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertEquals(1, service.getProfitRanking(null, 1, 5).getCurrent());
        Page<RiderBalanceRecord> page = new Page<>(2, 3);
        when(records.pageByUser(2, 3, "u")).thenReturn(page);
        assertSame(page, service.pageRecords(2, 3, "u"));
    }

    @Test
    void quotaReservationRegistersRollbackCompensationWhenTransactionIsActive() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            ReflectionTestUtils.invokeMethod(service, "registerWithdrawalQuotaCompensation", 100L,
                    "withdraw:daily:u", 100L);
            assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
            when(redis.opsForValue()).thenReturn(mock(org.springframework.data.redis.core.ValueOperations.class));
            TransactionSynchronizationManager.getSynchronizations().get(0)
                    .afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            verify(redis.opsForValue()).decrement("withdraw:daily:u", 100L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void addBalanceInternalMapsNullBlankAndUnknownSources() {
        service.addBalanceInternal("u", BigDecimal.ONE, null, null);
        service.addBalanceInternal("u", BigDecimal.ONE, "desc", " ");
        service.addBalanceInternal("u", BigDecimal.ONE, "desc", "OTHER");

        verify(userWallet, times(2)).addBalance(eq("u"), eq(BigDecimal.ONE), eq(1), isNull(), contains("UNKNOWN"));
        verify(userWallet, times(3)).addBalance(eq("u"), eq(BigDecimal.ONE), eq(1), isNull(), anyString());
    }

    @Test
    void callWeChatTransferRejectsMissingSdkAndNonPositiveAmount() {
        ErrandRider rider = new ErrandRider().setId("r");
        BusinessException missing = assertThrows(BusinessException.class,
                () -> org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,
                        "callWeChatTransfer", "u", "batch", "detail", BigDecimal.ONE, rider));
        assertEquals(com.feige.common.result.ErrorCode.PAYMENT_FAILED.getCode(), missing.getCode());

        when(payConfig.getSdkConfig()).thenReturn(mock(com.wechat.pay.java.core.RSAAutoCertificateConfig.class));
        BusinessException invalid = assertThrows(BusinessException.class,
                () -> org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,
                        "callWeChatTransfer", "u", "batch", "detail", BigDecimal.ZERO, rider));
        assertEquals(com.feige.common.result.ErrorCode.VALIDATION_ERROR.getCode(), invalid.getCode());
    }

    @Test
    void addBalanceInternalUsesDefaultSourceAndDescription() {
        service.addBalanceInternal("u", BigDecimal.ONE, null, null);
        verify(userWallet).addBalance(eq("u"), eq(BigDecimal.ONE), eq(1), isNull(),
                eq(" (来源: UNKNOWN)"));
    }
}
