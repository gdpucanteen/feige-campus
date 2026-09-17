package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.operation.service.impl.PageTemplateReleaseOutboxWorker;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.PiiEncryptionService;
import com.feige.service.domain.user.service.impl.UserServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.MqIdempotentService;
import com.feige.service.mq.NotificationConsumer;
import com.feige.service.mq.NotificationMessage;
import com.feige.service.mq.PaymentCallbackConsumer;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service 覆盖缺口批量补齐（第五批）：MQ 三件套（NotificationConsumer /
 * PaymentCallbackConsumer / PageTemplateReleaseOutboxWorker 剩余分支）、
 * UserServiceImpl.deleteAccount 异常/分支、SchoolEncryptConfig 空密钥/补齐分支、
 * PiiEncryptionService 构造器与加密分支。
 */
class ServiceGapBatch5Test extends MybatisPlusTestBase {

    // ================= NotificationConsumer =================

    private NotificationConsumer newNotiConsumer(RemindService remindSvc, RedisTemplate<String, Object> redisTpl,
                                                 MqIdempotentService idem) {
        NotificationConsumer c = new NotificationConsumer();
        ReflectionTestUtils.setField(c, "remindService", remindSvc);
        ReflectionTestUtils.setField(c, "redisTemplate", redisTpl);
        ReflectionTestUtils.setField(c, "idempotentService", idem);
        return c;
    }

    @SuppressWarnings("unchecked")
    @Test
    void notificationConsumer_systemBroadcast_andPush() throws Exception {
        RemindService remindSvc = mock(RemindService.class);
        RedisTemplate<String, Object> redisTpl = mock(RedisTemplate.class);
        MqIdempotentService idem = mock(MqIdempotentService.class);
        Channel channel = mock(Channel.class);
        when(idem.checkAndMark(anyString())).thenReturn(true);

        // 广播：toUserId null → 仅 convertAndSend
        NotificationMessage broadcast = NotificationMessage.builder()
                .type(NotificationMessage.NotificationType.SYSTEM).toUserId(null)
                .title("t").content("c").build();
        NotificationConsumer c = newNotiConsumer(remindSvc, redisTpl, idem);
        c.handleNotification(broadcast, channel, 1L);
        verify(redisTpl).convertAndSend(eq("feige:ws:push:broadcast"), any(Map.class));
        verify(remindSvc, never()).createRemind(any());
        verify(channel).basicAck(1L, false);

        // 广播 convertAndSend 抛异常 → 吞掉并继续 ACK
        doThrow(new RuntimeException("redis down")).when(redisTpl).convertAndSend(anyString(), any());
        c.handleNotification(broadcast, channel, 2L);
        verify(channel).basicAck(2L, false);

        // 指定用户 → persistAndPush：写消息表 + 定向推送
        NotificationMessage toUser = NotificationMessage.builder()
                .type(NotificationMessage.NotificationType.SYSTEM).toUserId("u9")
                .fromUserId("sys").title("t").content("c").bizId("b1").build();
        c.handleNotification(toUser, channel, 3L);
        verify(remindSvc).createRemind(argThat(r -> "u9".equals(r.getUserId()) && r.getType() == 7));
        verify(redisTpl).convertAndSend(eq("feige:ws:push:u9"), any(Map.class));
    }

    @Test
    void notificationConsumer_idempotentDuplicate_andError() throws Exception {
        RemindService remindSvc = mock(RemindService.class);
        RedisTemplate<String, Object> redisTpl = mock(RedisTemplate.class);
        MqIdempotentService idem = mock(MqIdempotentService.class);
        Channel channel = mock(Channel.class);
        NotificationConsumer c = newNotiConsumer(remindSvc, redisTpl, idem);

        // 幂等拦截 → ack 并返回
        when(idem.checkAndMark(anyString())).thenReturn(false);
        c.handleNotification(NotificationMessage.builder()
                .type(NotificationMessage.NotificationType.LIKE).toUserId("u1").bizId("x").build(),
                channel, 5L);
        verify(channel).basicAck(5L, false);

        // 处理抛异常 → clearMark + nack
        when(idem.checkAndMark(anyString())).thenReturn(true);
        doThrow(new RuntimeException("boom")).when(remindSvc).createRemind(any());
        // CHAT 走 persistAndPush，createRemind 失败会被内部 catch（不触发外层）→ 用 MENTION? 不，
        // persistAndPush 内部 catch 了 DB 异常。为触发外层 catch，让 idempotent.clearMark 抛异常？
        // 简单方案：remindSvc.createRemind 正常，但 redis convertAndSend 抛异常也被内部 catch。
        // 外层 catch 仅在 switch 分发本身抛异常时触发 → 这里构造 type=null 触发 NPE。
        NotificationMessage bad = new NotificationMessage();
        c.handleNotification(bad, channel, 6L);
        verify(idem).clearMark(anyString());
        verify(channel).basicNack(6L, false, false);
    }

