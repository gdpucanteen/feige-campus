package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 功能B(二手发货单号): markDelivered 权限/状态/CAS/幂等测试。
 * 契约: 仅卖家本人 + orderState=2(已售出) + escrowState=0(托管中/已付款待发货)；
 * 同单号幂等成功；CAS 未命中拒绝。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SecondhandDeliveryTest extends MybatisPlusTestBase {

    @Mock private SecondhandMapper mapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private WalletService walletService;
    @Mock private PaymentCompensationService compensationService;
    @Mock private PaymentService paymentService;
    @Mock private WeChatSubscribeService subscribeService;
    @Mock private BlockRecordService blockRecordService;
    @Mock private InformService informService;
    @Mock private BusinessMetrics businessMetrics;

    private SecondhandServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new SecondhandServiceImpl(redisTemplate, walletService, compensationService,
                paymentService, subscribeService, blockRecordService, informService, businessMetrics);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    private Secondhand shippedOrder() {
        return new Secondhand().setId("o1").setPublisherId("seller")
                .setOrderState(2).setEscrowState(0);
    }

    @Test
    void rejectsBlankOrOversizedDeliveryNo() {
        assertThrows(BusinessException.class, () -> service.markDelivered("o1", "  ", "seller"));
        assertThrows(BusinessException.class, () -> service.markDelivered("o1", null, "seller"));
        assertThrows(BusinessException.class,
                () -> service.markDelivered("o1", "a".repeat(65), "seller"));
        // 合法边界: 64 字符通过参数校验（订单不存在时止步于 NOT_FOUND）
        when(mapper.selectById("o1")).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.markDelivered("o1", "a".repeat(64), "seller"));
        assertTrue(ex.getMessage().contains("不存在"));
    }

    @Test
    void rejectsNonSellerAndMissingOrder() {
        when(mapper.selectById("o1")).thenReturn(shippedOrder());
        // 非卖家本人
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.markDelivered("o1", "SF001", "buyer"));
        assertTrue(ex.getMessage().contains("卖家"));
        // 订单不存在
        when(mapper.selectById("o2")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.markDelivered("o2", "SF001", "seller"));
    }

    @Test
    void sameDeliveryNoIsIdempotentSuccessWithoutUpdate() {
        when(mapper.selectById("o1")).thenReturn(shippedOrder().setDeliveryNo("SF001"));
        // 同单号重复提交（回调重试/双击）: 幂等成功，不再发 UPDATE
        assertDoesNotThrow(() -> service.markDelivered("o1", " SF001 ", "seller"));
        verify(mapper, never()).update(any(), any());
    }

    @Test
    void casOnlyHitsPaidAndEscrowingState() {
        when(mapper.selectById("o1")).thenReturn(shippedOrder());
        when(mapper.update(any(), any())).thenReturn(0);

        // CAS 未命中（并发确认收货/退款已推进状态）: 拒绝并提示状态不允许
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.markDelivered("o1", "SF002", "seller"));
        assertTrue(ex.getMessage().contains("状态不允许"));

        // CAS 命中: 成功
        when(mapper.update(any(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.markDelivered("o1", "SF002", "seller"));
    }

    @Test
    void correctionAllowedWhileEscrowingOverwritesDeliveryNo() {
        when(mapper.selectById("o1")).thenReturn(shippedOrder().setDeliveryNo("SF001"));
        when(mapper.update(any(), any())).thenReturn(1);

        // 托管中更正单号: 允许（delivered_time 同步刷新）
        assertDoesNotThrow(() -> service.markDelivered("o1", "SF999", "seller"));
        verify(mapper).update(any(), any());
    }
}
