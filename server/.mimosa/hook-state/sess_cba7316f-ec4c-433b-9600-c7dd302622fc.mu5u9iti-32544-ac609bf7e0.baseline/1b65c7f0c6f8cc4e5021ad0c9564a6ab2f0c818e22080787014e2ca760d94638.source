package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.PageTemplateDraftCommand;
import com.feige.service.domain.operation.service.impl.PageTemplateReleaseOutboxWorker;
import com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.impl.ActivityOwnerServiceImpl;
import com.feige.service.domain.social.service.impl.ClockInServiceImpl;
import com.feige.service.domain.social.service.impl.ScoreRecordServiceImpl;
import com.feige.service.domain.user.entity.Focus;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.impl.FocusServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service 覆盖缺口批量补齐（第七批）：ClockInServiceImpl 重试/打卡分支、
 * ContentServiceImpl 残余、FocusServiceImpl、ScoreRecordServiceImpl、
 * PayConfigServiceImpl、ActivityOwnerServiceImpl、PageTemplate canonicalSchema
 * 全分支 + updateRedisCache、OutboxWorker 残余、SchoolEncryptConfig ECB 兜底。
 */
class ServiceGapBatch7Test extends MybatisPlusTestBase {

    private static final String VALID_SCHEMA = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"text\":\"hello\"}}]}";

    // ================= PageTemplateServiceImpl canonicalSchema =================

    @Test
    void pageTemplate_canonicalSchema_allBranches() {
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        PageTemplateRevisionMapper revisionMapper = mock(PageTemplateRevisionMapper.class);
        PageTemplateReleaseOutboxMapper outboxMapper = mock(PageTemplateReleaseOutboxMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        PageTemplateServiceImpl svc = spy(new PageTemplateServiceImpl(redis, new ObjectMapper(), revisionMapper, outboxMapper));
        ReflectionTestUtils.setField(svc, "baseMapper", pageMapper);

        // 数组形式 → 包装为 blocks
        String arraySchema = "[{\"id\":\"a1\",\"type\":\"text\",\"props\":{\"text\":\"x\"}}]";
        PageTemplateDraftCommand arrCmd = new PageTemplateDraftCommand(null, "a", "ak", 1, 1, arraySchema, null, null, "u");
        when(pageMapper.insert(any(PageTemplate.class)))
                .thenAnswer(inv -> { ((PageTemplate) inv.getArgument(0)).setId(50L); return 1; });
        when(pageMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((PageTemplateRevision) inv.getArgument(0)).setId(51L); return 1; });
        PageTemplate p50 = new PageTemplate().setId(50L).setPageKey("ak").setSchoolId(1).setStatus(0)
                .setSchema(arraySchema).setUpdateBy("u");
        when(pageMapper.selectById(50L)).thenReturn(p50);
        svc.saveDraft(arrCmd);

        // components 归一化 + version → schemaVersion
        String legacySchema = "{\"components\":[{\"id\":\"c1\",\"type\":\"text\",\"props\":{\"text\":\"x\"}}],\"version\":1}";
        when(pageMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(pageMapper.insert(any(PageTemplate.class)))
                .thenAnswer(inv -> { ((PageTemplate) inv.getArgument(0)).setId(60L); return 1; });
        when(revisionMapper.insert(any(PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((PageTemplateRevision) inv.getArgument(0)).setId(61L); return 1; });
        PageTemplate p60 = new PageTemplate().setId(60L).setPageKey("lk").setSchoolId(1).setStatus(0)
                .setSchema(legacySchema).setUpdateBy("u");
        when(pageMapper.selectById(60L)).thenReturn(p60);
        svc.saveDraft(new PageTemplateDraftCommand(null, "l", "lk", 1, 1, legacySchema, null, null, "u"));
        // version:2 → schemaVersion 2 → unsupported
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "v2", "vk2", 1, 1, "{\"components\":[],\"version\":2}", null, null, "u")));