    // ================= PaymentCallbackConsumer =================

    @Test
    void paymentCallbackConsumer_paySuccess_branches() throws Exception {
        PaymentService paymentSvc = mock(PaymentService.class);
        RemindService remindSvc = mock(RemindService.class);
        RedisTemplate<String, Object> redisTpl = mock(RedisTemplate.class);
        ScoreRecordService scoreSvc = mock(ScoreRecordService.class);
        MqIdempotentService idem = mock(MqIdempotentService.class);
        Channel channel = mock(Channel.class);
        when(idem.checkAndMark(anyString(), anyBoolean())).thenReturn(true);

        PaymentCallbackConsumer c = new PaymentCallbackConsumer();
        ReflectionTestUtils.setField(c, "paymentService", paymentSvc);
        ReflectionTestUtils.setField(c, "remindService", remindSvc);
        ReflectionTestUtils.setField(c, "redisTemplate", redisTpl);
        ReflectionTestUtils.setField(c, "scoreRecordService", scoreSvc);
        ReflectionTestUtils.setField(c, "walletService", mock(WalletService.class));
        ReflectionTestUtils.setField(c, "idempotentService", idem);

        // 支付记录不存在 → return
        doReturn(null).when(paymentSvc).getOne(any(), anyBoolean());
        c.handlePaymentCallback(new MessageProducer.PaymentCallbackMessage("o1", "PAY_SUCCESS"), channel, 1L);
        verify(channel).basicAck(1L, false);

        // RECHARGE → 积分 = 金额*10（setScale DOWN）
        PayRecord record = new PayRecord();
        record.setUserId("u1");
        record.setOrderNum("o2");
        record.setOrderType("RECHARGE");
        record.setAmount(new BigDecimal("100.55"));
        doReturn(record).when(paymentSvc).getOne(any(), anyBoolean());
        c.handlePaymentCallback(new MessageProducer.PaymentCallbackMessage("o2", "PAY_SUCCESS"), channel, 2L);
        verify(scoreSvc).addScore(eq("u1"), eq(8), eq("o2"), eq(1005));
        verify(remindSvc).createRemind(any());
        verify(channel).basicAck(2L, false);

        // 非充值类型 → 跳过积分
        PayRecord food = new PayRecord();
        food.setUserId("u2");
        food.setOrderNum("o3");
        food.setOrderType("FOOD");
        food.setAmount(new BigDecimal("20"));
        doReturn(food).when(paymentSvc).getOne(any(), anyBoolean());
        c.handlePaymentCallback(new MessageProducer.PaymentCallbackMessage("o3", "PAY_SUCCESS"), channel, 3L);
        verify(scoreSvc, never()).addScore(eq("u2"), anyInt(), anyString(), anyInt());

        // 积分变更抛异常 → handlePaySuccess 内部 catch 吞掉 → 正常 ACK
        doReturn(record).when(paymentSvc).getOne(any(), anyBoolean());
        doThrow(new RuntimeException("score down")).when(scoreSvc).addScore(anyString(), anyInt(), anyString(), anyInt());
        c.handlePaymentCallback(new MessageProducer.PaymentCallbackMessage("o2", "PAY_SUCCESS"), channel, 4L);
        verify(channel).basicAck(4L, false);

        // 查询支付记录抛异常 → 外层 catch → clearMark + nack
        doThrow(new RuntimeException("query down")).when(paymentSvc).getOne(any(), anyBoolean());
        c.handlePaymentCallback(new MessageProducer.PaymentCallbackMessage("o4", "PAY_SUCCESS"), channel, 5L);
        verify(idem).clearMark(anyString());
        verify(channel).basicNack(5L, false, false);
    }

    // ================= PageTemplateReleaseOutboxWorker =================

