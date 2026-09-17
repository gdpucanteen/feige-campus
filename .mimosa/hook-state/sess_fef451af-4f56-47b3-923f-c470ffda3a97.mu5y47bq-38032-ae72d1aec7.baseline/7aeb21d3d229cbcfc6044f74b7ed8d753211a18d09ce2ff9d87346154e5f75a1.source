package com.feige.service;

import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.social.service.LotteryService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.*;

/**
 * 覆盖接口 default 方法（纯委托分支）：
 * - LotteryService 的 6 个带 schoolId 的 default 方法
 * - PaymentService.handleRefundSuccess(4 参) default
 */
class InterfaceDefaultsCoverageTest {

    @Test
    void lotteryServiceDefaultsDelegate() {
        LotteryService svc = mock(LotteryService.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        // abstract 方法未 stub 时 CALLS_REAL_METHODS 返回默认值/空操作
        svc.participate("L1", "u1", 1);
        svc.drawLottery("L1", "u1", 1);
        svc.cancelLottery("L1", "u1", 1);
        svc.getLotteryByContentId("c1", 1);
        svc.getPrizes("L1", 1);
        svc.checkParticipated("L1", "u1", 1);
        verify(svc).participate("L1", "u1");
        verify(svc).drawLottery("L1", "u1");
        verify(svc).cancelLottery("L1", "u1");
        verify(svc).getLotteryByContentId("c1");
        verify(svc).getPrizes("L1");
        verify(svc).checkParticipated("L1", "u1");
    }

    @Test
    void paymentServiceRefundDefaultDelegates() {
        PaymentService svc = mock(PaymentService.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        svc.handleRefundSuccess("R1", true, new BigDecimal("10.00"), "OUT-1");
        verify(svc).handleRefundSuccess("R1", true);
    }
}
