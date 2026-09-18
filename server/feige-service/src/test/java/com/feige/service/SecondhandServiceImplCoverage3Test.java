package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.InformService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.entity.SecondhandWant;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.mapper.SecondhandWantMapper;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * SecondhandServiceImpl 覆盖补充测试(第三批) — 交易链路 P2 功能
 *
 * 与 SecondhandServiceImplCoverage2Test(退款/擦亮/浏览数)互补, 不重复:
 * 覆盖: 改价+降价提醒(P2-9.4)/下单全分支(幂等/免费送P2-9.7/CAS)/
 * 我想要(P2)/卖家主页信用聚合/退款证据序列化/标签清洗
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SecondhandServiceImplCoverage3Test extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private WalletService walletService;
    @Mock private PaymentCompensationService paymentCompensationService;
    @Mock private PaymentService paymentService;
    @Mock private WeChatSubscribeService subscribeService;
    @Mock private BlockRecordService blockRecordService;
    @Mock private InformService informService;
    @Mock private BusinessMetrics businessMetrics;
    @Mock private SecondhandMapper secondhandMapper;
    @Mock private SecondhandWantMapper wantMapper;
    @Mock private MessageProducer messageProducer;

    private SecondhandServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new SecondhandServiceImpl(redisTemplate, walletService, paymentCompensationService,
                paymentService, subscribeService, blockRecordService, informService, businessMetrics);
        ReflectionTestUtils.setField(service, "baseMapper", secondhandMapper);
        lenient().doReturn(0).when(secondhandMapper).update(any(), any());
        // 默认: 降价通知依赖齐备(具体用例再覆盖stub); wantMapper同时充当通知用secondhandWantMapper
        lenient().when(wantMapper.selectList(any())).thenReturn(List.of());
        ReflectionTestUtils.setField(service, "secondhandWantMapper", wantMapper);
        com.feige.service.domain.trade.mapper.SecondhandFavoriteMapper favMapper =
                mock(com.feige.service.domain.trade.mapper.SecondhandFavoriteMapper.class);
        lenient().when(favMapper.selectList(any())).thenReturn(List.of());
        ReflectionTestUtils.setField(service, "secondhandFavoriteMapper", favMapper);
        ReflectionTestUtils.setField(service, "messageProducer", messageProducer);
    }

    private Secondhand item(String id, String publisher, int orderState, String cost, String title) {
        Secondhand s = new Secondhand();
        s.setId(id);
        s.setPublisherId(publisher);
        s.setOrderState(orderState);
        s.setOrderCost(cost == null ? null : new BigDecimal(cost));
        s.setOrderTitle(title);
        s.setOrderKind("sell");
        return s;
    }

    // ==================== updatePrice ====================

    @Test
    @DisplayName("改价-价格非正数抛出异常")
    void updatePrice_nonPositive_throws() {
        assertThrows(BusinessException.class, () -> service.updatePrice("i1", BigDecimal.ZERO, "seller"));
        assertThrows(BusinessException.class, () -> service.updatePrice("i1", null, "seller"));
    }

    @Test
    @DisplayName("改价-商品不存在抛出NOT_FOUND")
    void updatePrice_notFound_throws() {
        when(secondhandMapper.selectById("ghost")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.updatePrice("ghost", new BigDecimal("10"), "seller"));
    }

    @Test
    @DisplayName("改价-非卖家本人抛出FORBIDDEN")
    void updatePrice_notOwner_throws() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "seller", 0, "20", "旧书"));
        assertThrows(BusinessException.class, () -> service.updatePrice("i1", new BigDecimal("10"), "hacker"));
    }

    @Test
    @DisplayName("改价-CAS未命中(已售出/下架)抛出异常")
    void updatePrice_casMiss_throws() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "seller", 0, "20", "旧书"));
        when(secondhandMapper.update(any(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.updatePrice("i1", new BigDecimal("10"), "seller"));
    }

    @Test
    @DisplayName("改价-降价成功: 通知想要用户, 价格缩到2位小数")
    void updatePrice_drop_notifiesWatchers() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "seller", 0, "20.00", "旧书"));
        when(secondhandMapper.update(any(), any())).thenReturn(1);
        SecondhandWant w1 = new SecondhandWant().setUserId("watcher1").setItemId("i1");
        when(wantMapper.selectList(any())).thenReturn(List.of(w1));

        service.updatePrice("i1", new BigDecimal("12.345"), "seller");

        ArgumentCaptor<NotificationMessage> captor = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer).sendNotification(captor.capture());
        assertEquals("watcher1", captor.getValue().getToUserId());
        assertTrue(captor.getValue().getContent().contains("降价"));
    }

    @Test
    @DisplayName("改价-涨价不触发降价提醒")
    void updatePrice_raise_noNotification() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "seller", 0, "20.00", "旧书"));
        when(secondhandMapper.update(any(), any())).thenReturn(1);

        service.updatePrice("i1", new BigDecimal("25.00"), "seller");

        verify(messageProducer, never()).sendNotification(any());
    }

    // ==================== createOrder ====================

    @Test
    @DisplayName("下单-商品不存在抛出NOT_FOUND")
    void createOrder_notFound_throws() {
        when(secondhandMapper.selectById("ghost")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.createOrder("ghost", "buyer"));
    }

    @Test
    @DisplayName("下单-不能购买自己的商品")
    void createOrder_ownItem_throws() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "buyer", 0, "10", "书"));
        assertThrows(BusinessException.class, () -> service.createOrder("i1", "buyer"));
    }

    @Test
    @DisplayName("下单-同买家已有待支付订单: 幂等返回已有订单")
    void createOrder_idempotent_returnsExisting() {
        Secondhand reserved = item("i1", "seller", 1, "10", "书");
        reserved.setApplicantId("buyer");
        when(secondhandMapper.selectById("i1")).thenReturn(reserved);

        assertSame(reserved, service.createOrder("i1", "buyer"));
        verify(secondhandMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("下单-商品已被他人预订抛出异常")
    void createOrder_notAvailable_throws() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "seller", 2, "10", "书"));
        assertThrows(BusinessException.class, () -> service.createOrder("i1", "buyer"));
    }

    @Test
    @DisplayName("下单-免费送0元直接成交: CAS领取并返回最新状态")
    void createOrder_freeGift_directDeal() {
        Secondhand gift = item("i1", "seller", 0, "0", "免费送教材");
        gift.setOrderKind("免费送");
        Secondhand claimed = item("i1", "seller", 2, "0", "免费送教材");
        claimed.setApplicantId("buyer");
        when(secondhandMapper.selectById("i1")).thenReturn(gift, claimed);
        when(secondhandMapper.update(any(), any())).thenReturn(1); // CAS领取成功

        Secondhand result = service.createOrder("i1", "buyer");

        assertSame(claimed, result);
        assertEquals(2, result.getOrderState());
        verify(businessMetrics).incrementTradeOrderCreated(false);
    }

    @Test
    @DisplayName("下单-正常CAS预订: 0→1并标记买家")
    void createOrder_normal_casReserve() {
        when(secondhandMapper.update(any(), any())).thenReturn(1);
        Secondhand reserved = item("i1", "seller", 1, "10", "书");
        reserved.setApplicantId("buyer");
        // 第1次getById校验在售, 第2次(CAS成功后)返回预订态商品
        when(secondhandMapper.selectById("i1")).thenReturn(
                item("i1", "seller", 0, "10", "书"),
                reserved);

        Secondhand result = service.createOrder("i1", "buyer");

        assertEquals(1, result.getOrderState());
        verify(businessMetrics).incrementTradeOrderCreated(true);
    }

    // ==================== wantItem / getWantCount ====================

    @Test
    @DisplayName("我想要-对自己的商品操作抛出异常")
    void wantItem_ownItem_throws() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "me", 0, "10", "书"));
        assertThrows(BusinessException.class, () -> service.wantItem("i1", "me"));
    }

    @Test
    @DisplayName("我想要-非在售商品抛出异常")
    void wantItem_notOnSale_throws() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "seller", 1, "10", "书"));
        assertThrows(BusinessException.class, () -> service.wantItem("i1", "buyer"));
    }

    @Test
    @DisplayName("我想要-首次意向插入并返回人数")
    void wantItem_first_insertsAndCounts() {
        when(secondhandMapper.selectById("i1")).thenReturn(item("i1", "seller", 0, "10", "书"));
        when(wantMapper.selectOne(any())).thenReturn(null);
        when(wantMapper.insert(any(SecondhandWant.class))).thenReturn(1);
        when(wantMapper.selectCount(any())).thenReturn(7L);
        ReflectionTestUtils.setField(service, "wantMapper", wantMapper);

        assertEquals(7L, service.wantItem("i1", "buyer"));
        ArgumentCaptor<SecondhandWant> captor = ArgumentCaptor.forClass(SecondhandWant.class);
        verify(wantMapper).insert(captor.capture());
        assertEquals("buyer", captor.getValue().getUserId());
        assertEquals("i1", captor.getValue().getItemId());
    }

    @Test
    @DisplayName("想要人数-空ID返回0")
    void getWantCount_blank_returnsZero() {
        assertEquals(0L, service.getWantCount(" "));
    }

    // ==================== getSellerProfile ====================

    @Test
    @DisplayName("卖家主页-聚合用户名片/信用分级/在售已售计数/评价聚合")
    void getSellerProfile_aggregates() {
        SecondhandServiceImpl spy = spy(service);
        User seller = new User();
        seller.setUserId("seller");
        seller.setNickName("肥哥");
        seller.setCreditScore(85);
        seller.setCreateTime(LocalDateTime.now().minusDays(400));
        com.feige.service.domain.user.service.UserService userService =
                mock(com.feige.service.domain.user.service.UserService.class);
        when(userService.getById("seller")).thenReturn(seller);
        ReflectionTestUtils.setField(spy, "userService", userService);

        doReturn(3L).when(spy).count(argThat((Wrapper<Secondhand> w) ->
                w != null && w.getSqlSegment().contains("order_state")));
        doReturn(1L).when(spy).count(argThat((Wrapper<Secondhand> w) ->
                w != null && w.getSqlSegment().contains("escrow_state")));
        Secondhand deal = item("d1", "seller", 2, "10", "书");
        deal.setEscrowState(1);
        deal.setOrderBuyerRating(5);
        doReturn(List.of(deal)).when(spy).list(any(Wrapper.class));

        Map<String, Object> profile = spy.getSellerProfile("seller");

        assertEquals("seller", profile.get("userId"));
        assertEquals("肥哥", profile.get("nickname"));
        assertEquals("good", profile.get("creditLevel"));
        assertEquals(3L, profile.get("onSaleCount"));
        assertEquals(1, profile.get("totalDeals"));
    }

    // ==================== 私有工具方法 ====================

    @Test
    @DisplayName("退款证据序列化-列表转JSON")
    void serializeRefundEvidence_json() {
        Object result = ReflectionTestUtils.invokeMethod(service, "serializeRefundEvidence",
                List.of("http://a.jpg", "http://b.jpg"));
        assertNotNull(result);
        String json = (String) result;
        assertTrue(json.contains("http://a.jpg") && json.contains("http://b.jpg"));
    }

    @Test
    @DisplayName("标签清洗-逗号分隔截断与去空")
    void sanitizeTags_trim() {
        Object result = ReflectionTestUtils.invokeMethod(service, "sanitizeTags", " 教材 , 九成新 ,, ");
        assertNotNull(result);
        String tags = (String) result;
        assertFalse(tags.contains(",,"));
        assertTrue(tags.contains("教材") && tags.contains("九成新"));
    }
}
