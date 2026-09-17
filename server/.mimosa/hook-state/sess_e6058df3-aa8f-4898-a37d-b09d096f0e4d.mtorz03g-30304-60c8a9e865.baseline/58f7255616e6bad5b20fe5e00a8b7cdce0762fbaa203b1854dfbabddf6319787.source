package com.feige.service;

import com.feige.service.ai.SmartCustomerService;
import com.feige.service.ai.SmartCustomerService.CustomerServiceResponse;
import com.feige.service.ai.SmartCustomerService.Intent;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 智能客服服务单元测试
 *
 * 覆盖:
 *  - 意图识别: 各关键词路由到正确的 Intent
 *  - FAQ: 关键词匹配知识库
 *  - 订单查询: 查询到订单 → 返回状态描述
 *  - 订单查询: 无订单 → 返回默认提示
 *  - 投诉建议: 创建工单 + 情感分析
 *  - 转人工
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SmartCustomerServiceUnitTest {

    @Mock
    private ErrandOrderService errandOrderService;

    @Mock
    private PaymentService paymentService;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ListOperations<String, Object> listOperations;

    @InjectMocks
    private SmartCustomerService service;

    @Test
    @DisplayName("意图识别: 订单查询")
    void testIntent_orderQuery() {
        when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(null);
        CustomerServiceResponse resp = service.handleMessage(1001L, "查询我的订单状态");
        assertEquals(Intent.ORDER_QUERY, resp.getIntent());
        assertNotNull(resp.getReply());
    }

    @Test
    @DisplayName("意图识别: 投诉建议")
    void testIntent_complaint() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        CustomerServiceResponse resp = service.handleMessage(1002L, "我要投诉骑手态度差");
        assertEquals(Intent.COMPLAINT, resp.getIntent());
        assertTrue(resp.isNeedHuman());
        assertEquals(1, resp.getPriority()); // 负面情感 → 高优先级
    }

    @Test
    @DisplayName("意图识别: 跑腿追踪")
    void testIntent_errandTracking() {
        when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(null);
        CustomerServiceResponse resp = service.handleMessage(1003L, "我的跑腿订单到哪了");
        assertEquals(Intent.ERRAND_TRACKING, resp.getIntent());
    }

    @Test
    @DisplayName("意图识别: 支付问题")
    void testIntent_paymentIssue() {
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(null);
        CustomerServiceResponse resp = service.handleMessage(1004L, "我要退款扣款了");
        assertEquals(Intent.PAYMENT_ISSUE, resp.getIntent());
        assertTrue(resp.isNeedHuman());
    }

    @Test
    @DisplayName("意图识别: 账号问题")
    void testIntent_accountIssue() {
        CustomerServiceResponse resp = service.handleMessage(1005L, "我的账号被封禁了怎么解封");
        assertEquals(Intent.ACCOUNT_ISSUE, resp.getIntent());
        assertTrue(resp.isNeedHuman());
        assertEquals(1, resp.getPriority());
    }

    @Test
    @DisplayName("意图识别: 转人工")
    void testIntent_humanTransfer() {
        CustomerServiceResponse resp = service.handleMessage(1006L, "转人工客服");
        assertEquals(Intent.HUMAN_TRANSFER, resp.getIntent());
        assertTrue(resp.isNeedHuman());
    }

    @Test
    @DisplayName("意图识别: FAQ (默认)")
    void testIntent_faq() {
        CustomerServiceResponse resp = service.handleMessage(1007L, "怎么发帖");
        assertEquals(Intent.FAQ, resp.getIntent());
        assertNotNull(resp.getReply());
        assertFalse(resp.isNeedHuman());
    }

    @Test
    @DisplayName("订单查询: 查到订单 → 返回状态")
    void testOrderQuery_found() {
        ErrandOrder order = new ErrandOrder();
        order.setOrderCode("ORD20240101001");
        order.setOrderState(2); // 配送中
        when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(order);

        CustomerServiceResponse resp = service.handleMessage(1008L, "查询订单状态");
        assertEquals(Intent.ORDER_QUERY, resp.getIntent());
        assertTrue(resp.getReply().contains("ORD20240101001"));
        assertTrue(resp.getReply().contains("配送中"));
    }

    @Test
    @DisplayName("投诉建议: 正面情感 → 低优先级")
    void testComplaint_positiveSentiment() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        CustomerServiceResponse resp = service.handleMessage(1009L, "建议增加满意度反馈功能");
        assertEquals(Intent.COMPLAINT, resp.getIntent());
        // "反馈" 触发 COMPLAINT, 无负面关键词 → priority=3
        assertEquals(3, resp.getPriority());
    }

    @Test
    @DisplayName("FAQ: 积分关键词匹配知识库")
    void testFaq_passwordKeyword() {
        org.springframework.data.redis.core.HashOperations<String, Object, Object> hashOps =
            mock(org.springframework.data.redis.core.HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(hashOps.get("feige:ai:faq:", "积分")).thenReturn("积分可用于兑换商品");

        CustomerServiceResponse resp = service.handleMessage(1010L, "怎么获取积分");
        assertEquals(Intent.FAQ, resp.getIntent());
        assertNotNull(resp.getReply());
    }

    @Test
    @DisplayName("投诉建议: 负面情感 → 高优先级工单")
    void testComplaint_negativeSentiment_highPriority() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        CustomerServiceResponse resp = service.handleMessage(1011L, "我要投诉骑手态度差，太离谱了");
        assertEquals(Intent.COMPLAINT, resp.getIntent());
        assertEquals(1, resp.getPriority());
        assertTrue(resp.isNeedHuman());
    }

    @Test
    @DisplayName("FAQ 动态知识库和异常降级")
    void faqDynamicHitAndRedisFailureFallback() {
        var hashOps = mock(org.springframework.data.redis.core.HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(hashOps.keys("feige:ai:faq:")).thenReturn(java.util.Set.of("退货"));
        when(hashOps.get("feige:ai:faq:", "退货")).thenReturn("请提交退款申请");
        CustomerServiceResponse hit = service.handleMessage(1012L, "我想退货");
        assertEquals("请提交退款申请", hit.getReply());

        when(hashOps.keys("feige:ai:faq:")).thenThrow(new IllegalStateException("redis down"));
        CustomerServiceResponse fallback = service.handleMessage(1012L, "你好");
        assertEquals(Intent.FAQ, fallback.getIntent());
        assertFalse(fallback.isNeedHuman());
    }

    @Test
    @DisplayName("订单和支付状态映射覆盖全部状态")
    void statusMappingHandlesKnownUnknownAndNullStates() {
        for (int state = 0; state <= 4; state++) {
            ErrandOrder order = new ErrandOrder().setOrderCode("O" + state).setOrderState(state);
            when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(order);
            CustomerServiceResponse response = service.handleMessage(1013L, "查询订单状态");
            assertEquals(Intent.ORDER_QUERY, response.getIntent());
            assertTrue(response.getReply().contains("O" + state));
        }
        when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(new ErrandOrder().setOrderState(99));
        assertTrue(service.handleMessage(1013L, "查询订单").getReply().contains("未知"));
        when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(null);
        assertTrue(service.handleMessage(1013L, "查询订单").getReply().contains("未找到"));

        for (int state = 0; state <= 3; state++) {
            PayRecord payment = new PayRecord().setOrderNum("P" + state).setPayState(state);
            when(paymentService.getOne(any(), anyBoolean())).thenReturn(payment);
            CustomerServiceResponse response = service.handleMessage(1014L, "支付遇到问题");
            assertEquals(Intent.PAYMENT_ISSUE, response.getIntent());
            assertTrue(response.getReply().contains("P" + state));
        }
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(new PayRecord().setPayState(99));
        assertTrue(service.handleMessage(1014L, "支付问题").getReply().contains("未知"));
    }

    @Test
    @DisplayName("投诉工单序列化失败与查询异常均保持降级响应")
    void complaintAndQueryFailuresRemainUserSafe() {
        when(redisTemplate.opsForList()).thenThrow(new IllegalStateException("redis down"));
        CustomerServiceResponse complaint = service.handleMessage(1015L, "投诉服务太差");
        assertEquals(Intent.COMPLAINT, complaint.getIntent());
        assertEquals(1, complaint.getPriority());

        when(errandOrderService.getOne(any(), anyBoolean())).thenThrow(new IllegalStateException("db down"));
        CustomerServiceResponse order = service.handleMessage(1015L, "订单查询");
        assertEquals(Intent.ORDER_QUERY, order.getIntent());
        assertFalse(order.isNeedHuman());
        when(paymentService.getOne(any(), anyBoolean())).thenThrow(new IllegalStateException("db down"));
        CustomerServiceResponse payment = service.handleMessage(1015L, "支付问题");
        assertTrue(payment.isNeedHuman());
    }

    @Test
    @DisplayName("私有意图与情感识别覆盖中性和正向路径")
    void intentAndSentimentHelpersCoverFallbacks() {
        assertEquals(Intent.FAQ, ReflectionTestUtils.invokeMethod(service, "recognizeIntent", "随便问问"));
        assertEquals("neutral", ReflectionTestUtils.invokeMethod(service, "analyzeSentiment", "一般般"));
        assertEquals("positive", ReflectionTestUtils.invokeMethod(service, "analyzeSentiment", "服务不错"));
        assertEquals("negative", ReflectionTestUtils.invokeMethod(service, "analyzeSentiment", "非常生气"));
        assertEquals("未知", ReflectionTestUtils.invokeMethod(service, "mapErrandStatus", 99));
        assertEquals("", ReflectionTestUtils.invokeMethod(service, "getStatusFollowUp", 99));
        assertEquals("未知", ReflectionTestUtils.invokeMethod(service, "mapPayStatus", 99));
    }

    @Test
    @DisplayName("跑腿跟踪返回每个订单状态的后续指引")
    void errandTracking_foundOrder_includesStatusFollowUp() {
        for (int state = 0; state <= 4; state++) {
            ErrandOrder order = new ErrandOrder().setOrderCode("TRACK-" + state).setOrderState(state);
            when(errandOrderService.getOne(any(), anyBoolean())).thenReturn(order);

            CustomerServiceResponse response = service.handleMessage(2020L, "跑腿订单进度");

            assertEquals(Intent.ERRAND_TRACKING, response.getIntent());
            assertFalse(response.isNeedHuman());
            assertTrue(response.getReply().contains("TRACK-" + state));
            assertFalse(response.getReply().isBlank());
        }
    }

    @Test
    @DisplayName("跑腿订单的未知和空状态不会导致客服回复失败")
    void errandTracking_unknownAndNullStatus_degradeSafely() {
        when(errandOrderService.getOne(any(), anyBoolean()))
                .thenReturn(new ErrandOrder().setOrderCode("UNKNOWN").setOrderState(99))
                .thenReturn(new ErrandOrder().setOrderCode("NULL").setOrderState(null));

        CustomerServiceResponse unknown = service.handleMessage(2021L, "骑手进度");
        CustomerServiceResponse nullState = service.handleMessage(2021L, "骑手进度");

        assertEquals(Intent.ERRAND_TRACKING, unknown.getIntent());
        assertTrue(unknown.getReply().contains("UNKNOWN"));
        assertEquals(Intent.ERRAND_TRACKING, nullState.getIntent());
        assertTrue(nullState.getReply().contains("NULL"));
    }
}
