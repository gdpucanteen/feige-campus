package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.errand.mapper.ErrandRiderMapper;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.errand.service.RiderBalanceRecordService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.impl.WalletServiceImpl;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WalletServiceDeepCoverageTest extends MybatisPlusTestBase {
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
    void withdrawRollsBackWhenTransferProviderFailsAndRestoresQuota() {
        ErrandRider rider = new ErrandRider().setId("r").setAuditState(1).setIsBanned(0)
                .setBalance(new BigDecimal("20"));
        when(riderService.getRiderByUserId("u")).thenReturn(rider,
                new ErrandRider().setId("r").setAuditState(1).setIsBanned(0).setBalance(new BigDecimal("15")));
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(), any(), any()))
                .thenReturn(500L);
        when(riderMapper.update(isNull(), any())).thenReturn(1);
        when(payConfig.getSdkConfig()).thenReturn(mock(com.wechat.pay.java.core.RSAAutoCertificateConfig.class));
        try (MockedStatic<org.springframework.aop.framework.AopContext> context =
                     mockStatic(org.springframework.aop.framework.AopContext.class)) {
            context.when(org.springframework.aop.framework.AopContext::currentProxy).thenReturn(service);
            BusinessException failure = assertThrows(BusinessException.class,
                    () -> service.withdraw("u", BigDecimal.ONE, "provider"));
            assertEquals(com.feige.common.result.ErrorCode.PAYMENT_FAILED.getCode(), failure.getCode());
            verify(payRecords).update(isNull(), any());
            verify(redis, atLeastOnce()).execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any());
        }
    }

    @Test
    void withdrawRejectsEligibilityLostAfterQuotaReservation() {
        ErrandRider approved = new ErrandRider().setId("r").setAuditState(1).setIsBanned(0)
                .setBalance(new BigDecimal("20"));
        when(riderService.getRiderByUserId("null-rider")).thenReturn(approved, null);
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(), any(), any()))
                .thenReturn(100L);
        assertThrows(BusinessException.class, () -> service.withdraw("null-rider", BigDecimal.ONE, "x"));

        when(riderService.getRiderByUserId("banned-late")).thenReturn(approved,
                new ErrandRider().setId("r").setAuditState(1).setIsBanned(1).setBalance(new BigDecimal("20")));
        assertThrows(BusinessException.class, () -> service.withdraw("banned-late", BigDecimal.ONE, "x"));

        when(riderService.getRiderByUserId("poor-late")).thenReturn(approved,
                new ErrandRider().setId("r").setAuditState(1).setIsBanned(0).setBalance(BigDecimal.ZERO));
        assertThrows(BusinessException.class, () -> service.withdraw("poor-late", BigDecimal.ONE, "x"));
    }

    @Test
    void transferBuilderUsesOpenIdAndMapsProviderFailures() {
        when(payConfig.getSdkConfig()).thenReturn(mock(com.wechat.pay.java.core.RSAAutoCertificateConfig.class));
        when(users.getPublicUserInfo("missing")).thenReturn(null);
        try (MockedConstruction<com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder> builders =
                     mockConstruction(com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder.class,
                             (builder, context) -> when(builder.config(any())).thenReturn(builder))) {
            assertThrows(BusinessException.class, () -> org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                    service, "callWeChatTransfer", "missing", "batch", "detail", BigDecimal.ONE,
                    new ErrandRider().setId("r")));
        }

        when(users.getPublicUserInfo("u")).thenReturn(new com.feige.service.domain.user.entity.User().setOpenId("openid"));
        com.wechat.pay.java.service.transferbatch.TransferBatchService transfer =
                mock(com.wechat.pay.java.service.transferbatch.TransferBatchService.class);
        doThrow(new IllegalStateException("provider down")).when(transfer).initiateBatchTransfer(any());
        try (MockedConstruction<com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder> builders =
                     mockConstruction(com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder.class,
                             (builder, context) -> {
                                 when(builder.config(any())).thenReturn(builder);
                                 when(builder.build()).thenReturn(transfer);
                             })) {
            Exception failure = assertThrows(Exception.class, () -> org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                    service, "callWeChatTransfer", "u", "batch", "detail", BigDecimal.ONE,
                    new ErrandRider().setId("r")));
            assertNotNull(failure.getCause());
            assertTrue(failure.getCause().getMessage().contains("微信转账失败"));
            verify(transfer).initiateBatchTransfer(any());
        }
    }

    @Test
    void addIncomeAndAdjustBalanceUseFallbackBalancesAndSchoolRanking() {
        ErrandRider rider = new ErrandRider().setId("r").setBalance(BigDecimal.ONE);
        when(riderService.getRiderByUserId("income")).thenReturn(rider, null);
        when(riderMapper.update(isNull(), any())).thenReturn(1);
        service.addIncome("income", "order", BigDecimal.ONE, "income");
        verify(records).save(argThat((RiderBalanceRecord r) -> BigDecimal.ZERO.equals(r.getBalanceAfter())));

        when(riderService.getRiderByUserId("adjust")).thenReturn(rider, null);
        service.adjustBalance("adjust", BigDecimal.ONE, "manual", "admin");
        verify(records).save(argThat((RiderBalanceRecord r) -> BigDecimal.valueOf(2).equals(r.getBalanceAfter())));

        when(riderService.page(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
        assertEquals(2, service.getProfitRanking(7, 2, 5).getCurrent());
    }
}
