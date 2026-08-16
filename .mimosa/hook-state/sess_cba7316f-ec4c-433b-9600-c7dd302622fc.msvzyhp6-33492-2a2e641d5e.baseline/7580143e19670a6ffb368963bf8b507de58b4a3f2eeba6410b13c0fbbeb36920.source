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
}
