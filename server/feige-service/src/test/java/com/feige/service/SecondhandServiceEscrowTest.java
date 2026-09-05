package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.InformService;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SecondhandServiceEscrowTest extends MybatisPlusTestBase {
    @Mock private SecondhandMapper mapper;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private WalletService wallet;
    @Mock private PaymentCompensationService compensation;
    @Mock private PaymentService payment;
    @Mock private WeChatSubscribeService subscribe;
    @Mock private BlockRecordService blockRecord;
    @Mock private InformService inform;
    @Mock private BusinessMetrics metrics;

    private SecondhandServiceImpl service;

    @BeforeEach
    void setUp() {
        service = org.mockito.Mockito.spy(new SecondhandServiceImpl(redis, wallet, compensation, payment, subscribe,
                blockRecord, inform, metrics));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void confirmReceiptValidatesBuyerEscrowAndReleasesFunds() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer")
                .setPublisherId("seller").setOrderTitle("book").setOrderCost(new BigDecimal("12.50"))
                .setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.confirmReceipt("i1", "buyer");
        verify(wallet).addBalanceInternal(eq("seller"), eq(new BigDecimal("12.50")), anyString(), eq("SECONDHAND_ESCROW"));
        verify(subscribe).sendFinishRemind(eq("seller"), anyString(), anyString(), anyString());

        item.setEscrowState(1);
        assertThrows(BusinessException.class, () -> service.confirmReceipt("i1", "buyer"));
        assertThrows(BusinessException.class, () -> service.confirmReceipt("i1", "other"));
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.confirmReceipt("missing", "buyer"));
    }

    @Test
    void confirmReceiptRecordsCompensationWhenWalletFails() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer")
                .setPublisherId("seller").setOrderCost(BigDecimal.ONE).setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new RuntimeException("wallet down")).when(wallet)
                .addBalanceInternal(anyString(), any(), anyString(), eq("SECONDHAND_ESCROW"));
        service.confirmReceipt("i1", "buyer");
        verify(compensation).recordCompensation(eq("i1"), eq("seller"), eq(BigDecimal.ONE),
                eq("ESCROW_RELEASE"), eq("i1"), anyString());
    }

    @Test
    void confirmReceiptDoesNotReleaseFundsWhenEscrowCasLosesTheRace() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer")
                .setPublisherId("seller").setOrderCost(BigDecimal.ONE).setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.confirmReceipt("i1", "buyer"));

        org.mockito.Mockito.verifyNoInteractions(wallet, compensation, subscribe);
    }

    @Test
    void scheduledEscrowAndReleaseJobsReturnAffectedCounts() {
        Secondhand escrow = new Secondhand().setId("i1").setPublisherId("seller")
                .setOrderCost(BigDecimal.TEN).setEscrowState(0).setOrderState(2);
        doReturn(List.of()).when(service).list(any(LambdaQueryWrapper.class));
        assertEquals(0, service.autoConfirmEscrow());
        doReturn(List.of(escrow)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertEquals(1, service.autoConfirmEscrow());
        verify(wallet).addBalanceInternal(eq("seller"), eq(BigDecimal.TEN), anyString(), eq("SECONDHAND_ESCROW_AUTO"));

        Secondhand pending = new Secondhand().setId("i2").setOrderState(1).setEscrowState(null)
                .setApplicantId("buyer");
        doReturn(List.of(pending)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertEquals(1, service.releaseExpiredOrders());
    }

    @Test
    void automaticEscrowConfirmationRecordsCompensationWhenSellerPayoutFails() {
        Secondhand escrow = new Secondhand().setId("i1").setPublisherId("seller")
                .setOrderCost(BigDecimal.TEN).setEscrowState(0).setOrderState(2);
        doReturn(List.of(escrow)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new RuntimeException("wallet down")).when(wallet)
                .addBalanceInternal(anyString(), any(), anyString(), eq("SECONDHAND_ESCROW_AUTO"));

        assertEquals(1, service.autoConfirmEscrow());

        verify(compensation).recordCompensation(eq("i1"), eq("seller"), eq(BigDecimal.TEN),
                eq("ESCROW_RELEASE"), eq("i1"), anyString());
    }

    @Test
    void refundLifecycleValidatesRolesAndCallsPaymentProvider() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer").setPublisherId("seller")
                .setOrderTitle("book").setOrderCost(BigDecimal.TEN).setOrderPayNumber("pay-1")
                .setOrderState(2).setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.requestRefund("i1", "buyer", "not as described");
        verify(subscribe).sendFinishRemind(eq("seller"), anyString(), anyString(), anyString());

        item.setEscrowState(3);
        service.approveRefund("i1", "seller");
        verify(payment).refundWithOrderNum(eq(BigDecimal.TEN), eq("pay-1"));
        service.rejectRefund("i1", "seller", "evidence insufficient");

        item.setEscrowState(0);
        assertThrows(BusinessException.class, () -> service.requestRefund("i1", "other", "reason"));
        assertThrows(BusinessException.class, () -> service.requestRefund("i1", "buyer", ""));
        item.setEscrowState(3);
        item.setOrderPayNumber("");
        assertThrows(BusinessException.class, () -> service.approveRefund("i1", "seller"));
        assertThrows(BusinessException.class, () -> service.rejectRefund("i1", "other", "reason"));
    }

    @Test
    void autoApproveRefundSkipsMissingPayNumberAndCountsSuccessfulCas() {
        Secondhand missing = new Secondhand().setId("i1").setEscrowState(3).setOrderPayNumber("");
        Secondhand valid = new Secondhand().setId("i2").setEscrowState(3).setOrderPayNumber("pay-2")
                .setOrderCost(BigDecimal.ONE);
        doReturn(List.of(missing, valid)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertEquals(1, service.autoApproveRefund());
        verify(payment).refundWithOrderNum(eq(BigDecimal.ONE), eq("pay-2"));

        doThrow(new RuntimeException("refund down")).when(payment).refundWithOrderNum(any(), eq("pay-2"));
        assertEquals(0, service.autoApproveRefund());
    }

    @Test
    void favoriteLifecycleUsesRedisKeysAndScanFallback() throws Exception {
        when(redis.hasKey("feige:secondhand:fav:u1:i1")).thenReturn(false, true, false);
        when(values.increment("feige:secondhand:favcount:i1")).thenReturn(1L);
        assertTrue(service.toggleFavorite("i1", "u1"));
        assertFalse(service.toggleFavorite("i1", "u1"));
        assertFalse(service.isFavorited("i1", "u1"));
        verify(redis).delete("feige:secondhand:fav:u1:i1");

        Cursor<String> cursor = org.mockito.Mockito.mock(Cursor.class);
        when(redis.scan(any())).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(false);
        assertEquals(0, service.pageUserFavorites(1, 10, "u1").getRecords().size());
        doThrow(new RuntimeException("scan down")).when(redis).scan(any());
        assertEquals(0, service.pageUserFavorites(1, 10, "u1").getRecords().size());
    }
}
