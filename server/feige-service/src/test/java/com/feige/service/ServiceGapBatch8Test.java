package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.enums.PayState;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.ai.service.impl.EsSearchServiceImpl;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.HotPostLibrary;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.impl.AdmireServiceImpl;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.content.service.impl.HotPostServiceImpl;
import com.feige.service.domain.content.service.impl.PlateServiceImpl;
import com.feige.service.domain.content.service.impl.SensitiveWordServiceImpl;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.mapper.ErrandRiderMapper;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.payment.service.impl.WalletServiceImpl;
import com.feige.service.domain.payment.service.impl.UserWalletServiceImpl;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.social.mapper.ClockInActivityMapper;
import com.feige.service.domain.social.mapper.ClockInRecordMapper;
import com.feige.service.domain.social.mapper.LotteryParticipantMapper;
import com.feige.service.domain.social.mapper.LotteryPrizeMapper;
import com.feige.service.domain.social.service.impl.ClockInServiceImpl;
import com.feige.service.domain.social.service.impl.LotteryServiceImpl;
import com.feige.service.domain.trade.entity.ExchangeItem;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.ExchangeItemMapper;
import com.feige.service.domain.trade.mapper.ExchangeRecordMapper;
import com.feige.service.domain.trade.service.impl.ExchangeServiceImpl;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.impl.FocusServiceImpl;
import com.feige.service.domain.user.service.impl.UserLevelServiceImpl;
import com.feige.service.domain.user.service.impl.VipServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.ai.ErrandSmartDispatchService;
import com.feige.service.ai.AIModerationClient;
import com.feige.service.sharding.ShardingDataConsistencyChecker;
import com.feige.common.event.DomainEventPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.Protocol;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service 覆盖缺口批量补齐（第八批）：PaymentServiceImpl 残余分支、
 * ClockInServiceImpl 重试边界、ContentServiceImpl 同步/搜索降级、
 * WalletServiceImpl 残余、Secondhand 状态机/空列表、DynamicPayConfigManager、
 * UserLevel/HotPost/Lottery/Plate/Admire/Exchange/Vip/ES/Coze 等残余缺口。
 */
class ServiceGapBatch8Test extends MybatisPlusTestBase {

    // ================= PaymentServiceImpl =================

    private PaymentServiceImpl newPayment(PayRecordMapper mapper) {
        PaymentServiceImpl svc = new PaymentServiceImpl(
                mock(com.feige.service.domain.user.service.UserService.class),
                mock(WeChatPayConfig.class),
                mock(ErrandOrderService.class),
                mock(com.feige.service.domain.trade.service.SecondhandService.class),
                mock(WalletService.class),
                mock(UserWalletService.class),
                mock(PaymentCompensationService.class),
                mock(DomainEventPublisher.class),
                mock(MessageProducer.class),
                new ObjectMapper(),
                mock(com.feige.service.domain.user.service.VirtualPaymentComplianceService.class),
                mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        return svc;
    }

    private <T> T pInvoke(PaymentServiceImpl svc, String method, Object... args) {
        return (T) ReflectionTestUtils.invokeMethod(svc, method, args);
    }

    @Test
    void payment_handleVirtualPaySuccess_infersOrderTypeWhenMissing() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        PayRecord rec = new PayRecord();
        rec.setOrderNum("clockIn_9");
        rec.setOrderType(null);
        rec.setPayState(PayState.PENDING.getCode());
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(rec);
        when(mapper.update(any(), any())).thenReturn(1);
        svc.handleVirtualPaySuccess("clockIn_9", "tx", null);
        verify(mapper).update(any(), any());
    }

