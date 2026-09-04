package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.entity.RiderBalanceRecord;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.web.controller.WalletController.WithdrawRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("钱包控制器测试")
class WalletControllerTest {

    @Mock private WalletService walletService;
    @InjectMocks private WalletController controller;
    private SecurityContext originalContext;

    @BeforeEach void saveContext() { originalContext = SecurityContextHolder.getContext(); }
    @AfterEach void restoreContext() { SecurityContextHolder.setContext(originalContext); }

    private void setAdminContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
    }

    private void setUserContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "user", null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        ctx.setAuthentication(auth);
        SecurityContextHolder.setContext(ctx);
    }

    @Test
    @DisplayName("获取余额-正常应返回金额")
    void testGetBalance_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(walletService.getBalance("user001")).thenReturn(new BigDecimal("100.50"));
        CommonResult<BigDecimal> result = controller.getBalance(request);
        assertEquals(200, result.getCode());
        assertEquals(new BigDecimal("100.50"), result.getData());
    }

    @Test
    @DisplayName("提现-正常应成功")
    void testWithdraw_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        RiderBalanceRecord record = new RiderBalanceRecord();
        when(walletService.withdraw("user001", new BigDecimal("50.00"), "提现")).thenReturn(record);
        WithdrawRequest req = new WithdrawRequest();
        req.setAmount(new BigDecimal("50.00"));
        req.setDescription("提现");
        CommonResult<RiderBalanceRecord> result = controller.withdraw(req, request);
        assertEquals(200, result.getCode());
        assertEquals("提现申请成功", result.getMessage());
    }

    @Test
    @DisplayName("提现-金额为0应抛出异常")
    void testWithdraw_amountZero_throwException() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        WithdrawRequest req = new WithdrawRequest();
        req.setAmount(BigDecimal.ZERO);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.withdraw(req, request));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("提现金额必须大于0"));
    }

    @Test
    @DisplayName("提现-金额为null应抛出异常")
    void testWithdraw_amountNull_throwException() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        WithdrawRequest req = new WithdrawRequest();
        req.setAmount(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.withdraw(req, request));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("提现-金额超过10000应抛出异常")
    void testWithdraw_amountTooLarge_throwException() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        WithdrawRequest req = new WithdrawRequest();
        req.setAmount(new BigDecimal("10001"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.withdraw(req, request));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("不能超过10000"));
    }

    @Test
    @DisplayName("提现-金额等于10000应成功")
    void testWithdraw_amountMax_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(walletService.withdraw(eq("user001"), eq(new BigDecimal("10000")), any())).thenReturn(new RiderBalanceRecord());
        WithdrawRequest req = new WithdrawRequest();
        req.setAmount(new BigDecimal("10000"));
        CommonResult<RiderBalanceRecord> result = controller.withdraw(req, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("余额流水-查看自己应成功")
    void testGetRecords_self() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<RiderBalanceRecord> page = new Page<>(1, 10);
        page.setRecords(List.of(new RiderBalanceRecord()));
        page.setTotal(1);
        when(walletService.pageRecords(1, 10, "user001")).thenReturn(page);
        CommonResult<PageResult<RiderBalanceRecord>> result = controller.getRecords(1, 10, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("累计收益-返回服务端聚合金额")
    void testGetIncomeTotal() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(walletService.getIncomeTotal("user001")).thenReturn(new BigDecimal("123.45"));
        CommonResult<BigDecimal> result = controller.getIncomeTotal(request);
        assertEquals(200, result.getCode());
        assertEquals(new BigDecimal("123.45"), result.getData());
    }

    @Test
    @DisplayName("余额流水-管理员查看他人应成功")
    void testGetRecords_adminViewOther() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("admin001");
        Page<RiderBalanceRecord> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(walletService.pageRecords(1, 10, "user002")).thenReturn(page);
        CommonResult<PageResult<RiderBalanceRecord>> result = controller.getRecords(1, 10, "user002", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("余额流水-普通用户查看他人应被拒绝")
    void testGetRecords_userViewOther_forbidden() {
        setUserContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        CommonResult<PageResult<RiderBalanceRecord>> result = controller.getRecords(1, 10, "user002", request);
        assertEquals(ErrorCode.FORBIDDEN.getCode(), result.getCode());
        assertTrue(result.getMessage().contains("无权查看他人流水"));
    }

    @Test
    @DisplayName("余额流水-空targetUserId应查看自己")
    void testGetRecords_emptyTarget() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<RiderBalanceRecord> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(walletService.pageRecords(1, 10, "user001")).thenReturn(page);
        CommonResult<PageResult<RiderBalanceRecord>> result = controller.getRecords(1, 10, "", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("管理员调整余额-正常应成功")
    void testAdjustBalance_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("admin001");
        doNothing().when(walletService).adjustBalance("user001", new BigDecimal("100"), "充值", "admin001");
        CommonResult<Void> result = controller.adjustBalance("user001", new BigDecimal("100"), "充值", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("收益排行榜-正常应返回数据")
    void testProfitRanking_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        Page<ErrandRider> page = new Page<>(1, 20);
        page.setRecords(List.of(new ErrandRider()));
        page.setTotal(1);
        when(walletService.getProfitRanking(1, 1, 20)).thenReturn(page);
        CommonResult<PageResult<ErrandRider>> result = controller.profitRanking(1, 1, 20, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("收益排行榜-跨校应被拒绝")
    void testProfitRanking_crossSchool_forbidden() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        CommonResult<PageResult<ErrandRider>> result = controller.profitRanking(1, 1, 20, request);
        assertEquals(ErrorCode.FORBIDDEN.getCode(), result.getCode());
    }

    @Test
    @DisplayName("收益排行榜-schoolId为null应正常查询")
    void testProfitRanking_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        Page<ErrandRider> page = new Page<>(1, 20);
        page.setRecords(List.of());
        page.setTotal(0);
        when(walletService.getProfitRanking(null, 1, 20)).thenReturn(page);
        CommonResult<PageResult<ErrandRider>> result = controller.profitRanking(null, 1, 20, request);
        assertEquals(200, result.getCode());
    }
}
