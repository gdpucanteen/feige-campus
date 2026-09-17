package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SecondhandServiceDeepCoverageTest extends MybatisPlusTestBase {
    @Mock SecondhandMapper mapper;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;
    @Mock WalletService wallet;
    @Mock PaymentCompensationService compensation;
    @Mock PaymentService payment;
    @Mock WeChatSubscribeService subscribe;
    @Mock BlockRecordService block;
    @Mock InformService inform;
    @Mock BusinessMetrics metrics;
    @Mock EsSearchService search;
    @Mock com.feige.service.domain.trade.mapper.SecondhandFavoriteMapper favoriteMapper;
    @Mock com.feige.service.domain.trade.mapper.SecondhandViewHistoryMapper viewHistoryMapper;

    private SecondhandServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new SecondhandServiceImpl(redis, wallet, compensation, payment, subscribe, block, inform, metrics));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "esSearchService", search);
        ReflectionTestUtils.setField(service, "favoriteMapper", favoriteMapper);
        ReflectionTestUtils.setField(service, "viewHistoryMapper", viewHistoryMapper);
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().when(mapper.selectPage(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(mapper.selectList(any())).thenReturn(List.of());
    }

    @Test
    void listQueriesApplyFiltersAndReturnPageForEachSortMode() {
        assertEquals(1, service.pageSecondhand(1, 10, 1, "book", "book", "price_asc").getCurrent());
        assertEquals(1, service.pageSecondhand(1, 10, 1, "book", "book", "price_desc").getCurrent());
        assertEquals(1, service.pageSecondhandWithPrice(1, 10, 0, "", "", "other", BigDecimal.ZERO, new BigDecimal("20"), null).getCurrent());
        assertEquals(1, service.pageUserSecondhand(1, 10, "seller", -1).getCurrent());
        // V3-R2-4: pagePurchasedSecondhand 新增 escrowStates 过滤参数（null=不过滤）
        assertEquals(1, service.pagePurchasedSecondhand(1, 10, "buyer", 2, null).getCurrent());
        assertEquals(1, service.pagePurchasedSecondhand(1, 10, "buyer", 2, List.of(2, 3, 4)).getCurrent());
        verify(mapper, atLeast(5)).selectPage(any(), any());
    }

    @Test
    void publicationRejectsProhibitedAndSensitiveContentAndRecordsMetrics() {
        final var command = new com.feige.service.domain.trade.service.SecondhandService.PublishCommand(
                "seller", 1, "电动车电池", "safe", "a", "b", "code", "contact", null, null,
                BigDecimal.TEN, "sell", 1, LocalDateTime.now().plusDays(1), null, null);
        assertThrows(BusinessException.class, () -> service.publishSecondhand(command));
        var sensitive = new com.feige.service.domain.trade.service.SecondhandService.PublishCommand(
                "seller", 1, "book", "加微信联系", "a", "b", "code", "contact", null, null,
                BigDecimal.TEN, "sell", 1, LocalDateTime.now().plusDays(1), null, null);
        assertThrows(BusinessException.class, () -> service.publishSecondhand(sensitive));
        var valid = new com.feige.service.domain.trade.service.SecondhandService.PublishCommand(
                "seller", 1, "book", "safe", "a", "b", "code", "contact", null, null,
                BigDecimal.TEN, "sell", 1, LocalDateTime.now().plusDays(1), null, null);
        when(mapper.insert(any(Secondhand.class))).thenReturn(1);
        Secondhand created = service.publishSecondhand(valid);
        assertEquals(BigDecimal.TEN, created.getOrderCost());
        verify(metrics).incrementTradePublished();
        verify(metrics).incrementTradeAmount(1000L);
    }

    @Test
    void statusTransitionsAndViewCountingHandleInvalidAndRedisEdges() {
        Secondhand item = new Secondhand().setId("i").setPublisherId("seller").setOrderState(0).setSchoolId(1);
        when(mapper.selectById("i")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.updateStatus("i", 3, "seller");
        item.setOrderState(2);
        assertThrows(BusinessException.class, () -> service.updateStatus("i", 0, "seller"));
        item.setOrderState(0);
        assertThrows(BusinessException.class, () -> service.updateStatus("i", 99, "seller"));
        when(values.increment("feige:secondhand:views:1:i")).thenReturn(1L, 10L);
        service.incrementViewCount("i");
        service.incrementViewCount("i");
        verify(redis).expire(eq("feige:secondhand:views:1:i"), any());
        verify(mapper, atLeastOnce()).update(isNull(), any());
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);
        service.incrementViewCount("i", "buyer");
        verify(values).setIfAbsent(contains("userview"), eq("1"), any());
        service.incrementViewCount("i", null);
    }

    @Test
    void adminAndSearchFlowsValidateStateAndUseEsOrDbFallback() {
        Secondhand invalid = new Secondhand().setId("i").setEscrowState(1);
        when(mapper.selectById("i")).thenReturn(invalid);
        assertThrows(BusinessException.class, () -> service.adminForceRelease("i", "admin001"));
        assertThrows(BusinessException.class, () -> service.adminForceRefund("i", "admin001"));
        Secondhand releasable = new Secondhand().setId("i").setEscrowState(0);
        when(mapper.selectById("i")).thenReturn(releasable);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.adminForceRelease("i", "admin001");
        releasable.setOrderPayNumber("pay").setStateBeforeRefund(1).setEscrowState(0).setOrderCost(BigDecimal.ONE);
        // V3-R1-1: adminForceRefund 走管理侧仲裁通道(3参重载)，渠道受理(返回1)才置已退款
        when(payment.refundWithOrderNum(BigDecimal.ONE, "pay", true)).thenReturn(1);
        service.adminForceRefund("i", "admin001");
        verify(payment).refundWithOrderNum(BigDecimal.ONE, "pay", true);

        when(search.isAvailable()).thenReturn(true);
        when(search.searchSecondhand("key", 1, 20, 10)).thenReturn(List.of(releasable));
        assertEquals(1, service.esSearch("key", 1, 2, 10).size());
        when(search.isAvailable()).thenReturn(false);
        Page<Secondhand> fallback = new Page<>(1, 10);
        fallback.setRecords(List.of(releasable));
        when(mapper.selectPage(any(), any())).thenReturn(fallback);
        assertEquals(1, service.esSearch("key", 0, 0, 10).size());
    }

    @Test
    void reviewAndRefundLifecycleCoversCasAndNotificationFailures() {
        Secondhand item = new Secondhand().setId("i").setApplicantId("buyer").setPublisherId("seller")
                .setOrderState(2).setEscrowState(0).setOrderCost(BigDecimal.TEN).setOrderPayNumber("pay");
        when(mapper.selectById("i")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.requestRefund("i", "buyer", "reason"));
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new IllegalStateException("notify")).when(subscribe).sendFinishRemind(anyString(), anyString(), anyString(), anyString());
        service.requestRefund("i", "buyer", "reason");
        item.setEscrowState(3);
        doThrow(new IllegalStateException("refund")).when(payment).refundWithOrderNum(any(), anyString());
        assertThrows(BusinessException.class, () -> service.approveRefund("i", "seller"));
        item.setOrderPayNumber("pay");
        reset(payment);
        when(payment.refundWithOrderNum(any(), anyString())).thenReturn(1);
        service.approveRefund("i", "seller");
        item.setEscrowState(3);
        service.rejectRefund("i", "seller", "reason");
    }

    @Test
    void recommendationAndDeliveryOperationsHonorLimitsAndParticipants() {
        Secondhand item = new Secondhand().setId("i").setApplicantId("buyer").setPublisherId("seller");
        when(mapper.selectById("i")).thenReturn(item);
        assertThrows(BusinessException.class, () -> service.createDeliveryOrder("i", "other", "addr", BigDecimal.ONE));
        assertEquals("pending", service.createDeliveryOrder("i", "buyer", "addr", BigDecimal.ONE).get("status"));
        assertThrows(BusinessException.class, () -> service.setOrderPickupPoint("i", "p", "other"));
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.setOrderPickupPoint("i", "p", "buyer");
        doReturn(List.of(item)).when(service).list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        assertEquals(1, service.getRecommendations("buyer", 1, 100).size());
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(null);
        item.setOrderState(0);
        assertFalse(service.bumpItem("i", "seller"));
    }

    @Test
    void viewCountingHandlesMissingItemsNullCountsAndTenViewFlushes() {
        when(mapper.selectById("missing")).thenReturn(null);
        service.incrementViewCount("missing");

        Secondhand item = new Secondhand().setId("i").setSchoolId(null);
        when(mapper.selectById("i")).thenReturn(item);
        when(values.increment("feige:secondhand:views:0:i")).thenReturn(null, 10L);
        service.incrementViewCount("i");
        service.incrementViewCount("i");
        verify(mapper).update(isNull(), any());

        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(values.increment(anyString())).thenReturn(1L);
        service.incrementViewCount("i", "u");
        verify(redis).expire(contains("views:0:i"), any());
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);
        service.incrementViewCount("i", "u");
    }

    @Test
    void createOrderAndReviewTransitionsCoverIdempotencyAndSellerRole() {
        Secondhand item = new Secondhand().setId("i").setPublisherId("seller")
                .setApplicantId("buyer").setOrderState(1).setEscrowState(1);
        when(mapper.selectById("i")).thenReturn(item);
        assertSame(item, service.createOrder("i", "buyer"));
        assertThrows(BusinessException.class, () -> service.createOrder("i", "seller"));

        // BUG-10: 评价为一次性 CAS 更新，update 影响行数必须 > 0
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.submitReview("i", "seller", "seller", 4, "good");
        verify(mapper).update(isNull(), any());
        assertThrows(BusinessException.class, () -> service.submitReview("i", "buyer", "seller", 5, "bad role"));
        item.setEscrowState(0);
        assertThrows(BusinessException.class, () -> service.submitReview("i", "buyer", "buyer", 5, "too early"));
    }

    @Test
    void submitReviewRejectsSecondReviewWhenCasSeesExistingRating() {
        // BUG-10: 已有评分(rating非空)时 CAS 不命中 → 拒绝重复/覆盖评价
        Secondhand item = new Secondhand().setId("i").setPublisherId("seller")
                .setApplicantId("buyer").setOrderState(2).setEscrowState(1);
        when(mapper.selectById("i")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.submitReview("i", "buyer", "buyer", 5, "again"));
        assertThrows(BusinessException.class, () -> service.submitReview("i", "seller", "seller", 3, "again"));
    }

    @Test
    void scheduledJobsHandleEmptyCasAndCompensationFailureBranches() {
        Secondhand expired = new Secondhand().setId("expired").setPublisherId("seller")
                .setOrderCost(BigDecimal.ONE).setOrderState(2).setEscrowState(0);
        doReturn(List.of(expired)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertEquals(0, service.autoConfirmEscrow());

        Secondhand pending = new Secondhand().setId("pending").setOrderState(1).setEscrowState(null);
        doReturn(List.of(pending)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertEquals(0, service.releaseExpiredOrders());

        Secondhand refund = new Secondhand().setId("refund").setEscrowState(3)
                .setOrderPayNumber("pay").setOrderCost(BigDecimal.ONE);
        doReturn(List.of(refund)).when(service).list(any(LambdaQueryWrapper.class));
        doThrow(new IllegalStateException("refund down")).when(payment).refundWithOrderNum(any(), eq("pay"));
        assertEquals(0, service.autoApproveRefund());
    }

    @Test
    void favoriteDbPagingAndPageQueriesSellerBuyerIncome() {
        // P0-6: 收藏列表改查 DB(bbs_secondhand_favorite)，按收藏时间序回填商品
        var favPage = new Page<com.feige.service.domain.trade.entity.SecondhandFavorite>(1, 10);
        favPage.setRecords(List.of(new com.feige.service.domain.trade.entity.SecondhandFavorite()
                .setUserId("u").setItemId("i1")));
        favPage.setTotal(1);
        when(favoriteMapper.selectPage(any(), any())).thenReturn(favPage);
        doReturn(List.of(new Secondhand().setId("i1").setOrderState(0))).when(service).list(any(LambdaQueryWrapper.class));
        Page<Secondhand> favorites = service.pageUserFavorites(1, 10, "u");
        assertEquals(1, favorites.getTotal());
        assertEquals("i1", favorites.getRecords().get(0).getId());

        // 空收藏直接返回空页
        Page<com.feige.service.domain.trade.entity.SecondhandFavorite> emptyFav =
                new Page<>(1, 10);
        emptyFav.setRecords(List.of());
        when(favoriteMapper.selectPage(any(), any())).thenReturn(emptyFav);
        assertTrue(service.pageUserFavorites(1, 10, "u").getRecords().isEmpty());

        Page<Secondhand> page = new Page<>(1, 10);
        page.setRecords(List.of(new Secondhand().setId("i1")));
        when(mapper.selectPage(any(), any())).thenReturn(page);
        assertSame(page, service.getSellerIncome("seller", 1, 10));
        assertSame(page, service.getBuyerSpending("buyer", 1, 10));
        assertSame(page, service.pageSellerItems("seller", 1, 10));
    }

    @Test
    void reportAndBlockOperationsDelegateWithRealPayloads() {
        Secondhand item = new Secondhand().setId("i").setPublisherId("seller").setOrderTitle("book");
        when(mapper.selectById("i")).thenReturn(item);
        assertThrows(BusinessException.class, () -> service.reportItem("missing", "u", "spam", "detail"));
        service.reportItem("i", "u", "spam", "detail");
        verify(inform).submitInform(argThat(report -> "u".equals(report.getUserId())
                && "i".equals(report.getContentId()) && "spam".equals(report.getInformInfo())));
        when(block.toggleBlock("u", "seller")).thenReturn(true);
        when(block.isBlocked("u", "seller")).thenReturn(true);
        assertTrue(service.toggleBlockUser("seller", "u"));
        assertTrue(service.isBlocked("u", "seller"));
    }

    @Test
    void adminForceOperationsExposeCasFailuresAndPriceSuggestionHandlesNullPrices() {
        Secondhand releasable = new Secondhand().setId("i").setEscrowState(0).setOrderPayNumber("pay")
                .setOrderCost(BigDecimal.ONE);
        when(mapper.selectById("i")).thenReturn(releasable);
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.adminForceRelease("i", "admin001"));
        assertThrows(BusinessException.class, () -> service.adminForceRefund("i", "admin001"));

        when(mapper.selectList(any())).thenReturn(List.of(new Secondhand(), new Secondhand().setOrderCost(null)));
        Map<String, Object> suggestion = service.getPriceSuggestion("book", 1);
        assertEquals(0, suggestion.get("sampleSize"));
        assertEquals(0, suggestion.get("median"));
    }

    @Test
    void bumpSuccessUpdatesTimestampAndDeliveryCacheFailureStillReturnsResponse() {
        Secondhand item = new Secondhand().setId("i").setPublisherId("seller").setApplicantId("buyer")
                .setOrderState(0);
        when(mapper.selectById("i")).thenReturn(item);
        when(values.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertTrue(service.bumpItem("i", "seller"));
        verify(mapper).update(isNull(), any());

        doThrow(new IllegalStateException("redis down")).when(values)
                .set(anyString(), anyString(), any());
        Map<String, Object> response = service.createDeliveryOrder("i", "buyer", "Dorm", BigDecimal.ONE);
        assertEquals("pending", response.get("status"));
        assertNotNull(response.get("message"));
    }

    @Test
    void buyerConfirmationReleasesEscrowToSellerAndNotifiesThem() {
        Secondhand item = new Secondhand().setId("escrow-order").setApplicantId("buyer")
                .setPublisherId("seller").setOrderTitle("textbook").setOrderCost(new BigDecimal("18.50"))
                .setEscrowState(0)
                .setDeliveryNo("SF1234567890"); // P0配套修复: 未发货不允许确认收货, 须已发货
        when(mapper.selectById("escrow-order")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.confirmReceipt("escrow-order", "buyer");

        verify(wallet).addBalanceInternal(eq("seller"), eq(new BigDecimal("18.50")),
                contains("escrow-order"), eq("SECONDHAND_ESCROW"));
        verify(subscribe).sendFinishRemind(eq("seller"), contains("textbook"), anyString(), anyString());
        verify(metrics).incrementTradeOrderCompleted();
    }

    @Test
    void expiredEscrowWritesCompensationWhenAutomaticSellerPayoutFails() {
        Secondhand item = new Secondhand().setId("expired-escrow").setPublisherId("seller")
                .setOrderTitle("calculator").setOrderCost(new BigDecimal("25.00"))
                .setOrderState(2).setEscrowState(0);
        doReturn(List.of(item)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new IllegalStateException("wallet unavailable")).when(wallet)
                .addBalanceInternal(eq("seller"), eq(new BigDecimal("25.00")), anyString(), eq("SECONDHAND_ESCROW_AUTO"));

        assertEquals(1, service.autoConfirmEscrow());

        verify(compensation).recordCompensation(eq("expired-escrow"), eq("seller"),
                eq(new BigDecimal("25.00")), eq("ESCROW_RELEASE"), eq("expired-escrow"),
                contains("wallet unavailable"));
    }

    @Test
    void confirmationDefersPayoutUntilCommitAndToleratesNotificationFailure() {
        Secondhand item = new Secondhand().setId("committed-escrow").setApplicantId("buyer")
                .setPublisherId("seller").setOrderTitle("book").setOrderCost(BigDecimal.TEN)
                .setEscrowState(0)
                .setDeliveryNo("SF9876543210"); // P0配套修复: 未发货不允许确认收货, 须已发货
        when(mapper.selectById("committed-escrow")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new IllegalStateException("subscribe unavailable")).when(subscribe)
                .sendFinishRemind(anyString(), anyString(), anyString(), anyString());

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.confirmReceipt("committed-escrow", "buyer");

            verifyNoInteractions(wallet);
            List<TransactionSynchronization> callbacks = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, callbacks.size());
            callbacks.forEach(TransactionSynchronization::afterCommit);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        verify(wallet).addBalanceInternal(eq("seller"), eq(BigDecimal.TEN),
                contains("committed-escrow"), eq("SECONDHAND_ESCROW"));
        verify(subscribe).sendFinishRemind(eq("seller"), contains("book"), anyString(), anyString());
    }

    @Test
    void expiredPaymentReservationIsReleasedAndRefundConcurrencyIsReported() {
        Secondhand expired = new Secondhand().setId("expired-payment").setApplicantId("buyer")
                .setOrderPayNumber("pay-old").setOrderState(1).setEscrowState(null)
                .setStartTime(LocalDateTime.now().minusHours(1));
        doReturn(List.of(expired)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        // BUG-6: 带支付单的过期预订仅当支付已全额退款时才释放
        when(payment.getOne(any(), anyBoolean())).thenReturn(new com.feige.service.domain.payment.entity.PayRecord()
                .setOrderNum("pay-old").setPayState(com.feige.common.enums.PayState.REFUNDED.getCode()));

        assertEquals(1, service.releaseExpiredOrders());
        verify(mapper).update(isNull(), argThat(wrapper -> wrapper.getSqlSet().contains("applicant_id")
                && wrapper.getSqlSet().contains("order_pay_number")));

        Secondhand refund = new Secondhand().setId("refund-race").setPublisherId("seller")
                .setApplicantId("buyer").setOrderPayNumber("pay-race").setOrderCost(BigDecimal.ONE)
                .setEscrowState(3);
        when(mapper.selectById("refund-race")).thenReturn(refund);
        when(payment.refundWithOrderNum(BigDecimal.ONE, "pay-race")).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(0);

        assertThrows(BusinessException.class, () -> service.approveRefund("refund-race", "seller"));
        verify(payment).refundWithOrderNum(BigDecimal.ONE, "pay-race");
    }

    @Test
    void releaseSkipsExpiredReservationWhenPaymentStillInFlight() {
        // BUG-6: 支付单仍在途(PENDING)或记录缺失时不得释放，防止回调静默丢单
        Secondhand inFlight = new Secondhand().setId("in-flight").setApplicantId("buyer")
                .setOrderPayNumber("pay-live").setOrderState(1).setEscrowState(null)
                .setStartTime(LocalDateTime.now().minusHours(1));
        doReturn(List.of(inFlight)).when(service).list(any(LambdaQueryWrapper.class));
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(payment.getOne(any(), anyBoolean())).thenReturn(new com.feige.service.domain.payment.entity.PayRecord()
                .setOrderNum("pay-live").setPayState(com.feige.common.enums.PayState.PENDING.getCode()));

        assertEquals(0, service.releaseExpiredOrders());
        verify(mapper, never()).update(isNull(), any());

        // PayRecord 查不到（创建支付事务已回滚但快照残留/在途写入）→ 同样跳过
        when(payment.getOne(any(), anyBoolean())).thenReturn(null);
        assertEquals(0, service.releaseExpiredOrders());
        verify(mapper, never()).update(isNull(), any());
    }

    @Test
    void reviewAndAdministrativeOperationsRejectMissingOrInvalidOrders() {
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.submitReview("missing", "buyer", "buyer", 5, "good"));
        assertThrows(BusinessException.class, () -> service.adminForceRelease("missing", "admin001"));
        assertThrows(BusinessException.class, () -> service.adminForceRefund("missing", "admin001"));
        assertThrows(BusinessException.class, () -> service.bumpItem("missing", "seller"));
        assertTrue(service.getItemReviews("missing").isEmpty());

        Secondhand pendingRefund = new Secondhand().setId("pending").setPublisherId("seller").setEscrowState(0);
        when(mapper.selectById("pending")).thenReturn(pendingRefund);
        assertThrows(BusinessException.class, () -> service.approveRefund("pending", "seller"));
        assertThrows(BusinessException.class, () -> service.rejectRefund("pending", "seller", "reason"));
    }
}