        // 非法：unsupported schemaVersion
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "v", "vk", 1, 1, "{\"schemaVersion\":9,\"blocks\":[]}", null, null, "u")));
        // 非法：blocks 超过 100
        StringBuilder many = new StringBuilder("{\"schemaVersion\":1,\"blocks\":[");
        for (int i = 0; i < 101; i++) {
            many.append("{\"id\":\"m").append(i).append("\",\"type\":\"text\",\"props\":{\"text\":\"x\"}},");
        }
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "m", "mk", 1, 1, many.substring(0, many.length() - 1) + "]}", null, null, "u")));
        // 非法：block 缺 id / type 非法 / 重复 id
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "i1", "ik", 1, 1, "{\"schemaVersion\":1,\"blocks\":[{\"type\":\"text\",\"props\":{}}]}", null, null, "u")));
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "i2", "ik2", 1, 1, "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"x\",\"type\":\"bogus\",\"props\":{}}]}", null, null, "u")));
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "i3", "ik3", 1, 1, "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"x\",\"type\":\"text\",\"props\":{}},{\"id\":\"x\",\"type\":\"text\",\"props\":{}}]}", null, null, "u")));
        // 非法：javascript: url
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "u1", "uk", 1, 1, "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"u\",\"type\":\"text\",\"props\":{\"url\":\"javascript:alert(1)\"}}]}", null, null, "u")));
        // 非法：非 https 外链
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "u2", "uk2", 1, 1, "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"u\",\"type\":\"text\",\"props\":{\"image\":\"http://evil.com/x.png\"}}]}", null, null, "u")));
        // 合法 actionUrl 内部 https 域名
        when(pageMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(pageMapper.insert(any(PageTemplate.class)))
                .thenAnswer(inv -> { ((PageTemplate) inv.getArgument(0)).setId(70L); return 1; });
        when(revisionMapper.insert(any(PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((PageTemplateRevision) inv.getArgument(0)).setId(71L); return 1; });
        PageTemplate p70 = new PageTemplate().setId(70L).setPageKey("ahk").setSchoolId(1).setStatus(0)
                .setSchema(VALID_SCHEMA).setUpdateBy("u");
        when(pageMapper.selectById(70L)).thenReturn(p70);
        svc.saveDraft(new PageTemplateDraftCommand(null, "ah", "ahk", 1, 1,
                "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"a\",\"type\":\"text\",\"props\":{\"actionUrl\":\"https://m.feige.com/go\"}}]}",
                null, null, "u"));
        // 非法 actionUrl（外部域名）
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "u3", "uk3", 1, 1, "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"a\",\"type\":\"text\",\"props\":{\"actionUrl\":\"https://evil.com/x\"}}]}", null, null, "u")));
        // 输入超 500KB → 直接 VALIDATION
        String tooBig = "{\"schemaVersion\":1,\"blocks\":[]}" + " ".repeat(600_000);
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "t", "tk", 1, 1, tooBig, null, null, "u")));
    }

    @Test
    void pageTemplate_updateRedisCache_bothLegacyVersions() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        PageTemplateServiceImpl svc = spy(new PageTemplateServiceImpl(redis,
                new ObjectMapper().registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule()), null, null));
        ReflectionTestUtils.setField(svc, "baseMapper", pageMapper);
        when(pageMapper.updateById(any(PageTemplate.class))).thenReturn(1);

        PageTemplate noTime = new PageTemplate().setId(1L).setPageKey("home").setSchoolId(1).setPageType(1)
                .setSchema(VALID_SCHEMA).setVersion(1).setStatus(0).setUpdateBy("u");
        when(pageMapper.selectById(1L)).thenReturn(noTime);
        svc.publish(1L, 1);
        verify(values).set(contains(":v0"), anyString(), anyLong(), any());

        PageTemplate withTime = new PageTemplate().setId(2L).setPageKey("home2").setSchoolId(2).setPageType(1)
                .setSchema(VALID_SCHEMA).setVersion(1).setStatus(0).setUpdateBy("u")
                .setUpdateTime(LocalDateTime.of(2026, 9, 1, 10, 0));
        when(pageMapper.selectById(2L)).thenReturn(withTime);
        svc.publish(2L, 2);
        String epoch = String.valueOf(withTime.getUpdateTime().toEpochSecond(java.time.ZoneOffset.UTC));
        verify(values).set(contains(":v" + epoch), anyString(), anyLong(), any());
    }

    @Test
    void outboxWorker_schoolIdNull_andMarkFailedAttemptsNull() throws Exception {
        PageTemplateReleaseOutboxMapper outboxMapper = mock(PageTemplateReleaseOutboxMapper.class);
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        PageTemplateRevisionMapper revisionMapper = mock(PageTemplateRevisionMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        ObjectMapper mapper = new ObjectMapper().registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        PageTemplateReleaseOutboxWorker worker = new PageTemplateReleaseOutboxWorker(
                outboxMapper, pageMapper, revisionMapper, redis, mapper);

        // schoolId null → scope "0"
        PageTemplateReleaseOutbox o = new PageTemplateReleaseOutbox()
                .setId(1L).setReleaseId("r1").setTemplateId(1L).setRevisionId(1L).setState("PENDING").setAttempts(0)
                .setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        PageTemplate page = new PageTemplate().setId(1L).setPageKey("home").setSchoolId(null).setStatus(1)
                .setUpdateTime(null);
        PageTemplateRevision revision = new PageTemplateRevision().setId(1L)
                .setSchema("{\"schemaVersion\":1,\"blocks\":[]}");
        when(outboxMapper.selectList(any())).thenReturn(Collections.singletonList(o));
        when(outboxMapper.update(any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class))).thenReturn(1);
        when(pageMapper.selectById(1L)).thenReturn(page);
        when(revisionMapper.selectById(1L)).thenReturn(revision);
        worker.processDueReleases();
        verify(redis.opsForValue(), atLeastOnce()).set(startsWith("page:template:0:"), anyString(), anyLong(), any());

        // markFailedOrRetry attempts null → 1
        Method mf = PageTemplateReleaseOutboxWorker.class.getDeclaredMethod("markFailedOrRetry",
                PageTemplateReleaseOutbox.class, Exception.class);
        mf.setAccessible(true);
        PageTemplateReleaseOutbox noAttempts = new PageTemplateReleaseOutbox().setId(2L).setState("PROCESSING");
        mf.invoke(worker, noAttempts, new RuntimeException("boom"));
        verify(outboxMapper, atLeast(2)).update(any(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper.class));
    }

    // ================= SchoolEncryptConfig ECB 兜底 =================

    @Test
    void schoolEncrypt_ecbLegacySuccess_andControlChar() throws Exception {
        SchoolEncryptConfig cfg = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(cfg, "aesKey", "0123456789abcdef");
        cfg.init();

        // ECB 密文（旧格式）→ 长度>=16 走 CBC → CBC 失败 → legacy 成功 → 返回明文
        javax.crypto.Cipher ecb = javax.crypto.Cipher.getInstance("AES/ECB/PKCS5Padding");
        ecb.init(javax.crypto.Cipher.ENCRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec("0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8), "AES"));
        byte[] ecbBytes = ecb.doFinal("legacy-plain-long".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String ecbCipher = "ENC:" + Base64.getEncoder().encodeToString(ecbBytes);
        assertEquals("legacy-plain-long", cfg.decrypt(ecbCipher));

        // 短密文 <16 字节 → 直接 legacy → 失败 → 返回原文
        assertEquals("ENC:AA==", cfg.decrypt("ENC:AA=="));

        // 正常 CBC 密文包含 \u0000 → legacy 兜底失败 → 返回原文
        byte[] iv = new byte[16];
        new java.security.SecureRandom().nextBytes(iv);
        javax.crypto.Cipher cbc = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
        cbc.init(javax.crypto.Cipher.ENCRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec("0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8), "AES"),
                new javax.crypto.spec.IvParameterSpec(iv));
        byte[] cbcBytes = cbc.doFinal("a\u0000b".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] combined = new byte[16 + cbcBytes.length];
        System.arraycopy(iv, 0, combined, 0, 16);
        System.arraycopy(cbcBytes, 0, combined, 16, cbcBytes.length);
        String controlCipher = "ENC:" + Base64.getEncoder().encodeToString(combined);
        assertEquals(controlCipher, cfg.decrypt(controlCipher));
    }

    // ================= ClockInServiceImpl =================

    private ClockInServiceImpl newClockSvc(com.feige.service.domain.social.mapper.ClockInActivityMapper am,
                                           com.feige.service.domain.social.mapper.ClockInRecordMapper rm,
                                           PaymentService ps, WalletService ws, StringRedisTemplate redis) {
        // BUG-15修复: payClockIn 使用 SET NX EX 分布式锁，统一桩化为占位成功
        // （Mockito 对 Boolean 返回值默认给出 false，会被判为"请求处理中"直接拒绝）
        org.springframework.data.redis.core.ValueOperations<String, String> vops =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vops);
        when(vops.setIfAbsent(any(), any(), any(java.time.Duration.class))).thenReturn(true);
        return new ClockInServiceImpl(am, rm, ps, ws, redis,
                new org.springframework.transaction.support.TransactionTemplate(
                        mock(org.springframework.transaction.PlatformTransactionManager.class)));
    }

    @Test
    void clockIn_retryFailedRewardRecords_branches() {
        com.feige.service.domain.social.mapper.ClockInActivityMapper am = mock(com.feige.service.domain.social.mapper.ClockInActivityMapper.class);
        com.feige.service.domain.social.mapper.ClockInRecordMapper rm = mock(com.feige.service.domain.social.mapper.ClockInRecordMapper.class);
        WalletService ws = mock(WalletService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ListOperations<String, String> listOps = mock(ListOperations.class);
        when(redis.opsForList()).thenReturn(listOps);
        ClockInServiceImpl svc = newClockSvc(am, rm, mock(PaymentService.class), ws, redis);

        // 记录不存在 → continue
        String jsonMissing = "{\"recordId\":\"r1\",\"userId\":\"u1\",\"activityId\":\"a1\",\"amount\":\"1\"}";
        // 记录存在且 rewardStatus=1 → 补发成功
        String jsonOk = "{\"recordId\":\"r2\",\"userId\":\"u2\",\"activityId\":\"a2\",\"amount\":\"2.5\"}";
        // 坏 JSON → 异常 → 推回队列
        String badJson = "{not-json";
        when(listOps.rightPop("clock_in_reward_fail"))
                .thenReturn(jsonMissing, jsonOk, badJson, null);
        when(rm.selectById("r1")).thenReturn(null);
        com.feige.service.domain.social.entity.ClockInRecord rec = new com.feige.service.domain.social.entity.ClockInRecord();
        rec.setId("r2");
        // BUG-2/BUG-3修复: 补发前校验打卡已确认 state==1 且奖励待补发 rewardStatus==1
        rec.setState(1);
        rec.setRewardStatus(1);
        when(rm.selectById("r2")).thenReturn(rec);
        when(rm.update(any(), any())).thenReturn(1);
        svc.retryFailedRewardRecords();
        verify(ws).addBalanceInternal(eq("u2"), eq(new BigDecimal("2.5")), anyString(), eq("CLOCK_IN_REWARD_RETRY"));
        verify(listOps).leftPush(eq("clock_in_reward_fail"), eq(badJson));

        // rewardStatus >= 2 → 跳过
        when(listOps.rightPop("clock_in_reward_fail"))
                .thenReturn("{\"recordId\":\"r3\",\"userId\":\"u3\",\"activityId\":\"a3\",\"amount\":\"1\"}", null);
        com.feige.service.domain.social.entity.ClockInRecord done = new com.feige.service.domain.social.entity.ClockInRecord();
        done.setId("r3");
        done.setRewardStatus(3);
        when(rm.selectById("r3")).thenReturn(done);
        svc.retryFailedRewardRecords();
    }

    @Test
    void clockIn_payClockIn_branches() {
        // hasClockedToday true → VALIDATION
        com.feige.service.domain.social.mapper.ClockInActivityMapper am1 = mock(com.feige.service.domain.social.mapper.ClockInActivityMapper.class);
        com.feige.service.domain.social.mapper.ClockInRecordMapper rm1 = mock(com.feige.service.domain.social.mapper.ClockInRecordMapper.class);
        com.feige.service.domain.social.entity.ClockInActivity act = new com.feige.service.domain.social.entity.ClockInActivity();
        act.setId("a1");
        act.setActivityName("打卡");
        act.setTotalDays(30);
        act.setFee(BigDecimal.ONE);
        when(am1.selectById("a1")).thenReturn(act);
        when(rm1.selectCount(any())).thenReturn(1L);
        ClockInServiceImpl svc1 = newClockSvc(am1, rm1, mock(PaymentService.class), mock(WalletService.class), mock(StringRedisTemplate.class));
        assertThrows(BusinessException.class, () -> svc1.payClockIn("u1", "a1", "app1"));

        // dayIndex > totalDays → VALIDATION（hasClockedToday 0 / dayIndex 计数 1）
        com.feige.service.domain.social.mapper.ClockInActivityMapper am2 = mock(com.feige.service.domain.social.mapper.ClockInActivityMapper.class);
        com.feige.service.domain.social.mapper.ClockInRecordMapper rm2 = mock(com.feige.service.domain.social.mapper.ClockInRecordMapper.class);
        com.feige.service.domain.social.entity.ClockInActivity shortAct = new com.feige.service.domain.social.entity.ClockInActivity();
        shortAct.setId("a2");
        shortAct.setTotalDays(1);
        shortAct.setFee(BigDecimal.ONE);
        when(am2.selectById("a2")).thenReturn(shortAct);
        when(rm2.selectCount(any())).thenReturn(0L, 1L);
        ClockInServiceImpl svc2 = newClockSvc(am2, rm2, mock(PaymentService.class), mock(WalletService.class), mock(StringRedisTemplate.class));
        assertThrows(BusinessException.class, () -> svc2.payClockIn("u1", "a2", "app1"));

        // 免费打卡 → 直接确认
        com.feige.service.domain.social.mapper.ClockInActivityMapper am3 = mock(com.feige.service.domain.social.mapper.ClockInActivityMapper.class);
        com.feige.service.domain.social.mapper.ClockInRecordMapper rm3 = mock(com.feige.service.domain.social.mapper.ClockInRecordMapper.class);
        com.feige.service.domain.social.entity.ClockInActivity freeAct = new com.feige.service.domain.social.entity.ClockInActivity();
        freeAct.setId("a3");
        freeAct.setTotalDays(30);
        freeAct.setFee(BigDecimal.ZERO);
        when(am3.selectById("a3")).thenReturn(freeAct);
        when(rm3.selectCount(any())).thenReturn(0L);
        when(rm3.selectOne(any())).thenReturn(null); // confirmClockIn record null → return
        when(rm3.insert(any(com.feige.service.domain.social.entity.ClockInRecord.class))).thenReturn(1);
        ClockInServiceImpl svc3 = newClockSvc(am3, rm3, mock(PaymentService.class), mock(WalletService.class), mock(StringRedisTemplate.class));
        java.util.Map<String, Object> r = svc3.payClockIn("u1", "a3", "app1");
        assertEquals(false, r.get("needPay"));

        // 付费 → 创建支付单
        com.feige.service.domain.social.mapper.ClockInActivityMapper am4 = mock(com.feige.service.domain.social.mapper.ClockInActivityMapper.class);
        com.feige.service.domain.social.mapper.ClockInRecordMapper rm4 = mock(com.feige.service.domain.social.mapper.ClockInRecordMapper.class);
        PaymentService ps = mock(PaymentService.class);
        when(am4.selectById("a4")).thenReturn(act);
        when(rm4.selectCount(any())).thenReturn(0L);
        when(ps.paymentByMiniApp(anyString(), anyString(), any(), anyString(), anyString(), anyString()))
                .thenReturn(mock(PaymentService.PaymentResult.class));
        ClockInServiceImpl svc4 = newClockSvc(am4, rm4, ps, mock(WalletService.class), mock(StringRedisTemplate.class));
        java.util.Map<String, Object> paid = svc4.payClockIn("u1", "a4", "app1");
        assertEquals(true, paid.get("needPay"));
    }

    @Test
    void clockIn_confirmClockIn_ownershipAndState() {
        com.feige.service.domain.social.mapper.ClockInActivityMapper am = mock(com.feige.service.domain.social.mapper.ClockInActivityMapper.class);
        com.feige.service.domain.social.mapper.ClockInRecordMapper rm = mock(com.feige.service.domain.social.mapper.ClockInRecordMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ClockInServiceImpl svc = newClockSvc(am, rm, mock(PaymentService.class), mock(WalletService.class), redis);

        // 归属不一致 → FORBIDDEN
        com.feige.service.domain.social.entity.ClockInRecord other = new com.feige.service.domain.social.entity.ClockInRecord();
        other.setUserId("someone-else");
        other.setActivityId("a-other");
        when(rm.selectOne(any())).thenReturn(other);
        assertThrows(BusinessException.class, () -> svc.confirmClockIn("u1", "a1", "order1"));

        // 记录不存在 → return
        when(rm.selectOne(any())).thenReturn(null);
        svc.confirmClockIn("u1", "a1", "order2");

        // 已确认 state>=1 → return
        com.feige.service.domain.social.entity.ClockInRecord confirmed = new com.feige.service.domain.social.entity.ClockInRecord();
        confirmed.setId("r1");
        confirmed.setUserId("u1");
        confirmed.setActivityId("a1");
        confirmed.setState(1);
        when(rm.selectOne(any())).thenReturn(confirmed);
        svc.confirmClockIn("u1", "a1", "order3");

        // CAS 失败 → FORBIDDEN? (L234-235 后继续读源码确认 → 这里验证 affected=0 分支)
        com.feige.service.domain.social.entity.ClockInRecord cas = new com.feige.service.domain.social.entity.ClockInRecord();
        cas.setId("r2");
        cas.setUserId("u1");
        cas.setActivityId("a1");
        cas.setState(0);
        when(rm.selectOne(any())).thenReturn(cas);
        when(rm.update(any(), any())).thenReturn(0);
        svc.confirmClockIn("u1", "a1", "order4");
    }

    // ================= ContentServiceImpl 残余 =================

    @Test
    void content_mergeLambda_duplicateDbRows() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        com.feige.service.domain.ai.service.EsSearchService es = mock(com.feige.service.domain.ai.service.EsSearchService.class);
        com.feige.service.domain.content.service.AdmireService admireSvc = mock(com.feige.service.domain.content.service.AdmireService.class);
        LikeRecordMapper likeMapperMock = mock(LikeRecordMapper.class);
        ContentServiceImpl svc = spy(new ContentServiceImpl(
                redis, mock(BlockRecordService.class), mock(com.feige.common.event.DomainEventPublisher.class), es,
                likeMapperMock, new ObjectMapper(), mock(MessageProducer.class),
                mock(ContentSecurityService.class), mock(com.feige.service.domain.user.service.FocusService.class),
                admireSvc, mock(com.feige.service.domain.content.service.TopicService.class),
                mock(com.feige.service.domain.user.service.UserService.class),
                mock(com.feige.service.config.BusinessMetrics.class)));
        ReflectionTestUtils.setField(svc, "baseMapper", mock(com.feige.service.domain.content.mapper.ContentMapper.class));

        // BUG-6/7 修复后 getLikeList/getCollectList 读 bbs_like_record（LikeRecord）
        com.feige.service.domain.content.entity.LikeRecord lr1 =
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c1");
        Page<com.feige.service.domain.content.entity.LikeRecord> recordPage = new Page<>(1, 10);
        recordPage.setRecords(List.of(lr1, lr1));
        when(likeMapperMock.selectPage(any(Page.class), any())).thenReturn(recordPage);
        Content c1 = new Content(); c1.setContentId("c1");
        // DB 返回重复行 → toMap merge 分支
        doReturn(List.of(c1, c1)).when(svc).list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        Page<Content> likes = svc.getLikeList("u1", 1, 10);
        assertEquals(2, likes.getRecords().size());
        Page<Content> collects = svc.getCollectList("u1", 1, 10);
        assertEquals(2, collects.getRecords().size());
    }

    // ================= FocusServiceImpl =================

    @Test
    void focus_follow_branches_andCounts() {
        UserMapper userMapper = mock(UserMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        FocusServiceImpl svc = spy(new FocusServiceImpl(userMapper, redis, mock(MessageProducer.class)));
        ReflectionTestUtils.setField(svc, "baseMapper", mock(com.feige.service.domain.user.mapper.FocusMapper.class));

        // 空 id → VALIDATION
        assertThrows(BusinessException.class, () -> svc.follow("", "t1"));
        // 关注自己 → VALIDATION
        assertThrows(BusinessException.class, () -> svc.follow("u1", "u1"));
        // 目标不存在 → USER_NOT_FOUND
        when(userMapper.selectById("t-x")).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.follow("u1", "t-x"));
        // 已关注 → 幂等返回
        when(userMapper.selectById("t1")).thenReturn(new User());
        doReturn(true).when(svc).isFollowing("u1", "t1");
        svc.follow("u1", "t1");
        // 正常关注
        doReturn(false).when(svc).isFollowing("u1", "t2");
        when(userMapper.selectById("t2")).thenReturn(new User());
        when(svc.save(any(Focus.class))).thenReturn(true);
        svc.follow("u1", "t2");

        // getFollowerCount：Redis 命中
        when(redis.opsForValue().get("feige:fans:count:t1")).thenReturn("42");
        assertEquals(42L, svc.getFollowerCount("t1"));
        // Redis miss → DB
        when(redis.opsForValue().get("feige:fans:count:t2")).thenReturn(null);
        doReturn(7L).when(svc).count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        assertEquals(7L, svc.getFollowerCount("t2"));

        // 列表：目标 id 重复 → merge lambda
        Focus f1 = new Focus(); f1.setUid("u1"); f1.setTid("t1");
        Focus f2 = new Focus(); f2.setUid("u1"); f2.setTid("t1");
        Page<Focus> fp = new Page<>(1, 10);
        fp.setRecords(List.of(f1, f2));
        User u1 = new User(); u1.setUserId("u1");
        when(userMapper.selectByIds(any())).thenReturn(List.of(u1, u1));
        doReturn(fp).when(svc).page(any(Page.class), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        Page<User> followers = svc.getFollowerList("t1", 1, 10);
        assertEquals(2, followers.getRecords().size());
        Focus f3 = new Focus(); f3.setUid("u1"); f3.setTid("u1");
        Focus f4 = new Focus(); f4.setUid("u1"); f4.setTid("u1");
        Page<Focus> fp2 = new Page<>(1, 10);
        fp2.setRecords(List.of(f3, f4));
        doReturn(fp2).when(svc).page(any(Page.class), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        Page<User> followings = svc.getFollowingList("u1", 1, 10);
        assertEquals(2, followings.getRecords().size());
    }

    // ================= ScoreRecordServiceImpl =================

    @Test
    void scoreRecord_isDuplicateScore_branches() {
        org.springframework.data.redis.core.ValueOperations<String, String> valueOps = mock(org.springframework.data.redis.core.ValueOperations.class);
        org.springframework.data.redis.core.RedisTemplate<String, String> redis = mock(org.springframework.data.redis.core.RedisTemplate.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(java.time.Duration.class)))
                .thenReturn(true);
        ScoreRecordServiceImpl svc = spy(new ScoreRecordServiceImpl(
                mock(com.feige.service.domain.user.service.UserService.class), redis));
        ReflectionTestUtils.setField(svc, "baseMapper", mock(com.feige.service.domain.social.mapper.ScoreRecordMapper.class));
        doReturn(1L).when(svc).count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        // 每日幂等 (4=每日活跃)
        svc.addScore("u1", 4, null, 0);
        // 目标幂等 (1=发帖, relatedId)
        svc.addScore("u1", 1, "r1", 0);
        // 评论幂等 (2, relatedId)
        svc.addScore("u1", 2, "c1", 0);
        // 兑换幂等 (7, relatedId)
        svc.addScore("u1", 7, "o1", 1);
        // 7 无 relatedId → 非幂等 → 用户不存在 → return
        when(valueOps.setIfAbsent(anyString(), anyString(), any(java.time.Duration.class)))
                .thenReturn(true);
        svc.addScore("u1", 7, null, 1);
        // 分布式锁被占用 → 直接 return
        when(valueOps.setIfAbsent(anyString(), anyString(), any(java.time.Duration.class)))
                .thenReturn(false);
        svc.addScore("u1", 7, "o2", 1);
    }

    // ================= PayConfigServiceImpl =================

    @Test
    void payConfig_getVipPrices_branches() {
        com.feige.service.domain.payment.mapper.PayConfigMapper baseMapper = mock(com.feige.service.domain.payment.mapper.PayConfigMapper.class);
        com.feige.service.domain.payment.service.impl.PayConfigServiceImpl svc = spy(new com.feige.service.domain.payment.service.impl.PayConfigServiceImpl());
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);

        com.feige.service.domain.payment.entity.PayConfig cfg = new com.feige.service.domain.payment.entity.PayConfig();
        cfg.setPrivateKeyContent("{\"1\":8.80,\"2\":25.90,\"3\":88.00}");
        com.feige.service.domain.payment.entity.PayConfig bad = new com.feige.service.domain.payment.entity.PayConfig();
        bad.setPrivateKeyContent("{oops");
        final int[] selCount = {0};
        when(baseMapper.selectOne(any(), anyBoolean())).thenAnswer(inv -> {
            int n = ++selCount[0];
            return n == 1 ? null : (n == 2 ? cfg : bad);
        });

        BigDecimal[] prices = svc.getVipPrices();
        assertEquals(new BigDecimal("9.90"), prices[1]);
        BigDecimal[] custom = svc.getVipPrices();
        assertEquals(new BigDecimal("8.8"), custom[1]);
        assertEquals(new BigDecimal("88.0"), custom[3]);
        com.feige.service.domain.payment.mapper.PayConfigMapper baseMapper2 = mock(com.feige.service.domain.payment.mapper.PayConfigMapper.class);
        com.feige.service.domain.payment.service.impl.PayConfigServiceImpl svc2 = spy(new com.feige.service.domain.payment.service.impl.PayConfigServiceImpl());
        ReflectionTestUtils.setField(svc2, "baseMapper", baseMapper2);
        when(baseMapper2.selectOne(any(), anyBoolean())).thenReturn(bad);
        BigDecimal[] fallback = svc2.getVipPrices();
        assertEquals(new BigDecimal("9.90"), fallback[1]);
    }
// ================= ActivityOwnerServiceImpl =================

    @Test
    void activityOwner_reviewOwner_branches() {
        com.feige.service.domain.social.service.impl.ActivityOwnerServiceImpl svc = spy(new com.feige.service.domain.social.service.impl.ActivityOwnerServiceImpl());
        ReflectionTestUtils.setField(svc, "baseMapper", mock(com.feige.service.domain.social.mapper.ActivityOwnerMapper.class));

        // 不存在
        doReturn(null).when(svc).getById("o1");
        assertThrows(BusinessException.class, () -> svc.reviewOwner("o1", true, ""));
        // 已审核 state != 0
        com.feige.service.domain.social.entity.ActivityOwner owner = new com.feige.service.domain.social.entity.ActivityOwner();
        owner.setState(1);
        doReturn(owner).when(svc).getById("o2");
        assertThrows(BusinessException.class, () -> svc.reviewOwner("o2", true, ""));
        // CAS 0 行 → 已审核
        com.feige.service.domain.social.entity.ActivityOwner pending = new com.feige.service.domain.social.entity.ActivityOwner();
        pending.setState(0);
        doReturn(pending).when(svc).getById("o3");
        com.feige.service.domain.social.mapper.ActivityOwnerMapper baseMapper = mock(com.feige.service.domain.social.mapper.ActivityOwnerMapper.class);
        when(baseMapper.update(any(), any())).thenReturn(0);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);
        assertThrows(BusinessException.class, () -> svc.reviewOwner("o3", true, ""));
        // 成功 approve
        when(baseMapper.update(any(), any())).thenReturn(1);
        svc.reviewOwner("o3", true, "");
        // 成功 reject
        svc.reviewOwner("o3", false, "not allowed");
    }
}
