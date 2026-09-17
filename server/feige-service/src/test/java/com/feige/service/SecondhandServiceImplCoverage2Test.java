package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.InformService;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * SecondhandServiceImpl 剩余缺口覆盖
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SecondhandServiceImplCoverage2Test extends MybatisPlusTestBase {
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private WalletService walletService;
    @Mock private PaymentCompensationService paymentCompensationService;
    @Mock private PaymentService paymentService;
    @Mock private WeChatSubscribeService subscribeService;
    @Mock private BlockRecordService blockRecordService;
    @Mock private InformService informService;
    @Mock private BusinessMetrics businessMetrics;
    @Mock private EsSearchService esSearchService;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private SecondhandMapper secondhandMapper;

    private SecondhandServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new SecondhandServiceImpl(redisTemplate, walletService, paymentCompensationService,
                paymentService, subscribeService, blockRecordService, informService, businessMetrics));
        ReflectionTestUtils.setField(service, "baseMapper", secondhandMapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(secondhandMapper.update(isNull(), any())).thenReturn(1);
        lenient().doReturn(0).when(paymentService).refundWithOrderNum(any(), anyString());
    }

    private Secondhand item(String id, int orderState, int escrowState) {
        return new Secondhand().setId(id).setOrderState(orderState).setEscrowState(escrowState)
                .setPublisherId("seller").setApplicantId("buyer")
                .setOrderTitle("t").setOrderContent("c")
                .setOrderCost(new BigDecimal("10")).setOrderPayNumber("pay123")
                .setSchoolId(1).setCreateTime(LocalDateTime.now()).setUpdateTime(LocalDateTime.now());
    }

    @Test
    void updateStatus_validationBranches() {
        doReturn(null).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.updateStatus("x", 1, "u"));
        doReturn(item("x", 0, 0).setPublisherId("other")).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.updateStatus("x", 1, "u"));
        doReturn(item("x", 0, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.updateStatus("x", -1, "seller"));
        service.updateStatus("x", 0, "seller");
        service.updateStatus("x", 1, "seller");
        service.updateStatus("x", 2, "seller");
        service.updateStatus("x", 3, "seller");
        // BUG-5: 预订态无在途支付(orderPayNumber为空)时允许 1→0 / 1→2
        doReturn(item("x", 1, 0).setOrderPayNumber(null)).when(service).getById("x");
        service.updateStatus("x", 0, "seller");
        service.updateStatus("x", 2, "seller");
        doReturn(item("x", 3, 0)).when(service).getById("x");
        service.updateStatus("x", 0, "seller");
    }

    @Test
    void updateStatus_blocksInFlightPaymentReservationRelease() {
        // BUG-5: 在途支付的预订(orderState=1 且 orderPayNumber 非空)禁止手动释放/转 sold
        doReturn(item("x", 1, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.updateStatus("x", 0, "seller"));
        assertThrows(BusinessException.class, () -> service.updateStatus("x", 2, "seller"));
        verify(secondhandMapper, never()).update(isNull(), any());
    }

    @Test
    void updateStatus_invalidTransitionsAndCasFailure() {
        doReturn(item("x", 2, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.updateStatus("x", 0, "seller"));
        doReturn(item("x", 1, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.updateStatus("x", 3, "seller"));
        doReturn(item("x", 0, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.updateStatus("x", 4, "seller"));
        when(secondhandMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.updateStatus("x", 1, "seller"));
    }

    @Test
    void incrementViewCount_coverCountBranches() {
        doReturn(null).when(service).getById("n");
        service.incrementViewCount("n");
        doReturn(item("y", 0, 0).setSchoolId(null)).when(service).getById("y");
        when(valueOperations.increment(anyString())).thenReturn(1L);
        service.incrementViewCount("y");
        verify(redisTemplate).expire(anyString(), any(Duration.class));
        when(valueOperations.increment(anyString())).thenReturn(10L);
        service.incrementViewCount("y");
        verify(service).update(any());
        when(valueOperations.increment(anyString())).thenReturn(null);
        service.incrementViewCount("y");
    }

    @Test
    void incrementViewCount_withUserDedup() {
        service.incrementViewCount("n", null);
        service.incrementViewCount("n", "");
        doReturn(null).when(service).getById("n");
        service.incrementViewCount("n", "u");
        doReturn(item("y", 0, 0)).when(service).getById("y");
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        service.incrementViewCount("y", "u");
        verify(valueOperations, never()).increment(anyString());
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(valueOperations.increment(anyString())).thenReturn(1L);
        service.incrementViewCount("y", "u");
        verify(redisTemplate).expire(anyString(), any(Duration.class));
    }

    @Test
    void requestRefund_branches() {
        doReturn(null).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.requestRefund("x", "buyer", "r"));
        doReturn(item("x", 0, 0).setApplicantId("other")).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.requestRefund("x", "buyer", "r"));
        doReturn(item("x", 0, 1)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.requestRefund("x", "buyer", "r"));
        doReturn(item("x", 0, 0).setEscrowState(null)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.requestRefund("x", "buyer", "r"));
        doReturn(item("x", 0, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.requestRefund("x", "buyer", ""));
        when(secondhandMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.requestRefund("x", "buyer", "r"));
        when(secondhandMapper.update(isNull(), any())).thenReturn(1);
        doThrow(new RuntimeException("notify down")).when(subscribeService)
                .sendFinishRemind(anyString(), anyString(), anyString(), anyString());
        service.requestRefund("x", "buyer", "r");
        doReturn(false).when(subscribeService).sendFinishRemind(anyString(), anyString(), anyString(), anyString());
        service.requestRefund("x", "buyer", "r");
    }

    @Test
    void approveRefund_branches() {
        doReturn(null).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.approveRefund("x", "seller"));
        doReturn(item("x", 0, 3).setPublisherId("other")).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.approveRefund("x", "seller"));
        doReturn(item("x", 0, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.approveRefund("x", "seller"));
        doReturn(item("x", 0, 3).setOrderPayNumber("")).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.approveRefund("x", "seller"));
        doReturn(item("x", 0, 3)).when(service).getById("x");
        doThrow(new RuntimeException("wx refund down")).when(paymentService).refundWithOrderNum(any(), anyString());
        assertThrows(BusinessException.class, () -> service.approveRefund("x", "seller"));
        doReturn(0).when(paymentService).refundWithOrderNum(any(), anyString());
        when(secondhandMapper.update(isNull(), any())).thenReturn(0);
        // V3-R1-2配套: 渠道退款未受理(返回0)不得置"已退款" — 提前抛业务异常
        assertThrows(BusinessException.class, () -> service.approveRefund("x", "seller"));
        doReturn(1).when(paymentService).refundWithOrderNum(any(), anyString());
        when(secondhandMapper.update(isNull(), any())).thenReturn(1);
        doThrow(new RuntimeException("notify down")).when(subscribeService)
                .sendFinishRemind(anyString(), anyString(), anyString(), anyString());
        service.approveRefund("x", "seller");
    }

    @Test
    void rejectRefund_branches() {
        doReturn(null).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.rejectRefund("x", "seller", "r"));
        doReturn(item("x", 0, 3).setPublisherId("other")).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.rejectRefund("x", "seller", "r"));
        doReturn(item("x", 0, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.rejectRefund("x", "seller", "r"));
        doReturn(item("x", 0, 3)).when(service).getById("x");
        when(secondhandMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.rejectRefund("x", "seller", "r"));
        when(secondhandMapper.update(isNull(), any())).thenReturn(1);
        service.rejectRefund("x", "seller", "r");
    }

    @Test
    void esSearch_esAvailableAndFallback() {
        ReflectionTestUtils.setField(service, "esSearchService", esSearchService);
        when(esSearchService.isAvailable()).thenReturn(true);
        when(esSearchService.searchSecondhand(anyString(), anyInt(), anyInt(), anyInt()))
                .thenReturn(List.of(item("e", 0, 0)));
        assertEquals(1, service.esSearch("k", 1, 0, 10).size());

        when(esSearchService.isAvailable()).thenReturn(false);
        doReturn(new Page<Secondhand>(1, 10).setRecords(List.of(item("d", 0, 0))))
                .doReturn(new Page<Secondhand>(1, 10).setRecords(List.of(item("d", 0, 0))))
                .doReturn(new Page<Secondhand>(1, 10).setRecords(List.of()))
                .when(service).page(any(Page.class), any(LambdaQueryWrapper.class));
        assertEquals(1, service.esSearch("k", 1, 0, 10).size());
        assertEquals(1, service.esSearch("k", 0, 0, 10).size());
        assertEquals(0, service.esSearch("k", 1, 0, 10).size());
    }

    @Test
    void bumpItem_branches() {
        doReturn(null).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.bumpItem("x", "seller"));
        doReturn(item("x", 0, 0).setPublisherId("other")).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.bumpItem("x", "seller"));
        doReturn(item("x", 1, 0)).when(service).getById("x");
        assertThrows(BusinessException.class, () -> service.bumpItem("x", "seller"));
        doReturn(item("x", 0, 0)).when(service).getById("x");
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        assertFalse(service.bumpItem("x", "seller"));
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        assertTrue(service.bumpItem("x", "seller"));
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(null);
        assertFalse(service.bumpItem("x", "seller"));
    }

    @Test
    void getPriceSuggestion_emptyAndPopulated() {
        List<Secondhand> populated = List.of(
                item("a", 0, 1).setOrderCost(new BigDecimal("20")),
                item("b", 0, 1).setOrderCost(new BigDecimal("10")),
                item("c", 0, 1).setOrderCost(new BigDecimal("30")),
                item("d", 0, 1).setOrderCost(null));
        doReturn(List.of()).doReturn(populated).doReturn(List.of())
                .when(service).list(any(LambdaQueryWrapper.class));

        var empty = service.getPriceSuggestion("kind", 1);
        assertEquals(0, empty.get("sampleSize"));

        var result = service.getPriceSuggestion("kind", 1);
        assertEquals(3, result.get("sampleSize"));
        assertEquals(new BigDecimal("20.00"), result.get("median"));
        assertEquals(new BigDecimal("10.00"), result.get("min"));
        assertEquals(new BigDecimal("30.00"), result.get("max"));

        var emptyKind = service.getPriceSuggestion("", 0);
        assertEquals(0, emptyKind.get("sampleSize"));
    }
}