    @Test
    void outboxWorker_claimSkipAndAttemptsNull() {
        PageTemplateReleaseOutboxMapper outboxMapper = mock(PageTemplateReleaseOutboxMapper.class);
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        PageTemplateRevisionMapper revisionMapper = mock(PageTemplateRevisionMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        PageTemplateReleaseOutboxWorker worker = new PageTemplateReleaseOutboxWorker(
                outboxMapper, pageMapper, revisionMapper, redis, mapper);

        // claim 返回 0（未被认领）→ continue，不 refresh
        PageTemplateReleaseOutbox o1 = new PageTemplateReleaseOutbox()
                .setId(1L).setTemplateId(1L).setRevisionId(1L).setState("PENDING").setAttempts(null)
                .setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        when(outboxMapper.selectList(any())).thenReturn(Collections.singletonList(o1));
        when(outboxMapper.update(any(UpdateWrapper.class))).thenReturn(0);
        worker.processDueReleases();
        verify(pageMapper, never()).selectById(anyLong());
        verify(values, never()).set(anyString(), anyString(), anyLong(), any());

        // attempts null + claim 成功 + page null → markFailedOrRetry（attempts=1 → PENDING 重试）
        PageTemplateReleaseOutbox o2 = new PageTemplateReleaseOutbox()
                .setId(2L).setReleaseId("r2").setTemplateId(2L).setRevisionId(2L).setState("PENDING").setAttempts(null)
                .setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        when(outboxMapper.selectList(any())).thenReturn(Collections.singletonList(o2));
        when(outboxMapper.update(any(UpdateWrapper.class))).thenReturn(1);
        when(pageMapper.selectById(2L)).thenReturn(null);
        worker.processDueReleases();
        // claim(1) + markFailedOrRetry(1)
        verify(outboxMapper, times(3)).update(any(UpdateWrapper.class));
    }

    @Test
    void outboxWorker_refreshCacheBranchesAndTruncate() throws Exception {
        PageTemplateReleaseOutboxMapper outboxMapper = mock(PageTemplateReleaseOutboxMapper.class);
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        PageTemplateRevisionMapper revisionMapper = mock(PageTemplateRevisionMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        PageTemplateReleaseOutboxWorker worker = new PageTemplateReleaseOutboxWorker(
                outboxMapper, pageMapper, revisionMapper, redis, mapper);

        // revision 缺失 → IllegalStateException → markFailedOrRetry（错误消息入 last_error）
        PageTemplateReleaseOutbox o1 = new PageTemplateReleaseOutbox()
                .setId(3L).setReleaseId("r3").setTemplateId(3L).setRevisionId(3L).setState("PENDING").setAttempts(0)
                .setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        PageTemplate page = new PageTemplate().setId(3L).setPageKey("home").setSchoolId(7).setStatus(1)
                .setUpdateTime(LocalDateTime.now());
        when(outboxMapper.selectList(any())).thenReturn(Collections.singletonList(o1));
        when(outboxMapper.update(any(UpdateWrapper.class))).thenReturn(1);
        when(pageMapper.selectById(3L)).thenReturn(page);
        when(revisionMapper.selectById(3L)).thenReturn(null);
        worker.processDueReleases();

        // 状态 ≠ 1 → IllegalStateException
        PageTemplateReleaseOutbox o2 = new PageTemplateReleaseOutbox()
                .setId(4L).setReleaseId("r4").setTemplateId(4L).setRevisionId(4L).setState("PENDING").setAttempts(0)
                .setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        PageTemplate off = new PageTemplate().setId(4L).setPageKey("off").setSchoolId(0).setStatus(0)
                .setUpdateTime(LocalDateTime.now());
        when(pageMapper.selectById(4L)).thenReturn(off);
        when(revisionMapper.selectById(4L)).thenReturn(new PageTemplateRevision().setId(4L).setSchema("{}"));
        worker.processDueReleases();

        // 正常 + updateTime null → legacy "0" 写入
        PageTemplateReleaseOutbox o3 = new PageTemplateReleaseOutbox()
                .setId(5L).setReleaseId("r5").setTemplateId(5L).setRevisionId(5L).setState("PENDING").setAttempts(0)
                .setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        PageTemplate noTime = new PageTemplate().setId(5L).setPageKey("np").setSchoolId(1).setStatus(1);
        when(outboxMapper.selectList(any())).thenReturn(Collections.singletonList(o3));
        when(pageMapper.selectById(5L)).thenReturn(noTime);
        when(revisionMapper.selectById(5L)).thenReturn(new PageTemplateRevision().setId(5L)
                .setSchema("{\"schemaVersion\":1,\"blocks\":[]}"));
        worker.processDueReleases();
        verify(values).set(contains(":v0"), anyString(), anyLong(), any());

        // truncate：null → "unknown error"；超长 → 截断
        java.lang.reflect.Method tr = PageTemplateReleaseOutboxWorker.class.getDeclaredMethod("truncate", String.class);
        tr.setAccessible(true);
        assertEquals("unknown error", tr.invoke(worker, new Object[]{null}));
        String longMsg = "x".repeat(1500);
        assertEquals(1000, ((String) tr.invoke(worker, longMsg)).length());
    }

    // ================= UserServiceImpl.deleteAccount =================

    @Test
    void user_deleteAccount_errorAndSessionBranches() {
        UserMapper mapper = mock(UserMapper.class);
        UserServiceImpl svc = new UserServiceImpl(
                mock(com.feige.common.security.JwtUtils.class), mock(com.feige.common.security.RsaUtils.class),
                mock(StringRedisTemplate.class), new ObjectMapper(),
                mock(com.feige.service.domain.user.mapper.SchoolMapper.class),
                mock(com.feige.service.domain.user.service.SmsService.class),
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);

        // userId 空 → VALIDATION
        assertThrows(BusinessException.class, () -> svc.deleteAccount(""));
        // 用户不存在
        when(mapper.selectById("u-x")).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.deleteAccount("u-x"));
        // 已注销（state=4）
        User gone = new User();
        gone.setUserId("u-g");
        gone.setUserState(4);
        when(mapper.selectById("u-g")).thenReturn(gone);
        assertThrows(BusinessException.class, () -> svc.deleteAccount("u-g"));
        // 正常注销 + openId 非空 → 清 session 缓存 + 缓存删除异常被吞
        User ok = new User();
        ok.setUserId("u-ok");
        ok.setOpenId("open1");
        when(mapper.selectById("u-ok")).thenReturn(ok);
        // BUG-1修复: 匿名化改用 LambdaUpdateWrapper 显式置空（updateById 跳过 null 字段）
        when(mapper.update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1);
        svc.deleteAccount("u-ok");
        verify(mapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    // ================= SchoolEncryptConfig =================

    @Test
    void schoolEncrypt_noKeyAndPadKeyBranches() {
        // 密钥未配置 → 原样返回
        SchoolEncryptConfig noKey = new SchoolEncryptConfig();
        assertEquals("hello", noKey.encrypt("hello"));
        assertEquals("ENC:x", noKey.decrypt("ENC:x"));
        assertFalse(noKey.isEncryptionEnabled());

        // 32 字节密钥 → 截断分支
        SchoolEncryptConfig key32 = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(key32, "aesKey", "k".repeat(40));
        key32.init();
        String enc32 = key32.encrypt("你好");
        assertEquals("你好", key32.decrypt(enc32));

        // 24 字节密钥 → 24 字节分支
        SchoolEncryptConfig key24 = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(key24, "aesKey", "k".repeat(24));
        key24.init();
        assertEquals("v", key24.decrypt(key24.encrypt("v")));

        // 非 ENC 输入 → 原样返回（已配置密钥）
        assertEquals("plain", key32.decrypt("plain"));
    }

    // ================= PiiEncryptionService =================

    @Test
    void piiEncryptionService_branches() {
        // 开发环境无密钥 → 不加密
        PiiEncryptionService noKey = new PiiEncryptionService("", "dev");
        assertNull(noKey.encrypt(null));
        assertEquals("x", noKey.encrypt("x"));
        assertNull(noKey.decrypt(null));
        assertEquals("y", noKey.decrypt("y"));

        // 生产环境无密钥 → 抛异常
        assertThrows(IllegalStateException.class, () -> new PiiEncryptionService("", "prod"));

        // 短密钥补齐 16 字节
        PiiEncryptionService shortKey = new PiiEncryptionService("abc", "dev");
        String c1 = shortKey.encrypt("pii-1");
        assertEquals("pii-1", shortKey.decrypt(c1));

        // 长密钥截断 32 字节
        PiiEncryptionService longKey = new PiiEncryptionService("k".repeat(40), "dev");
        assertEquals("pii-2", longKey.decrypt(longKey.encrypt("pii-2")));

        // 解密失败 → null
        assertNull(longKey.decrypt("YWJj"));   // 长度不足
        assertNull(longKey.decrypt("not-base64!!"));
        // 正常密钥（16 字节）roundtrip
        PiiEncryptionService std = new PiiEncryptionService("0123456789abcdef", "dev");
        String enc = std.encrypt("hello");
        assertTrue(std.isEncrypted(enc));
        assertEquals("hello", std.decrypt(enc));
        assertFalse(std.isEncrypted(""));
        assertFalse(std.isEncrypted(null));
        assertFalse(std.isEncrypted("YWJj"));  // 长度不足 29
    }
}
