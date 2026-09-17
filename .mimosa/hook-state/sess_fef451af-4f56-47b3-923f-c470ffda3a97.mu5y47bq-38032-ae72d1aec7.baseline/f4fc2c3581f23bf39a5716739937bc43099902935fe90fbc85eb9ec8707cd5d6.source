import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.service.SignUpService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.common.event.DomainEventPublisher;
import com.feige.service.mq.MessageProducer;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * F-1修复(dim-consistency): SIGNUP 支付单服务端取价守卫单元测试
 *
 * 覆盖:
 *  - 0.01 元低价攻击: clientAmount 被忽略，落库金额 == 活动押金（createPayment 微信主路径）
 *  - 正常押金通过: 按活动押金建单成功
 *  - 免费活动(deposit=0/null)直接拒绝建单
 *  - 活动不存在/已关闭/已截止/已报名 拒绝建单
 *  - 已有等额 PAID 单拒绝重复支付; 历史低价 PAID 单不拦新单; PENDING 单复用原订单号
 *  - 天阙主路径 SIGNUP 分支同样服务端取价
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SignUpPaymentServerAmountTest {

    @Mock private PayRecordMapper payRecordMapper;
    @Mock private UserService userService;
    @Mock private WeChatPayConfig weChatPayConfig;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private SecondhandService secondhandService;
    @Mock private WalletService walletService;
    @Mock private UserWalletService userWalletService;
    @Mock private PaymentCompensationService paymentCompensationService;
    @Mock private DomainEventPublisher eventPublisher;
    @Mock private MessageProducer messageProducer;
    @Mock private VirtualPaymentComplianceService compliance;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private SignUpService signUpService;

    private PaymentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PaymentServiceImpl(userService, weChatPayConfig, errandOrderService, secondhandService,
                walletService, userWalletService, paymentCompensationService, eventPublisher, messageProducer,
                new ObjectMapper(), compliance, stringRedisTemplate,
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(service, "baseMapper", payRecordMapper);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "signUpService", signUpService);
        // 下单互斥锁默认放行
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(anyString(), anyString(), any(java.time.Duration.class)))
                .thenReturn(true);
        // 微信下单 mock（executeWeChatPayment 全链路）
        User mockUser = new User();
        mockUser.setOpenId("mock_open_id");
        lenient().when(userService.getPublicUserInfo(anyString())).thenReturn(mockUser);
        lenient().when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(null);
        lenient().when(payRecordMapper.selectList(any())).thenReturn(List.of());
        lenient().when(payRecordMapper.insert(any(PayRecord.class))).thenReturn(1);
        lenient().when(payRecordMapper.updateById(any(PayRecord.class))).thenReturn(1);
        lenient().when(weChatPayConfig.getMerchantId()).thenReturn("mock_mchid");
        JsapiService jsapi = mock(JsapiService.class);
        PrepayResponse prepay = new PrepayResponse();
        prepay.setPrepayId("prepay-1");
        lenient().when(weChatPayConfig.getJsapiService()).thenReturn(jsapi);
        lenient().when(jsapi.prepay(any())).thenReturn(prepay);
    }

    private SignUpActivity activity(BigDecimal deposit) {
        SignUpActivity activity = new SignUpActivity();
        activity.setId("act1");
        activity.setState(0);
        activity.setDeadline(LocalDateTime.now().plusDays(7));
        activity.setDeposit(deposit);
        return activity;
    }

    @Test
    @DisplayName("0.01元低价攻击被破解: clientAmount被忽略, 落库金额=活动押金500元")
    void lowPriceAttack_clientAmountIgnored_chargesDeposit() {
        when(signUpService.getById("act1")).thenReturn(activity(new BigDecimal("500.00")));
        when(signUpService.hasSignedUp("act1", "user001")).thenReturn(false);

        var result = service.createPayment("appId", "user001", "SIGNUP", "act1",
                new BigDecimal("0.01"), "报名费");

        assertNotNull(result);
        ArgumentCaptor<PayRecord> captor = ArgumentCaptor.forClass(PayRecord.class);
        verify(payRecordMapper).insert(captor.capture());
        PayRecord saved = captor.getValue();
        // 关键断言: 客户端 0.01 元被忽略, 服务端按押金 500 元落库
        assertEquals(0, saved.getAmount().compareTo(new BigDecimal("500.00")));
        assertEquals("SIGNUP", saved.getOrderType());
        assertEquals("act1", saved.getRelatedId());
    }

    @Test
    @DisplayName("正常押金通过: 按活动押金创建支付单成功")
    void normalDeposit_createsOrderSuccessfully() {
        when(signUpService.getById("act1")).thenReturn(activity(new BigDecimal("19.90")));
        when(signUpService.hasSignedUp("act1", "user001")).thenReturn(false);

        var result = service.createPayment("appId", "user001", "SIGNUP", "act1",
                new BigDecimal("19.90"), "报名费");

        assertNotNull(result);
        assertTrue(result.payNumber() != null && !result.payNumber().isEmpty());
        ArgumentCaptor<PayRecord> captor = ArgumentCaptor.forClass(PayRecord.class);
        verify(payRecordMapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getAmount().compareTo(new BigDecimal("19.90")));
    }

    @Test
    @DisplayName("免费活动(deposit=0)直接拒绝建单, 不产生任何支付单")
    void freeActivityZeroDeposit_rejected() {
        when(signUpService.getById("act1")).thenReturn(activity(BigDecimal.ZERO));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("appId", "user001", "SIGNUP", "act1",
                        new BigDecimal("0.01"), "报名费"));
        assertTrue(ex.getMessage().contains("免费活动"));
        verify(payRecordMapper, never()).insert(any(PayRecord.class));
    }

    @Test
    @DisplayName("免费活动(deposit=null)同样拒绝建单")
    void freeActivityNullDeposit_rejected() {
        when(signUpService.getById("act1")).thenReturn(activity(null));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("appId", "user001", "SIGNUP", "act1",
                        new BigDecimal("0.01"), "报名费"));
        assertTrue(ex.getMessage().contains("免费活动"));
        verify(payRecordMapper, never()).insert(any(PayRecord.class));
    }

    @Test
    @DisplayName("活动不存在时拒绝建单")
    void activityNotFound_rejected() {
        when(signUpService.getById("act1")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("appId", "user001", "SIGNUP", "act1",
                        new BigDecimal("0.01"), "报名费"));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("活动已关闭(state!=0)拒绝建单")
    void activityClosed_rejected() {
        SignUpActivity closed = activity(new BigDecimal("100.00"));
        closed.setState(1);
        when(signUpService.getById("act1")).thenReturn(closed);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("appId", "user001", "SIGNUP", "act1",
                        new BigDecimal("100.00"), "报名费"));
        assertTrue(ex.getMessage().contains("活动状态"));
    }

    @Test
    @DisplayName("报名已截止拒绝建单(付款后无资格的滞留资金前置防护)")
    void activityDeadlinePassed_rejected() {
        SignUpActivity expired = activity(new BigDecimal("100.00"));
        expired.setDeadline(LocalDateTime.now().minusMinutes(1));
        when(signUpService.getById("act1")).thenReturn(expired);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("appId", "user001", "SIGNUP", "act1",
                        new BigDecimal("100.00"), "报名费"));
        assertTrue(ex.getMessage().contains("截止"));
    }

    @Test
    @DisplayName("已报名用户拒绝重复建单")
    void alreadySignedUp_rejected() {
        when(signUpService.getById("act1")).thenReturn(activity(new BigDecimal("100.00")));
        when(signUpService.hasSignedUp("act1", "user001")).thenReturn(true);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("appId", "user001", "SIGNUP", "act1",
                        new BigDecimal("100.00"), "报名费"));
        assertTrue(ex.getMessage().contains("已报名"));
    }

    @Test
    @DisplayName("已有等额PAID单拒绝重复支付")
    void equalAmountPaidRecord_rejectsDuplicate() {
        when(signUpService.getById("act1")).thenReturn(activity(new BigDecimal("100.00")));
        when(signUpService.hasSignedUp("act1", "user001")).thenReturn(false);
        PayRecord paid = new PayRecord().setOrderNum("ORD-PAID")
                .setPayState(com.feige.common.enums.PayState.PAID.getCode())
                .setAmount(new BigDecimal("100.00"));
        when(payRecordMapper.selectList(any())).thenReturn(List.of(paid));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.createPayment("appId", "user001", "SIGNUP", "act1",
                        new BigDecimal("100.00"), "报名费"));
        assertEquals(ErrorCode.ORDER_ALREADY_PAID.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("历史低价PAID单不拦新单: 允许按当前押金重新下单(与报名侧等额口径一致)")
    void staleLowPricePaidRecord_allowsNewOrder() {
        when(signUpService.getById("act1")).thenReturn(activity(new BigDecimal("500.00")));
        when(signUpService.hasSignedUp("act1", "user001")).thenReturn(false);
        PayRecord staleAttack = new PayRecord().setOrderNum("ORD-ATTACK")
                .setPayState(com.feige.common.enums.PayState.PAID.getCode())
                .setAmount(new BigDecimal("0.01"));
        when(payRecordMapper.selectList(any())).thenReturn(List.of(staleAttack));

        // 0.01 元历史攻击单不构成"已支付过", 用户可按押金 500 正常下单
        var result = service.createPayment("appId", "user001", "SIGNUP", "act1",
                new BigDecimal("500.00"), "报名费");
        assertNotNull(result);
        ArgumentCaptor<PayRecord> captor = ArgumentCaptor.forClass(PayRecord.class);
        verify(payRecordMapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getAmount().compareTo(new BigDecimal("500.00")));
    }

    @Test
    @DisplayName("已有PENDING单复用原订单号(幂等防重复下单)")
    void pendingRecord_reusesOrderNum() {
        when(signUpService.getById("act1")).thenReturn(activity(new BigDecimal("100.00")));
        when(signUpService.hasSignedUp("act1", "user001")).thenReturn(false);
        PayRecord pending = new PayRecord().setOrderNum("ORD-PENDING")
                .setPayState(com.feige.common.enums.PayState.PENDING.getCode())
                .setAmount(new BigDecimal("100.00"));
        when(payRecordMapper.selectList(any())).thenReturn(List.of(pending));
        // executeWeChatPayment 按订单号回查复用该 PENDING 单
        when(payRecordMapper.selectOne(any(), anyBoolean())).thenReturn(pending);

        var result = service.createPayment("appId", "user001", "SIGNUP", "act1",
                new BigDecimal("100.00"), "报名费");

        assertNotNull(result);
        assertEquals("ORD-PENDING", result.payNumber());
        // 复用 PENDING 单走 updateById 修正金额, 不新建
        verify(payRecordMapper, never()).insert(any(PayRecord.class));
        ArgumentCaptor<PayRecord> updated = ArgumentCaptor.forClass(PayRecord.class);
        verify(payRecordMapper).updateById(updated.capture());
        assertEquals(0, updated.getValue().getAmount().compareTo(new BigDecimal("100.00")));
    }

    @Test
    @DisplayName("天阙主路径SIGNUP分支同样服务端取价: clientAmount 0.01被忽略按押金500下单")
    void tianQuePath_alsoUsesServerDeposit() {
        ReflectionTestUtils.setField(service, "tianqueMerchantKey", "");
        when(signUpService.getById("act1")).thenReturn(activity(new BigDecimal("500.00")));
        when(signUpService.hasSignedUp("act1", "user001")).thenReturn(false);

        // merchantKey 为空 → 天阙降级到微信 createPayment, SIGNUP 分支在降级前已服务端取价
        var result = service.createPaymentByTianQue("appId", "user001", "SIGNUP", "act1",
                new BigDecimal("0.01"), "报名费");

        assertNotNull(result);
        ArgumentCaptor<PayRecord> captor = ArgumentCaptor.forClass(PayRecord.class);
        verify(payRecordMapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getAmount().compareTo(new BigDecimal("500.00")));
    }
}
