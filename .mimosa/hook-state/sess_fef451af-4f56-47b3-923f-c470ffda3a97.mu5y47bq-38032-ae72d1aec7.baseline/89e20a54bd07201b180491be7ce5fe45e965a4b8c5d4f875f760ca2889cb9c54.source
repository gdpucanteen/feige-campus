package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.errand.service.RiderBalanceRecordService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.impl.WalletServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.aop.framework.AopContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * WalletServiceImpl 剩余缺口覆盖
 * 覆盖: withdraw 全部校验分支、Redis 额度脚本异常/超限、冻结CAS失败、
 *       微信转账配置缺失/用户未绑定/成功确认、转账失败回滚补偿
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WalletServiceImplCoverage2Test extends MybatisPlusTestBase {
    @Mock private ErrandRiderService errandRiderService;
    @Mock private RiderBalanceRecordService riderBalanceRecordService;
    @Mock private UserWalletService userWalletService;
    @Mock private WeChatPayConfig weChatPayConfig;
    @Mock private PayRecordMapper payRecordMapper;
    @Mock private UserService userService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;

    private WalletServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new WalletServiceImpl(errandRiderService, riderBalanceRecordService, userWalletService,
                weChatPayConfig, payRecordMapper, userService, redisTemplate));
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    private ErrandRider approvedRider(String id, BigDecimal balance) {
        return new ErrandRider().setId(id).setAuditState(1).setIsBanned(0).setBalance(balance);
    }

    private void initTx() {
        TransactionSynchronizationManager.initSynchronization();
    }

    private void commitTx() {
        try {
            for (org.springframework.transaction.support.TransactionSynchronization s :
                    TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void withdraw_rejectsInvalidAmountsAndUnapprovedRider() {
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ZERO, "d"));
        assertThrows(BusinessException.class, () -> service.withdraw("u", null, "d"));
        assertThrows(BusinessException.class, () -> service.withdraw("u", new BigDecimal("10000.01"), "d"));
        when(errandRiderService.getRiderByUserId("u")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ONE, "d"));
        when(errandRiderService.getRiderByUserId("u")).thenReturn(new ErrandRider().setId("r1").setAuditState(0));
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ONE, "d"));
        when(errandRiderService.getRiderByUserId("u")).thenReturn(new ErrandRider().setId("r1").setAuditState(1).setIsBanned(1));
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ONE, "d"));
        when(errandRiderService.getRiderByUserId("u")).thenReturn(approvedRider("r1", new BigDecimal("0.5")));
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ONE, "d"));
    }

    @Test
    void withdraw_redisNullOrOverLimitThrows() {
        when(errandRiderService.getRiderByUserId("u")).thenReturn(approvedRider("r1", new BigDecimal("100")));
        when(redisTemplate.execute(any(), anyList(), any(), any(), any())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ONE, "d"));

        when(redisTemplate.execute(any(), anyList(), any(), any(), any())).thenReturn(-1L);
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ONE, "d"));
    }

    @Test
    void withdraw_casFreezeFailureThrows() {
        when(errandRiderService.getRiderByUserId("u")).thenReturn(approvedRider("r1", new BigDecimal("100")));
        when(redisTemplate.execute(any(), anyList(), any(), any(), any())).thenReturn(1L);
        when(errandRiderService.getBaseMapper()).thenReturn(mock(com.baomidou.mybatisplus.core.mapper.BaseMapper.class));
        when(errandRiderService.getBaseMapper().update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ONE, "d"));
    }

    @Test
    void withdraw_transferUnconfiguredFailsAndRollsBack() {
        ErrandRider rider = approvedRider("r1", new BigDecimal("100"));
        when(errandRiderService.getRiderByUserId("u")).thenReturn(rider);
        when(redisTemplate.execute(any(), anyList(), any(), any(), any())).thenReturn(10L);
        when(errandRiderService.getBaseMapper()).thenReturn(mock(com.baomidou.mybatisplus.core.mapper.BaseMapper.class));
        when(errandRiderService.getBaseMapper().update(isNull(), any())).thenReturn(1);
        when(payRecordMapper.insert(any(PayRecord.class))).thenReturn(1);
        doNothing().when(riderBalanceRecordService).save(any(RiderBalanceRecord.class));
        when(weChatPayConfig.getSdkConfig()).thenReturn(null);
        ThreadLocal<Object> proxyTl = (ThreadLocal<Object>) ReflectionTestUtils.getField(AopContext.class, "currentProxy"); proxyTl.set(service);
        initTx();
        // BUG-2/3修复: 提现受理(冻结+落单)在事务内提交后正常返回，微信转账延迟到事务提交后执行
        RiderBalanceRecord accepted = service.withdraw("u", BigDecimal.ONE, "d");
        assertNotNull(accepted);
        // 手动触发 afterCommit: 转账失败(微信未配置) → 提交后独立回补(REQUIRES_NEW 无锁冲突)
        for (org.springframework.transaction.support.TransactionSynchronization s :
                TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCommit();
        }
        // 回补断言: 骑手余额解冻 + 提现单状态修正 + (Redis 限额回退见下方 afterCompletion)
        verify(errandRiderService.getBaseMapper(), atLeast(2)).update(isNull(), any());
        verify(payRecordMapper).update(isNull(), any());
        commitTx();
        verify(redisTemplate.opsForValue()).decrement(anyString(), anyLong());
        proxyTl.remove();
    }

    @Test
    void withdraw_successPathKeepsRefundingUntilCallback() throws Exception {
        ErrandRider rider = approvedRider("r1", new BigDecimal("100"));
        when(errandRiderService.getRiderByUserId("u")).thenReturn(rider);
        when(redisTemplate.execute(any(), anyList(), any(), any(), any())).thenReturn(10L);
        when(errandRiderService.getBaseMapper()).thenReturn(mock(com.baomidou.mybatisplus.core.mapper.BaseMapper.class));
        when(errandRiderService.getBaseMapper().update(isNull(), any())).thenReturn(1);
        when(payRecordMapper.insert(any(PayRecord.class))).thenReturn(1);
        doNothing().when(riderBalanceRecordService).save(any(RiderBalanceRecord.class));
        when(weChatPayConfig.getSdkConfig()).thenReturn(mock(com.wechat.pay.java.core.RSAAutoCertificateConfig.class));
        try (org.mockito.MockedConstruction<com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder> builders =
                org.mockito.Mockito.mockConstruction(
                        com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder.class,
                        (b, ctx) -> {
                            when(b.config(any())).thenReturn(b);
                            when(b.build()).thenReturn(mock(com.wechat.pay.java.service.transferbatch.TransferBatchService.class));
                        })) {
            when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId("openid"));
            ReflectionTestUtils.setField(service, "miniAppAppId", "wxappid");
            // BUG-3修复: 转账受理成功不再置 TRANSFERRED，保持 REFUNDING 等待微信回调驱动终态
            RiderBalanceRecord record = service.withdraw("u", BigDecimal.ONE, "d");
            assertNotNull(record);
            verify(payRecordMapper, never()).update(isNull(), any());
        }
    }

    @Test
    void callWeChatTransfer_rejectsUnboundUser() throws Exception {
        when(weChatPayConfig.getSdkConfig()).thenReturn(mock(com.wechat.pay.java.core.RSAAutoCertificateConfig.class));
        try (org.mockito.MockedConstruction<com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder> builders =
                org.mockito.Mockito.mockConstruction(
                        com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder.class,
                        (b, ctx) -> {
                            when(b.config(any())).thenReturn(b);
                            when(b.build()).thenReturn(mock(com.wechat.pay.java.service.transferbatch.TransferBatchService.class));
                        })) {
            when(userService.getPublicUserInfo("u")).thenReturn(null);
            assertThrows(BusinessException.class,
                    () -> ReflectionTestUtils.invokeMethod(service, "callWeChatTransfer", "u", "b", "d",
                            BigDecimal.ONE, approvedRider("r1", BigDecimal.ONE)));
            when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId(" "));
            assertThrows(BusinessException.class,
                    () -> ReflectionTestUtils.invokeMethod(service, "callWeChatTransfer", "u", "b", "d",
                            BigDecimal.ONE, approvedRider("r1", BigDecimal.ONE)));
        }
    }

    @Test
    void callWeChatTransfer_sdkFailureWrapped() throws Exception {
        when(weChatPayConfig.getSdkConfig()).thenReturn(mock(com.wechat.pay.java.core.RSAAutoCertificateConfig.class));
        try (org.mockito.MockedConstruction<com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder> builders =
                org.mockito.Mockito.mockConstruction(
                        com.wechat.pay.java.service.transferbatch.TransferBatchService.Builder.class,
                        (b, ctx) -> {
                            when(b.config(any())).thenReturn(b);
                            when(b.build()).thenThrow(new IllegalStateException("transfer api down"));
                        })) {
            when(userService.getPublicUserInfo("u")).thenReturn(new User().setOpenId("openid"));
            ReflectionTestUtils.setField(service, "miniAppAppId", "wxappid");
            assertThrows(Exception.class,
                    () -> ReflectionTestUtils.invokeMethod(service, "callWeChatTransfer", "u", "b", "d",
                            BigDecimal.ONE, approvedRider("r1", BigDecimal.ONE)));
        }
    }

    @Test
    void withdraw_quotaCompensationNotRegisteredWithoutTx() {
        when(errandRiderService.getRiderByUserId("u")).thenReturn(approvedRider("r1", new BigDecimal("100")));
        when(redisTemplate.execute(any(), anyList(), any(), any(), any())).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.withdraw("u", BigDecimal.ONE, "d"));
        verify(valueOperations, never()).decrement(anyString(), anyLong());
    }
}
