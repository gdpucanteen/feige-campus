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
import com.feige.service.domain.payment.service.impl.WalletServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 钱包服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - getBalance: 骑手不存在/余额为null/正常返回
 *  - addIncome: 骑手不存在/原子更新失败/正常入账+流水记录
 *  - withdraw: 金额校验/骑手不存在/未审核/已封禁/余额不足/并发扣款失败/正常提现
 *  - adjustBalance: 骑手不存在/余额变负/并发冲突/正常调整
 *  - addBalanceInternal: 骑手不存在/正常入账
 *  - pageRecords: 正常分页
 *  - getProfitRanking: 按学校过滤/全局排行
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class WalletServiceUnitTest extends MybatisPlusTestBase {

    @Mock private ErrandRiderService errandRiderService;
    @Mock private ErrandRiderMapper errandRiderMapper;
    @Mock private RiderBalanceRecordService riderBalanceRecordService;

    private WalletServiceImpl walletService;

    @BeforeEach
    void setUp() {
        // 手动创建实例确保依赖正确注入
        walletService = new WalletServiceImpl(errandRiderService, riderBalanceRecordService);
        // WalletServiceImpl 通过 errandRiderService.getBaseMapper() 获取mapper
        lenient().when(errandRiderService.getBaseMapper()).thenReturn(errandRiderMapper);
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
        @DisplayName("骑手余额为null时返回ZERO")
        void nullBalance_returnsZero() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(null);

            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);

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

    // ==================== addIncome ====================

    @Nested
    @DisplayName("addIncome 接单收入")
    class AddIncomeTests {

        @Test
        @DisplayName("骑手不存在时抛出NOT_FOUND")
        void riderNotFound_throwsException() {
            when(errandRiderService.getRiderByUserId("user001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.addIncome("user001", "order001", new BigDecimal("10.00"), "接单收入"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("原子更新失败(affected=0)时抛出VALIDATION_ERROR")
        void updateFailed_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));

            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(0); // CAS失败

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.addIncome("user001", "order001", new BigDecimal("10.00"), "接单收入"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常入账: 余额增加+记录流水")
        void normalIncome_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));

            ErrandRider updatedRider = new ErrandRider();
            updatedRider.setId("rider001");
            updatedRider.setBalance(new BigDecimal("110.00"));

            when(errandRiderService.getRiderByUserId("user001"))
                    .thenReturn(rider)       // 第一次查询
                    .thenReturn(updatedRider); // 重新查询获取更新后余额
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            doNothing().when(riderBalanceRecordService).save(any());

            assertDoesNotThrow(() ->
                    walletService.addIncome("user001", "order001", new BigDecimal("10.00"), "接单收入"));

            // 验证流水记录
            verify(riderBalanceRecordService).save(argThat((RiderBalanceRecord record) ->
                    record.getChangeType() == 1 && // 接单收入
                    record.getAmount().compareTo(new BigDecimal("10.00")) == 0 &&
                    record.getBalanceAfter().compareTo(new BigDecimal("110.00")) == 0 &&
                    record.getOrderId().equals("order001") &&
                    record.getUserId().equals("user001")));
        }
    }

    // ==================== withdraw ====================

    @Nested
    @DisplayName("withdraw 提现")
    class WithdrawTests {

        @Test
        @DisplayName("提现金额为null时抛出异常")
        void nullAmount_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", null, "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("大于0"));
        }

        @Test
        @DisplayName("提现金额为零时抛出异常(防负数提现绕过)")
        void zeroAmount_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", BigDecimal.ZERO, "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("提现金额为负数时抛出异常(防负数提现绕过)")
        void negativeAmount_throwsException() {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", new BigDecimal("-50"), "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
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
        @DisplayName("骑手未通过审核(auditState!=1)时抛出异常")
        void notAudited_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));
            rider.setAuditState(0); // 未审核

            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", new BigDecimal("10.00"), "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("审核"));
        }

        @Test
        @DisplayName("骑手被封禁(isBanned=1)时抛出异常")
        void bannedRider_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));
            rider.setAuditState(1); // 已审核
            rider.setIsBanned(1); // 已封禁

            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", new BigDecimal("10.00"), "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("封禁"));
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
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("余额不足"));
        }

        @Test
        @DisplayName("并发扣款失败(CAS updated=0)时抛出异常")
        void casFailure_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));
            rider.setAuditState(1);
            rider.setIsBanned(0);

            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(0); // CAS失败

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.withdraw("user001", new BigDecimal("10.00"), "提现"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("并发"));
        }

        @Test
        @DisplayName("正常提现: 余额扣减+流水记录(amount为负数)")
        void normalWithdraw_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));
            rider.setAuditState(1);
            rider.setIsBanned(0);

            ErrandRider updatedRider = new ErrandRider();
            updatedRider.setId("rider001");
            updatedRider.setBalance(new BigDecimal("90.00"));

            when(errandRiderService.getRiderByUserId("user001"))
                    .thenReturn(rider)
                    .thenReturn(updatedRider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            doNothing().when(riderBalanceRecordService).save(any());

            RiderBalanceRecord record = walletService.withdraw("user001", new BigDecimal("10.00"), "提现到微信");

            assertNotNull(record);
            // 提现金额在流水中为负数
            assertEquals(new BigDecimal("-10.00"), record.getAmount());
            assertEquals(2, record.getChangeType()); // 提现
            assertEquals(new BigDecimal("90.00"), record.getBalanceAfter());
            assertEquals("提现到微信", record.getDescription());
        }

        @Test
        @DisplayName("description为null时使用默认描述")
        void nullDescription_usesDefault() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));
            rider.setAuditState(1);
            rider.setIsBanned(0);

            ErrandRider updatedRider = new ErrandRider();
            updatedRider.setId("rider001");
            updatedRider.setBalance(new BigDecimal("90.00"));

            when(errandRiderService.getRiderByUserId("user001"))
                    .thenReturn(rider)
                    .thenReturn(updatedRider);
            when(errandRiderMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            doNothing().when(riderBalanceRecordService).save(any());

            RiderBalanceRecord record = walletService.withdraw("user001", new BigDecimal("10.00"), null);

            assertEquals("骑手提现", record.getDescription());
        }
    }

    // ==================== adjustBalance ====================

    @Nested
    @DisplayName("adjustBalance 管理员调整余额")
    class AdjustBalanceTests {

        @Test
        @DisplayName("骑手不存在时抛出NOT_FOUND")
        void riderNotFound_throwsException() {
            when(errandRiderService.getRiderByUserId("user001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.adjustBalance("user001", new BigDecimal("50"), "补偿", "admin001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("调整后余额为负时抛出异常")
        void adjustToNegative_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("30.00"));

            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.adjustBalance("user001", new BigDecimal("-50"), "扣款", "admin001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("不能为负"));
        }

        @Test
        @DisplayName("并发冲突(update返回false)时抛出异常")
        void casConflict_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));

            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);
            when(errandRiderService.update(any(Wrapper.class))).thenReturn(false); // CAS失败

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.adjustBalance("user001", new BigDecimal("-50"), "扣款", "admin001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("并发"));
        }

        @Test
        @DisplayName("正常增加余额: 记录管理员调整流水")
        void normalAdd_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));

            ErrandRider updatedRider = new ErrandRider();
            updatedRider.setId("rider001");
            updatedRider.setBalance(new BigDecimal("150.00"));

            when(errandRiderService.getRiderByUserId("user001"))
                    .thenReturn(rider)
                    .thenReturn(updatedRider);
            when(errandRiderService.update(any(Wrapper.class))).thenReturn(true);
            doNothing().when(riderBalanceRecordService).save(any());

            assertDoesNotThrow(() ->
                    walletService.adjustBalance("user001", new BigDecimal("50"), "活动奖励", "admin001"));

            verify(riderBalanceRecordService).save(argThat((RiderBalanceRecord record) ->
                    record.getChangeType() == 4 && // 管理员调整
                    record.getAmount().compareTo(new BigDecimal("50")) == 0 &&
                    record.getBalanceAfter().compareTo(new BigDecimal("150.00")) == 0 &&
                    record.getDescription().contains("admin001") &&
                    record.getDescription().contains("活动奖励")));
        }

        @Test
        @DisplayName("正常扣减余额(amount为负): 记录流水")
        void normalDeduct_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));

            ErrandRider updatedRider = new ErrandRider();
            updatedRider.setId("rider001");
            updatedRider.setBalance(new BigDecimal("70.00"));

            when(errandRiderService.getRiderByUserId("user001"))
                    .thenReturn(rider)
                    .thenReturn(updatedRider);
            when(errandRiderService.update(any(Wrapper.class))).thenReturn(true);
            doNothing().when(riderBalanceRecordService).save(any());

            assertDoesNotThrow(() ->
                    walletService.adjustBalance("user001", new BigDecimal("-30"), "违规扣款", "admin001"));

            verify(riderBalanceRecordService).save(argThat((RiderBalanceRecord record) ->
                    record.getAmount().compareTo(new BigDecimal("-30")) == 0 &&
                    record.getBalanceAfter().compareTo(new BigDecimal("70.00")) == 0));
        }
    }

    // ==================== addBalanceInternal ====================

    @Nested
    @DisplayName("addBalanceInternal 内部余额入账")
    class AddBalanceInternalTests {

        @Test
        @DisplayName("骑手不存在时抛出NOT_FOUND")
        void riderNotFound_throwsException() {
            when(errandRiderService.getRiderByUserId("user001")).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.addBalanceInternal("user001", new BigDecimal("50"), "充值", "payment"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("入账后余额为负时抛出异常")
        void resultNegative_throwsException() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("10.00"));

            when(errandRiderService.getRiderByUserId("user001")).thenReturn(rider);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> walletService.addBalanceInternal("user001", new BigDecimal("-50"), "扣款", "system"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常入账: changeType=5(充值入账)+记录来源")
        void normalInternal_success() {
            ErrandRider rider = new ErrandRider();
            rider.setId("rider001");
            rider.setBalance(new BigDecimal("100.00"));

            ErrandRider updatedRider = new ErrandRider();
            updatedRider.setId("rider001");
            updatedRider.setBalance(new BigDecimal("200.00"));

            when(errandRiderService.getRiderByUserId("user001"))
                    .thenReturn(rider)
                    .thenReturn(updatedRider);
            when(errandRiderService.update(any(Wrapper.class))).thenReturn(true);
            doNothing().when(riderBalanceRecordService).save(any());

            assertDoesNotThrow(() ->
                    walletService.addBalanceInternal("user001", new BigDecimal("100"), "微信充值", "payment"));

            verify(riderBalanceRecordService).save(argThat((RiderBalanceRecord record) ->
                    record.getChangeType() == 5 && // 充值入账
                    record.getAmount().compareTo(new BigDecimal("100")) == 0 &&
                    record.getDescription().contains("payment") &&
                    record.getDescription().contains("微信充值")));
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
        verify(riderBalanceRecordService).pageByUser(anyInt(), anyInt(), any());
    }

    // ==================== getProfitRanking ====================

    @Nested
    @DisplayName("getProfitRanking 收益排行")
    class GetProfitRankingTests {

        @Test
        @DisplayName("指定schoolId时按学校过滤")
        void withSchoolId_filterBySchool() {
            Page<ErrandRider> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            when(errandRiderService.page(any(), any())).thenReturn(mockPage);

            Page<ErrandRider> result = walletService.getProfitRanking(5, 1, 10);

            assertNotNull(result);
            verify(errandRiderService).page(any(), any());
        }

        @Test
        @DisplayName("schoolId为null时返回全局排行")
        void nullSchoolId_globalRanking() {
            Page<ErrandRider> mockPage = new Page<>(1, 10);
            mockPage.setRecords(Collections.emptyList());
            when(errandRiderService.page(any(), any())).thenReturn(mockPage);

            Page<ErrandRider> result = walletService.getProfitRanking(null, 1, 10);

            assertNotNull(result);
            verify(errandRiderService).page(any(), any());
        }
    }
}
