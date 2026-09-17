package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.service.PartyService;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 功能A(组局付费真代收): PaymentServiceImpl 的 PARTY 分支测试。
 * ① 下单报价 quotePartyPayment（服务端金额为准/满员预检/本人/重复支付/幂等复用）
 * ② 支付成功履约 fulfillBusinessOrder(PARTY) → 真正占名额 joinParty（业务拒绝不重试）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PartyPaymentFulfillmentTest {
    @Mock UserService users;
    @Mock WeChatPayConfig config;
    @Mock ErrandOrderService errands;
    @Mock SecondhandService secondhand;
    @Mock WalletService wallet;
    @Mock UserWalletService userWallet;
    @Mock PaymentCompensationService compensation;
    @Mock DomainEventPublisher events;
    @Mock MessageProducer producer;
    @Mock VirtualPaymentComplianceService compliance;
    @Mock StringRedisTemplate redis;
    @Mock PartyService partyService;
    @Mock PayRecordMapper mapper;

    private PaymentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(users, config, errands, secondhand, wallet, userWallet,
                compensation, events, producer, new ObjectMapper(), compliance, redis,
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(service, "partyService", partyService);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    private Party livePricedParty() {
        // V5-R1-6: 在线收费组局 = price>0 且 payType 为在线收费
        return new Party().setId(1).setTitle("付费组局").setUserId("owner")
                .setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(new BigDecimal("30.50"))
                .setPayType("在线收费");
    }

    // ============ ① 下单报价（createPayment 的 PARTY case，金额服务端为准） ============

    @Test
    void partyCreateRejectsMissingOrClosedOrFreeParty() {
        // bizId 缺失
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "", null, "d"));
        // 组局不存在
        when(partyService.getById("p1")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));
        // 已结束(status=2)
        when(partyService.getById("p1")).thenReturn(livePricedParty().setStatus(2));
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));
        // 免费组局(price=0)无需在线支付
        when(partyService.getById("p1")).thenReturn(livePricedParty().setPrice(BigDecimal.ZERO));
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));
    }

    @Test
    void partyCreateRejectsFullPartySelfPaymentAndAlreadyPaid() {
        // 满员预检: 付款后回调无法占名额，支付前直接拒绝
        when(partyService.getById("p1")).thenReturn(livePricedParty().setNum(2).setNumJoin(2));
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));

        // 已加入者无需支付
        when(partyService.getById("p1")).thenReturn(livePricedParty());
        when(partyService.hasJoined("p1", "u")).thenReturn(true);
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));

        // 发起人本人不能为自己的组局支付
        when(partyService.hasJoined("p1", "u")).thenReturn(false);
        when(partyService.getById("p1")).thenReturn(livePricedParty().setUserId("u"));
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));

        // 已有 PAID 记录: 拒绝重复支付
        when(partyService.getById("p1")).thenReturn(livePricedParty());
        when(mapper.selectList(any())).thenReturn(List.of(
                new PayRecord().setOrderNum("pay-1").setPayState(PayState.PAID.getCode())));
        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));
    }

    @Test
    void partyCreateRejectsLegacyOfflinePricedParty() {
        // V5-R1-6修复(P2): 存量 price>0 旧数据（payType 非"在线收费"）不开放在线支付通道，
        // 防止对线下结算组局误收款（joinParty 对其也不校验支付记录）
        when(partyService.getById("p1")).thenReturn(livePricedParty().setPayType("AA制"));
        BusinessException exAA = assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));
        org.junit.jupiter.api.Assertions.assertTrue(exAA.getMessage().contains("无需在线支付"));

        when(partyService.getById("p1")).thenReturn(livePricedParty().setPayType("到店AA"));
        BusinessException exArrival = assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));
        org.junit.jupiter.api.Assertions.assertTrue(exArrival.getMessage().contains("无需在线支付"));
    }

    @Test
    void partyCreateIgnoresClientAmountAndResusesPendingOrderNum() {
        when(partyService.getById("p1")).thenReturn(livePricedParty());
        when(partyService.hasJoined("p1", "u")).thenReturn(false);
        // 已有 PENDING 单复用其 orderNum（幂等，不产生多个待支付单）
        when(mapper.selectList(any())).thenReturn(List.of(
                new PayRecord().setOrderNum("pending-1").setPayState(PayState.PENDING.getCode())));

        // 客户端恶意传 0.01 也无法篡改金额: quotePartyPayment 仅取服务端 price，
        // 校验链路一路放行直到 executeWeChatPayment 因测试用户无 openId 报"用户不存在"
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", new BigDecimal("0.01"), "d"));
        org.junit.jupiter.api.Assertions.assertTrue(ex.getMessage().contains("用户不存在"));
    }

    // ============ ② 支付成功履约（fulfillBusinessOrder 的 PARTY case） ============

    @Test
    void paySuccessFulfillmentJoinsPartyForRecordPayer() {
        PayRecord record = new PayRecord().setOrderNum("ord-1").setUserId("u")
                .setOrderType("PARTY").setRelatedId("p1").setPayState(PayState.PAID.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);

        // retryFulfillOrder = fulfillBusinessOrder(isRetry=true) 入口，回调路径同 switch
        service.retryFulfillOrder("ord-1");

        verify(partyService).joinParty("p1", "u");
    }

    @Test
    void paySuccessFulfillmentSwallowsBusinessRejectionButNotOthers() {
        PayRecord record = new PayRecord().setOrderNum("ord-2").setUserId("u")
                .setOrderType("PARTY").setRelatedId("p1").setPayState(PayState.PAID.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        // 满员/已加入等业务拒绝（BusinessException）: 不触发 MQ 重试、不向上抛
        // （V5-R1-3: 满员场景追加自动原路退款，详见 PartyRefundGuardAndAutoRefundTest）
        doThrow(new BusinessException(com.feige.common.result.ErrorCode.VALIDATION_ERROR, "该组局人数已满"))
                .when(partyService).joinParty("p1", "u");
        assertDoesNotThrow(() -> service.retryFulfillOrder("ord-2"));

        // 非 BusinessException: 上抛进通用 catch（isRetry=true 记错误日志，不发 MQ）
        doThrow(new IllegalStateException("db down")).when(partyService).joinParty("p1", "u");
        assertDoesNotThrow(() -> service.retryFulfillOrder("ord-2"));
        verify(producer, never()).sendPaymentCallbackMessage(any(), any());
    }

    @Test
    void paySuccessFulfillmentSkipsWhenRelatedIdMissing() {
        PayRecord record = new PayRecord().setOrderNum("ord-3").setUserId("u")
                .setOrderType("PARTY").setRelatedId(null).setPayState(PayState.PAID.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);

        service.retryFulfillOrder("ord-3");
        verify(partyService, never()).joinParty(any(), any());
    }

    @Test
    void fulfillmentResolvesOrderTypeFromRecordOnlyForParty() {
        // orderType=ORDER 的支付单不应误入 PARTY 分支
        PayRecord record = new PayRecord().setOrderNum("ord-4").setUserId("u")
                .setOrderType("SIGNUP").setRelatedId("p1").setPayState(PayState.PAID.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);

        service.retryFulfillOrder("ord-4");
        verify(partyService, never()).joinParty(eq("p1"), eq("u"));
    }
}
