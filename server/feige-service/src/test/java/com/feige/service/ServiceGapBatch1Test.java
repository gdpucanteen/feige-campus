package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.ai.ErrandSmartDispatchService;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.mapper.BlockRecordMapper;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.content.service.impl.BlockRecordServiceImpl;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseImportServiceImpl;
import com.feige.service.domain.payment.mapper.PayConfigMapper;
import com.feige.service.domain.payment.service.PayConfigService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.entity.ClockInRecord;
import com.feige.service.domain.social.mapper.ClockInRecordMapper;
import com.feige.service.domain.social.service.impl.ClockInServiceImpl;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.Focus;
import com.feige.service.domain.user.entity.UserLevel;
import com.feige.service.domain.user.mapper.FocusMapper;
import com.feige.service.domain.user.mapper.UserLevelMapper;
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.impl.FocusServiceImpl;
import com.feige.service.domain.user.service.impl.UserLevelServiceImpl;
import org.apache.poi.xssf.usermodel.XSSFComment;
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

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service 覆盖缺口批量补齐（第一批）：
 * CourseImport endRow 全分支 / DynamicPayConfigManager.resolvePrivateKeyPath /
 * MinorProtectionService.validateTimeRestriction / SchoolEncryptConfig.decrypt 降级路径 /
 * FocusServiceImpl.unfollow / UserLevelServiceImpl.getLevelConfigs 缓存 / BlockRecordServiceImpl.toggleBlock /
 * ErrandSmartDispatchService.getRiderActiveOrders / ClockInServiceImpl.retryFailedRewardRecords /
 * SecondhandServiceImpl.incrementViewCount
 */
