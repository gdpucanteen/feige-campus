package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.errand.mapper.ErrandRiderMapper;
import com.feige.service.domain.errand.service.RiderBalanceRecordService;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.impl.WalletServiceImpl;
import com.feige.service.config.WeChatPayConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 钱包服务单元测试 — P1 重写后适配新构造函数
 *
 * P1-T1.4: 提现两阶段+微信转账API
 * P1-T1.5: addBalanceInternal 写入用户钱包
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class WalletServiceUnitTest extends MybatisPlusTestBase {

    @Mock private ErrandRiderService errandRiderService;
    @Mock private ErrandRiderMapper errandRiderMapper;
    @Mock private RiderBalanceRecordService riderBalanceRecordService;
    @Mock private UserWalletService userWalletService;
    @Mock private WeChatPayConfig weChatPayConfig;
    @Mock private PayRecordMapper payRecordMapper;
    @Mock private com.feige.service.domain.user.service.UserService userService;
    @Mock private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;

    private WalletServiceImpl walletService;

    @BeforeEach
    void setUp() {
        walletService = new WalletServiceImpl(errandRiderService, riderBalanceRecordService,
                userWalletService, weChatPayConfig, payRecordMapper, userService, redisTemplate);
        lenient().when(errandRiderService.getBaseMapper()).thenReturn(errandRiderMapper);
        // Mock redisTemplate for withdraw daily limit check
        lenient().when(redisTemplate.opsForValue()).thenReturn(org.mockito.Mockito.mock(org.springframework.data.redis.core.ValueOperations.class));
    }

    // ==================== getBalance ====================

    @Nested
    @DisplayName("getBalance 查询余额")
    class GetBalanceTests {

        @Test
        @DisplayName("骑手不存在时返回ZERO")
        void riderNotFound_returnsZero() {
            when(errandRiderService.getRiderByUserId("user001")).thenReturn(null);
            BigDecimal balance = walletService.getBalance("user001");
            assertEquals(BigDecimal.ZERO, balance);
        }

        @Test
        @DisplayName("正常返回骑手余额")
        void normalReturn_returnsBalance() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("150.50"));
            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);
            BigDecimal balance = walletService.getBalance("user001");
            assertEquals(new BigDecimal("150.50"), balance);
        }
    }

    // ==================== withdraw (P1-T1.4: 两阶段提现) ====================

    @Nested
    @DisplayName("withdraw 提现(P1-T1.4 两阶段)")
    class WithdrawTests {

        @Test
        @DisplayName("提现金额为null时抛出异常")
        void nullAmount_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", null, "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("提现金额为零时抛出异常")
        void zeroAmount_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", BigDecimal.ZERO, "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("提现金额超过单笔限额抛出异常")
        void overLimit_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", new BigDecimal("10001"), "提现"));
            assertEquals(ErrorCode.WITHDRAW_LIMIT.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("骑手不存在时抛出NOT_FOUND")
        void riderNotFound_throwsException() {
            when(errandRiderService.getRiderByUserId("user001")).thenReturn(null);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", new BigDecimal("10.00"), "提现"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("骑手未通过审核时抛出异常")
        void notAudited_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));
            rider.setAuditState(0);
            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", new BigDecimal("10.00"), "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("余额不足时抛出异常")
        void insufficientBalance_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("50.00"));
            rider.setAuditState(1);
            rider.setIsBanned(0);
            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", new BigDecimal("100.00"), "提现"));
            assertEquals(ErrorCode.INSUFFICIENT_BALANCE.getCode(), ex.getCode());
        }
    }

    // ==================== addBalanceInternal (P1-T1.5: 用户钱包) ====================

    @Nested
    @DisplayName("addBalanceInternal 用户钱包入账(P1-T1.5)")
    class AddBalanceInternalTests {

        @Test
        @DisplayName("金额为null时抛出异常")
        void nullAmount_throws() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.addBalanceInternal("user001", null, "充值", "SYSTEM_PAY_CALLBACK"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("金额为零时抛出异常")
        void zeroAmount_throws() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.addBalanceInternal("user001", BigDecimal.ZERO, "充值", "SYSTEM_PAY_CALLBACK"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常入账: 委托给UserWalletService")
        void normalInternal_success() {
            doNothing().when(userWalletService).addBalance(any(), any(BigDecimal.class), anyInt(), any(), any());
            assertDoesNotThrow(() ->
                    walletService.addBalanceInternal("user001", new BigDecimal("100"), "充值", "SYSTEM_PAY_CALLBACK"));
            verify(userWalletService).addBalance(eq("user001"), eq(new BigDecimal("100")), eq(1), any(), any());
        }

        @Test
        @DisplayName("二手放款来源: changeType=2")
        void escrowSource_changeType2() {
            doNothing().when(userWalletService).addBalance(any(), any(BigDecimal.class), anyInt(), any(), any());
            walletService.addBalanceInternal("user001", new BigDecimal("50"), "二手放款", "SECONDHAND_ESCROW");
            verify(userWalletService).addBalance(eq("user001"), eq(new BigDecimal("50")), eq(2), any(), any());
        }

        @Test
        @DisplayName("赞赏结算来源: changeType=3")
        void admireSource_changeType3() {
            doNothing().when(userWalletService).addBalance(any(), any(BigDecimal.class), anyInt(), any(), any());
            walletService.addBalanceInternal("user001", new BigDecimal("10"), "赞赏结算", "ADMIRE_SETTLE");
            verify(userWalletService).addBalance(eq("user001"), eq(new BigDecimal("10")), eq(3), any(), any());
        }
    }

    // ==================== pageRecords ====================

    @Test
    @DisplayName("pageRecords: 正常分页查询流水")
    void pageRecords_success() {
        Page<RiderBalanceRecord> mockPage = new Page<>(1, 20);
        mockPage.setRecords(Collections.emptyList());
        when(riderBalanceRecordService.pageByUser(anyInt(), anyInt(), any())).thenReturn(mockPage);
        Page<RiderBalanceRecord> result = walletService.pageRecords(1, 20, "user001");
        assertNotNull(result);
    }

    // ==================== getProfitRanking ====================

    @Test
    @DisplayName("getProfitRanking: 正常返回排行")
    void profitRanking_success() {
        Page<ErrandRider> mockPage = new Page<>(1, 10);
        mockPage.setRecords(Collections.emptyList());
        when(errandRiderService.page(any(), any())).thenReturn(mockPage);
        Page<ErrandRider> result = walletService.getProfitRanking(5, 1, 10);
        assertNotNull(result);
    }
}
