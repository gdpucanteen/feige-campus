package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.event.DomainEventPublisher;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.ExchangeItemMapper;
import com.feige.service.domain.trade.mapper.ExchangeRecordMapper;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.trade.service.impl.ExchangeServiceImpl;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.BadgeMapper;
import com.feige.service.domain.user.mapper.UserBadgeMapper;
import com.feige.service.domain.user.mapper.UserLevelMapper;
import com.feige.service.domain.user.service.impl.UserLevelServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.domain.social.service.impl.SocialFeatureServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service 覆盖缺口批量补齐（第三批）：
 * Wallet$1.afterCompletion / Payment$1.afterCommit+switch / PageTemplate publish 旧路径+并发兜底 /
 * EsSearch 4 方法 / Exchange redeem+admin / UserLevel addGrowth / sevenDayLikePerson /
 * LoginResult 便捷构造器
 */
class ServiceGapBatch3Test extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        lenient().when(redis.opsForValue()).thenReturn(values);
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clear();
    }

    // ============ WalletServiceImpl$1.afterCompletion ============

    @Test
    void wallet_afterCompletion_branches() throws Exception {
        com.feige.service.domain.payment.service.impl.WalletServiceImpl svc = new com.feige.service.domain.payment.service.impl.WalletServiceImpl(
                mock(com.feige.service.domain.errand.service.ErrandRiderService.class),
                mock(com.feige.service.domain.errand.service.RiderBalanceRecordService.class),
                mock(com.feige.service.domain.payment.service.UserWalletService.class),
                mock(WeChatPayConfig.class),
                mock(com.feige.service.domain.payment.mapper.PayRecordMapper.class),
                mock(com.feige.service.domain.user.service.UserService.class),
                redis);
        Method m = com.feige.service.domain.payment.service.impl.WalletServiceImpl.class
                .getDeclaredMethod("registerWithdrawalQuotaCompensation", Long.class, String.class, long.class);
        m.setAccessible(true);

        // 无事务同步 → 直接返回（不注册），不抛异常
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
        m.invoke(svc, 5L, "daily:1", 100L);

        // 开启同步 → 注册
        TransactionSynchronizationManager.initSynchronization();
        m.invoke(svc, 5L, "daily:1", 100L);
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
        TransactionSynchronization sync = TransactionSynchronizationManager.getSynchronizations().get(0);

        // 回滚 → 补偿 decrement
        sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        verify(values).decrement("daily:1", 100L);

        // 提交 → 不补偿
        sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        verify(values, times(1)).decrement("daily:1", 100L);

        // decrement 异常被吞
        doThrow(new RuntimeException("redis down")).when(values).decrement(anyString(), anyLong());
        sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        // result == null / < 0 → 不注册
        m.invoke(svc, null, "daily:2", 100L);
        m.invoke(svc, -1L, "daily:2", 100L);
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
    }

    // ============ PaymentServiceImpl$1.afterCommit ============

    private com.feige.service.domain.payment.service.impl.PaymentServiceImpl newPaymentSvc(
            com.feige.service.domain.errand.service.ErrandOrderService errandSvc,
            com.feige.service.domain.payment.service.WalletService walletSvc,
            com.feige.service.domain.payment.service.PaymentCompensationService compSvc,
            com.feige.service.domain.payment.service.UserWalletService userWalletSvc,
            MessageProducer producer,
            DomainEventPublisher publisher,
            SecondhandService secondhandSvc) {
        com.feige.service.domain.payment.mapper.PayRecordMapper mapper = mock(com.feige.service.domain.payment.mapper.PayRecordMapper.class);
        com.feige.service.domain.payment.service.impl.PaymentServiceImpl svc = new com.feige.service.domain.payment.service.impl.PaymentServiceImpl(
                mock(com.feige.service.domain.user.service.UserService.class),
                mock(WeChatPayConfig.class), errandSvc, secondhandSvc, walletSvc, userWalletSvc,
                compSvc, publisher, producer, new ObjectMapper(),
                mock(com.feige.service.domain.user.service.VirtualPaymentComplianceService.class), redis,
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        return svc;
    }

    private Method fulfillMethod() throws Exception {
        Method m = com.feige.service.domain.payment.service.impl.PaymentServiceImpl.class
                .getDeclaredMethod("fulfillBusinessOrder", String.class, String.class,
                        com.feige.service.domain.payment.entity.PayRecord.class, String.class, boolean.class);
        m.setAccessible(true);
        return m;
    }

    private com.feige.service.domain.payment.entity.PayRecord payRecord() {
        com.feige.service.domain.payment.entity.PayRecord record = new com.feige.service.domain.payment.entity.PayRecord();
        record.setUserId("u1");
        record.setAmount(new BigDecimal("10.00"));
        record.setRelatedId("author-1");
        return record;
    }

    @Test
    void payment_fulfillBusinessOrder_catchAndAfterCommit() throws Exception {
        com.feige.service.domain.errand.service.ErrandOrderService errandSvc = mock(com.feige.service.domain.errand.service.ErrandOrderService.class);
        com.feige.service.domain.payment.service.WalletService walletSvc = mock(com.feige.service.domain.payment.service.WalletService.class);
        com.feige.service.domain.payment.service.PaymentCompensationService compSvc = mock(com.feige.service.domain.payment.service.PaymentCompensationService.class);
        com.feige.service.domain.payment.service.UserWalletService userWalletSvc = mock(com.feige.service.domain.payment.service.UserWalletService.class);
        MessageProducer producer = mock(MessageProducer.class);
        DomainEventPublisher publisher = mock(DomainEventPublisher.class);
        SecondhandService secondhandSvc = mock(SecondhandService.class);
        com.feige.service.domain.payment.service.impl.PaymentServiceImpl svc = newPaymentSvc(
                errandSvc, walletSvc, compSvc, userWalletSvc, producer, publisher, secondhandSvc);
        Method m = fulfillMethod();

        // 事务同步开启
        TransactionSynchronizationManager.initSynchronization();

        // ORDER 履行失败 → catch → 注册 afterCommit（非重试）
        doThrow(new RuntimeException("db down")).when(errandSvc).getOne(any(), anyBoolean());
        m.invoke(svc, "ord-1", "tx-1", payRecord(), "ORDER", false);
        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, syncs.size());
        syncs.get(0).afterCommit();
        verify(producer).sendPaymentCallbackMessage("ord-1", "FULFILL_RETRY");

        // afterCommit 内 MQ 异常被吞
        doThrow(new RuntimeException("mq down")).when(producer).sendPaymentCallbackMessage(anyString(), anyString());
        syncs.get(0).afterCommit();
        reset(producer);

        // 重试路径 → 只记日志不注册
        doThrow(new RuntimeException("db down")).when(errandSvc).getOne(any(), anyBoolean());
        m.invoke(svc, "ord-2", "tx-2", payRecord(), "ORDER", true);
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
    }

    @Test
    void payment_fulfillBusinessOrder_switchBranches() throws Exception {
        com.feige.service.domain.errand.service.ErrandOrderService errandSvc = mock(com.feige.service.domain.errand.service.ErrandOrderService.class);
        com.feige.service.domain.payment.service.WalletService walletSvc = mock(com.feige.service.domain.payment.service.WalletService.class);
        com.feige.service.domain.payment.service.PaymentCompensationService compSvc = mock(com.feige.service.domain.payment.service.PaymentCompensationService.class);
        com.feige.service.domain.payment.service.UserWalletService userWalletSvc = mock(com.feige.service.domain.payment.service.UserWalletService.class);
        MessageProducer producer = mock(MessageProducer.class);
        DomainEventPublisher publisher = mock(DomainEventPublisher.class);
        SecondhandService secondhandSvc = mock(SecondhandService.class);
        com.feige.service.domain.payment.service.impl.PaymentServiceImpl svc = newPaymentSvc(
                errandSvc, walletSvc, compSvc, userWalletSvc, producer, publisher, secondhandSvc);
        Method m = fulfillMethod();
        com.feige.service.domain.payment.entity.PayRecord record = payRecord();

        // ORDER 成功 — D3-06修复: 履约改为 CAS 推进（update），不再 updateById
        com.feige.service.domain.errand.entity.ErrandOrder order = new com.feige.service.domain.errand.entity.ErrandOrder();
        when(errandSvc.getOne(any(), anyBoolean())).thenReturn(order);
        when(errandSvc.update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(true);
        m.invoke(svc, "ord-3", "tx-3", record, "ORDER", false);
        verify(errandSvc).update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));

        // SIGNUP / VIP / SEVEN_DAY / 未知类型（仅日志）
        m.invoke(svc, "s-1", "tx", record, "SIGNUP", false);
        m.invoke(svc, "v-1", "tx", record, "VIP", false);
        m.invoke(svc, "d-1", "tx", record, "SEVEN_DAY", false);
        m.invoke(svc, "u-1", "tx", record, "UNKNOWN", false);

        // RECHARGE 成功
        m.invoke(svc, "r-1", "tx", record, "RECHARGE", false);
        verify(walletSvc).addBalanceInternal(eq("u1"), any(), anyString(), anyString());
        // RECHARGE 失败 → 补偿
        doThrow(new RuntimeException("wallet down")).when(walletSvc).addBalanceInternal(anyString(), any(), anyString(), anyString());
        m.invoke(svc, "r-2", "tx", record, "RECHARGE", false);
        verify(compSvc).recordCompensation(eq("r-2"), eq("u1"), any(), eq("RECHARGE"), isNull(), anyString());

        // CLOCK_IN → 领域事件
        m.invoke(svc, "c-1", "tx", record, "CLOCK_IN", false);
        verify(publisher).publish(any());

        // SECONDHAND CAS 命中/未命中
        Secondhand item = new Secondhand();
        item.setId("i1");
        when(secondhandSvc.getOne(any(), anyBoolean())).thenReturn(item);
        when(secondhandSvc.update(any())).thenReturn(true);
        m.invoke(svc, "sh-1", "tx", record, "SECONDHAND", false);
        when(secondhandSvc.update(any())).thenReturn(false);
        m.invoke(svc, "sh-2", "tx", record, "SECONDHAND", false);

        // ADMIRE 结算失败 → 补偿
        doThrow(new RuntimeException("wallet down")).when(userWalletSvc)
                .addBalance(anyString(), any(BigDecimal.class), anyInt(), anyString(), anyString());
        m.invoke(svc, "a-1", "tx", record, "ADMIRE", false);
        verify(compSvc).recordCompensation(eq("a-1"), eq("author-1"), any(), eq("ADMIRE_SETTLE"), eq("author-1"), anyString());
        // ADMIRE 成功
        doNothing().when(userWalletSvc)
                .addBalance(anyString(), any(BigDecimal.class), anyInt(), anyString(), anyString());
        m.invoke(svc, "a-2", "tx", record, "ADMIRE", false);
    }

    // ============ PageTemplateServiceImpl.publish 旧路径 + 并发兜底 ============

    private com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl newPageSvc(
            com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper,
            com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper revisionMapper,
            com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper outboxMapper) {
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = spy(
                new com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl(
                        redis, new ObjectMapper(), revisionMapper, outboxMapper));
        ReflectionTestUtils.setField(svc, "baseMapper", pageMapper);
        return svc;
    }

    @Test
    void pageTemplate_publish_legacyPath() {
        com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateMapper.class);
        // revisionMapper == null → 旧路径
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = newPageSvc(pageMapper, null, null);
        when(pageMapper.updateById(any(com.feige.service.domain.operation.entity.PageTemplate.class))).thenReturn(1);

        // 页面不存在 → NOT_FOUND
        when(pageMapper.selectById(999L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.publish(999L, 1));

        // 成功：updateById + runAfterCommit(updateRedisCache(null revision))
        com.feige.service.domain.operation.entity.PageTemplate page = new com.feige.service.domain.operation.entity.PageTemplate();
        page.setId(1L);
        page.setPageKey("home");
        page.setSchoolId(1);
        page.setSchema("{\"schemaVersion\":1,\"blocks\":[]}");
        page.setVersion(3);
        page.setPublishedVersionId(2L);
        when(pageMapper.selectById(1L)).thenReturn(page);
        svc.publish(1L, 1);
        assertEquals(1, page.getStatus());
        verify(pageMapper).updateById(page);
        // updateRedisCache 以 revision=null 分支写入（pointer 来自 publishedVersionId）
        verify(values, atLeast(1)).set(anyString(), anyString(), anyLong(), any());
    }

    @Test
    void pageTemplate_publish_commandConcurrentAndHelpers() throws Exception {
        com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateMapper.class);
        com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper revisionMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper.class);
        com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper outboxMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper.class);
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = newPageSvc(pageMapper, revisionMapper, outboxMapper);

        com.feige.service.domain.operation.entity.PageTemplate page = new com.feige.service.domain.operation.entity.PageTemplate();
        page.setId(1L);
        page.setPageKey("home");
        page.setSchoolId(1);
        page.setSchema("{\"schemaVersion\":1,\"blocks\":[]}");
        page.setVersion(1);
        when(pageMapper.selectById(1L)).thenReturn(page);
        doReturn(page).when(svc).getPageById(1L, 1);

        com.feige.service.domain.operation.entity.PageTemplateRevision rev = new com.feige.service.domain.operation.entity.PageTemplateRevision();
        rev.setId(11L);
        rev.setTemplateId(1L);
        rev.setSchema("{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"text\":\"hello\"}}]}");
        when(revisionMapper.selectById(11L)).thenReturn(rev);

        // 页面不存在 → NOT_FOUND
        doReturn(null).when(svc).getPageById(999L, 1);
        assertThrows(BusinessException.class, () -> svc.publish(new com.feige.service.domain.operation.service.PageTemplatePublishCommand(999L, 1, 1, 11L, "r1", null, "admin")));

        // DuplicateKeyException + 并发记录为空 → 原样上抛
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(outboxMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox.class))).thenThrow(new DuplicateKeyException("dup"));
        when(pageMapper.update(any(), any())).thenReturn(1);
        assertThrows(DuplicateKeyException.class, () -> svc.publish(
                new com.feige.service.domain.operation.service.PageTemplatePublishCommand(1L, 1, 1, 11L, "r-dup", null, "admin")));

        // DuplicateKeyException + 并发记录存在 → 返回并发状态
        com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox concurrent = new com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox()
                .setReleaseId("r-con").setTemplateId(1L).setRevisionId(11L).setState("PENDING");
        when(outboxMapper.selectOne(any())).thenReturn(null).thenReturn(concurrent);
        var result = svc.publish(new com.feige.service.domain.operation.service.PageTemplatePublishCommand(1L, 1, 1, 11L, "r-con", null, "admin"));
        assertEquals("PENDING", result.state());

        // releaseId 空白 → 生成 UUID
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(outboxMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox.class))).thenReturn(1);
        var r2 = svc.publish(new com.feige.service.domain.operation.service.PageTemplatePublishCommand(1L, 1, 1, 11L, "  ", null, "admin"));
        assertNotNull(r2.releaseId());

        // sha256 成功
        Method sha = com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl.class.getDeclaredMethod("sha256", String.class);
        sha.setAccessible(true);
        String hex = (String) sha.invoke(svc, "abc");
        assertEquals(64, hex.length());
    }

    @Test
    void pageTemplate_runAfterCommit_syncActive() throws Exception {
        com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateMapper.class);
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = newPageSvc(pageMapper, null, null);
        Method m = com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl.class
                .getDeclaredMethod("runAfterCommit", Runnable.class);
        m.setAccessible(true);

        // 无同步 → 立即执行
        String[] run = {null};
        m.invoke(svc, (Runnable) () -> run[0] = "ok");
        assertEquals("ok", run[0]);

        // 有同步 → 注册到同步器，提交后执行
        TransactionSynchronizationManager.initSynchronization();
        run[0] = null;
        m.invoke(svc, (Runnable) () -> run[0] = "later");
        assertNull(run[0]);
        TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();
        assertEquals("later", run[0]);
    }

    // ============ EsSearchServiceImpl ============

    private com.feige.service.domain.ai.service.impl.EsSearchServiceImpl newEsSvc(okhttp3.OkHttpClient client) {
        com.feige.service.domain.ai.service.impl.EsSearchServiceImpl svc =
                new com.feige.service.domain.ai.service.impl.EsSearchServiceImpl(new ObjectMapper(), client);
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "scheme", "http");
        ReflectionTestUtils.setField(svc, "host", "localhost");
        ReflectionTestUtils.setField(svc, "port", 9200);
        ReflectionTestUtils.setField(svc, "username", "elastic");
        ReflectionTestUtils.setField(svc, "password", "pw");
        ReflectionTestUtils.setField(svc, "indexMappingEnsured", true);
        return svc;
    }

    private okhttp3.Call mockCall(okhttp3.Response response) throws Exception {
        okhttp3.Call call = mock(okhttp3.Call.class);
        when(call.execute()).thenReturn(response);
        return call;
    }

    @Test
    void esSearch_indexAndDeleteSecondhand_branches() throws Exception {
        okhttp3.OkHttpClient client = mock(okhttp3.OkHttpClient.class);
        okhttp3.Response ok = mock(okhttp3.Response.class);
        when(ok.isSuccessful()).thenReturn(true);
        okhttp3.Response bad = mock(okhttp3.Response.class);
        when(bad.isSuccessful()).thenReturn(false);
        when(bad.code()).thenReturn(500);
        // 先完成所有 Call 的 execute 打桩，再统一挂到 newCall（避免 unfinished stubbing）
        okhttp3.Call c1 = mockCall(ok);
        okhttp3.Call c2 = mockCall(ok);
        okhttp3.Call c3 = mockCall(bad);
        okhttp3.Call c4 = mockCall(bad);
        when(client.newCall(any())).thenReturn(c1, c2, c3, c4);
        com.feige.service.domain.ai.service.impl.EsSearchServiceImpl svc = newEsSvc(client);

        Secondhand item = new Secondhand();
        item.setId("i1");
        item.setOrderTitle("T");
        item.setOrderContent("C");
        item.setOrderCost(new BigDecimal("9.9"));
        item.setOrderKind("K");
        item.setSchoolId(1);
        item.setOrderState(0);
        item.setPublisherId("p1");
        svc.indexSecondhand(item);
        svc.indexSecondhand(item);
        svc.deleteSecondhand("i1");
        svc.deleteSecondhand("i2");
        // indexSecondhand 内部含 ensureSecondhandIndex(HEAD) + PUT，共 2 次调用
        verify(client, times(6)).newCall(any());

        // 异常路径
        okhttp3.Call boom = mock(okhttp3.Call.class);
        when(boom.execute()).thenThrow(new java.io.IOException("es down"));
        okhttp3.Call boom2 = mock(okhttp3.Call.class);
        when(boom2.execute()).thenThrow(new java.io.IOException("es down"));
        when(client.newCall(any())).thenReturn(boom, boom2);
        svc.indexSecondhand(item);
        svc.deleteSecondhand("i3");
    }

    @Test
    void esSearch_searchSecondhand_branches() throws Exception {
        okhttp3.OkHttpClient client = mock(okhttp3.OkHttpClient.class);
        okhttp3.Response ok = mock(okhttp3.Response.class);
        when(ok.isSuccessful()).thenReturn(true);
        okhttp3.ResponseBody body = mock(okhttp3.ResponseBody.class);
        when(ok.body()).thenReturn(body);
        String json = "{\"hits\":{\"hits\":[{\"_source\":{\"id\":\"i1\",\"title\":\"T\",\"content\":\"C\",\"price\":9.9,"
                + "\"orderKind\":\"K\",\"schoolId\":1,\"orderState\":0}}]}}";
        when(body.string()).thenReturn(json);
        okhttp3.Response empty = mock(okhttp3.Response.class);
        when(empty.isSuccessful()).thenReturn(true);
        when(empty.body()).thenReturn(body);
        okhttp3.Response fail = mock(okhttp3.Response.class);
        when(fail.isSuccessful()).thenReturn(false);
        when(fail.code()).thenReturn(500);
        okhttp3.Call c1 = mockCall(ok);
        okhttp3.Call c2 = mockCall(empty);
        okhttp3.Call c3 = mockCall(fail);
        when(client.newCall(any())).thenReturn(c1, c2, c3);
        com.feige.service.domain.ai.service.impl.EsSearchServiceImpl svc = newEsSvc(client);

        List<Secondhand> r1 = svc.searchSecondhand("keyboard", 1, 0, 10);
        assertEquals(1, r1.size());
        assertEquals("i1", r1.get(0).getId());
        assertEquals(1, r1.get(0).getSchoolId());

        List<Secondhand> r2 = svc.searchSecondhand("keyboard", 0, 0, 10);
        assertEquals(0, r2.size());

        List<Secondhand> r3 = svc.searchSecondhand("keyboard", 1, 0, 10);
        assertEquals(0, r3.size());
    }

    @Test
    void esSearch_disabled_returnsEmpty() {
        okhttp3.OkHttpClient client = mock(okhttp3.OkHttpClient.class);
        com.feige.service.domain.ai.service.impl.EsSearchServiceImpl svc = newEsSvc(client);
        ReflectionTestUtils.setField(svc, "enabled", false);
        svc.indexSecondhand(new Secondhand());
        assertEquals(0, svc.searchSecondhand("k", 0, 0, 10).size());
        verify(client, never()).newCall(any());
    }

    // ============ ExchangeServiceImpl ============

    @Test
    void exchange_redeemAndAdmin_branches() {
        ExchangeItemMapper itemMapper = mock(ExchangeItemMapper.class);
        ExchangeRecordMapper recordMapper = mock(ExchangeRecordMapper.class);
        com.feige.service.domain.social.service.ScoreRecordService scoreSvc = mock(com.feige.service.domain.social.service.ScoreRecordService.class);
        org.springframework.data.redis.core.StringRedisTemplate exchangeRedis =
                mock(org.springframework.data.redis.core.StringRedisTemplate.class);
        // BUG-8: Redis Lua 限购占位默认成功（返回占用后的计数值）
        lenient().when(exchangeRedis.execute(any(org.springframework.data.redis.core.script.DefaultRedisScript.class),
                anyList(), any(Object[].class))).thenReturn(1L);
        ExchangeServiceImpl svc = new ExchangeServiceImpl(itemMapper, recordMapper, scoreSvc, exchangeRedis);

        // 商品不存在/下架
        when(itemMapper.selectById(1L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.redeem("u1", 1L));
        com.feige.service.domain.trade.entity.ExchangeItem inactive = new com.feige.service.domain.trade.entity.ExchangeItem();
        inactive.setId(1L);
        inactive.setIsActive(0);
        when(itemMapper.selectById(1L)).thenReturn(inactive);
        assertThrows(BusinessException.class, () -> svc.redeem("u1", 1L));

        // 库存不足
        com.feige.service.domain.trade.entity.ExchangeItem item = new com.feige.service.domain.trade.entity.ExchangeItem();
        item.setId(1L);
        item.setIsActive(1);
        item.setStock(0);
        when(itemMapper.selectById(1L)).thenReturn(item);
        assertThrows(BusinessException.class, () -> svc.redeem("u1", 1L));

        // 已达兑换上限
        item.setStock(10);
        item.setLimitPerUser(2);
        when(recordMapper.selectCount(any())).thenReturn(2L);
        assertThrows(BusinessException.class, () -> svc.redeem("u1", 1L));

        // 积分配置异常
        item.setLimitPerUser(5);
        item.setPointsRequired(0);
        assertThrows(BusinessException.class, () -> svc.redeem("u1", 1L));

        // 积分不足
        item.setPointsRequired(100);
        when(scoreSvc.getUserScore("u1")).thenReturn(50);
        assertThrows(BusinessException.class, () -> svc.redeem("u1", 1L));

        // 并发库存不足（CAS 0）
        when(scoreSvc.getUserScore("u1")).thenReturn(500);
        when(itemMapper.update(any(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> svc.redeem("u1", 1L));

        // 成功
        when(itemMapper.update(any(), any())).thenReturn(1);
        when(recordMapper.insert(any(com.feige.service.domain.trade.entity.ExchangeRecord.class))).thenReturn(1);
        var record = svc.redeem("u1", 1L);
        assertEquals("completed", record.getStatus());
        assertEquals(100, record.getPointsSpent());
        verify(scoreSvc).redeemScore(eq("u1"), eq(100), anyString());

        // adminUpdateItem
        com.feige.service.domain.trade.entity.ExchangeItem upd = new com.feige.service.domain.trade.entity.ExchangeItem();
        upd.setStock(-1);
        assertThrows(BusinessException.class, () -> svc.adminUpdateItem(9L, upd));
        upd.setStock(5);
        upd.setPointsRequired(0);
        assertThrows(BusinessException.class, () -> svc.adminUpdateItem(9L, upd));
        upd.setPointsRequired(50);
        upd.setName("new item");
        when(itemMapper.update(any(), any())).thenReturn(1);
        svc.adminUpdateItem(9L, upd);
        verify(itemMapper, atLeast(1)).update(any(), any());
    }

    // ============ UserLevelServiceImpl.addGrowth ============

    @Test
    void userLevel_addGrowth_branches() {
        BadgeMapper badgeMapper = mock(BadgeMapper.class);
        UserBadgeMapper userBadgeMapper = mock(UserBadgeMapper.class);
        UserLevelServiceImpl svc = new UserLevelServiceImpl(badgeMapper, userBadgeMapper, redis, new ObjectMapper());
        UserLevelMapper mapper = mock(UserLevelMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);

        // 双零 → 直接返回
        svc.addGrowth("u1", 0, "post", 0);
        verify(mapper, never()).selectOne(any());

        // 有增长 → getOrCreate → update（getOne 为空 → getById 兜底）
        com.feige.service.domain.user.entity.UserLevel level = new com.feige.service.domain.user.entity.UserLevel();
        level.setUserId("u1");
        level.setLevel(1);
        level.setGrowthValue(10);
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.selectById(any())).thenReturn(level);
        when(mapper.update(any(), any())).thenReturn(1);
        svc.addGrowth("u1", 5, "post", 1);
        verify(mapper).update(any(), any());

        // 各统计类型
        svc.addGrowth("u1", 0, "comment", 1);
        svc.addGrowth("u1", 0, "liked", 1);
        svc.addGrowth("u1", 0, "signin", 1);
        svc.addGrowth("u1", 0, "unknown-type", 1);
        svc.addGrowth("u1", 0, null, 1);
    }

    // ============ SocialFeatureServiceImpl.sevenDayLikePerson ============

    @Test
    void social_sevenDayLikePerson_branches() {
        com.feige.service.domain.social.mapper.SevenDayPersonMapper personMapper = mock(com.feige.service.domain.social.mapper.SevenDayPersonMapper.class);
        com.feige.service.domain.social.mapper.SevenDayCoupleMapper coupleMapper = mock(com.feige.service.domain.social.mapper.SevenDayCoupleMapper.class);
        com.feige.service.domain.social.mapper.SevenDaySquareMapper squareMapper = mock(com.feige.service.domain.social.mapper.SevenDaySquareMapper.class);
        com.feige.service.domain.social.mapper.InviteCodeLotteryMapper lotteryMapper = mock(com.feige.service.domain.social.mapper.InviteCodeLotteryMapper.class);
        com.feige.service.domain.social.mapper.InviteCodeParticipantMapper participantMapper = mock(com.feige.service.domain.social.mapper.InviteCodeParticipantMapper.class);
        SocialFeatureServiceImpl svc = new SocialFeatureServiceImpl(personMapper, coupleMapper, squareMapper, lotteryMapper, participantMapper);

        // 参数缺失
        assertThrows(BusinessException.class, () -> svc.sevenDayLikePerson("", 1, "b1", "t1", 1));
        // 对自己表白
        assertThrows(BusinessException.class, () -> svc.sevenDayLikePerson("u1", 1, "b1", "u1", 1));
        // 状态非法
        assertThrows(BusinessException.class, () -> svc.sevenDayLikePerson("u1", 1, "b1", "t1", 9));
        // 未报名
        when(personMapper.selectOne(any())).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.sevenDayLikePerson("u1", 1, "b1", "t1", 1));

        // 正常表白
        com.feige.service.domain.social.entity.SevenDayPerson person = new com.feige.service.domain.social.entity.SevenDayPerson();
        person.setUserId("u1");
        person.setSchoolId(1);
        person.setBatchNum("b1");
        when(personMapper.selectOne(any())).thenReturn(person);
        when(coupleMapper.selectOne(any())).thenReturn(null);
        when(coupleMapper.insert(any(com.feige.service.domain.social.entity.SevenDayCouple.class))).thenReturn(1);
        when(squareMapper.insert(any(com.feige.service.domain.social.entity.SevenDaySquare.class))).thenReturn(1);
        Map<String, Object> result = svc.sevenDayLikePerson("u1", 1, "b1", "t1", 1);
        assertNotNull(result);
    }

    // ============ LoginResult 便捷构造器 ============

    @Test
    void loginResult_convenienceConstructor() {
        User user = new User();
        user.setUserId("u1");
        com.feige.service.domain.user.service.UserService.LoginResult r =
                new com.feige.service.domain.user.service.UserService.LoginResult("at", "rt", user);
        assertEquals("at", r.accessToken());
        assertEquals("rt", r.refreshToken());
        assertEquals("u1", r.user().getUserId());
        assertFalse(r.needSelectSchool());
    }
}
