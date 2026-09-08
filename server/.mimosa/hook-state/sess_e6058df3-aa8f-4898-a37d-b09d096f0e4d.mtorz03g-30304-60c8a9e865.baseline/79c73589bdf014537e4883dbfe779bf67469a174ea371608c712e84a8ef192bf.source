package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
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
import com.feige.service.domain.trade.service.SecondhandService.PublishCommand;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SecondhandServiceAdditionalTest extends MybatisPlusTestBase {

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

    @Test
    void priceSuggestionReturnsEmptySummaryWithoutSales() {
        when(mapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> result = service.getPriceSuggestion("book", 1);

        assertEquals(0, result.get("sampleSize"));
        assertEquals(0, result.get("median"));
        assertEquals(0, result.get("min"));
        assertEquals(0, result.get("max"));
    }

    @Test
    void priceSuggestionIgnoresNullPricesAndRoundsValues() {
        Secondhand missing = new Secondhand();
        Secondhand low = new Secondhand().setOrderCost(new BigDecimal("10"));
        Secondhand high = new Secondhand().setOrderCost(new BigDecimal("20.126"));
        when(mapper.selectList(any())).thenReturn(List.of(missing, high, low));

        Map<String, Object> result = service.getPriceSuggestion("book", 1);

        assertEquals(2, result.get("sampleSize"));
        assertEquals(new BigDecimal("20.13"), result.get("median"));
        assertEquals(new BigDecimal("10.00"), result.get("min"));
        assertEquals(new BigDecimal("20.13"), result.get("max"));
        assertTrue(result.get("suggestedRange").toString().contains("10"));
    }

    @Test
    void sellerCreditUsesDefaultForUnratedAndCalculatesRatedDeals() {
        when(mapper.selectList(any())).thenReturn(List.of(new Secondhand(), new Secondhand()));
        Map<String, Object> defaults = service.getSellerCredit("seller-1");
        assertEquals(2, defaults.get("totalDeals"));
        assertEquals(100.0, defaults.get("goodRate"));
        assertEquals(5.0, defaults.get("avgRating"));

        when(mapper.selectList(any())).thenReturn(List.of(
                new Secondhand().setOrderBuyerRating(5),
                new Secondhand().setOrderBuyerRating(3)));
        Map<String, Object> rated = service.getSellerCredit("seller-1");
        assertEquals(50.0, rated.get("goodRate"));
        assertEquals(4.0, rated.get("avgRating"));
        assertEquals(2, rated.get("ratedCount"));
    }

    @Test
    void itemReviewsAndReviewStatusRespectBothRoles() {
        Secondhand item = new Secondhand().setApplicantId("buyer").setPublisherId("seller")
                .setOrderBuyerRating(5).setOrderBuyerReview("buyer review")
                .setOrderSellerRating(4).setOrderSellerReview("seller review");
        when(mapper.selectById("item-1")).thenReturn(item);

        List<Map<String, Object>> reviews = service.getItemReviews("item-1");
        assertEquals(2, reviews.size());
        assertEquals("buyer review", reviews.get(0).get("comment"));
        assertEquals("seller review", reviews.get(1).get("comment"));
        assertTrue(service.hasReviewed("item-1", "buyer"));
        assertTrue(service.hasReviewed("item-1", "seller"));
        assertFalse(service.hasReviewed("item-1", "other"));

        item.setOrderSellerRating(0);
        assertFalse(service.hasReviewed("item-1", "seller"));
        when(mapper.selectById("missing")).thenReturn(null);
        assertFalse(service.hasReviewed("missing", "buyer"));
    }

    @Test
    void createResellCommandChecksOwnershipAndAppliesDiscount() {
        Secondhand original = new Secondhand().setPublisherId("seller").setSchoolId(1)
                .setOrderTitle("教材").setOrderContent("九成新").setOrderCost(new BigDecimal("99.99"));
        when(mapper.selectById("item-1")).thenReturn(original);

        PublishCommand command = service.createResellCommand("item-1", "seller");

        assertEquals(new BigDecimal("79.99"), command.orderCost());
        assertEquals("教材", command.orderTitle());
        assertThrows(BusinessException.class, () -> service.createResellCommand("item-1", "other"));
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.createResellCommand("missing", "seller"));
    }

    @Test
    void bumpItemRefreshesTimestampAndHonorsCooldown() {
        Secondhand item = new Secondhand().setPublisherId("seller").setOrderState(0);
        when(mapper.selectById("item-1")).thenReturn(item);
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenReturn(true, false);
        when(mapper.update(isNull(), any())).thenReturn(1);

        assertTrue(service.bumpItem("item-1", "seller"));
        assertFalse(service.bumpItem("item-1", "seller"));
        verify(mapper).update(isNull(), any());
        assertThrows(BusinessException.class, () -> service.bumpItem("item-1", "other"));
    }

    @Test
    void pickupPointsAndFishtanksContainRealAggregates() {
        List<Map<String, Object>> points = service.getPickupPoints(7);
        assertEquals(5, points.size());
        assertTrue(points.stream().allMatch(point -> Integer.valueOf(7).equals(point.get("schoolId"))));
        assertTrue(points.get(0).containsKey("name"));

        Secondhand a = new Secondhand().setSchoolAreaName("A");
        Secondhand b = new Secondhand().setSchoolAreaName("A");
        Secondhand blank = new Secondhand().setSchoolAreaName(" ");
        when(mapper.selectList(any())).thenReturn(List.of(a, b, blank));
        List<Map<String, Object>> tanks = service.getFishtanks("user", 7);
        assertEquals(2, tanks.size());
        assertEquals("school", tanks.get(0).get("type"));
        assertEquals(3, tanks.get(0).get("itemCount"));
        assertTrue(tanks.stream().anyMatch(t -> "A".equals(t.get("name"))
                && Integer.valueOf(2).equals(t.get("itemCount"))));
    }

    @Test
    void deliveryOrderValidatesBuyerAndStoresPayload() {
        Secondhand item = new Secondhand().setApplicantId("buyer").setPublisherId("seller");
        when(mapper.selectById("item-1")).thenReturn(item);
        BigDecimal fee = new BigDecimal("2.50");

        Map<String, Object> result = service.createDeliveryOrder("item-1", "buyer", "宿舍", fee);

        assertEquals("item-1", result.get("orderId"));
        assertEquals("seller", result.get("sellerId"));
        assertEquals(fee, result.get("deliveryFee"));
        assertEquals("pending", result.get("status"));
        verify(valueOperations).set(eq("feige:secondhand:delivery:item-1"), anyString(), eq(Duration.ofHours(2)));
        assertThrows(BusinessException.class,
                () -> service.createDeliveryOrder("item-1", "other", "宿舍", fee));
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.createDeliveryOrder("missing", "buyer", "宿舍", fee));
    }
    @Test
    void recommendationsClampRequestedSizeAndReturnMapperRows() {
        when(mapper.selectList(any())).thenReturn(List.of(new Secondhand().setId("i1")));

        List<Secondhand> result = service.getRecommendations("u1", 7, 500);

        assertEquals(1, result.size());
        verify(mapper).selectList(argThat(wrapper -> wrapper.getCustomSqlSegment().contains("LIMIT 50")));
    }

    @Test
    void fishtankItemsParseSchoolAndIgnoreMalformedIds() {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<Secondhand> page =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>();
        page.setRecords(List.of(new Secondhand().setId("i1")));
        when(mapper.selectPage(any(), any())).thenReturn(page);
        assertEquals(1, service.getFishtankItems("tank_school_7", 1, 10).getRecords().size());
        assertEquals(1, service.getFishtankItems("tank_7_area", 1, 10).getRecords().size());
        assertEquals(1, service.getFishtankItems("tank_bad_area", 1, 10).getRecords().size());
        assertEquals(1, service.getFishtankItems("other", 1, 10).getRecords().size());
    }

    @Test
    void escrowSummaryAggregatesPendingAndRefundAmounts() {
        when(mapper.selectList(any())).thenReturn(
                List.of(new Secondhand().setOrderCost(new BigDecimal("1.235")),
                        new Secondhand().setOrderCost(null)),
                List.of(new Secondhand().setOrderCost(new BigDecimal("2.345"))));

        Map<String, Object> summary = service.getEscrowFundSummary();

        assertEquals(2, summary.get("escrowCount"));
        assertEquals(new BigDecimal("1.24"), summary.get("totalEscrow"));
        assertEquals(1, summary.get("refundPendingCount"));
        assertEquals(new BigDecimal("2.35"), summary.get("totalRefundPending"));
    }

    @Test
    void pickupPointCanBeSetOnlyByTransactionParticipants() {
        Secondhand item = new Secondhand().setApplicantId("buyer").setPublisherId("seller");
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.setOrderPickupPoint("i1", "pickup-1", "seller");
        verify(mapper).update(isNull(), any());
        assertThrows(BusinessException.class, () -> service.setOrderPickupPoint("i1", "pickup-1", "other"));
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.setOrderPickupPoint("missing", "pickup-1", "buyer"));
    }

    @Test
    void reviewSubmissionValidatesRoleAndRating() {
        Secondhand item = new Secondhand().setApplicantId("buyer").setPublisherId("seller")
                .setOrderState(2).setEscrowState(1);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.submitReview("i1", "buyer", "buyer", 5, "great");
        assertThrows(BusinessException.class, () -> service.submitReview("i1", "other", "buyer", 5, "x"));
        assertThrows(BusinessException.class, () -> service.submitReview("i1", "buyer", "buyer", 0, "x"));
        assertThrows(BusinessException.class, () -> service.submitReview("i1", "buyer", "unknown", 5, "x"));
    }

    @Test
    void blockAndReportOperationsDelegateToDomainServices() {
        when(blockRecordService.toggleBlock("u1", "u2")).thenReturn(true, false);
        assertTrue(service.toggleBlockUser("u2", "u1"));
        assertFalse(service.toggleBlockUser("u2", "u1"));
        verify(blockRecordService, times(2)).toggleBlock("u1", "u2");

        when(mapper.selectById("i1")).thenReturn(new Secondhand().setPublisherId("seller").setOrderTitle("book"));
        service.reportItem("i1", "u1", "fraud", "details");
        verify(informService).submitInform(any());
    }
}