    @Test
    void payment_executeWeChatPayment_rejectsAmountOverMax() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        com.feige.service.domain.user.service.UserService us =
                (com.feige.service.domain.user.service.UserService) ReflectionTestUtils.getField(svc, "userService");
        User u = new User();
        u.setUserId("u1");
        u.setOpenId("openid");
        when(us.getPublicUserInfo("u1")).thenReturn(u);
        assertThrows(BusinessException.class, () -> pInvoke(svc, "executeWeChatPayment",
                "app", "u1", new BigDecimal("21000000.01"), "o1", "desc", "RECHARGE", null));
    }

    @Test
    void payment_executeWeChatPayment_defaultsOrderType() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        com.feige.service.domain.user.service.UserService us =
                (com.feige.service.domain.user.service.UserService) ReflectionTestUtils.getField(svc, "userService");
        WeChatPayConfig cfg = (WeChatPayConfig) ReflectionTestUtils.getField(svc, "weChatPayConfig");
        User u = new User();
        u.setUserId("u1");
        u.setOpenId("openid");
        when(us.getPublicUserInfo("u1")).thenReturn(u);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        when(cfg.getMerchantId()).thenReturn("mch1");
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi = mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        when(cfg.getJsapiService()).thenReturn(jsapi);
        com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse prepay = new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        prepay.setPrepayId("p1");
        when(jsapi.prepay(any())).thenReturn(prepay);
        Object result = pInvoke(svc, "executeWeChatPayment",
                "app", "u1", BigDecimal.ONE, "o2", "desc", null, null);
        assertNotNull(result);
    }

    @Test
    void payment_paymentByTianQue_defaultsOrderType() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        com.feige.service.domain.user.service.UserService us =
                (com.feige.service.domain.user.service.UserService) ReflectionTestUtils.getField(svc, "userService");
        WeChatPayConfig cfg = (WeChatPayConfig) ReflectionTestUtils.getField(svc, "weChatPayConfig");
        ReflectionTestUtils.setField(svc, "tianqueMerchantKey", "tk");
        ReflectionTestUtils.setField(svc, "tianqueApiUrl", "http://127.0.0.1:1/api");
        User u = new User();
        u.setUserId("u1");
        u.setOpenId("openid");
        when(us.getPublicUserInfo("u1")).thenReturn(u);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(PayRecord.class))).thenReturn(1);
        when(cfg.getMerchantId()).thenReturn("mch1");
        com.wechat.pay.java.service.payments.jsapi.JsapiService jsapi = mock(com.wechat.pay.java.service.payments.jsapi.JsapiService.class);
        when(cfg.getJsapiService()).thenReturn(jsapi);
        com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse prepay = new com.wechat.pay.java.service.payments.jsapi.model.PrepayResponse();
        prepay.setPrepayId("p1");
        when(jsapi.prepay(any())).thenReturn(prepay);
        Object result = pInvoke(svc, "paymentByTianQue",
                "app", "u1", BigDecimal.ONE, "o3", "desc", null);
        assertNotNull(result);
    }

    @Test
    void payment_refundWithOrderNum_amountNullUsesZero() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        PayRecord rec = new PayRecord();
        rec.setOrderNum("o1");
        rec.setAmount(null);
        rec.setRefundAmount(null);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(rec);
        assertEquals(2, svc.refundWithOrderNum(BigDecimal.ZERO, "o1"));
    }

    @Test
    void payment_refundWithOrderNum_legacyRefundSeqAndLinkInfer() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        PayRecord rec = new PayRecord();
        rec.setOrderNum("order-2");
        rec.setAmount(new BigDecimal("10.00"));
        rec.setRefundAmount(new BigDecimal("2.00"));
        rec.setRefundNum(null); // 无退款记录 → refundSeq 走 +1 分支
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(rec);
        when(mapper.update(any(), any())).thenReturn(1);
        WeChatPayConfig cfg = (WeChatPayConfig) ReflectionTestUtils.getField(svc, "weChatPayConfig");
        com.wechat.pay.java.service.refund.RefundService rs = mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(cfg.getRefundService()).thenReturn(rs);
        when(rs.create(any())).thenReturn(new com.wechat.pay.java.service.refund.model.Refund());
        when(mapper.updateById(any(PayRecord.class))).thenReturn(1);
        assertEquals(1, svc.refundWithOrderNum(BigDecimal.ONE, "order-2"));
    }

    @Test
    void payment_refundByTianQue_amountNullUsesZero() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        ReflectionTestUtils.setField(svc, "tianqueMerchantKey", "tk");
        PayRecord rec = new PayRecord();
        rec.setOrderNum("tq1");
        rec.setAmount(null);
        rec.setRefundAmount(null);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(rec);
        assertEquals(2, svc.refundByTianQue(BigDecimal.ZERO, "tq1"));
    }

    @Test
    void payment_refundByTianQue_merchantIdFallback() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        ReflectionTestUtils.setField(svc, "tianqueMerchantKey", "tk");
        ReflectionTestUtils.setField(svc, "tianqueRefundUrl", "http://127.0.0.1:1/refund");
        WeChatPayConfig cfg = (WeChatPayConfig) ReflectionTestUtils.getField(svc, "weChatPayConfig");
        PayRecord rec = new PayRecord();
        rec.setOrderNum("tq2");
        rec.setAmount(new BigDecimal("5.00"));
        rec.setRefundAmount(BigDecimal.ZERO);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(rec);
        when(mapper.update(any(), any())).thenReturn(1);
        when(cfg.getMerchantId()).thenReturn("mch-fb");
        com.wechat.pay.java.service.refund.RefundService rs = mock(com.wechat.pay.java.service.refund.RefundService.class);
        when(cfg.getRefundService()).thenReturn(rs);
        when(rs.create(any())).thenReturn(new com.wechat.pay.java.service.refund.model.Refund());
        when(mapper.updateById(any(PayRecord.class))).thenReturn(1);
        assertEquals(1, svc.refundByTianQue(BigDecimal.ONE, "tq2"));
    }

    @Test
    void payment_fulfillBusinessOrder_threeArgInfersOrderType() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        com.feige.service.domain.errand.service.ErrandOrderService es =
                (com.feige.service.domain.errand.service.ErrandOrderService) ReflectionTestUtils.getField(svc, "errandOrderService");
        PayRecord rec = new PayRecord();
        rec.setOrderNum("o1");
        rec.setOrderType(null);
        rec.setRelatedId(null);
        when(es.getOne(any(), anyBoolean())).thenReturn(null);
        pInvoke(svc, "fulfillBusinessOrder", "o1", "tx", rec);
        verify(es).getOne(any(), anyBoolean());
    }

    @Test
    void payment_handleRefundSuccess_casZeroLogs() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        PayRecord rec = new PayRecord();
        rec.setOrderNum("r1");
        rec.setRefundNum("[{\"no\":\"R1\",\"amount\":\"2.50\"}]");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(rec);
        when(mapper.update(any(), any())).thenReturn(0);
        assertDoesNotThrow(() -> svc.handleRefundSuccess("R1", true, null, null));
    }

    @Test
    void payment_extractRefundAmount_catchesInvalidJson() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        PaymentServiceImpl svc = newPayment(mapper);
        assertNull(pInvoke(svc, "extractRefundAmount", "[broken", "R1"));
    }

    // ================= FocusServiceImpl =================

    @Test
    void focus_getFollowerCount_redisThrowsFallsBack() {
        UserMapper userMapper = mock(UserMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        FocusServiceImpl svc = new FocusServiceImpl(userMapper, redis, mock(MessageProducer.class));
        com.feige.service.domain.user.mapper.FocusMapper fm = mock(com.feige.service.domain.user.mapper.FocusMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", fm);
        when(values.get("feige:focus:count:u1")).thenThrow(new RuntimeException("redis down"));
        when(fm.selectCount(any())).thenReturn(5L);
        assertEquals(5L, svc.getFollowerCount("u1"));
    }

    @Test
    void focus_unfollow_redisDeleteThrowsCaught() {
        UserMapper userMapper = mock(UserMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> sets = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(sets);
        ValueOperations<String, String> vals = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vals);
        FocusServiceImpl svc = spy(new FocusServiceImpl(userMapper, redis, mock(MessageProducer.class)));
        com.feige.service.domain.user.mapper.FocusMapper fm = mock(com.feige.service.domain.user.mapper.FocusMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", fm);
        when(fm.delete(any())).thenReturn(1);
        when(sets.remove(anyString(), anyString())).thenReturn(1L);
        when(redis.hasKey(anyString())).thenReturn(true);
        doThrow(new RuntimeException("redis down")).when(vals).decrement(anyString());
        assertDoesNotThrow(() -> svc.unfollow("u1", "u2"));
    }

    // ================= ClockInServiceImpl =================

    private ClockInServiceImpl newClock(ClockInActivityMapper am, ClockInRecordMapper rm,
                                        PaymentService ps, WalletService ws, StringRedisTemplate redis) {
        // BUG-15修复: payClockIn 使用 SET NX EX 分布式锁，统一桩化为占位成功
        org.springframework.data.redis.core.ValueOperations<String, String> vops =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vops);
        when(vops.setIfAbsent(any(), any(), any(java.time.Duration.class))).thenReturn(true);
        return new ClockInServiceImpl(am, rm, ps, ws, redis,
                new org.springframework.transaction.support.TransactionTemplate(
                        mock(org.springframework.transaction.PlatformTransactionManager.class)));
    }

    @Test
    void clockIn_payClockIn_retryRecountDayIndexExceedsTotal() {
        ClockInActivityMapper am = mock(ClockInActivityMapper.class);
        ClockInRecordMapper rm = mock(ClockInRecordMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ClockInServiceImpl svc = newClock(am, rm, mock(PaymentService.class), mock(WalletService.class), redis);
        com.feige.service.domain.social.entity.ClockInActivity act = new com.feige.service.domain.social.entity.ClockInActivity();
        act.setId("a1");
        act.setTotalDays(3);
        act.setFee(BigDecimal.ONE);
        when(am.selectById("a1")).thenReturn(act);
        // hasClockedToday(in state 0,1) → 0；dayIndex(eq state 1) → 2；重查(in state 0,1) → 3
        when(rm.selectCount(any())).thenReturn(0L, 2L, 3L);
        doThrow(new org.springframework.dao.DuplicateKeyException("dup"))
                .when(rm).insert(any(com.feige.service.domain.social.entity.ClockInRecord.class));
        assertThrows(BusinessException.class, () -> svc.payClockIn("u1", "a1", "app"));
    }

    @Test
    void clockIn_confirmClockIn_rewardFailWithNullMessage() {
        ClockInActivityMapper am = mock(ClockInActivityMapper.class);
        ClockInRecordMapper rm = mock(ClockInRecordMapper.class);
        WalletService ws = mock(WalletService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redis.opsForList()).thenReturn(listOps);
        ClockInServiceImpl svc = newClock(am, rm, mock(PaymentService.class), ws, redis);
        com.feige.service.domain.social.entity.ClockInRecord rec = new com.feige.service.domain.social.entity.ClockInRecord();
        rec.setId("r1");
        rec.setUserId("u1");
        rec.setActivityId("a1");
        rec.setState(0);
        when(rm.selectOne(any())).thenReturn(rec);
        when(rm.update(any(), any())).thenReturn(1);
        com.feige.service.domain.social.entity.ClockInActivity act = new com.feige.service.domain.social.entity.ClockInActivity();
        act.setId("a1");
        act.setTotalDays(3);
        act.setRewardAmount(new BigDecimal("5"));
        when(am.selectById("a1")).thenReturn(act);
        when(rm.selectCount(any())).thenReturn(3L);
        doThrow(new RuntimeException()).when(ws)
                .addBalanceInternal(anyString(), any(), anyString(), anyString());
        assertDoesNotThrow(() -> svc.confirmClockIn("u1", "a1", "order1"));
    }

    @Test
    void clockIn_retryFailedRewardRecords_leftPushThrows() {
        ClockInActivityMapper am = mock(ClockInActivityMapper.class);
        ClockInRecordMapper rm = mock(ClockInRecordMapper.class);
        WalletService ws = mock(WalletService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redis.opsForList()).thenReturn(listOps);
        ClockInServiceImpl svc = newClock(am, rm, mock(PaymentService.class), ws, redis);
        when(listOps.rightPop("clock_in_reward_fail")).thenReturn("{not-json", null);
        doThrow(new RuntimeException("redis down")).when(listOps).leftPush(anyString(), anyString());
        assertDoesNotThrow(() -> svc.retryFailedRewardRecords());
    }

    @Test
    void clockIn_retryFailedRewardRecords_breaksAfter51Retries() {
        ClockInActivityMapper am = mock(ClockInActivityMapper.class);
        ClockInRecordMapper rm = mock(ClockInRecordMapper.class);
        WalletService ws = mock(WalletService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redis.opsForList()).thenReturn(listOps);
        ClockInServiceImpl svc = newClock(am, rm, mock(PaymentService.class), ws, redis);
        String bad = "{not-json";
        final Object[] pops = new Object[52];
        Arrays.fill(pops, bad);
        pops[51] = null;
        final java.util.concurrent.atomic.AtomicInteger idx52 = new java.util.concurrent.atomic.AtomicInteger();
        when(listOps.rightPop("clock_in_reward_fail")).thenAnswer(inv -> {
            return pops[Math.min(idx52.getAndIncrement(), 51)];
        });
        doThrow(new RuntimeException("redis down")).when(listOps).leftPush(anyString(), anyString());
        assertDoesNotThrow(() -> svc.retryFailedRewardRecords());
    }

    // ================= ContentServiceImpl =================

    @Test
    void content_syncLikeRecordsToDb_dirtyPath() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> sets = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(sets);
        LikeRecordMapper likes = mock(LikeRecordMapper.class);
        ContentServiceImpl svc = spy(new ContentServiceImpl(redis,
                mock(BlockRecordService.class), mock(DomainEventPublisher.class),
                mock(com.feige.service.domain.ai.service.EsSearchService.class), likes,
                new ObjectMapper(), mock(MessageProducer.class), mock(ContentSecurityService.class),
                mock(com.feige.service.domain.user.service.FocusService.class),
                mock(com.feige.service.domain.content.service.AdmireService.class),
                mock(com.feige.service.domain.content.service.TopicService.class),
                mock(com.feige.service.domain.user.service.UserService.class),
                mock(com.feige.service.config.BusinessMetrics.class)));
        when(sets.members(anyString())).thenAnswer(inv -> {
            String k = inv.getArgument(0);
            if (k.endsWith(":dirty")) return Set.of("c1");
            return Set.of("u1");
        });
        // BUG-10: 同步删除 DB 前校验 Redis 键存在
        when(redis.hasKey(anyString())).thenReturn(true);
        when(likes.selectList(any())).thenReturn(List.of());
        when(likes.insert(any(com.feige.service.domain.content.entity.LikeRecord.class))).thenReturn(1);
        assertDoesNotThrow(() -> svc.syncLikeRecordsToDb());
        verify(likes, atLeast(2)).insert(any(com.feige.service.domain.content.entity.LikeRecord.class));
    }

    @Test
    void content_searchContents_esThrowsFallsBackToMysql() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ContentServiceImpl svc = spy(new ContentServiceImpl(redis,
                mock(BlockRecordService.class), mock(DomainEventPublisher.class),
                mock(com.feige.service.domain.ai.service.EsSearchService.class), mock(LikeRecordMapper.class),
                new ObjectMapper(), mock(MessageProducer.class), mock(ContentSecurityService.class),
                mock(com.feige.service.domain.user.service.FocusService.class),
                mock(com.feige.service.domain.content.service.AdmireService.class),
                mock(com.feige.service.domain.content.service.TopicService.class),
                mock(com.feige.service.domain.user.service.UserService.class),
                mock(com.feige.service.config.BusinessMetrics.class)));
        com.feige.service.domain.ai.service.EsSearchService es =
                (com.feige.service.domain.ai.service.EsSearchService) ReflectionTestUtils.getField(svc, "esSearchService");
        when(es.isAvailable()).thenReturn(true);
        when(es.search(anyString(), anyInt(), anyInt(), anyInt(), any())).thenThrow(new RuntimeException("es down"));
        doAnswer(inv -> inv.getArgument(0)).when(svc)
                .page(any(com.baomidou.mybatisplus.extension.plugins.pagination.Page.class), any());
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<Content> p =
                svc.searchContents(1, 10, 1, "kw", 1, "u1");
        assertNotNull(p);
    }

    // ================= EsSearchServiceImpl =================

    @Test
    void esSearch_batchIndex_withCreateTimeNull() throws Exception {
        OkHttpClient httpClient = mock(OkHttpClient.class);
        EsSearchServiceImpl svc = new EsSearchServiceImpl(new ObjectMapper(), httpClient);
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "scheme", "http");
        ReflectionTestUtils.setField(svc, "host", "localhost");
        ReflectionTestUtils.setField(svc, "port", 9200);
        Call call = mock(Call.class);
        when(httpClient.newCall(any())).thenReturn(call);
        Response resp = new Response.Builder()
                .request(new Request.Builder().url("http://localhost:9200/_cluster/health").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("ok")
                .body(ResponseBody.create("{}", MediaType.parse("application/json")))
                .build();
        when(call.execute()).thenReturn(resp);
        Content content = new Content();
        content.setContentId("c1");
        content.setTitle("t");
        content.setContentText("text");
        content.setCreateTime(null);
        assertDoesNotThrow(() -> svc.batchIndex(List.of(content)));
    }

    // ================= UserLevelServiceImpl =================

    @Test
    void userLevel_getUserLevelInfo_redisSetThrows() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get("feige:level:info:u1")).thenReturn(null);
        doThrow(new RuntimeException("redis down")).when(values).set(anyString(), anyString(), any(java.time.Duration.class));
        UserLevelServiceImpl svc = new UserLevelServiceImpl(
                mock(com.feige.service.domain.user.mapper.BadgeMapper.class),
                mock(com.feige.service.domain.user.mapper.UserBadgeMapper.class),
                redis, new ObjectMapper());
        com.feige.service.domain.user.mapper.UserLevelMapper ulm = mock(com.feige.service.domain.user.mapper.UserLevelMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", ulm);
        com.feige.service.domain.user.entity.UserLevel lv = new com.feige.service.domain.user.entity.UserLevel();
        lv.setUserId("u1");
        lv.setLevel(5);
        lv.setGrowthValue(1200);
        lv.setTotalPosts(1);
        lv.setTotalComments(0);
        lv.setTotalLiked(0);
        lv.setTotalSigninDays(0);
        when(ulm.selectById("u1")).thenReturn(lv);
        Map<String, Object> info = svc.getUserLevelInfo("u1");
        assertEquals(5, info.get("level"));
    }

    @Test
    void userLevel_checkAndAwardBadges_nullLevel() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        UserLevelServiceImpl svc = new UserLevelServiceImpl(
                mock(com.feige.service.domain.user.mapper.BadgeMapper.class),
                mock(com.feige.service.domain.user.mapper.UserBadgeMapper.class),
                redis, new ObjectMapper());
        com.feige.service.domain.user.mapper.UserLevelMapper ulm2 = mock(com.feige.service.domain.user.mapper.UserLevelMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", ulm2);
        when(ulm2.selectById("u1")).thenReturn(null);
        when(ulm2.insert(any(com.feige.service.domain.user.entity.UserLevel.class))).thenReturn(0);
        assertDoesNotThrow(() -> svc.checkAndAwardBadges("u1"));
    }

    // ================= HotPostServiceImpl =================

    @Test
    void hotPost_libraryDetail_duplicateContentIdsMerged() {
        com.feige.service.domain.content.mapper.HotPostLibraryMapper libMapper =
                mock(com.feige.service.domain.content.mapper.HotPostLibraryMapper.class);
        com.feige.service.domain.content.mapper.HotPostUserMapper userMapper =
                mock(com.feige.service.domain.content.mapper.HotPostUserMapper.class);
        ContentService cs = mock(ContentService.class);
        HotPostServiceImpl svc = new HotPostServiceImpl(libMapper, userMapper, cs);
        HotPostLibrary e1 = new HotPostLibrary();
        e1.setId("h1");
        e1.setContentId("c1");
        e1.setSchoolId(1);
        e1.setWeight(10);
        HotPostLibrary e2 = new HotPostLibrary();
        e2.setId("h2");
        e2.setContentId("c1");
        e2.setSchoolId(1);
        e2.setWeight(20);
        when(libMapper.selectList(any())).thenReturn(List.of(e1, e2));
        Content c = new Content();
        c.setContentId("c1");
        c.setTitle("t");
        when(cs.listByIds(any())).thenReturn(List.of(c, c));
        List<Map<String, Object>> detail = svc.getHotPostLibraryDetail(1);
        assertEquals(2, detail.size());
    }

    // ================= LotteryServiceImpl =================

    @Test

    void lottery_createLottery_invalidDeadlineThrows() {
        LotteryPrizeMapper pm = mock(LotteryPrizeMapper.class);
        LotteryParticipantMapper part = mock(LotteryParticipantMapper.class);
        LotteryServiceImpl svc = spy(new LotteryServiceImpl(pm, part, mock(ContentService.class)));
        com.feige.service.domain.social.mapper.LotteryActivityMapper am =
                mock(com.feige.service.domain.social.mapper.LotteryActivityMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", am);
        assertThrows(BusinessException.class,
                () -> svc.createLottery("u1", "c1", 1, "抽奖", "活动", null, 10, "garbage", List.of()));
    }

    @Test
    void lottery_drawLottery_minParticipantsNullDefaultsTo1() {
        LotteryPrizeMapper pm = mock(LotteryPrizeMapper.class);
        LotteryParticipantMapper part = mock(LotteryParticipantMapper.class);
        LotteryServiceImpl svc = spy(new LotteryServiceImpl(pm, part, mock(ContentService.class)));
        com.feige.service.domain.social.mapper.LotteryActivityMapper am =
                mock(com.feige.service.domain.social.mapper.LotteryActivityMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", am);
        LotteryActivity act = new LotteryActivity();
        act.setLotteryId("l1");
        act.setMinParticipants(null);
        act.setState(1);
        when(am.selectById("l1")).thenReturn(act);
        when(part.selectList(any())).thenReturn(List.of());
        assertThrows(BusinessException.class, () -> svc.drawLottery("l1", "u1"));
    }

    // ================= PlateServiceImpl =================

    @Test
    void plate_toggleJoin_redisAddZeroReturnsTrue() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> sets = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(sets);
        PlateServiceImpl svc = spy(new PlateServiceImpl(redis,
                mock(com.feige.service.domain.content.mapper.UserPlateMapper.class)));
        when(sets.isMember("feige:plate:members:p1", "u1")).thenReturn(Boolean.FALSE);
        when(sets.add("feige:plate:members:p1", "u1")).thenReturn(0L);
        assertTrue(svc.toggleJoin("p1", "u1"));
    }

    // ================= AdmireServiceImpl =================

    @Test
    void admire_toggleDislike_redisMissButDbReactionExists() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> sets = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(sets);
        ContentService cs = mock(ContentService.class);
        AdmireServiceImpl svc = spy(new AdmireServiceImpl(redis, cs,
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.domain.social.service.ScoreRecordService.class),
                mock(MessageProducer.class)));
        when(sets.isMember("feige:admire:dislike:c1", "u1")).thenReturn(null);
        com.feige.service.domain.content.mapper.AdmireMapper am2 =
                mock(com.feige.service.domain.content.mapper.AdmireMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", am2);
        when(am2.selectCount(any())).thenReturn(1L);
        when(sets.remove("feige:admire:dislike:c1", "u1")).thenReturn(1L);
        doReturn(true).when(svc).remove(any());
        assertDoesNotThrow(() -> svc.toggleDislike("c1", "u1", 1));
    }

    // ================= WeChatPayConfig =================

    @Test
    void weChatPayConfig_getMerchantId_fallsBackToStatic() {
        DynamicPayConfigManager mgr = mock(DynamicPayConfigManager.class);
        WeChatProperties props = new WeChatProperties();
        props.getMch().setId("static-mch");
        when(mgr.getMerchantId()).thenReturn(null);
        WeChatPayConfig cfg = new WeChatPayConfig(mgr, props);
        assertEquals("static-mch", cfg.getMerchantId());
        when(mgr.getApiV3Key()).thenReturn(null);
        assertNull(cfg.getApiV3Key());
    }

    // ================= AIModerationClient =================

    @Test
    void aiModeration_nonNumericConfidenceAndNonListCategories() throws Exception {
        AIModerationClient client = new AIModerationClient();
        org.springframework.web.client.RestTemplate rt = mock(org.springframework.web.client.RestTemplate.class);
        ReflectionTestUtils.setField(client, "restTemplate", rt);
        ReflectionTestUtils.setField(client, "enabled", true);
        ReflectionTestUtils.setField(client, "apiUrl", "http://localhost:1/moderate");
        ReflectionTestUtils.setField(client, "apiKey", "k");
        String body = "{\"confidence\":\"0.99\",\"categories\":\"not-a-list\"}";
        org.springframework.http.ResponseEntity<String> resp =
                org.springframework.http.ResponseEntity.ok(body);
        when(rt.exchange(anyString(), any(), any(), eq(String.class))).thenReturn(resp);
        com.feige.service.ai.ModerationResult result = client.moderate("hello", "text");
        assertNotNull(result);
    }

    // ================= DynamicPayConfigManager =================

    @Test
    void dynamicPayConfig_refresh_withDbBase64PrivateKey() {
        com.feige.service.domain.payment.service.PayConfigService pcs =
                mock(com.feige.service.domain.payment.service.PayConfigService.class);
        WeChatProperties props = new WeChatProperties();
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(pcs, props);
        com.feige.service.domain.payment.entity.PayConfig db = new com.feige.service.domain.payment.entity.PayConfig();
        db.setEnabled(1);
        db.setMchId("dbmch");
        db.setApiV3Key("dbv3");
        db.setMchSerialNo("DBSER");
        db.setPrivateKeyContent(Base64.getEncoder().encodeToString("not-a-real-key".getBytes()));
        db.setAppId("db-app");
        db.setAppSecret("db-sec");
        db.setNotifyUrl("http://n");
        db.setRefundNotifyUrl("http://rn");
        db.setTransferNotifyUrl("http://tn");
        when(pcs.getConfig("wechat")).thenReturn(db);
        when(pcs.getConfig("tianque")).thenReturn(null);
        assertDoesNotThrow(mgr::refresh);
        assertEquals("dbmch", props.getMch().getId());
    }

    @Test
    void dynamicPayConfig_refresh_tianqueReadThrows() {
        com.feige.service.domain.payment.service.PayConfigService pcs =
                mock(com.feige.service.domain.payment.service.PayConfigService.class);
        WeChatProperties props = new WeChatProperties();
        props.getMch().setId("");
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(pcs, props);
        when(pcs.getConfig("wechat")).thenReturn(null);
        when(pcs.getConfig("tianque")).thenThrow(new RuntimeException("db down"));
        assertDoesNotThrow(mgr::refresh);
    }

    @Test
    void dynamicPayConfig_fallbackGetters() {
        com.feige.service.domain.payment.service.PayConfigService pcs =
                mock(com.feige.service.domain.payment.service.PayConfigService.class);
        WeChatProperties props = new WeChatProperties();
        props.getMch().setId("static-mch");
        props.getMch().setApiV3Key("static-v3");
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(pcs, props);
        assertEquals("static-mch", mgr.getMerchantId());
        assertEquals("static-v3", mgr.getApiV3Key());
    }

    // ================= VipServiceImpl =================

    @Test
    void vip_getVipTypeName_quarterAndUnknown() {
        VipServiceImpl svc = new VipServiceImpl(
                mock(com.feige.service.domain.payment.service.PayRecordService.class),
                mock(com.feige.service.domain.payment.service.PayConfigService.class),
                mock(PaymentService.class));
        assertEquals("季卡", ReflectionTestUtils.invokeMethod(svc, "getVipTypeName", 2));
        assertEquals("未知", ReflectionTestUtils.invokeMethod(svc, "getVipTypeName", 9));
    }

    // ================= WalletServiceImpl =================

    @Test
    void wallet_withdraw_nullUpdatedRiderAndDescription() {
        ErrandRiderMapper riderMapper = mock(ErrandRiderMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        com.feige.service.domain.errand.service.ErrandRiderService rs =
                mock(com.feige.service.domain.errand.service.ErrandRiderService.class);
        com.feige.service.domain.errand.service.RiderBalanceRecordService rbrs =
                mock(com.feige.service.domain.errand.service.RiderBalanceRecordService.class);
        com.feige.service.domain.payment.mapper.PayRecordMapper prm = mock(com.feige.service.domain.payment.mapper.PayRecordMapper.class);
        WalletServiceImpl svc = spy(new WalletServiceImpl(rs, rbrs,
                mock(UserWalletService.class), mock(WeChatPayConfig.class), prm,
                mock(com.feige.service.domain.user.service.UserService.class), redis));
        ErrandRider rider = new ErrandRider();
        rider.setId("r1");
        rider.setUserId("u1");
        rider.setAuditState(1);
        rider.setIsBanned(0);
        rider.setBalance(new BigDecimal("100"));
        when(rs.getRiderByUserId("u1")).thenReturn(rider, rider, null);
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(100L);
        when(rs.getBaseMapper()).thenReturn(riderMapper);
        when(riderMapper.update(any(), any())).thenReturn(1);
        when(prm.insert(any(PayRecord.class))).thenReturn(1);
        assertThrows(RuntimeException.class, () -> svc.withdraw("u1", BigDecimal.TEN, null));
    }

    @Test
    void wallet_restoreRiderBalance_nonNullValues() {
        ErrandRiderMapper riderMapper = mock(ErrandRiderMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        com.feige.service.domain.errand.service.ErrandRiderService rs =
                mock(com.feige.service.domain.errand.service.ErrandRiderService.class);
        com.feige.service.domain.errand.service.RiderBalanceRecordService rbrs =
                mock(com.feige.service.domain.errand.service.RiderBalanceRecordService.class);
        com.feige.service.domain.payment.mapper.PayRecordMapper prm = mock(com.feige.service.domain.payment.mapper.PayRecordMapper.class);
        WalletServiceImpl svc = spy(new WalletServiceImpl(rs, rbrs,
                mock(UserWalletService.class), mock(WeChatPayConfig.class), prm,
                mock(com.feige.service.domain.user.service.UserService.class), redis));
        ErrandRider rider = new ErrandRider();
        rider.setId("r2");
        rider.setUserId("u2");
        rider.setBalance(new BigDecimal("50"));
        when(rs.getRiderByUserId("u2")).thenReturn(rider, rider);
        when(rs.getBaseMapper()).thenReturn(riderMapper);
        when(riderMapper.update(any(), any())).thenReturn(1);
        assertDoesNotThrow(() -> svc.restoreRiderBalance("u2", new BigDecimal("3"), "manual"));
    }

    @Test
    void userWallet_restore_nullUpdated() {
        com.feige.service.domain.payment.mapper.UserWalletMapper wm =
                mock(com.feige.service.domain.payment.mapper.UserWalletMapper.class);
        com.feige.service.domain.payment.mapper.UserWalletRecordMapper wrm =
                mock(com.feige.service.domain.payment.mapper.UserWalletRecordMapper.class);
        UserWalletServiceImpl svc = spy(new UserWalletServiceImpl(wm, wrm));
        com.feige.service.domain.payment.entity.UserWallet wallet = new com.feige.service.domain.payment.entity.UserWallet();
        wallet.setId(1L);
        wallet.setUserId("u1");
        doReturn(wallet).when(svc).getById("u1");
        when(wm.update(any(), any())).thenReturn(1);
        when(wm.selectById("w1")).thenReturn(null);
        when(wrm.insert(any(com.feige.service.domain.payment.entity.UserWalletRecord.class))).thenReturn(1);
        assertDoesNotThrow(() -> svc.confirmFrozenOut("u1", BigDecimal.ONE, "r1", "desc"));
    }

    // ================= SecondhandServiceImpl =================

    private SecondhandServiceImpl newSecondhand() {
        SecondhandServiceImpl svc = new SecondhandServiceImpl(
                mock(StringRedisTemplate.class),
                mock(WalletService.class),
                mock(com.feige.service.domain.payment.service.PaymentCompensationService.class),
                mock(PaymentService.class),
                mock(com.feige.service.domain.social.service.WeChatSubscribeService.class),
                mock(BlockRecordService.class),
                mock(com.feige.service.domain.content.service.InformService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        return svc;
    }

    @Test
    void secondhand_pageWithMinPriceAndStatusMinusOne() {
        SecondhandServiceImpl svc = spy(newSecondhand());
        com.feige.service.domain.trade.mapper.SecondhandMapper mapper =
                mock(com.feige.service.domain.trade.mapper.SecondhandMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        when(mapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        when(svc.page(any(com.baomidou.mybatisplus.extension.plugins.pagination.Page.class), any()))
                .thenAnswer(inv -> inv.getArgument(0));
        assertNotNull(svc.pageSecondhandWithPrice(1, 10, 1, null, "2", null, new BigDecimal("5"), new BigDecimal("100"), null));
        assertNotNull(svc.pageUserSecondhand(1, 10, "u1", -1));
    }

    @Test
    void secondhand_releaseExpiredOrders_empty() {
        SecondhandServiceImpl svc = spy(newSecondhand());
        com.feige.service.domain.trade.mapper.SecondhandMapper mapper =
                mock(com.feige.service.domain.trade.mapper.SecondhandMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        when(mapper.selectList(any())).thenReturn(List.of());
        assertEquals(0, svc.releaseExpiredOrders());
    }

    @Test
    void secondhand_autoApproveRefund_empty() {
        SecondhandServiceImpl svc = spy(newSecondhand());
        com.feige.service.domain.trade.mapper.SecondhandMapper mapper =
                mock(com.feige.service.domain.trade.mapper.SecondhandMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        when(mapper.selectList(any())).thenReturn(List.of());
        assertEquals(0, svc.autoApproveRefund());
    }

    @Test
    void secondhand_hasReviewed_buyerUnrated() {
        SecondhandServiceImpl svc = spy(newSecondhand());
        com.feige.service.domain.trade.mapper.SecondhandMapper shm =
                mock(com.feige.service.domain.trade.mapper.SecondhandMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", shm);
        com.feige.service.domain.trade.entity.Secondhand item = new com.feige.service.domain.trade.entity.Secondhand();
        item.setId("s1");
        item.setApplicantId("u1");
        item.setOrderBuyerRating(null);
        when(shm.selectById("s1")).thenReturn(item);
        assertFalse(svc.hasReviewed("s1", "u1"));
    }

    @Test
    void secondhand_validateStatusTransition_cases() {
        SecondhandServiceImpl svc = spy(newSecondhand());
        // P2-9.1: 4 现为待审核状态（低信用先审后发）——待审核→已售出属非法转换，抛业务异常
        assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(svc, "validateStatusTransition", 4, 2));
        assertThrows(BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(svc, "validateStatusTransition", 2, 0));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(svc, "validateStatusTransition", 0, 2));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(svc, "validateStatusTransition", 3, 0));
    }

    // ================= ExchangeServiceImpl =================

    @Test
    void exchange_adminUpdateItem_nullFieldsSkipSet() {
        ExchangeItemMapper itemMapper = mock(ExchangeItemMapper.class);
        ExchangeRecordMapper recMapper = mock(ExchangeRecordMapper.class);
        ExchangeServiceImpl svc = spy(new ExchangeServiceImpl(itemMapper, recMapper,
                mock(com.feige.service.domain.social.service.ScoreRecordService.class),
                mock(org.springframework.data.redis.core.StringRedisTemplate.class)));
        ExchangeItem item = new ExchangeItem();
        item.setId(1L);
        item.setName(null);
        item.setDescription(null);
        item.setStock(null);
        item.setPointsRequired(null);
        when(itemMapper.update(any(), any())).thenReturn(1);
        assertDoesNotThrow(() -> svc.adminUpdateItem(1L, item));
    }

    // ================= SensitiveWordServiceImpl =================

    @Test
    void sensitiveWord_batchImport_skipsBlankCategory() {
        SensitiveWordServiceImpl svc = spy(new SensitiveWordServiceImpl());
        com.feige.service.domain.content.mapper.SensitiveWordMapper swm =
                mock(com.feige.service.domain.content.mapper.SensitiveWordMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", swm);
        when(swm.insert(any(com.feige.service.domain.content.entity.SensitiveWord.class))).thenReturn(1);
        assertEquals(0, svc.batchImport(List.of(), "c1"));
        assertEquals(1, svc.batchImport(List.of("敏感词"), null));
    }

    // ================= ErrandSmartDispatchService =================

    @Test
    void errandDispatch_getRiderName_redisThrows() {
        ErrandSmartDispatchService svc = new ErrandSmartDispatchService();
        org.springframework.data.redis.core.RedisTemplate<String, Object> rt =
                mock(org.springframework.data.redis.core.RedisTemplate.class);
        ReflectionTestUtils.setField(svc, "redisTemplate", rt);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(rt.opsForHash()).thenReturn(hashOps);
        when(hashOps.get("feige:rider:info:r1", "name")).thenThrow(new RuntimeException("redis down"));
        String name = (String) ReflectionTestUtils.invokeMethod(svc, "getRiderName", "r1");
        assertTrue(name.contains("r1"));
    }

    // ================= ShardingDataConsistencyChecker =================

    @Test
    void sharding_checkTableConsistency_invalidTableReturns() {
        DataSource ds = mock(DataSource.class);
        ShardingDataConsistencyChecker checker = new ShardingDataConsistencyChecker(ds,
                mock(org.springframework.core.env.Environment.class));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(checker,
                "checkTableConsistency", "evil;drop", "db", "pat%", "k"));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(checker,
                "checkTableConsistency", "content", "feige_content", "content_%", "user_id"));
    }

    // ================= PageTemplateServiceImpl publish 新路径 =================

    @Test
    void pageTemplate_publish_usesRevisionPathWhenMapperPresent() {
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        PageTemplateRevisionMapper revisionMapper = mock(PageTemplateRevisionMapper.class);
        PageTemplateReleaseOutboxMapper outboxMapper = mock(PageTemplateReleaseOutboxMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        PageTemplateServiceImpl svc = spy(new PageTemplateServiceImpl(redis, new ObjectMapper(),
                revisionMapper, outboxMapper));
        ReflectionTestUtils.setField(svc, "baseMapper", pageMapper);
        PageTemplate page = new PageTemplate();
        page.setId(1L);
        page.setVersion(0);
        page.setSchoolId(1);
        page.setDraftVersionId(100L);
        page.setUpdateBy("admin");
        String schemaJson = "[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"text\":\"hi\"}}]";
        page.setSchema(schemaJson);
        when(pageMapper.selectById(1L)).thenReturn(page);
        when(pageMapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox.class))).thenReturn(1);
        PageTemplateRevision rev = new PageTemplateRevision();
        rev.setId(100L);
        rev.setTemplateId(1L);
        rev.setSchema(schemaJson);
        when(revisionMapper.selectById(100L)).thenReturn(rev);
        assertEquals("{\"schemaVersion\":1,\"blocks\":[]}",
                ReflectionTestUtils.invokeMethod(svc, "canonicalSchema", (String) null));
        assertDoesNotThrow(() -> svc.publish(1L, 1));
    }
}
