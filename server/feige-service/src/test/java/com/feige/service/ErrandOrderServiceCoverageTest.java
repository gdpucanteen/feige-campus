package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.entity.ErrandRating;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.errand.mapper.ErrandRatingMapper;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.errand.service.impl.ErrandOrderServiceImpl;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ErrandOrderServiceCoverageTest extends MybatisPlusTestBase {
    @Mock private ErrandOrderMapper orderMapper;
    @Mock private ErrandRatingMapper ratingMapper;
    @Mock private WalletService walletService;
    @Mock private MessageProducer messageProducer;
    @Mock private ErrandRiderService errandRiderService;
    @Mock private PaymentService paymentService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    private ErrandOrderServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ErrandOrderServiceImpl(walletService, messageProducer, ratingMapper);
        ReflectionTestUtils.setField(service, "baseMapper", orderMapper);
        ReflectionTestUtils.setField(service, "errandRiderService", errandRiderService);
        ReflectionTestUtils.setField(service, "paymentService", paymentService);
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        // BUG-9: rateErrand 的 Redis 幂等占位默认放行
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        // BUG-4: 接单/结算的骑手资质默认通过（订单 applicantId 固定为 rider）
        lenient().when(errandRiderService.getRiderByUserId("rider"))
                .thenReturn(new ErrandRider().setId("rider-1").setUserId("rider").setAuditState(1).setIsBanned(0));
        // BUG-1: confirmFinish 支付校验默认命中（relatedId 反查，金额与订单一致）
        lenient().when(paymentService.getOne(any(), anyBoolean())).thenAnswer(inv -> new PayRecord()
                .setOrderNum("pay-o1").setRelatedId("o1").setOrderType("ORDER")
                .setPayState(PayState.PAID.getCode()).setAmount(new BigDecimal("8.80")));
    }

    private ErrandOrder order(int state) {
        return new ErrandOrder().setId("o1").setOrderTitle("delivery").setOrderCost(new BigDecimal("8.80"))
                .setPublisherId("publisher").setApplicantId("rider").setOrderState(state).setSchoolId(1);
    }

    @Test
    void pagingAndDetailsDelegateWithFilters() {
        Page<ErrandOrder> page = new Page<>(1, 10);
        when(orderMapper.selectPage(any(), any())).thenReturn(page);
        assertSame(page, service.pageErrandList(1, 10, 1, "delivery"));
        assertSame(page, service.pageErrandList(2, 5, 1, null));
        assertSame(page, service.pageMyErrand(1, 10, "u1", 0));
        assertSame(page, service.pageMyErrand(1, 10, "u1", 1));
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.PENDING.getCode()));
        assertNotNull(service.getErrandDetail("o1"));
        when(orderMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.getErrandDetail("missing"));
    }

    @Test
    void acceptErrandCoversOwnershipNotFoundCasAndSuccess() {
        when(orderMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.acceptErrand("missing", "rider"));
        when(orderMapper.selectById("self")).thenReturn(order(0));
        assertThrows(BusinessException.class, () -> service.acceptErrand("self", "publisher"));

        when(orderMapper.selectById("race")).thenReturn(order(0), null);
        when(orderMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.acceptErrand("race", "rider"));

        when(orderMapper.selectById("accepted")).thenReturn(order(0), order(2));
        assertThrows(BusinessException.class, () -> service.acceptErrand("accepted", "rider"));

        when(orderMapper.selectById("ok")).thenReturn(order(0));
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.acceptErrand("ok", "rider"));
    }

    @Test
    void confirmFinishPaysRiderAndQueuesCompensationOnFailure() {
        when(orderMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.confirmFinish("missing", "publisher"));
        when(orderMapper.selectById("forbidden")).thenReturn(order(2));
        assertThrows(BusinessException.class, () -> service.confirmFinish("forbidden", "other"));
        when(orderMapper.selectById("wrong")).thenReturn(order(0));
        assertThrows(BusinessException.class, () -> service.confirmFinish("wrong", "publisher"));

        when(orderMapper.selectById("cas")).thenReturn(order(2));
        when(orderMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.confirmFinish("cas", "publisher"));

        ErrandOrder success = order(2);
        when(orderMapper.selectById("success")).thenReturn(success);
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        service.confirmFinish("success", "publisher");
        verify(walletService).addIncome(eq("rider"), eq("o1"), eq(new BigDecimal("8.80")), contains("delivery"));

        ErrandOrder failed = order(2);
        when(orderMapper.selectById("failed")).thenReturn(failed);
        doThrow(new IllegalStateException("wallet down")).when(walletService)
                .addIncome(anyString(), anyString(), any(), anyString());
        service.confirmFinish("failed", "publisher");
        verify(messageProducer).sendPaymentCallbackMessage("o1", "RIDER_INCOME_COMPENSATE");

        doThrow(new IllegalStateException("mq down")).when(messageProducer)
                .sendPaymentCallbackMessage(anyString(), anyString());
        assertDoesNotThrow(() -> service.confirmFinish("failed", "publisher"));
    }

    @Test
    void cancelAndAppealEnforcePermissionsStatesAndCas() {
        when(orderMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.cancelErrand("missing", "publisher"));
        when(orderMapper.selectById("other")).thenReturn(order(0));
        assertThrows(BusinessException.class, () -> service.cancelErrand("other", "other"));
        when(orderMapper.selectById("finished")).thenReturn(order(5));
        assertThrows(BusinessException.class, () -> service.cancelErrand("finished", "publisher"));
        when(orderMapper.selectById("cancel-race")).thenReturn(order(0));
        when(orderMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.cancelErrand("cancel-race", "publisher"));
        when(orderMapper.selectById("cancel-ok")).thenReturn(order(2));
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.cancelErrand("cancel-ok", "publisher"));

        when(orderMapper.selectById("appeal-missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.appealErrand("appeal-missing", "publisher", "x"));
        when(orderMapper.selectById("appeal-forbidden")).thenReturn(order(2));
        assertThrows(BusinessException.class, () -> service.appealErrand("appeal-forbidden", "other", "x"));
        when(orderMapper.selectById("appeal-invalid")).thenReturn(order(0));
        assertThrows(BusinessException.class, () -> service.appealErrand("appeal-invalid", "publisher", "x"));
        when(orderMapper.selectById("appeal-race")).thenReturn(order(2));
        when(orderMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.appealErrand("appeal-race", "publisher", "x"));
        when(orderMapper.selectById("appeal-ok")).thenReturn(order(5));
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.appealErrand("appeal-ok", "publisher", "bad rider"));
        assertDoesNotThrow(() -> service.appealErrand("appeal-ok", "rider", "bad rider"));
    }

    @Test
    void internalStatusAndAssignmentValidateTransitions() {
        when(orderMapper.selectById("missing")).thenReturn(null);
        assertFalse(service.updateErrandStatus("missing", 1));
        when(orderMapper.selectById("illegal")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        assertThrows(BusinessException.class, () -> service.updateErrandStatus("illegal", 1));
        when(orderMapper.selectById("bad-target")).thenReturn(order(ErrandOrderState.PENDING.getCode()));
        assertThrows(BusinessException.class, () -> service.updateErrandStatus("bad-target", 5));
        when(orderMapper.selectById("cas-fail")).thenReturn(order(0));
        when(orderMapper.update(isNull(), any())).thenReturn(0);
        assertFalse(service.updateErrandStatus("cas-fail", 1));
        when(orderMapper.selectById("status-ok")).thenReturn(order(0));
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        assertTrue(service.updateErrandStatus("status-ok", 1));

        when(orderMapper.selectById("assign-missing")).thenReturn(null);
        assertFalse(service.assignRider("assign-missing", "rider"));
        when(orderMapper.selectById("assign-race")).thenReturn(order(0));
        when(orderMapper.update(isNull(), any())).thenReturn(0);
        assertFalse(service.assignRider("assign-race", "rider"));
        when(orderMapper.selectById("assign-ok")).thenReturn(order(0));
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        assertTrue(service.assignRider("assign-ok", "rider"));
    }

    @Test
    void expirationAndRatingsCoverSuccessAndValidation() {
        when(orderMapper.selectList(any())).thenReturn(List.of());
        assertEquals(0, service.cancelExpiredOrders());
        ErrandOrder first = order(0).setId("o1");
        ErrandOrder second = order(0).setId("o2");
        when(orderMapper.selectList(any())).thenReturn(List.of(first, second));
        when(orderMapper.update(isNull(), any())).thenReturn(1, 0);
        assertEquals(1, service.cancelExpiredOrders());

        when(orderMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.rateErrand("missing", "publisher", 5, null, null));
        when(orderMapper.selectById("forbidden")).thenReturn(order(5));
        assertThrows(BusinessException.class, () -> service.rateErrand("forbidden", "other", 5, null, null));
        when(orderMapper.selectById("unfinished")).thenReturn(order(2));
        assertThrows(BusinessException.class, () -> service.rateErrand("unfinished", "publisher", 5, null, null));
        when(orderMapper.selectById("bad-score")).thenReturn(order(5));
        assertThrows(BusinessException.class, () -> service.rateErrand("bad-score", "publisher", 0, null, null));
        when(orderMapper.selectById("duplicate")).thenReturn(order(5));
        when(ratingMapper.selectOne(any())).thenReturn(new ErrandRating());
        assertThrows(BusinessException.class, () -> service.rateErrand("duplicate", "publisher", 5, null, null));

        when(orderMapper.selectById("rated")).thenReturn(order(5));
        when(ratingMapper.selectOne(any())).thenReturn(null);
        when(ratingMapper.insert(any(ErrandRating.class))).thenReturn(1);
        ErrandRating rating = service.rateErrand("rated", "publisher", 4, "fast", "good");
        assertEquals("rider", rating.getRateeId());
        assertEquals(4, rating.getScore());
        // BUG-9: 评价联动骑手评分（骑手均分改为 double 计算，传入 4.0）
        verify(errandRiderService).updateRating(eq("rider-1"), eq(4.0d));
        List<ErrandRating> ratings = List.of(rating);
        when(ratingMapper.selectList(any())).thenReturn(ratings);
        assertSame(ratings, service.getRatingsByOrderId("rated"));
    }
}