class ServiceGapBatch1Test extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private SetOperations<String, String> sets;
    @Mock private ListOperations<String, String> lists;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().when(redis.opsForSet()).thenReturn(sets);
        lenient().when(redis.opsForList()).thenReturn(lists);
    }

    // ================= CourseImportServiceImpl$CourseSheetHandler.endRow =================

    private Object newSheetHandler(CourseImportServiceImpl svc, Set<String> keys, String uid, Integer sid) throws Exception {
        Class<?> cls = Class.forName("com.feige.service.domain.course.service.impl.CourseImportServiceImpl$CourseSheetHandler");
        Constructor<?> ctor = cls.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        return ctor.newInstance(svc, keys, uid, sid);
    }

    private void cell(Object handler, String ref, String val) throws Exception {
        Method m = handler.getClass().getDeclaredMethod("cell", String.class, String.class, XSSFComment.class);
        m.setAccessible(true);
        m.invoke(handler, ref, val, null);
    }

    private void endRow(Object handler, int rowNum) throws Exception {
        Method m = handler.getClass().getDeclaredMethod("endRow", int.class);
        m.setAccessible(true);
        m.invoke(handler, rowNum);
    }

    private void startRow(Object handler, int rowNum) throws Exception {
        Method m = handler.getClass().getDeclaredMethod("startRow", int.class);
        m.setAccessible(true);
        m.invoke(handler, rowNum);
    }

    private CourseImportServiceImpl newImportSvc() {
        return new CourseImportServiceImpl(mock(CourseTableMapper.class), new ObjectMapper());
    }

    @Test
    void courseImport_endRow_allBranches() throws Exception {
        CourseImportServiceImpl svc = newImportSvc();
        Set<String> keys = new HashSet<>();
        keys.add("线性代数|2|1|2|1|8");

        // 表头行跳过
        Object h = newSheetHandler(svc, keys, "u1", 1);
        startRow(h, 0);
        endRow(h, 0);
        assertEquals(0, handlerResults(h).size());

        // 成功插入
        startRow(h, 1);
        cell(h, "A1", "高数");
        cell(h, "B1", "M101");
        cell(h, "C1", "张老师");
        cell(h, "D1", "3.5");
        cell(h, "E1", "必修");
        cell(h, "F1", "1-16");
        cell(h, "G1", "3");
        cell(h, "H1", "5-6");
        cell(h, "I1", "A-101");
        endRow(h, 1);
        assertEquals(1, handlerResults(h).size());
        assertEquals("success", handlerResults(h).get(0).get("status"));

        // 重复课程（key 已存在）
        startRow(h, 2);
        cell(h, "A1", "高数");
        cell(h, "G1", "3");
        cell(h, "F1", "1-16");
        cell(h, "H1", "5-6");
        endRow(h, 2);
        assertEquals("duplicate", handlerResults(h).get(1).get("status"));

        // 课程名为空 → 静默跳过
        startRow(h, 3);
        cell(h, "A1", null);
        cell(h, "G1", "3");
        endRow(h, 3);
        assertEquals(2, handlerResults(h).size());

        // R07修复: 不规则离散节次 "1,3,5"（既非连续也非等差）→ parseSectionRange 抛 NFE → skipped
        // （旧的 "5-x" 容错为单值 "5-" → 5，不再抛错）
        startRow(h, 4);
        cell(h, "A1", "体育");
        cell(h, "F1", "1-16");
        cell(h, "G1", "3");
        cell(h, "H1", "1,3,5");
        endRow(h, 4);
        assertEquals(3, handlerResults(h).size());
        assertEquals("skipped", handlerResults(h).get(2).get("status"));

        // 逗号周次合法（startWeek/endWeek 取首尾）
        startRow(h, 5);
        cell(h, "A1", "英语");
        cell(h, "F1", "1,3,5");
        endRow(h, 5);
        assertEquals(4, handlerResults(h).size());
        assertEquals("success", handlerResults(h).get(3).get("status"));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> handlerResults(Object handler) throws Exception {
        Method m = handler.getClass().getDeclaredMethod("getResults");
        m.setAccessible(true);
        return (List<Map<String, Object>>) m.invoke(handler);
    }

    // ================= DynamicPayConfigManager.resolvePrivateKeyPath =================

    @Test
    void dynamicPay_resolvePrivateKeyPath_allSources() throws Exception {
        WeChatProperties props = new WeChatProperties();
        props.getMch().setPrivateKeyPath("classpath:test-wechat-key.txt");
        DynamicPayConfigManager mgr = new DynamicPayConfigManager(mock(PayConfigService.class), props);
        Method m = DynamicPayConfigManager.class.getDeclaredMethod("resolvePrivateKeyPath", String.class);
        m.setAccessible(true);

        // base64 内容 → 临时文件
        String base64 = Base64.getEncoder().encodeToString("PRIVATE-KEY-DATA".getBytes());
        String tmpPath = (String) m.invoke(mgr, base64);
        assertNotNull(tmpPath);
        assertTrue(java.nio.file.Files.exists(java.nio.file.Path.of(tmpPath)));
        java.nio.file.Files.deleteIfExists(java.nio.file.Path.of(tmpPath));

        // classpath 资源复制到临时文件
        String clsPath = (String) m.invoke(mgr, "   ");
        assertNotNull(clsPath);

        // 普通路径直接返回
        props.getMch().setPrivateKeyPath("/etc/pay/merchant.pem");
        String plain = (String) m.invoke(mgr, "   ");
        assertEquals("/etc/pay/merchant.pem", plain);

        // classpath 资源缺失 → copy 抛错并清理临时文件后重抛
        props.getMch().setPrivateKeyPath("classpath:missing-key-file.pem");
        try {
            m.invoke(mgr, "   ");
            fail("应当抛异常");
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertTrue(e.getCause() instanceof java.io.IOException);
        }

        // 未配置私钥路径 → 返回 null
        props.getMch().setPrivateKeyPath(null);
        assertNull(m.invoke(mgr, "   "));
    }

    // ================= MinorProtectionService.validateTimeRestriction =================

    private MinorProtectionService newMinorSvc(BbsConfigService bbs) {
        return new MinorProtectionService(bbs, redis);
    }

    @Test
    void minorProtection_validateTimeRestriction_branches() {
        BbsConfigService bbs = mock(BbsConfigService.class);
        when(bbs.getConfigValue("minor_mode_enabled", null)).thenReturn("true");
        when(bbs.getConfigValue("minor_user:u1", null)).thenReturn("1");

        // 非未成年人直接返回
        BbsConfigService bbsNoMinor = mock(BbsConfigService.class);
        when(bbsNoMinor.getConfigValue("minor_mode_enabled", null)).thenReturn("true");
        when(bbsNoMinor.getConfigValue("minor_user:u2", null)).thenReturn("0");
        assertDoesNotThrow(() -> newMinorSvc(bbsNoMinor).validateTimeRestriction("u2"));

        // 模式未开启
        BbsConfigService bbsOff = mock(BbsConfigService.class);
        when(bbsOff.getConfigValue("minor_mode_enabled", null)).thenReturn("false");
        assertDoesNotThrow(() -> newMinorSvc(bbsOff).validateTimeRestriction("u1"));

        // 白天非宵禁时段（10:00-11:00 之外）→ 取决于当前时间；用不跨午夜 00:00-23:59 配置
        when(bbs.getConfigValue("minor_curfew_start", null)).thenReturn("00:00");
        when(bbs.getConfigValue("minor_curfew_end", null)).thenReturn("23:59");
        java.time.LocalTime now = java.time.LocalTime.now();
        // 当前时刻在 00:00-23:59 内 → 一定抛
        if (!now.equals(java.time.LocalTime.of(23, 59))) {
            assertThrows(BusinessException.class, () -> newMinorSvc(bbs).validateTimeRestriction("u1"));
        }

        // 空配置用默认值（22:00-06:00 跨午夜）→ 夜间必在宵禁
        BbsConfigService bbsNull = mock(BbsConfigService.class);
        when(bbsNull.getConfigValue("minor_mode_enabled", null)).thenReturn("true");
        when(bbsNull.getConfigValue("minor_user:u1", null)).thenReturn("1");
        when(bbsNull.getConfigValue("minor_curfew_start", null)).thenReturn(null);
        when(bbsNull.getConfigValue("minor_curfew_end", null)).thenReturn(null);
        java.time.LocalTime t = java.time.LocalTime.now();
        boolean inNight = !t.isBefore(java.time.LocalTime.of(22, 0)) || t.isBefore(java.time.LocalTime.of(6, 0));
        if (inNight) {
            assertThrows(BusinessException.class, () -> newMinorSvc(bbsNull).validateTimeRestriction("u1"));
        } else {
            assertDoesNotThrow(() -> newMinorSvc(bbsNull).validateTimeRestriction("u1"));
        }
    }

    // ================= SchoolEncryptConfig.decrypt 降级路径 =================

    @Test
    void schoolEncrypt_decrypt_fallbackAndLegacyPaths() {
        SchoolEncryptConfig cfg = new SchoolEncryptConfig();
        ReflectionTestUtils.invokeMethod(cfg, "init"); // aesKey 空 → secretKey null

        // secretKey null → 原样返回
        assertEquals("plain", cfg.decrypt("plain"));
        // 空文本 → 原样
        assertEquals("", cfg.decrypt(""));
        // 非 ENC: 前缀 → 原样
        assertEquals("hello", cfg.decrypt("hello"));

        // 配置密钥后正常加解密
        SchoolEncryptConfig cfg2 = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(cfg2, "aesKey", "0123456789abcdef");
        ReflectionTestUtils.invokeMethod(cfg2, "init");
        String enc = cfg2.encrypt("机密信息");
        assertTrue(enc.startsWith("ENC:"));
        assertEquals("机密信息", cfg2.decrypt(enc));

        // encrypt：已加密文本不再重复加密
        assertEquals("ENC:abc", cfg2.encrypt("ENC:abc"));
        // encrypt：空文本原样返回
        assertEquals("", cfg2.encrypt(""));

        // decrypt：非 ENC: 前缀原样返回（有密钥）
        assertEquals("hello", cfg2.decrypt("hello"));

        // combined < 16 字节 → 旧版 ECB 路径兜底返回原文
        String shortCipher = "ENC:" + Base64.getEncoder().encodeToString(new byte[]{1, 2, 3});
        assertEquals(shortCipher, cfg2.decrypt(shortCipher));

        // 解密结果含 \u0000 控制字符 → 尝试旧版 ECB 失败后返回原文
        String ctrlCipher = cfg2.encrypt("a\u0000b");
        assertEquals(ctrlCipher, cfg2.decrypt(ctrlCipher));

        // CBC 解密填充失败（伪造 IV+密文）→ catch 后返回原文
        byte[] bogus = new byte[32];
        java.util.Arrays.fill(bogus, (byte) 7);
        String bogusCipher = "ENC:" + Base64.getEncoder().encodeToString(bogus);
        assertEquals(bogusCipher, cfg2.decrypt(bogusCipher));
    }

    // ================= FocusServiceImpl.unfollow =================

    @Test
    void focus_unfollow_branches() {
        FocusMapper focusMapper = mock(FocusMapper.class);
        when(focusMapper.delete(any())).thenReturn(1);
        FocusServiceImpl svc = spy(new FocusServiceImpl(mock(com.feige.service.domain.user.mapper.UserMapper.class), redis, mock(com.feige.service.mq.MessageProducer.class)));
        ReflectionTestUtils.setField(svc, "baseMapper", focusMapper);

        // 参数缺失
        assertThrows(BusinessException.class, () -> svc.unfollow("", "t1"));
        // 未设置当前用户（无 RequestContextHolder）→ 正常执行
        svc.unfollow("u2", "t2");
        verify(focusMapper).delete(any());

        // 删除返回 0 → 无缓存操作
        when(focusMapper.delete(any())).thenReturn(0);
        svc.unfollow("u3", "t3");

        // Redis 操作异常被吞
        when(focusMapper.delete(any())).thenReturn(1);
        doThrow(new RuntimeException("redis down")).when(sets).remove(anyString(), any());
        svc.unfollow("u4", "t4");
        verify(svc, atLeastOnce()).unfollow(anyString(), anyString());
    }

    // ================= UserLevelServiceImpl.getLevelConfigs =================

    @Test
    void userLevel_getLevelConfigs_cachePaths() {
        UserLevelServiceImpl svc = new UserLevelServiceImpl(
                mock(com.feige.service.domain.user.mapper.BadgeMapper.class),
                mock(com.feige.service.domain.user.mapper.UserBadgeMapper.class),
                redis, new ObjectMapper());

        // 缓存命中
        when(values.get("feige:level:configs")).thenReturn("[{\"level\":1}]");
        List<Map<String, Object>> hit = svc.getLevelConfigs();
        assertEquals(1, hit.size());

        // 缓存 miss → 构建全量并写入
        when(values.get("feige:level:configs")).thenReturn(null);
        List<Map<String, Object>> miss = svc.getLevelConfigs();
        assertFalse(miss.isEmpty());
        verify(values).set(eq("feige:level:configs"), anyString(), any(Duration.class));

        // 缓存读取异常 → 走构建路径
        when(values.get("feige:level:configs")).thenThrow(new RuntimeException("io"));
        List<Map<String, Object>> failRead = svc.getLevelConfigs();
        assertFalse(failRead.isEmpty());

        // 缓存写入异常被吞（先 reset 避免 re-stub 触发旧 thenThrow）
        reset(values);
        when(values.get("feige:level:configs")).thenReturn(null);
        doThrow(new RuntimeException("io")).when(values).set(anyString(), anyString(), any(Duration.class));
        List<Map<String, Object>> failWrite = svc.getLevelConfigs();
        assertFalse(failWrite.isEmpty());
    }

    // ================= BlockRecordServiceImpl.toggleBlock =================

    @Test
    void blockRecord_toggleBlock_branches() {
        BlockRecordMapper mapper = mock(BlockRecordMapper.class);
        when(mapper.insert(any(BlockRecord.class))).thenReturn(1);
        when(mapper.deleteById(any())).thenReturn(1);
        BlockRecordServiceImpl svc = spy(new BlockRecordServiceImpl(redis));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);

        // 拉黑自己
        assertThrows(BusinessException.class, () -> svc.toggleBlock("u1", "u1"));

        // 已存在 → 取消拉黑（getOne(wrapper,false) 走 baseMapper.selectOne(wrapper, throwEx)）
        BlockRecord existing = new BlockRecord();
        existing.setId("b1");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(existing);
        assertFalse(svc.toggleBlock("u1", "u2"));
        verify(mapper).deleteById("b1");

        // 不存在 → 拉黑成功
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        assertTrue(svc.toggleBlock("u1", "u2"));

        // invalidateBlockCache 内部异常被吞（redis.delete 抛错仍返回 false）
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(existing);
        doThrow(new RuntimeException("redis down")).when(redis).delete(anyString());
        assertFalse(svc.toggleBlock("u1", "u2"));
        reset(redis);

        // 保存冲突（并发）→ 视为已拉黑
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(null);
        when(mapper.insert(any(BlockRecord.class))).thenThrow(new DuplicateKeyException("dup"));
        assertTrue(svc.toggleBlock("u1", "u2"));
    }

    // ================= ErrandSmartDispatchService.getRiderActiveOrders =================

    @Test
    void errandDispatch_getRiderActiveOrders_branches() throws Exception {
        ErrandSmartDispatchService svc = new ErrandSmartDispatchService();
        @SuppressWarnings("unchecked")
        org.springframework.data.redis.core.RedisTemplate<String, Object> rt = mock(org.springframework.data.redis.core.RedisTemplate.class);
        @SuppressWarnings("unchecked")
        org.springframework.data.redis.core.HashOperations<String, Object, Object> hashOps = mock(org.springframework.data.redis.core.HashOperations.class);
        when(rt.opsForHash()).thenReturn(hashOps);
        ReflectionTestUtils.setField(svc, "redisTemplate", rt);

        Method m = ErrandSmartDispatchService.class.getDeclaredMethod("getRiderActiveOrders", Integer.class, String.class);
        m.setAccessible(true);

        when(hashOps.get(anyString(), any())).thenReturn("3");
        assertEquals(3, m.invoke(svc, 1, "r1"));
        when(hashOps.get(anyString(), any())).thenReturn(null);
        assertEquals(0, m.invoke(svc, 1, "r1"));
        when(hashOps.get(anyString(), any())).thenReturn("abc");
        assertEquals(0, m.invoke(svc, 1, "r1"));
        when(hashOps.get(anyString(), any())).thenThrow(new RuntimeException("redis down"));
        assertEquals(0, m.invoke(svc, 1, "r1"));
    }

    // ================= ClockInServiceImpl.retryFailedRewardRecords =================

    @Test
    void clockIn_retryFailedRewardRecords_branches() {
        ClockInRecordMapper recMapper = mock(ClockInRecordMapper.class);
        WalletService wallet = mock(WalletService.class);
        ClockInServiceImpl svc = new ClockInServiceImpl(
                mock(com.feige.service.domain.social.mapper.ClockInActivityMapper.class),
                recMapper, mock(com.feige.service.domain.payment.service.PaymentService.class), wallet, redis,
                new org.springframework.transaction.support.TransactionTemplate(
                        mock(org.springframework.transaction.PlatformTransactionManager.class)));

        // 队列为空
        when(lists.rightPop("clock_in_reward_fail")).thenReturn(null);
        svc.retryFailedRewardRecords();

        // 记录不存在 → continue
        when(lists.rightPop("clock_in_reward_fail"))
                .thenReturn("{\"recordId\":\"gone\",\"userId\":\"u1\",\"activityId\":\"a1\",\"amount\":\"5.00\"}")
                .thenReturn(null);
        when(recMapper.selectById("gone")).thenReturn(null);
        svc.retryFailedRewardRecords();

        // 记录存在且可重发 → 补发奖励 + 更新状态
        // BUG-2/BUG-3修复: 补发前校验 state==1 且 rewardStatus==1，且需 CAS(1→2) 抢占成功后同事务入账
        ClockInRecord rec = new ClockInRecord();
        rec.setId("r1");
        rec.setState(1);
        rec.setRewardStatus(1);
        when(recMapper.selectById("r1")).thenReturn(rec);
        when(recMapper.update(any(), any())).thenReturn(1);
        when(lists.rightPop("clock_in_reward_fail"))
                .thenReturn("{\"recordId\":\"r1\",\"userId\":\"u1\",\"activityId\":\"a1\",\"amount\":\"5.00\"}")
                .thenReturn(null);
        svc.retryFailedRewardRecords();
        verify(wallet).addBalanceInternal(eq("u1"), any(java.math.BigDecimal.class), anyString(), anyString());
        verify(recMapper).update(any(), any());

        // 已补发（status>=2）→ 跳过
        ClockInRecord done = new ClockInRecord();
        done.setId("r2");
        done.setRewardStatus(2);
        when(recMapper.selectById("r2")).thenReturn(done);
        when(lists.rightPop("clock_in_reward_fail"))
                .thenReturn("{\"recordId\":\"r2\",\"userId\":\"u1\",\"activityId\":\"a1\",\"amount\":\"5.00\"}")
                .thenReturn(null);
        svc.retryFailedRewardRecords();
    }

    // ================= SecondhandServiceImpl.incrementViewCount =================

    @Test
    void secondhand_incrementViewCount_branches() {
        SecondhandMapper mapper = mock(SecondhandMapper.class);
        SecondhandServiceImpl svc = spy(new SecondhandServiceImpl(redis,
                mock(com.feige.service.domain.payment.service.WalletService.class),
                mock(com.feige.service.domain.payment.service.PaymentCompensationService.class),
                mock(com.feige.service.domain.payment.service.PaymentService.class),
                mock(com.feige.service.domain.social.service.WeChatSubscribeService.class),
                mock(com.feige.service.domain.content.service.BlockRecordService.class),
                mock(com.feige.service.domain.content.service.InformService.class),
                mock(com.feige.service.config.BusinessMetrics.class)));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);

        // 商品不存在
        when(mapper.selectById("x1")).thenReturn(null);
        svc.incrementViewCount("x1");
        verify(values, never()).increment(anyString());

        // count=1 → 设置 TTL
        Secondhand item = new Secondhand();
        item.setId("x2");
        item.setSchoolId(9);
        when(mapper.selectById("x2")).thenReturn(item);
        when(values.increment("feige:secondhand:views:9:x2")).thenReturn(1L);
        svc.incrementViewCount("x2");
        verify(redis).expire(eq("feige:secondhand:views:9:x2"), any(Duration.class));

        // count=10 → 同步 DB
        when(values.increment("feige:secondhand:views:9:x2")).thenReturn(10L);
        when(mapper.update(any(), any())).thenReturn(1);
        svc.incrementViewCount("x2");
        verify(mapper).update(any(), any());

        // schoolId null → 0
        Secondhand noSchool = new Secondhand();
        noSchool.setId("x3");
        when(mapper.selectById("x3")).thenReturn(noSchool);
        when(values.increment("feige:secondhand:views:0:x3")).thenReturn(1L);
        svc.incrementViewCount("x3");
        verify(redis).expire(eq("feige:secondhand:views:0:x3"), any(Duration.class));
    }
}
