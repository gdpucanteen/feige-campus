package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.SecondhandService.PublishCommand;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 二手交易服务单元测试 — 纯Mockito
 *
 * 覆盖核心业务逻辑:
 *  - 发布校验（标题/金额BigDecimal精度）
 *  - 详情查询不存在校验
 *  - 状态更新权限校验
 *  - 浏览量自增(Redis INCR)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SecondhandServiceUnitTest extends MybatisPlusTestBase {

    @Mock
    private SecondhandMapper secondhandMapper;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private com.feige.service.domain.payment.service.WalletService walletService;

    @Mock
    private PaymentCompensationService paymentCompensationService;

    @Mock
    private com.feige.service.config.BusinessMetrics businessMetrics;

    @InjectMocks
    private SecondhandServiceImpl secondhandService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(secondhandService, "baseMapper", secondhandMapper);
        ReflectionTestUtils.setField(secondhandService, "redisTemplate", redisTemplate);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    // ==================== publishSecondhand ====================

    @Test
    @DisplayName("发布二手-标题为空应抛出异常")
    void publishSecondhand_emptyTitle_throws() {
        PublishCommand cmd = new PublishCommand(
                "user001", 1, "", "描述",
                "起点", "终点", "CODE",
                "联系方式", "img.jpg", "备注",
                new BigDecimal("10.00"), "sell", 0, LocalDateTime.now().plusDays(7), null, null
        );

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.publishSecondhand(cmd));
        assertEquals(80001, ex.getCode());
    }

    @Test
    @DisplayName("发布二手-费用为零应抛出异常")
    void publishSecondhand_zeroCost_throws() {
        PublishCommand cmd = new PublishCommand(
                "user001", 1, "出售 textbooks", "描述",
                "起点", "终点", "CODE",
                "联系方式", "img.jpg", "备注",
                BigDecimal.ZERO, "sell", 0, LocalDateTime.now().plusDays(7), null, null
        );

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.publishSecondhand(cmd));
        assertEquals(80001, ex.getCode());
    }

    @Test
    @DisplayName("发布二手-费用为负应抛出异常")
    void publishSecondhand_negativeCost_throws() {
        PublishCommand cmd = new PublishCommand(
                "user001", 1, "出售 textbook", "描述",
                "起点", "终点", "CODE",
                "联系方式", "img.jpg", "备注",
                new BigDecimal("-5.00"), "sell", 0, LocalDateTime.now().plusDays(7), null, null
        );

        assertThrows(BusinessException.class,
                () -> secondhandService.publishSecondhand(cmd));
    }

    @Test
    @DisplayName("发布二手-BigDecimal精度正确传递")
    void publishSecondhand_bigDecimalPrecision_preserved() {
        BigDecimal preciseCost = new BigDecimal("19.99");
        PublishCommand cmd = new PublishCommand(
                "user001", 1, "出售高数课本", "九成新",
                "梅苑", "校门口", "CODE",
                "13800138000", "img.jpg", "可议价",
                preciseCost, "sell", 0, LocalDateTime.now().plusDays(7), null, null
        );

        when(secondhandMapper.insert(any(Secondhand.class))).thenReturn(1);

        Secondhand result = secondhandService.publishSecondhand(cmd);

        assertNotNull(result);
        assertNotNull(result.getId());
        assertEquals(0, preciseCost.compareTo(result.getOrderCost())); // 使用compareTo比较BigDecimal
        assertEquals(0, result.getOrderState()); // 待接单
        verify(secondhandMapper).insert(any(Secondhand.class));
    }

    // ==================== getSecondhandDetail ====================

    @Test
    @DisplayName("获取详情-不存在应抛出异常")
    void getSecondhandDetail_notFound_throws() {
        when(secondhandMapper.selectById("nonexistent")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.getSecondhandDetail("nonexistent"));
        assertEquals(404, ex.getCode()); // NOT_FOUND
    }

    @Test
    @DisplayName("获取详情-正常返回")
    void getSecondhandDetail_found_returns() {
        Secondhand item = new Secondhand();
        item.setId("item001");
        item.setOrderTitle("出售课本");

        when(secondhandMapper.selectById("item001")).thenReturn(item);

        Secondhand result = secondhandService.getSecondhandDetail("item001");
        assertNotNull(result);
        assertEquals("item001", result.getId());
    }

    // ==================== updateStatus ====================

    @Test
    @DisplayName("更新状态-订单不存在应抛出异常")
    void updateStatus_notFound_throws() {
        when(secondhandMapper.selectById("nonexistent")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.updateStatus("nonexistent", 1, "user001"));
        assertEquals(404, ex.getCode());
    }

    @Test
    @DisplayName("更新状态-非发布者无权操作")
    void updateStatus_notPublisher_throws() {
        Secondhand item = new Secondhand();
        item.setId("item001");
        item.setPublisherId("user001");

        when(secondhandMapper.selectById("item001")).thenReturn(item);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.updateStatus("item001", 1, "user002"));
        assertEquals(403, ex.getCode()); // FORBIDDEN
    }

    @Test
    @DisplayName("更新状态-发布者更新成功")
    void updateStatus_byPublisher_success() {
        Secondhand item = new Secondhand();
        item.setId("item001");
        item.setPublisherId("user001");
        item.setOrderState(0);

        when(secondhandMapper.selectById("item001")).thenReturn(item);
        when(secondhandMapper.update(isNull(), any())).thenReturn(1);

        // 使用 status=1(RESERVED) 避免触发 status=2 的担保交易初始化二次 update
        assertDoesNotThrow(() ->
                secondhandService.updateStatus("item001", 1, "user001"));
        verify(secondhandMapper).update(isNull(), any());
    }

    // ==================== incrementViewCount ====================

    @Test
    @DisplayName("浏览量自增-Redis INCR调用验证")
    void incrementViewCount_callsRedisIncr() {
        String id = "item001";
        // incrementViewCount 内部先 getById 再调 Redis
        Secondhand item = new Secondhand();
        item.setId(id);
        item.setSchoolId(0); // schoolId=0 时 key 格式为 feige:secondhand:views:0:item001
        when(secondhandMapper.selectById(id)).thenReturn(item);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        String viewKey = "feige:secondhand:views:0:" + id;
        when(valueOperations.increment(viewKey)).thenReturn(1L);

        assertDoesNotThrow(() -> secondhandService.incrementViewCount(id));

        verify(redisTemplate).opsForValue();
        verify(valueOperations).increment(viewKey);
        verify(redisTemplate).expire(eq(viewKey), any());
    }

    // ==================== T3.6: createOrder ====================

    @Test
    @DisplayName("T3.6 createOrder-正常下单: 商品在售+非自购+CAS成功")
    void createOrder_normal_success() {
        Secondhand item = new Secondhand();
        item.setId("item001");
        item.setPublisherId("seller001");
        item.setOrderState(0); // 在售
        item.setOrderCost(new BigDecimal("99.50"));

        Secondhand updated = new Secondhand();
        updated.setId("item001");
        updated.setPublisherId("seller001");
        updated.setApplicantId("buyer001");
        updated.setOrderState(1); // 已预订
        updated.setOrderCost(new BigDecimal("99.50"));

        when(secondhandMapper.selectById("item001")).thenReturn(item, updated);
        when(secondhandMapper.update(isNull(), any())).thenReturn(1);

        Secondhand result = secondhandService.createOrder("item001", "buyer001");

        assertNotNull(result);
        assertEquals(1, result.getOrderState()); // 待支付
        assertEquals("buyer001", result.getApplicantId());
        assertEquals(0, new BigDecimal("99.50").compareTo(result.getOrderCost())); // 金额服务端为准
        verify(secondhandMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("T3.6 createOrder-商品不存在应抛出NOT_FOUND")
    void createOrder_notFound_throws() {
        when(secondhandMapper.selectById("nonexistent")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.createOrder("nonexistent", "buyer001"));
        assertEquals(404, ex.getCode());
    }

    @Test
    @DisplayName("T3.6 createOrder-不能购买自己的商品")
    void createOrder_selfPurchase_throws() {
        Secondhand item = new Secondhand();
        item.setId("item001");
        item.setPublisherId("user001");
        item.setOrderState(0);

        when(secondhandMapper.selectById("item001")).thenReturn(item);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.createOrder("item001", "user001"));
        assertEquals(80001, ex.getCode()); // VALIDATION_ERROR
    }

    @Test
    @DisplayName("T3.6 createOrder-商品已被预订或已售出应拒绝")
    void createOrder_notOnSale_throws() {
        Secondhand item = new Secondhand();
        item.setId("item001");
        item.setPublisherId("seller001");
        item.setOrderState(2); // 已售出
        item.setApplicantId("other_buyer");

        when(secondhandMapper.selectById("item001")).thenReturn(item);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.createOrder("item001", "buyer001"));
        assertEquals(80001, ex.getCode()); // VALIDATION_ERROR
        assertTrue(ex.getMessage().contains("已被预订或已售出"));
    }

    @Test
    @DisplayName("T3.6 createOrder-幂等: 同一买家已有待支付订单直接返回")
    void createOrder_idempotent_returnsExisting() {
        Secondhand item = new Secondhand();
        item.setId("item001");
        item.setPublisherId("seller001");
        item.setOrderState(1); // 已预订(待支付)
        item.setApplicantId("buyer001"); // 同一买家
        item.setOrderCost(new BigDecimal("50.00"));

        when(secondhandMapper.selectById("item001")).thenReturn(item);

        Secondhand result = secondhandService.createOrder("item001", "buyer001");

        assertNotNull(result);
        assertEquals(1, result.getOrderState());
        assertEquals("buyer001", result.getApplicantId());
        // 不应该执行 CAS 更新
        verify(secondhandMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("T3.6 createOrder-并发下单失败(CAS返回0)应抛出异常")
    void createOrder_casFailure_throws() {
        Secondhand item = new Secondhand();
        item.setId("item001");
        item.setPublisherId("seller001");
        item.setOrderState(0);
        item.setOrderCost(new BigDecimal("30.00"));

        when(secondhandMapper.selectById("item001")).thenReturn(item);
        when(secondhandMapper.update(isNull(), any())).thenReturn(0); // CAS 失败

        BusinessException ex = assertThrows(BusinessException.class,
                () -> secondhandService.createOrder("item001", "buyer001"));
        assertEquals(80001, ex.getCode());
        assertTrue(ex.getMessage().contains("抢购"));
    }
}
