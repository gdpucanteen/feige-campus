package com.feige.service;

import com.feige.common.enums.ErrandOrderState;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.entity.ErrandRating;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.errand.mapper.ErrandRatingMapper;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.errand.service.ErrandRiderService;
import com.feige.service.domain.errand.service.impl.ErrandOrderServiceImpl;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.mq.MessageProducer;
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
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * V40: 跑腿取送凭证上传 + 双向评价 单元测试 — 纯Mockito
 *
 * 覆盖:
 *  - uploadEvidence: 仅本单骑手可传（发布者/陌生人拒绝）/ type 白名单 / URL https + ≤512 校验 /
 *    状态白名单（仅 ACCEPTED/FINISHED）/ CAS 冲突 / 取件与送达分别落对应列 / 允许重传覆盖
 *  - rateErrand 双向: 骑手评发布者（ratee=发布者，不联动骑手评分）/ 发布者评骑手（联动保留）/
 *    非订单双方拒绝 / 未完成拒绝 / Redis 幂等拒绝 / Redis 降级 DB 查重幂等
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ErrandEvidenceAndBidirectionalRateTest extends MybatisPlusTestBase {

    @Mock private ErrandOrderMapper orderMapper;
    @Mock private ErrandRatingMapper ratingMapper;
    @Mock private WalletService walletService;
    @Mock private MessageProducer messageProducer;
    @Mock private ErrandRiderService errandRiderService;
    @Mock private PaymentService paymentService;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;

    private ErrandOrderServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ErrandOrderServiceImpl(walletService, messageProducer, ratingMapper);
        ReflectionTestUtils.setField(service, "baseMapper", orderMapper);
        ReflectionTestUtils.setField(service, "errandRiderService", errandRiderService);
        ReflectionTestUtils.setField(service, "paymentService", paymentService);
        ReflectionTestUtils.setField(service, "redisTemplate", redisTemplate);
        // rateErrand 的 Redis 幂等占位默认放行
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        // 发布者评价骑手时的评分联动默认命中
        lenient().when(errandRiderService.getRiderByUserId("rider"))
                .thenReturn(new ErrandRider().setId("rider-1").setUserId("rider").setAuditState(1).setIsBanned(0));
    }

    /** 双方订单: 发布者=publisher / 骑手=rider */
    private ErrandOrder order(int state) {
        return new ErrandOrder().setId("o1").setOrderTitle("帮取快递").setOrderCost(new BigDecimal("8.80"))
                .setPublisherId("publisher").setApplicantId("rider").setOrderState(state).setSchoolId(1);
    }

    // ==================== V40: uploadEvidence ====================

    @Test
    @DisplayName("uploadEvidence-非本单骑手拒绝: 发布者/陌生人均无权限")
    void uploadEvidence_nonRider_rejected() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.ACCEPTED.getCode()));
        // 发布者不能传
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "publisher", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "https://oss.example.com/a.jpg"));
        // 陌生人不能传
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "stranger", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "https://oss.example.com/a.jpg"));
        // 未接单订单（applicantId为空）任何人不能传
        when(orderMapper.selectById("no-rider")).thenReturn(
                order(ErrandOrderState.ACCEPTED.getCode()).setApplicantId(null));
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "no-rider", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "https://oss.example.com/a.jpg"));
        verify(orderMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("uploadEvidence-type白名单: pickup/deliver 之外的取值拒绝")
    void uploadEvidence_invalidType_rejected() {
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "rider", "photo", "https://oss.example.com/a.jpg"));
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "rider", null, "https://oss.example.com/a.jpg"));
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "rider", "", "https://oss.example.com/a.jpg"));
        verify(orderMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("uploadEvidence-URL校验: 非空/https白名单/≤512")
    void uploadEvidence_urlValidation() {
        // http 被拒
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "http://oss.example.com/a.jpg"));
        // javascript 伪协议被拒
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "javascript:alert(1)"));
        // 空被拒
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, " "));
        // >512 被拒
        String tooLong = "https://oss.example.com/" + "a".repeat(512);
        assertTrue(tooLong.length() > 512);
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, tooLong));
        verify(orderMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("uploadEvidence-状态白名单: 仅ACCEPTED/FINISHED可传，PAID/PENDING/APPEALING/CANCELLED拒绝")
    void uploadEvidence_stateValidation() {
        for (int state : new int[]{
                ErrandOrderState.PENDING.getCode(), ErrandOrderState.PAID.getCode(),
                ErrandOrderState.APPEALING.getCode(), ErrandOrderState.CANCELLED.getCode()}) {
            when(orderMapper.selectById("o1")).thenReturn(order(state));
            assertThrows(BusinessException.class, () -> service.uploadEvidence(
                    "o1", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "https://oss.example.com/a.jpg"),
                    "state=" + state + " 不应允许上传");
        }
        verify(orderMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("uploadEvidence-订单不存在拒绝")
    void uploadEvidence_orderNotFound() {
        when(orderMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "missing", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "https://oss.example.com/a.jpg"));
    }

    @Test
    @DisplayName("uploadEvidence-骑手在ACCEPTED传取件凭证成功，UPDATE落pickup列且CAS带状态条件")
    void uploadEvidence_pickup_success() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.ACCEPTED.getCode()));
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.uploadEvidence(
                "o1", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "https://oss.example.com/pickup.jpg"));
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ErrandOrder>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(orderMapper).update(isNull(), captor.capture());
        String sqlSet = captor.getValue().getSqlSet();
        assertTrue(sqlSet.contains("pickup_photo_url"), "应落 pickup_photo_url 列: " + sqlSet);
        assertFalse(sqlSet.contains("deliver_photo_url"));
    }

    @Test
    @DisplayName("uploadEvidence-骑手在FINISHED补传送达凭证成功（confirmFinish后可补传），UPDATE落deliver列")
    void uploadEvidence_deliver_afterFinish_success() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        assertDoesNotThrow(() -> service.uploadEvidence(
                "o1", "rider", ErrandOrderService.EVIDENCE_TYPE_DELIVER, "https://oss.example.com/deliver.jpg"));
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ErrandOrder>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(orderMapper).update(isNull(), captor.capture());
        String sqlSet = captor.getValue().getSqlSet();
        assertTrue(sqlSet.contains("deliver_photo_url"), "应落 deliver_photo_url 列: " + sqlSet);
        assertFalse(sqlSet.contains("pickup_photo_url"));
    }

    @Test
    @DisplayName("uploadEvidence-允许重传覆盖（同一状态再次UPDATE成功）")
    void uploadEvidence_reupload_overwrite() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.ACCEPTED.getCode()));
        when(orderMapper.update(isNull(), any())).thenReturn(1);
        service.uploadEvidence("o1", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "https://oss.example.com/first.jpg");
        service.uploadEvidence("o1", "rider", ErrandOrderService.EVIDENCE_TYPE_PICKUP, "https://oss.example.com/second.jpg");
        verify(orderMapper, times(2)).update(isNull(), any());
    }

    @Test
    @DisplayName("uploadEvidence-CAS冲突: 校验后订单状态被并发变更(影响0行)时拒绝")
    void uploadEvidence_casConflict() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.ACCEPTED.getCode()));
        when(orderMapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.uploadEvidence(
                "o1", "rider", ErrandOrderService.EVIDENCE_TYPE_DELIVER, "https://oss.example.com/a.jpg"));
    }

    // ==================== V40: 双向评价 ====================

    @Test
    @DisplayName("rateErrand-骑手评发布者: ratee=发布者、不联动骑手评分")
    void rateErrand_byRider_rateeIsPublisher_noRiderLinkage() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        when(ratingMapper.selectOne(any())).thenReturn(null);
        ErrandRating rating = service.rateErrand("o1", "rider", 5, "[\"沟通愉快\"]", "人很好");
        assertEquals("rider", rating.getRaterId());
        assertEquals("publisher", rating.getRateeId(), "骑手评发布者时 ratee 应为发布者");
        // 不联动骑手评分（被评价人是发布者）
        verify(errandRiderService, never()).updateRating(anyString(), anyDouble());
        verify(ratingMapper).insert(any(ErrandRating.class));
    }

    @Test
    @DisplayName("rateErrand-发布者评骑手: ratee=骑手、评分联动保留（既有语义不回归）")
    void rateErrand_byPublisher_rateeIsRider_withLinkage() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        when(ratingMapper.selectOne(any())).thenReturn(null);
        ErrandRating rating = service.rateErrand("o1", "publisher", 4, null, null);
        assertEquals("publisher", rating.getRaterId());
        assertEquals("rider", rating.getRateeId());
        // updateRating 签名为 (String, double)，int 评分自动加宽
        verify(errandRiderService).updateRating("rider-1", 4.0);
    }

    @Test
    @DisplayName("rateErrand-双向并存机制: DB查重按(orderId,raterId)隔离 — 发布者已评不阻塞骑手评价")
    void rateErrand_bothDirections_dedupScopedByRater() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        when(ratingMapper.selectOne(any())).thenReturn(null);
        // 骑手评价成功（即便发布者已评过 — 查重条件含 raterId，uk_order_rater 为 (order_id, rater_id)）
        assertDoesNotThrow(() -> service.rateErrand("o1", "rider", 5, null, null));
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ErrandRating>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(ratingMapper).selectOne(captor.capture());
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ErrandRating> dedupWrapper = captor.getValue();
        // MP 参数绑定是惰性的（formatParam 在 getSqlSegment 渲染时才写入 paramNameValuePairs），先取片段再读值
        String sqlSegment = dedupWrapper.getSqlSegment();
        java.util.Collection<Object> boundValues = dedupWrapper.getParamNameValuePairs().values();
        assertTrue(sqlSegment.contains("order_id") && sqlSegment.contains("rater_id"),
                "查重条件应为 (order_id, rater_id): " + sqlSegment);
        assertTrue(boundValues.contains("o1"), "查重应绑定 orderId");
        assertTrue(boundValues.contains("rider"), "查重应绑定 raterId");
        verify(ratingMapper).insert(any(ErrandRating.class));
    }

    @Test
    @DisplayName("rateErrand-非订单双方拒绝（既非发布者也非本单骑手）")
    void rateErrand_nonParticipant_rejected() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.rateErrand("o1", "stranger", 5, null, null));
        assertEquals(com.feige.common.result.ErrorCode.ERRAND_NO_PERMISSION.getCode(), ex.getCode());
        verify(ratingMapper, never()).insert(any(ErrandRating.class));
    }

    @Test
    @DisplayName("rateErrand-订单未完成拒绝（双向均不可评未完成单）")
    void rateErrand_notFinished_rejected() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.ACCEPTED.getCode()));
        assertThrows(BusinessException.class, () -> service.rateErrand("o1", "publisher", 5, null, null));
        assertThrows(BusinessException.class, () -> service.rateErrand("o1", "rider", 5, null, null));
        verify(ratingMapper, never()).insert(any(ErrandRating.class));
    }

    @Test
    @DisplayName("rateErrand-幂等: Redis占位命中拒绝重复评价")
    void rateErrand_redisGuardDuplicate_rejected() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.rateErrand("o1", "rider", 5, null, null));
        verify(ratingMapper, never()).insert(any(ErrandRating.class));
    }

    @Test
    @DisplayName("rateErrand-幂等: Redis不可用降级DB查重命中拒绝")
    void rateErrand_redisDown_dbDedupRejected() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        when(redisTemplate.opsForValue()).thenThrow(new RuntimeException("redis down"));
        when(ratingMapper.selectOne(any())).thenReturn(new ErrandRating());
        assertThrows(BusinessException.class, () -> service.rateErrand("o1", "rider", 5, null, null));
        verify(ratingMapper, never()).insert(any(ErrandRating.class));
    }

    @Test
    @DisplayName("rateErrand-评分越界拒绝")
    void rateErrand_scoreOutOfRange_rejected() {
        when(orderMapper.selectById("o1")).thenReturn(order(ErrandOrderState.FINISHED.getCode()));
        assertThrows(BusinessException.class, () -> service.rateErrand("o1", "rider", 0, null, null));
        assertThrows(BusinessException.class, () -> service.rateErrand("o1", "rider", 6, null, null));
    }

    @Test
    @DisplayName("rateErrand-订单不存在拒绝")
    void rateErrand_orderNotFound() {
        when(orderMapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.rateErrand("missing", "rider", 5, null, null));
    }
}
