package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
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
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 第五轮复审(V5-R1)修复专项:
 * ① [P1 V5-R1-1] validateBusinessStateForRefund 增 PARTY 分支 — 已加入组局拒绝用户通道自助退款
 *    （防"支付→占名额→退款→席位保留"白嫖），未占名额(支付后未入局竞态)允许退，非 PARTY 不受影响；
 * ② [P2 V5-R1-3] 回调履约满员/已关闭自动原路退款（调既有 2 参 refundWithOrderNum），失败落补偿表；
 * ③ [P2 V5-R1-4] PARTY 下单 Redis SETNX 并发互斥（key=pay:create:PARTY:{partyId}:{userId}, 30s TTL）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class PartyRefundGuardAndAutoRefundTest extends MybatisPlusTestBase {

    @Mock private PayRecordMapper mapper;
    @Mock private UserService userService;
    @Mock private WeChatPayConfig config;
    @Mock private ErrandOrderService errands;
    @Mock private SecondhandService secondhand;
    @Mock private WalletService wallet;
    @Mock private UserWalletService userWallet;
    @Mock private PaymentCompensationService compensation;
    @Mock private DomainEventPublisher events;
    @Mock private MessageProducer producer;
    @Mock private VirtualPaymentComplianceService compliance;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private MinorProtectionService minorProtection;
    @Mock private PartyService partyService;

    private PaymentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, config, errands, secondhand, wallet, userWallet,
                compensation, events, producer, new ObjectMapper(), compliance, redis, minorProtection);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "partyService", partyService);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
    }

    private PayRecord partyRecord(String orderNum) {
        return new PayRecord().setOrderNum(orderNum).setUserId("u")
                .setOrderType("PARTY").setRelatedId("p1")
                .setPayState(PayState.PAID.getCode())
                .setAmount(new BigDecimal("30.50"));
    }

    // ==================== ① V5-R1-1: PARTY 退款业务状态校验 ====================

    @Test
    @DisplayName("已加入组局: 用户通道自助退款被拒绝(防白嫖席位)")
    void partyRefundRejectedWhenAlreadyJoined() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(partyRecord("party-o1"));
        when(partyService.hasJoined("p1", "u")).thenReturn(true);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.refundWithOrderNum(new BigDecimal("30.50"), "party-o1"));
        assertTrue(ex.getMessage().contains("已加入组局"));
        assertTrue(ex.getMessage().contains("退款申诉"));
        // 被业务校验拒绝: 不进入渠道退款
        verify(config, never()).getRefundService();
    }

    @Test
    @DisplayName("未加入组局(支付后未占名额竞态): 允许原路退款")
    void partyRefundAllowedWhenNotJoinedYet() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(partyRecord("party-o2"));
        when(partyService.hasJoined("p1", "u")).thenReturn(false);
        when(mapper.update(isNull(), any())).thenReturn(1);
        com.wechat.pay.java.service.refund.RefundService refundService =
                mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(config.getRefundService()).thenReturn(refundService);

        int result = service.refundWithOrderNum(new BigDecimal("30.50"), "party-o2");

        assertEquals(1, result);
        verify(refundService).create(any());
        // PARTY 款项未入钱包: 不做钱包回收
        verify(userWallet, never()).deductBalance(anyString(), any(), org.mockito.ArgumentMatchers.anyInt(),
                anyString(), anyString());
    }

    @Test
    @DisplayName("非 PARTY 订单不受新分校验影响: SIGNUP 仍按原口径放行退款")
    void nonPartyRefundUnaffected() {
        PayRecord record = new PayRecord().setOrderNum("signup_o3").setUserId("u")
                .setOrderType("SIGNUP").setRelatedId("act1")
                .setPayState(PayState.PAID.getCode()).setAmount(new BigDecimal("19.90"));
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(record);
        when(mapper.update(isNull(), any())).thenReturn(1);
        com.wechat.pay.java.service.refund.RefundService refundService =
                mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(config.getRefundService()).thenReturn(refundService);

        int result = service.refundWithOrderNum(new BigDecimal("19.90"), "signup_o3");

        assertEquals(1, result);
        verify(partyService, never()).hasJoined(anyString(), anyString());
        verify(refundService).create(any());
    }

    // ==================== ② V5-R1-3: 履约满员/关闭自动原路退款 ====================

    @Test
    @DisplayName("满员履约被拒: 自动原路退款受理(渠道退款发起, 不落补偿)")
    void fullPartyFulfillmentTriggersAutoRefund() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(partyRecord("ord-full"));
        doThrow(new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局人数已满"))
                .when(partyService).joinParty("p1", "u");
        when(partyService.hasJoined("p1", "u")).thenReturn(false);
        when(mapper.update(isNull(), any())).thenReturn(1);
        com.wechat.pay.java.service.refund.RefundService refundService =
                mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(config.getRefundService()).thenReturn(refundService);

        service.retryFulfillOrder("ord-full");

        // 全额原路退: 渠道退款被发起
        verify(refundService).create(any());
        verify(compensation, never()).recordCompensation(anyString(), anyString(), any(),
                anyString(), any(), anyString());
    }

    @Test
    @DisplayName("满员履约被拒且渠道退款失败: 落 PARTY_REFUND_MANUAL 补偿台账(不静默)")
    void fullPartyFulfillmentRefundFailureFallsToCompensation() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(partyRecord("ord-fail"));
        doThrow(new BusinessException(ErrorCode.VALIDATION_ERROR, "该组局人数已满"))
                .when(partyService).joinParty("p1", "u");
        when(partyService.hasJoined("p1", "u")).thenReturn(false);
        // 渠道未配置 → refundWithOrderNum 抛 PAYMENT_FAILED → 自动退款失败
        when(config.getRefundService()).thenReturn(null);

        service.retryFulfillOrder("ord-fail");

        verify(compensation).recordCompensation(eq("ord-fail"), eq("u"),
                eq(new BigDecimal("30.50")), eq("PARTY_REFUND_MANUAL"), eq("p1"), anyString());
    }

    @Test
    @DisplayName("履约被拒但用户已加入(回调重投幂等命中): 不退款(防席位+退款双得)")
    void idempotentRejoinDoesNotRefund() {
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(partyRecord("ord-idem"));
        doThrow(new BusinessException(ErrorCode.VALIDATION_ERROR, "已加入该活动"))
                .when(partyService).joinParty("p1", "u");
        when(partyService.hasJoined("p1", "u")).thenReturn(true);
        com.wechat.pay.java.service.refund.RefundService refundService =
                mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(config.getRefundService()).thenReturn(refundService);

        service.retryFulfillOrder("ord-idem");

        verify(refundService, never()).create(any());
        verify(compensation, never()).recordCompensation(anyString(), anyString(), any(),
                anyString(), any(), anyString());
    }

    // ==================== ③ V5-R1-4: PARTY 下单 Redis SETNX 并发互斥 ====================

    @Test
    @DisplayName("并发双击: 第二个下单请求被互斥锁拒绝(已存在进行中的支付)")
    void concurrentCreateBlockedBySetnxLock() {
        Party party = new Party().setId(1).setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(new BigDecimal("30.50")).setPayType("在线收费");
        when(partyService.getById("p1")).thenReturn(party);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));

        assertTrue(ex.getMessage().contains("已存在进行中的支付"));
        // 拿锁失败即拒绝: 不继续报价/建单（quotePartyPayment 内的查询不发生）
        verify(partyService, never()).hasJoined(anyString(), anyString());
    }

    @Test
    @DisplayName("锁键与 TTL: key=pay:create:PARTY:{partyId}:{userId}, 30s")
    void lockKeyAndTtl() {
        Party party = new Party().setId(1).setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(new BigDecimal("30.50")).setPayType("在线收费");
        when(partyService.getById("p1")).thenReturn(party);
        // 报价通过后走到 executeWeChatPayment: 测试用户无 openId → "用户不存在" 终止流程
        when(userService.getPublicUserInfo("u")).thenReturn(null);

        assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));

        verify(valueOps).setIfAbsent(eq("pay:create:PARTY:p1:u"), eq("1"), eq(Duration.ofSeconds(30)));
    }

    @Test
    @DisplayName("Redis 异常时降级放行(可用性优先): 不阻断正常下单")
    void lockDegradesOpenOnRedisFailure() {
        Party party = new Party().setId(1).setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(new BigDecimal("30.50")).setPayType("在线收费");
        when(partyService.getById("p1")).thenReturn(party);
        when(redis.opsForValue()).thenThrow(new IllegalStateException("redis down"));

        // 锁异常被吞: 流程继续走到 executeWeChatPayment 的"用户不存在"
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("app", "u", "PARTY", "p1", null, "d"));
        assertTrue(ex.getMessage().contains("用户不存在"));
    }
}
