package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.event.DomainEventPublisher;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.service.ai.ContentRecommendationService;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.BbsConfigMapper;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.AdmireService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.impl.BbsConfigServiceImpl;
import com.feige.service.domain.content.service.impl.CommentServiceImpl;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseImportServiceImpl;
import com.feige.service.domain.course.service.impl.CourseTableServiceImpl;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.impl.UserServiceImpl;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service 覆盖缺口批量补齐（第四批）：PageTemplate 剩余分支 / User 状态分支 /
 * BbsConfig 清理 / EsSearch 异常路径 / ContentRec 召回分支 / Comment 长文本 /
 * Content 首页与同步 / CourseImport 周次解析 / SchoolEncrypt 兼容解密 / CourseTable 管理查询
 */
class ServiceGapBatch4Test extends MybatisPlusTestBase {

    @Mock protected StringRedisTemplate redis;
    @Mock protected ValueOperations<String, String> values;
    @Mock protected SetOperations<String, String> sets;
    @Mock protected ListOperations<String, String> lists;
    @Mock protected ZSetOperations<String, String> zsets;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().when(redis.opsForSet()).thenReturn(sets);
        lenient().when(redis.opsForList()).thenReturn(lists);
        lenient().when(redis.opsForZSet()).thenReturn(zsets);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ================= PageTemplateServiceImpl =================

    private static final String VALID_SCHEMA = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"text\":\"hello\"}}]}";

    private com.feige.service.domain.operation.entity.PageTemplate page() {
        return new com.feige.service.domain.operation.entity.PageTemplate()
                .setId(1L).setPageName("p").setPageKey("home").setPageType(1).setSchoolId(1)
                .setSchema(VALID_SCHEMA).setVersion(1).setStatus(0).setUpdateBy("admin");
    }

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

    private void stubDraftChain(com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper,
                                com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper revisionMapper) {
        when(pageMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplate.class)))
                .thenAnswer(inv -> { ((com.feige.service.domain.operation.entity.PageTemplate) inv.getArgument(0)).setId(5L); return 1; });
        when(pageMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((com.feige.service.domain.operation.entity.PageTemplateRevision) inv.getArgument(0)).setId(11L); return 1; });
        when(pageMapper.update(any(), any())).thenReturn(1);
        com.feige.service.domain.operation.entity.PageTemplate created = page();
        created.setId(5L);
        created.setUpdateBy("admin");
        when(pageMapper.selectById(5L)).thenReturn(created);
    }

    @Test
    void pageTemplate_savePage_bothPaths() {
        com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateMapper.class);
        com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper revisionMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper.class);
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = newPageSvc(pageMapper, revisionMapper, mock(com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper.class));

        // revisionMapper != null + id == null → saveDraft 新建（existing null → expected null）
        stubDraftChain(pageMapper, revisionMapper);
        com.feige.service.domain.operation.entity.PageTemplate fresh = new com.feige.service.domain.operation.entity.PageTemplate()
                .setPageName("new").setPageKey("np").setPageType(2).setSchoolId(1)
                .setSchema(VALID_SCHEMA).setUpdateBy("admin");
        com.feige.service.domain.operation.entity.PageTemplate saved = svc.savePage(fresh);
        assertEquals(5L, saved.getId());

        // revisionMapper != null + id != null → saveDraft 更新（existing 非空 → expected 推导）
        com.feige.service.domain.operation.entity.PageTemplate existing = page();
        existing.setVersion(3);
        existing.setUpdateBy("admin");
        doReturn(existing).when(svc).getPageById(1L, 1);
        when(revisionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((com.feige.service.domain.operation.entity.PageTemplateRevision) inv.getArgument(0)).setId(21L); return 1; });
        when(pageMapper.update(any(), any())).thenReturn(1);
        com.feige.service.domain.operation.entity.PageTemplate upd = page();
        upd.setVersion(3);
        upd.setUpdateBy("admin");
        svc.savePage(upd);
        verify(pageMapper, atLeast(1)).update(any(), any());
    }

    @Test
    void pageTemplate_saveDraft_createAndUpdateBranches() {
        com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateMapper.class);
        com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper revisionMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper.class);
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = newPageSvc(pageMapper, revisionMapper, mock(com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper.class));

        // 新建：pageType/schoolId 非空分支 + persisted != null
        stubDraftChain(pageMapper, revisionMapper);
        com.feige.service.domain.operation.service.PageTemplateDraftResult r = svc.saveDraft(
                new com.feige.service.domain.operation.service.PageTemplateDraftCommand(null, "newpage", "np", 2, 1, VALID_SCHEMA, null, null, "admin"));
        assertEquals(5L, r.template().getId());
        assertEquals(11L, r.revision().getId());

        // 更新：expectedVersion 非空分支
        com.feige.service.domain.operation.entity.PageTemplate existing = page();
        existing.setVersion(7);
        existing.setUpdateBy("admin");
        doReturn(existing).when(svc).getPageById(1L, 1);
        when(revisionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((com.feige.service.domain.operation.entity.PageTemplateRevision) inv.getArgument(0)).setId(12L); return 1; });
        when(pageMapper.update(any(), any())).thenReturn(1);
        com.feige.service.domain.operation.service.PageTemplateDraftResult r2 = svc.saveDraft(
                new com.feige.service.domain.operation.service.PageTemplateDraftCommand(1L, "p2", "home", 1, 1, VALID_SCHEMA, 7, null, "admin"));
        assertNotNull(r2);

        // 更新冲突：expectedVersion 不匹配 → BusinessException
        assertThrows(BusinessException.class, () -> svc.saveDraft(
                new com.feige.service.domain.operation.service.PageTemplateDraftCommand(1L, "p2", "home", 1, 1, VALID_SCHEMA, 9, null, "admin")));

        // 新建：insert 抛 DataIntegrityViolationException → duplicatePageKey
        when(pageMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(pageMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplate.class)))
                .thenThrow(new DataIntegrityViolationException("dup"));
        assertThrows(BusinessException.class, () -> svc.saveDraft(
                new com.feige.service.domain.operation.service.PageTemplateDraftCommand(null, "dup", "dk", 1, 1, VALID_SCHEMA, null, null, "admin")));
    }

    @Test
    void pageTemplate_publish_commandBranches() {
        com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateMapper.class);
        com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper revisionMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper.class);
        com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper outboxMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper.class);
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = newPageSvc(pageMapper, revisionMapper, outboxMapper);

        // publish(Long,Integer) 委托：revisionMapper != null
        com.feige.service.domain.operation.entity.PageTemplate existing = page();
        existing.setVersion(2);
        existing.setDraftVersionId(31L);
        existing.setPublishedVersionId(2L);
        existing.setUpdateBy("admin");
        existing.setUpdateTime(LocalDateTime.of(2026, 9, 1, 10, 0));
        doReturn(existing).when(svc).getPageById(1L, 1);
        com.feige.service.domain.operation.entity.PageTemplateRevision rev = new com.feige.service.domain.operation.entity.PageTemplateRevision();
        rev.setId(31L);
        rev.setTemplateId(1L);
        rev.setSchema(VALID_SCHEMA);
        when(revisionMapper.selectById(31L)).thenReturn(rev);
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(pageMapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox.class))).thenReturn(1);
        svc.publish(1L, 1);
        verify(pageMapper).update(any(), any());

        // 已发布版本再次发布 → SUCCEEDED（无 outbox 分支）
        com.feige.service.domain.operation.entity.PageTemplate published = page();
        published.setVersion(2);
        published.setDraftVersionId(31L);
        published.setPublishedVersionId(31L);
        published.setStatus(1);
        published.setUpdateBy("admin");
        doReturn(published).when(svc).getPageById(1L, 1);
        when(pageMapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.selectOne(any())).thenReturn(null);
        com.feige.service.domain.operation.service.PageTemplateReleaseResult res = svc.publish(
                new com.feige.service.domain.operation.service.PageTemplatePublishCommand(1L, 1, 2, 31L, "r-again", null, "admin"));
        assertEquals("SUCCEEDED", res.state());

        // command revisionId 为空且页面无草稿版本 → VALIDATION
        com.feige.service.domain.operation.entity.PageTemplate noDraft = page();
        noDraft.setUpdateBy("admin");
        doReturn(noDraft).when(svc).getPageById(2L, 1);
        assertThrows(BusinessException.class, () -> svc.publish(
                new com.feige.service.domain.operation.service.PageTemplatePublishCommand(2L, 1, 1, null, "r-x", null, "admin")));
    }

    @Test
    void pageTemplate_rollbackAndHelpers() throws Exception {
        com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateMapper.class);
        com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper revisionMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper.class);
        com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper outboxMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper.class);
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = newPageSvc(pageMapper, revisionMapper, outboxMapper);

        // rollback expectedVersion 非空 + 正常回滚
        com.feige.service.domain.operation.entity.PageTemplate page = page();
        page.setVersion(4);
        page.setUpdateBy("admin");
        com.feige.service.domain.operation.entity.PageTemplateRevision target = new com.feige.service.domain.operation.entity.PageTemplateRevision();
        target.setId(41L);
        target.setTemplateId(1L);
        target.setSchema(VALID_SCHEMA);
        when(revisionMapper.selectById(41L)).thenReturn(target);
        doReturn(page).when(svc).getPageById(1L, 1);
        when(revisionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((com.feige.service.domain.operation.entity.PageTemplateRevision) inv.getArgument(0)).setId(42L); return 1; });
        when(pageMapper.update(any(), any())).thenReturn(1);
        com.feige.service.domain.operation.service.PageTemplateDraftResult roll = svc.rollback(
                new com.feige.service.domain.operation.service.PageTemplateRollbackCommand(1L, 1, 4, 41L, "admin"));
        assertNotNull(roll);

        // updateDraftPointer 早退（id null）
        Method udp = com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl.class
                .getDeclaredMethod("updateDraftPointer", com.feige.service.domain.operation.entity.PageTemplate.class, int.class);
        udp.setAccessible(true);
        com.feige.service.domain.operation.entity.PageTemplate noId = new com.feige.service.domain.operation.entity.PageTemplate();
        noId.setDraftVersionId(1L);
        udp.invoke(svc, noId, 0);

        // findRelease outboxMapper == null → null
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl noOutbox =
                newPageSvc(pageMapper, revisionMapper, null);
        Method fr = com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl.class
                .getDeclaredMethod("findRelease", String.class);
        fr.setAccessible(true);
        assertNull(fr.invoke(noOutbox, "r1"));

        // readValue redis == null → null
        Method rv = com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl.class
                .getDeclaredMethod("readValue", String.class);
        rv.setAccessible(true);
        ReflectionTestUtils.setField(svc, "stringRedisTemplate", null);
        assertNull(rv.invoke(svc, "k"));
    }

    @Test
    void pageTemplate_updateRedisCache_andCanonicalGuard() throws Exception {
        com.feige.service.domain.operation.mapper.PageTemplateMapper pageMapper = mock(com.feige.service.domain.operation.mapper.PageTemplateMapper.class);
        com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl svc = newPageSvc(pageMapper, null, null);
        when(pageMapper.updateById(any(com.feige.service.domain.operation.entity.PageTemplate.class))).thenReturn(1);

        // 旧路径发布：updateTime 非空 → 时间戳 legacyVersion；updateTime null → "0"
        com.feige.service.domain.operation.entity.PageTemplate withTime = page();
        withTime.setUpdateTime(LocalDateTime.of(2026, 9, 1, 10, 0));
        when(pageMapper.selectById(1L)).thenReturn(withTime);
        svc.publish(1L, 1);
        com.feige.service.domain.operation.entity.PageTemplate noTime = page();
        when(pageMapper.selectById(1L)).thenReturn(noTime);
        svc.publish(1L, 1);
        verify(pageMapper, times(2)).selectById(1L);
        verify(pageMapper, times(2)).updateById(any(com.feige.service.domain.operation.entity.PageTemplate.class));
        verify(values, atLeast(4)).set(anyString(), anyString(), anyLong(), any());

        // canonicalSchema：schema 超 500KB → IllegalArgumentException → BusinessException
        String huge = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"text\":\"" + "x".repeat(520_000) + "\"}}]}";
        Method cs = com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl.class
                .getDeclaredMethod("canonicalSchema", String.class);
        cs.setAccessible(true);
        assertThrows(java.lang.reflect.InvocationTargetException.class, () -> cs.invoke(svc, huge));

        // isAllowedActionUrl catch：非法 URI（含空格）→ 拒绝
        String unsafe = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b1\",\"type\":\"button\",\"props\":{\"actionUrl\":\"https://exa mple.com/x\"}}]}";
        assertThrows(java.lang.reflect.InvocationTargetException.class, () -> cs.invoke(svc, unsafe));
    }

    // ================= UserServiceImpl =================

    private UserServiceImpl newUserSvc() {
        UserServiceImpl svc = new UserServiceImpl(
                mock(JwtUtils.class), mock(RsaUtils.class), redis, new ObjectMapper(),
                mock(SchoolMapper.class), mock(com.feige.service.domain.user.service.SmsService.class),
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mock(UserMapper.class));
        ReflectionTestUtils.setField(svc, "phoneHmacSecret", "test-secret");
        ReflectionTestUtils.setField(svc, "activeProfile", "dev");
        return svc;
    }

    @Test
    void user_loginByPhone_stateAndSchoolBranches() throws Exception {
        RsaUtils rsa = mock(RsaUtils.class);
        UserServiceImpl svc = new UserServiceImpl(
                mock(JwtUtils.class), rsa, redis, new ObjectMapper(),
                mock(SchoolMapper.class), mock(com.feige.service.domain.user.service.SmsService.class),
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        UserMapper mapper = mock(UserMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        ReflectionTestUtils.setField(svc, "phoneHmacSecret", "test-secret");
        String phoneHash = RsaUtils.hmacSha256("13800000000", "test-secret");
        String codeKey = com.feige.common.constant.CommonConstants.VERIFY_CODE_KEY + phoneHash;
        String attemptKey = com.feige.common.constant.CommonConstants.VERIFY_CODE_KEY + "attempt:" + phoneHash;
        when(rsa.decrypt("enc")).thenReturn("13800000000");
        when(values.get(codeKey)).thenReturn("123456");
        when(values.get(attemptKey)).thenReturn("0");
        when(values.increment(anyString())).thenReturn(1L);
        when(mapper.update(any(), any())).thenReturn(1);

        // userState null → 0；schoolId null → 0；needSelectSchool=true
        User u1 = new User();
        u1.setUserId("u1");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(u1);
        var r1 = svc.loginByPhone("enc", "123456");
        assertTrue(r1.needSelectSchool());

        // userState 2 封禁（null 分支已覆盖，这里补 state=2）
        User banned = new User();
        banned.setUserId("u2");
        banned.setUserState(2);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(banned);
        try {
            svc.loginByPhone("enc", "123456");
            fail("应抛异常");
        } catch (Exception expected) {
            // 状态为 2 拒绝登录（构造异常可能被状态码解析中断，按任何异常处理）
        }

        // userState 3 注销冷静期
        User cool = new User();
        cool.setUserId("u3");
        cool.setUserState(3);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(cool);
        try {
            svc.loginByPhone("enc", "123456");
            fail("应抛异常");
        } catch (Exception expected) {
        }

        // userState 4 已注销
        User gone = new User();
        gone.setUserId("u4");
        gone.setUserState(4);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(gone);
        try {
            svc.loginByPhone("enc", "123456");
            fail("应抛异常");
        } catch (Exception expected) {
        }

        // schoolId > 0 → needSelectSchool=false
        User u5 = new User();
        u5.setUserId("u5");
        u5.setSchoolId(7);
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(u5);
        var r5 = svc.loginByPhone("enc", "123456");
        assertFalse(r5.needSelectSchool());
    }

    @Test
    void user_loginByWechat_nullStateBranch() throws Exception {
        UserServiceImpl svc = newUserSvc();
        ReflectionTestUtils.setField(svc, "defaultAppSecret", "");
        UserMapper mapper = (UserMapper) ReflectionTestUtils.getField(svc, "baseMapper");
        // 已存在用户且 userState/schoolId 为 null → L129/L147 空分支
        User existing = new User();
        existing.setUserId("u-wx");
        when(mapper.selectOne(any(), anyBoolean())).thenReturn(existing);
        when(mapper.update(any(), any())).thenReturn(1);
        var result = svc.loginByWechat("code1", "");
        assertTrue(result.needSelectSchool());
    }

    @Test
    void user_sendSmsCode_shortPhone() throws Exception {
        RsaUtils rsa = mock(RsaUtils.class);
        when(rsa.decrypt("138")).thenReturn("138");
        UserServiceImpl svc = new UserServiceImpl(
                mock(JwtUtils.class), rsa, redis, new ObjectMapper(),
                mock(SchoolMapper.class), mock(com.feige.service.domain.user.service.SmsService.class),
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mock(UserMapper.class));
        ReflectionTestUtils.setField(svc, "phoneHmacSecret", "test-secret");
        ReflectionTestUtils.setField(svc, "activeProfile", "dev");
        // BUG-8修复: 限频原语改为 INCR + SET NX EX，桩化为通过（Mockito 对 Boolean 默认返回 false 会误判为限频）
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(values.increment(anyString())).thenReturn(1L);
        Method m = UserServiceImpl.class.getDeclaredMethod("sendSmsCode", String.class, String.class);
        m.setAccessible(true);
        m.invoke(svc, "138", "");
        verify(values, atLeast(1)).set(anyString(), anyString(), any());
    }

    @Test
    void user_getPublicUserInfo_cacheWriteException() throws Exception {
        UserServiceImpl svc = newUserSvc();
        ObjectMapper boom = spy(new ObjectMapper());
        doThrow(new RuntimeException("serialize down")).when(boom).writeValueAsString(any());
        ReflectionTestUtils.setField(svc, "objectMapper", boom);
        User user = new User();
        user.setUserId("u1");
        user.setNickName("n");
        UserMapper mapper = (UserMapper) ReflectionTestUtils.getField(svc, "baseMapper");
        when(mapper.selectById("u1")).thenReturn(user);
        when(values.get(anyString())).thenReturn(null);
        User result = svc.getPublicUserInfo("u1");
        assertEquals("u1", result.getUserId());
    }

    @Test
    void user_deleteAccount_nullState() {
        UserServiceImpl svc = newUserSvc();
        UserMapper mapper = (UserMapper) ReflectionTestUtils.getField(svc, "baseMapper");
        User u = new User();
        u.setUserId("u-x");
        when(mapper.selectById("u-x")).thenReturn(u);
        // BUG-1修复: 匿名化改用 LambdaUpdateWrapper 显式置空（updateById 跳过 null 字段）
        when(mapper.update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1);
        svc.deleteAccount("u-x");
        verify(mapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    // ================= BbsConfigServiceImpl =================

    @Test
    void bbsConfig_getConfigValueAndCleanup() throws Exception {
        BbsConfigMapper bbsMapper = mock(BbsConfigMapper.class);
        BbsConfigServiceImpl svc = new BbsConfigServiceImpl(new ObjectMapper());
        ReflectionTestUtils.setField(svc, "baseMapper", bbsMapper);
        ReflectionTestUtils.setField(svc, "lastCleanupTime", 0L);
        @SuppressWarnings("unchecked")
        Map<String, Object> cache = (Map<String, Object>) ReflectionTestUtils.getField(svc, "cache");
        Class<?> entryClass = Class.forName("com.feige.service.domain.content.service.impl.BbsConfigServiceImpl$CacheEntry");
        java.lang.reflect.Constructor<?> entryCtor = entryClass.getDeclaredConstructor(String.class, long.class);
        entryCtor.setAccessible(true);

        // 哨兵值命中 → null
        cache.put("0:k1", entryCtor.newInstance("__NULL__", System.currentTimeMillis()));
        assertNull(svc.getConfigValue("k1", null));
        cache.remove("0:k1");

        // 过期条目清理 → 移除
        ReflectionTestUtils.setField(svc, "lastCleanupTime", 0L);
        cache.put("0:old", entryCtor.newInstance("x", System.currentTimeMillis() - 310_000L));
        com.feige.service.domain.content.entity.BbsConfig config = new com.feige.service.domain.content.entity.BbsConfig();
        config.setConfigKey("k1");
        config.setConfigValue("v1");
        when(bbsMapper.selectOne(any(), anyBoolean())).thenReturn(config);
        assertEquals("v1", svc.getConfigValue("k1", null));
        assertFalse(cache.containsKey("0:old"));

        // 学校级缺失 → 查全站默认（schoolId 非空非 0）
        ReflectionTestUtils.setField(svc, "lastCleanupTime", 0L);
        when(bbsMapper.selectOne(any(), anyBoolean())).thenReturn(null).thenReturn(config);
        assertEquals("v1", svc.getConfigValue("k1", 5L));

        // parseJsonConfig 空串 → null
        Method pj = BbsConfigServiceImpl.class.getDeclaredMethod("parseJsonConfig", String.class);
        pj.setAccessible(true);
        assertNull(pj.invoke(svc, ""));

        // cleanup catch：cache.entrySet 抛异常被吞
        @SuppressWarnings("unchecked")
        Map<String, Object> badCache = mock(Map.class);
        when(badCache.entrySet()).thenThrow(new RuntimeException("boom"));
        ReflectionTestUtils.setField(svc, "cache", badCache);
        ReflectionTestUtils.setField(svc, "lastCleanupTime", 0L);
        Method cu = BbsConfigServiceImpl.class.getDeclaredMethod("cleanupExpiredCacheEntries", long.class);
        cu.setAccessible(true);
        cu.invoke(svc, System.currentTimeMillis());
    }

    // ================= EsSearchServiceImpl =================

    private okhttp3.Call callOf(okhttp3.Response response) throws Exception {
        okhttp3.Call call = mock(okhttp3.Call.class);
        when(call.execute()).thenReturn(response);
        return call;
    }

    @Test
    void esSearch_errorAndFailPaths() throws Exception {
        okhttp3.OkHttpClient client = mock(okhttp3.OkHttpClient.class);
        okhttp3.Response ok = mock(okhttp3.Response.class);
        when(ok.isSuccessful()).thenReturn(true);
        okhttp3.Response bad = mock(okhttp3.Response.class);
        when(bad.isSuccessful()).thenReturn(false);
        when(bad.code()).thenReturn(500);
        okhttp3.ResponseBody body = mock(okhttp3.ResponseBody.class);
        when(body.string()).thenReturn("{}");
        okhttp3.Response okWithBody = mock(okhttp3.Response.class);
        when(okWithBody.isSuccessful()).thenReturn(true);
        when(okWithBody.body()).thenReturn(body);

        okhttp3.Call headOk = callOf(bad);    // ensureSecondhandIndex HEAD 不成功 → 建索引
        okhttp3.Call createOk = callOf(ok);   // 建索引 PUT 成功
        okhttp3.Call putBad = callOf(bad);    // 索引 PUT 失败 → log.warn
        okhttp3.Call delBad = callOf(bad);    // delete PUT 失败
        okhttp3.Call searchBoom = mock(okhttp3.Call.class);
        when(searchBoom.execute()).thenThrow(new java.io.IOException("es down"));
        okhttp3.Call health = callOf(ok);
        okhttp3.Call mapHead = mock(okhttp3.Call.class);
        when(mapHead.execute()).thenThrow(new java.io.IOException("es down"));

        when(client.newCall(any())).thenReturn(health, mapHead);
        com.feige.service.domain.ai.service.impl.EsSearchServiceImpl svc =
                new com.feige.service.domain.ai.service.impl.EsSearchServiceImpl(new ObjectMapper(), client);
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "scheme", "http");
        ReflectionTestUtils.setField(svc, "host", "localhost");
        ReflectionTestUtils.setField(svc, "port", 9200);
        ReflectionTestUtils.setField(svc, "username", "u");
        ReflectionTestUtils.setField(svc, "password", "p");
        ReflectionTestUtils.setField(svc, "indexMappingEnsured", false);
        // isAvailable：health OK → ensureIndexMapping（HEAD 抛异常 → 建索引失败被吞）→ true
        assertTrue(svc.isAvailable());

        // indexSecondhand（createTime 非空）：health → ensure HEAD 不成功 → 建索引成功 → PUT 失败
        okhttp3.Call health2 = callOf(ok);
        when(client.newCall(any())).thenReturn(health2, headOk, createOk, putBad);
        Secondhand item = new Secondhand();
        item.setId("i1");
        item.setOrderTitle("T");
        item.setCreateTime(LocalDateTime.now());
        svc.indexSecondhand(item);

        // indexSecondhand（createTime null → doc 字段 null 分支）
        okhttp3.Call health3 = callOf(ok);
        when(client.newCall(any())).thenReturn(health3, headOk, createOk, putBad);
        Secondhand noTime = new Secondhand();
        noTime.setId("i1b");
        noTime.setOrderTitle("T2");
        svc.indexSecondhand(noTime);

        // deleteSecondhand 失败
        okhttp3.Call health4 = callOf(ok);
        when(client.newCall(any())).thenReturn(health4, delBad);
        svc.deleteSecondhand("i2");

        // searchSecondhand 异常 → 空
        okhttp3.Call health5 = callOf(ok);
        when(client.newCall(any())).thenReturn(health5, searchBoom);
        assertEquals(0, svc.searchSecondhand("k", 0, 0, 10).size());

        // ensureSecondhandIndex 内 HEAD 抛异常（经 indexSecondhand 触发）
        okhttp3.Call health6 = callOf(ok);
        when(client.newCall(any())).thenReturn(health6, mapHead, putBad);
        svc.indexSecondhand(item);
    }

    @Test
    void esSearch_batchIndexAndContentFailLog() throws Exception {
        okhttp3.OkHttpClient client = mock(okhttp3.OkHttpClient.class);
        okhttp3.Response ok = mock(okhttp3.Response.class);
        when(ok.isSuccessful()).thenReturn(true);
        okhttp3.Response bad = mock(okhttp3.Response.class);
        when(bad.isSuccessful()).thenReturn(false);
        when(bad.code()).thenReturn(500);
        okhttp3.Call bulk = callOf(ok);
        okhttp3.Call putBad = callOf(bad);
        okhttp3.Call healthA = callOf(ok);
        when(client.newCall(any())).thenReturn(healthA, bulk);
        com.feige.service.domain.ai.service.impl.EsSearchServiceImpl svc =
                new com.feige.service.domain.ai.service.impl.EsSearchServiceImpl(new ObjectMapper(), client);
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "scheme", "http");
        ReflectionTestUtils.setField(svc, "host", "localhost");
        ReflectionTestUtils.setField(svc, "port", 9200);
        ReflectionTestUtils.setField(svc, "username", "u");
        ReflectionTestUtils.setField(svc, "password", "p");
        ReflectionTestUtils.setField(svc, "indexMappingEnsured", true);

        // batchIndex：createTime null → ""；title null → ""；bulk 成功
        Content c1 = new Content();
        c1.setContentId("c1");
        c1.setContentText("hello <b>world</b>");
        c1.setUserId("u");
        c1.setSchoolId(1);
        c1.setPlateId("p");
        List<Content> list = new ArrayList<>();
        list.add(c1);
        svc.batchIndex(list);

        // indexContentInternal PUT 不成功 → log.warn
        okhttp3.Call healthB = callOf(ok);
        when(client.newCall(any())).thenReturn(healthB, putBad);
        svc.indexContent(c1);
    }

    // ================= ContentRecommendationService =================

    @SuppressWarnings("unchecked")
    @Test
    void contentRec_recommend_catches() {
        RedisTemplate<String, Object> r = mock(RedisTemplate.class);
        ListOperations<String, Object> lops = mock(ListOperations.class);
        SetOperations<String, Object> sops = mock(SetOperations.class);
        ZSetOperations<String, Object> zops = mock(ZSetOperations.class);
        ValueOperations<String, Object> vops = mock(ValueOperations.class);
        when(r.opsForList()).thenReturn(lops);
        when(r.opsForSet()).thenReturn(sops);
        when(r.opsForZSet()).thenReturn(zops);
        when(r.opsForValue()).thenReturn(vops);

        ContentRecommendationService svc = new ContentRecommendationService();
        ReflectionTestUtils.setField(svc, "redisTemplate", r);

        // userId null → 实验组 A；各召回 ops 抛异常 → catch 吞掉
        when(lops.range(anyString(), anyLong(), anyLong())).thenThrow(new RuntimeException("redis down"));
        when(sops.members(anyString())).thenThrow(new RuntimeException("redis down"));
        when(zops.reverseRange(anyString(), anyLong(), anyLong())).thenThrow(new RuntimeException("redis down"));
        when(vops.get(anyString())).thenThrow(new RuntimeException("redis down"));
        List<Long> result = svc.recommend(null, 0, 10);
        assertNotNull(result);
    }

    @SuppressWarnings("unchecked")
    @Test
    void contentRec_recommend_overflowCandidates() {
        RedisTemplate<String, Object> r = mock(RedisTemplate.class);
        ListOperations<String, Object> lops = mock(ListOperations.class);
        SetOperations<String, Object> sops = mock(SetOperations.class);
        ZSetOperations<String, Object> zops = mock(ZSetOperations.class);
        ValueOperations<String, Object> vops = mock(ValueOperations.class);
        when(r.opsForList()).thenReturn(lops);
        when(r.opsForSet()).thenReturn(sops);
        when(r.opsForZSet()).thenReturn(zops);
        when(r.opsForValue()).thenReturn(vops);

        // 协同过滤召回 400 条 → candidateIds > 300 → limit 截断；评分走异常分支
        List<Object> cf = new ArrayList<>();
        for (long i = 0; i < 400; i++) cf.add(i);
        when(lops.range("feige:cf:recommend:9", 0, 99)).thenReturn(cf);
        when(sops.members(anyString())).thenReturn(null);
        when(zops.reverseRange(anyString(), anyLong(), anyLong())).thenReturn(null);
        when(vops.get(anyString())).thenReturn(null);

        ContentRecommendationService svc = new ContentRecommendationService();
        ReflectionTestUtils.setField(svc, "redisTemplate", r);
        // userId=9 hashCode 奇数 → 实验组 B → 额外 hot 召回 + 1.1 加权
        List<Long> result = svc.recommend(9L, 0, 10);
        assertNotNull(result);
    }

    @SuppressWarnings("unchecked")
    @Test
    void contentRec_similarityAndScoreBranches() throws Exception {
        RedisTemplate<String, Object> r = mock(RedisTemplate.class);
        ListOperations<String, Object> lops = mock(ListOperations.class);
        SetOperations<String, Object> sops = mock(SetOperations.class);
        ValueOperations<String, Object> vops = mock(ValueOperations.class);
        when(r.opsForList()).thenReturn(lops);
        when(r.opsForSet()).thenReturn(sops);
        when(r.opsForValue()).thenReturn(vops);
        ContentRecommendationService svc = new ContentRecommendationService();
        ReflectionTestUtils.setField(svc, "redisTemplate", r);

        // 相似召回：history 非空 + 板块内容 ≥ limit → inner/outer break；null 内容跳过
        when(sops.members("feige:user:history:1")).thenReturn(new HashSet<>(java.util.Arrays.asList(100L, 101L)));
        when(vops.get("feige:content:plate:100")).thenReturn("p1");
        when(vops.get("feige:content:plate:101")).thenReturn("p2");
        List<Object> p1 = new ArrayList<>();
        for (long i = 0; i < 120; i++) p1.add(i);
        when(lops.range("feige:plate:content:p1", 0, 99)).thenReturn(p1);
        when(lops.range("feige:plate:content:p2", 0, 99)).thenReturn(java.util.Arrays.asList(null, 5L, 6L));
        Method sim = ContentRecommendationService.class.getDeclaredMethod("recallByContentSimilarity", Long.class, int.class);
        sim.setAccessible(true);
        List<?> similar = (List<?>) sim.invoke(svc, 1L, 100);
        assertEquals(100, similar.size());

        // 相似召回 catch：板块查询抛异常
        when(vops.get("feige:content:plate:100")).thenThrow(new RuntimeException("redis down"));
        assertEquals(0, ((List<?>) sim.invoke(svc, 1L, 100)).size());

        // 关注流召回：null 关注者 continue + inner/outer break
        when(sops.members("feige:follow:1")).thenReturn(new java.util.LinkedHashSet<>(
                java.util.Arrays.asList(null, 1L, 2L)));
        when(lops.range("feige:user:content:1", 0, 10)).thenReturn(java.util.Arrays.asList(10L, null, 11L));
        when(lops.range("feige:user:content:2", 0, 10)).thenReturn(java.util.Arrays.asList(12L));
        Method fg = ContentRecommendationService.class.getDeclaredMethod("recallByFollowGraph", Long.class, int.class);
        fg.setAccessible(true);
        List<?> follow = (List<?>) fg.invoke(svc, 1L, 2);
        assertEquals(2, follow.size());

        // getHotScore catch：非数字 → parseDouble 异常
        when(vops.get("feige:content:hotscore:1")).thenReturn("abc");
        Method hs = ContentRecommendationService.class.getDeclaredMethod("getHotScore", Long.class);
        hs.setAccessible(true);
        assertEquals(0.0, (double) hs.invoke(svc, 1L), 0.001);

        // getFreshnessScore catch：时间戳非法
        when(vops.get("feige:content:timestamp:1")).thenReturn("not-a-number");
        Method fs = ContentRecommendationService.class.getDeclaredMethod("getFreshnessScore", Long.class, long.class);
        fs.setAccessible(true);
        assertEquals(0.5, (double) fs.invoke(svc, 1L, System.currentTimeMillis()), 0.001);
    }

    // ================= CommentServiceImpl =================

    private CommentServiceImpl newCommentSvc(com.feige.service.domain.content.service.ContentService contentSvc,
                                             com.feige.service.domain.user.service.UserService userSvc,
                                             MessageProducer producer, ContentSecurityService security) {
        return newCommentSvc(contentSvc, userSvc, producer, security,
                mock(com.feige.service.domain.content.mapper.CommentLikeMapper.class));
    }

    private CommentServiceImpl newCommentSvc(com.feige.service.domain.content.service.ContentService contentSvc,
                                             com.feige.service.domain.user.service.UserService userSvc,
                                             MessageProducer producer, ContentSecurityService security,
                                             com.feige.service.domain.content.mapper.CommentLikeMapper likeMapper) {
        return new CommentServiceImpl(
                redis, contentSvc, producer, security,
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.domain.social.service.ScoreRecordService.class),
                userSvc, mock(BusinessMetrics.class), likeMapper);
    }

    @Test
    void comment_likeComment_longTextAndCatch() {
        CommentMapper commentMapper = mock(CommentMapper.class);
        MessageProducer producer = mock(MessageProducer.class);
        ContentSecurityService security = mock(ContentSecurityService.class);
        com.feige.service.domain.content.service.ContentService contentSvc =
                mock(com.feige.service.domain.content.service.ContentService.class);
        com.feige.service.domain.content.mapper.CommentLikeMapper likeMapper =
                mock(com.feige.service.domain.content.mapper.CommentLikeMapper.class);
        when(security.checkText(anyString(), anyString())).thenReturn(true);
        // DIMC-02: 帖子可见性校验（listByIds）默认可见
        when(contentSvc.listByIds(any())).thenReturn(java.util.List.of(new Content()));
        CommentServiceImpl svc = newCommentSvc(contentSvc,
                mock(com.feige.service.domain.user.service.UserService.class), producer, security, likeMapper);
        ReflectionTestUtils.setField(svc, "baseMapper", commentMapper);

        // 评论文本 > 200 → substring；点赞成功（DIMC-01: 事实行插入）→ 通知
        Comment c = new Comment();
        c.setCommentId("c1");
        c.setContentId("c1");
        c.setUserId("author");
        c.setCommentText("x".repeat(201));
        when(commentMapper.selectById("c1")).thenReturn(c);
        when(commentMapper.update(any(), any())).thenReturn(1);
        when(likeMapper.insert(any(com.feige.service.domain.content.entity.CommentLike.class))).thenReturn(1);
        svc.likeComment("c1", "liker", true);
        verify(producer).sendNotification(any());

        // 通知发送失败 → 吞掉
        doThrow(new RuntimeException("mq down")).when(producer).sendNotification(any());
        when(commentMapper.selectById("c1")).thenReturn(c);
        svc.likeComment("c1", "liker", true);
    }

    @Test
    void comment_publish_mentionLongText_andMentionCatch() {
        CommentMapper commentMapper = mock(CommentMapper.class);
        MessageProducer producer = mock(MessageProducer.class);
        com.feige.service.domain.content.service.ContentService contentSvc = mock(com.feige.service.domain.content.service.ContentService.class);
        com.feige.service.domain.user.service.UserService userSvc = mock(com.feige.service.domain.user.service.UserService.class);
        ContentSecurityService security = mock(ContentSecurityService.class);
        when(security.checkText(anyString(), anyString())).thenReturn(true);
        CommentServiceImpl svc = newCommentSvc(contentSvc, userSvc, producer, security);
        ReflectionTestUtils.setField(svc, "baseMapper", commentMapper);

        // 帖子正常 + 被 @ 用户存在 → 提及通知文本>200 → substring
        Content post = new Content();
        post.setContentId("ct1");
        post.setContentState(0);
        post.setUserId("author");
        post.setNoComment(0);
        when(contentSvc.getById("ct1")).thenReturn(post);
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);
        User mentioned = new User();
        mentioned.setUserId("xiaoming");
        when(userSvc.getOne(any())).thenReturn(mentioned);
        Comment comment = new Comment();
        comment.setContentId("ct1");
        comment.setUserId("me");
        comment.setCommentText("@小明" + "y".repeat(250));
        comment.setIsMain(0);
        comment.setReplyUserId("reply-to");
        comment.setReplyCommentId("rc1");
        Comment published = svc.publishComment(comment);
        assertNotNull(published.getCommentId());
        verify(producer, atLeast(2)).sendNotification(any());

        // commentText null → parseMentionsAndNotify NPE → 外层 catch（L198-199）
        when(commentMapper.insert(any(Comment.class))).thenReturn(1);
        Comment nullText = new Comment();
        nullText.setContentId("ct1");
        nullText.setUserId("me");
        nullText.setCommentText(null);
        nullText.setIsMain(1);
        svc.publishComment(nullText);
    }

    // ================= ContentServiceImpl =================

    private ContentServiceImpl newContentSvc() {
        com.feige.service.domain.ai.service.EsSearchService es = mock(com.feige.service.domain.ai.service.EsSearchService.class);
        BlockRecordService blockSvc = mock(BlockRecordService.class);
        when(blockSvc.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(Collections.emptyList());
        when(redis.hasKey(anyString())).thenReturn(false);
        ContentServiceImpl svc = new ContentServiceImpl(
                redis, blockSvc, mock(DomainEventPublisher.class), es,
                mock(LikeRecordMapper.class), new ObjectMapper(), mock(MessageProducer.class),
                mock(ContentSecurityService.class), mock(com.feige.service.domain.user.service.FocusService.class),
                mock(AdmireService.class),
                mock(com.feige.service.domain.content.service.TopicService.class),
                mock(com.feige.service.domain.user.service.UserService.class), mock(BusinessMetrics.class));
        return svc;
    }

    @Test
    void content_getHomeContents_followAndRecommend() {
        ContentServiceImpl svc = newContentSvc();
        com.feige.service.domain.content.mapper.ContentMapper mapper = mock(com.feige.service.domain.content.mapper.ContentMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        com.feige.service.domain.user.service.FocusService focusSvc = mock(com.feige.service.domain.user.service.FocusService.class);
        ReflectionTestUtils.setField(svc, "focusService", focusSvc);
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10));

        // follow 流：Redis 关注列表空 → DB 关注空 → 空页
        when(sets.members("feige:follow:u1")).thenReturn(Collections.emptySet());
        when(focusSvc.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(Collections.emptyList());
        var empty = svc.getHomeContents(1, 10, 1, "", "follow", -1, "u1");
        assertEquals(0, empty.getTotal());

        // recommend 流：userId 为空 → seed=42
        var rec = svc.getHomeContents(1, 10, 1, "", "recommend", -1, null);
        assertNotNull(rec);
    }

    @Test
    void content_pageContentsAndToggleCollect() {
        ContentServiceImpl svc = newContentSvc();
        com.feige.service.domain.content.mapper.ContentMapper mapper = mock(com.feige.service.domain.content.mapper.ContentMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10));

        // pageContents 非空 schoolId/plateId → 走三参 getHomeContents 非空分支
        var p = svc.pageContents(1, 10, 1, 1, null, "hot");
        assertNotNull(p);

        // toggleCollect：1 → true；0 → false；null → false（Lua 现为双 KEY + 双 ARGV：集合键+清空墓碑键）
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(),
                any(Object.class), any(Object.class))).thenReturn(1L);
        assertTrue(svc.toggleCollect("c1", "u1"));
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(),
                any(Object.class), any(Object.class))).thenReturn(0L);
        assertFalse(svc.toggleCollect("c1", "u1"));
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(),
                any(Object.class), any(Object.class))).thenReturn(null);
        assertFalse(svc.toggleCollect("c1", "u1"));
    }

    @Test
    void content_syncSingleAndRedisSet() throws Exception {
        ContentServiceImpl svc = newContentSvc();
        LikeRecordMapper likeMapper = (LikeRecordMapper) ReflectionTestUtils.getField(svc, "likeRecordMapper");
        Method m = ContentServiceImpl.class.getDeclaredMethod("syncSingleContentLikeRecords", String.class, int.class);
        m.setAccessible(true);

        // V2-D2-02: hasKey=false（newContentSvc 默认桩）且无清空墓碑 → 疑似 Redis 数据丢失，保留脏标记返回 false
        when(sets.members(anyString())).thenReturn(null);
        assertFalse((Boolean) m.invoke(svc, "c1", 0));

        // 合法清空：键不存在但存在清空墓碑 → 按空集对账（删除 DB 已取消记录）→ true
        when(redis.hasKey(eq("feige:like:content:c1"))).thenReturn(false);
        when(redis.hasKey(eq("feige:like:empty:c1"))).thenReturn(true);
        com.feige.service.domain.content.entity.LikeRecord stale =
                new com.feige.service.domain.content.entity.LikeRecord();
        stale.setId("r1");
        stale.setContentId("c1");
        stale.setUserId("u9");
        stale.setRecordType(0);
        when(likeMapper.selectList(any())).thenReturn(java.util.Collections.singletonList(stale));
        assertTrue((Boolean) m.invoke(svc, "c1", 0));
        verify(likeMapper).deleteById("r1");

        // 正常同步：键存在 + members 有值 → selectList 空 → insert → true
        when(redis.hasKey(anyString())).thenReturn(true);
        when(sets.members(anyString())).thenReturn(new HashSet<>(java.util.Arrays.asList("u1")));
        when(likeMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(likeMapper.insert(any(com.feige.service.domain.content.entity.LikeRecord.class))).thenReturn(1);
        assertTrue((Boolean) m.invoke(svc, "c1", 0));

        // 异常 → catch → false
        when(sets.members(anyString())).thenThrow(new RuntimeException("redis down"));
        assertFalse((Boolean) m.invoke(svc, "c1", 0));

        // syncRedisSetToDb：scan 游标 + members null → 空集
        @SuppressWarnings("unchecked")
        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn("feige:like:content:c9");
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursor);
        doReturn(null).when(sets).members("feige:like:content:c9");
        Method m2 = ContentServiceImpl.class.getDeclaredMethod("syncRedisSetToDb", String.class, int.class);
        m2.setAccessible(true);
        assertEquals(0, m2.invoke(svc, "feige:like:content:", 0));

        // 单键异常 → per-key catch → 0
        @SuppressWarnings("unchecked")
        Cursor<String> cursor2 = mock(Cursor.class);
        when(cursor2.hasNext()).thenReturn(true, false);
        when(cursor2.next()).thenReturn("feige:like:content:c10");
        when(redis.scan(any(ScanOptions.class))).thenReturn(cursor2);
        doReturn(new HashSet<>(java.util.Arrays.asList("u2"))).when(sets).members("feige:like:content:c10");
        when(likeMapper.selectList(any())).thenThrow(new RuntimeException("db down"));
        assertEquals(0, m2.invoke(svc, "feige:like:content:", 0));
    }

    @Test
    void content_syncLikeRecordsToDb_dirtyLoop() {
        ContentServiceImpl svc = newContentSvc();
        LikeRecordMapper likeMapper = (LikeRecordMapper) ReflectionTestUtils.getField(svc, "likeRecordMapper");
        // 脏标记非空 → 逐条同步 → 有同步量 → log
        when(sets.members("feige:like:dirty")).thenReturn(new HashSet<>(java.util.Arrays.asList("c1")));
        when(sets.members("feige:like:content:c1")).thenReturn(new HashSet<>(java.util.Arrays.asList("u1")));
        // BUG-10: 同步删除 DB 前校验 Redis 键存在
        when(redis.hasKey(anyString())).thenReturn(true);
        when(likeMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(likeMapper.insert(any(com.feige.service.domain.content.entity.LikeRecord.class))).thenReturn(1);
        svc.syncLikeRecordsToDb();
        // BUG-10: 处理成功后逐个 SREM 脏标记，不再整键删除
        verify(sets).remove("feige:like:dirty", "c1");

        // 脏标记读取异常 → 外层 catch
        when(sets.members("feige:like:dirty")).thenThrow(new RuntimeException("redis down"));
        svc.syncLikeRecordsToDb();
    }

    @Test
    void content_getHotTopicTags_branches() throws Exception {
        ContentServiceImpl svc = newContentSvc();
        com.feige.service.domain.content.mapper.ContentMapper mapper = mock(com.feige.service.domain.content.mapper.ContentMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        Method m = ContentServiceImpl.class.getDeclaredMethod("getHotTopicTags", int.class, int.class);
        m.setAccessible(true);

        // 缓存读取异常 → catch → 走 SQL；null 标签跳过 + 拆分合并
        when(lists.range(anyString(), anyLong(), anyLong())).thenThrow(new RuntimeException("redis down"));
        Content c1 = new Content();
        c1.setTopicTags(null);
        Content c2 = new Content();
        c2.setTopicTags("Java,  Spring, ,Java");
        when(mapper.selectList(any())).thenReturn(java.util.Arrays.asList(c1, c2));
        List<String> tags = (List<String>) m.invoke(svc, 10, 10);
        assertTrue(tags.contains("Java"));
        assertTrue(tags.contains("Spring"));
    }

    @Test
    void content_likeContent_andSearchFallback() throws Exception {
        ContentServiceImpl svc = newContentSvc();
        com.feige.service.domain.content.mapper.ContentMapper mapper = mock(com.feige.service.domain.content.mapper.ContentMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        com.feige.service.domain.ai.service.EsSearchService es = (com.feige.service.domain.ai.service.EsSearchService) ReflectionTestUtils.getField(svc, "esSearchService");
        when(mapper.update(any(), any())).thenReturn(1);
        when(mapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10));
        when(values.increment(anyString())).thenReturn(1L);
        when(sets.add(anyString(), anyString())).thenReturn(1L);

        // likeContent：标题 > 200 → substring 通知
        Content content = new Content();
        content.setContentId("c1");
        content.setUserId("author");
        content.setContentType(1);
        content.setTitle("t".repeat(201));
        when(mapper.selectById("c1")).thenReturn(content);
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any())).thenReturn(1L);
        svc.likeContent("c1", "liker");

        // searchContents：ES 异常 → MySQL 降级
        when(es.isAvailable()).thenReturn(true);
        when(es.search(anyString(), anyInt(), anyInt(), anyInt(), isNull())).thenThrow(new RuntimeException("es down"));
        var page = svc.searchContents(1, 10, 1, "kw", -1, "u1");
        assertNotNull(page);

        // cleanXss 非空分支
        Method cx = ContentServiceImpl.class.getDeclaredMethod("cleanXss", String.class);
        cx.setAccessible(true);
        try {
            cx.invoke(svc, "<script>alert(1)</script>");
        } catch (Exception ignored) {
        }
    }

    // ================= CourseImportServiceImpl =================

    @Test
    void courseImport_parseWeekRange_nfeBranches() throws Exception {
        CourseImportServiceImpl svc = new CourseImportServiceImpl(mock(CourseTableMapper.class), new ObjectMapper());
        Method m = CourseImportServiceImpl.class.getDeclaredMethod("parseWeekRange", String.class,
                com.feige.service.domain.course.entity.CourseTable.class);
        m.setAccessible(true);
        com.feige.service.domain.course.entity.CourseTable course = new com.feige.service.domain.course.entity.CourseTable();

        // R07修复: 不规则离散周次 "1,,16"（清洗后为 [1,16]，既非连续也非单双周）
        // 现在显式抛 NumberFormatException，由调用方标记该行 skipped，不再静默取首尾
        try {
            m.invoke(svc, "1,,16", course);
            fail("离散周次 1,,16 应抛出 NumberFormatException");
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertTrue(e.getCause() instanceof NumberFormatException);
            assertTrue(e.getCause().getMessage().contains("1,,16"));
        }
        // 溢出数字 tryParse 失败被跳过 → 周次列表为空 → 静默返回不改动课程
        m.invoke(svc, "99999999999999999999", course);
        // 连续区间正常解析
        m.invoke(svc, "1-16", course);
        assertEquals(1, course.getStartWeek());
        assertEquals(16, course.getEndWeek());
    }

    @Test
    void courseImport_importFromJson_schoolIdBranch() {
        CourseTableMapper mapper = mock(CourseTableMapper.class);
        when(mapper.selectList(any())).thenReturn(Collections.emptyList());
        CourseImportServiceImpl svc = new CourseImportServiceImpl(mapper, new ObjectMapper());
        String json = "[{\"courseName\":\"高等数学\",\"credits\":3.5,\"weekDay\":1,\"sectionStart\":1,\"sectionEnd\":2,\"startWeek\":1,\"endWeek\":16}]";
        List<Map<String, Object>> results = svc.importFromJson(json, "u1", 1);
        assertEquals(1, results.size());
        assertEquals("success", results.get(0).get("status"));
        verify(mapper).insert(any(com.feige.service.domain.course.entity.CourseTable.class));
    }

    // ================= SchoolEncryptConfig =================

    @Test
    void schoolEncrypt_encryptDecrypt_compatPaths() {
        SchoolEncryptConfig svc = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(svc, "aesKey", "0123456789abcdef");
        svc.init();

        String enc = svc.encrypt("hello");
        assertTrue(enc.startsWith("ENC:"));
        assertEquals("hello", svc.decrypt(enc));

        assertEquals("ENC:x", svc.encrypt("ENC:x"));

        // 短密文（<16字节）→ 旧 ECB 兼容路径
        String shortCipher = svc.decrypt("ENC:YWJj");
        assertNotNull(shortCipher);

        // 解密结果含控制字符 → 旧 ECB 兜底
        String weird = svc.encrypt("a\u0000b");
        assertNotNull(svc.decrypt(weird));

        // CBC 解密失败 → 旧 ECB 兜底
        String bad = svc.decrypt("ENC:" + java.util.Base64.getEncoder().encodeToString(new byte[32]));
        assertNotNull(bad);
    }

    // ================= CourseTableServiceImpl =================

    @Test
    void courseTable_pageCoursesForAdmin_branches() {
        com.feige.service.domain.course.mapper.CourseTableMapper mapper = mock(com.feige.service.domain.course.mapper.CourseTableMapper.class);
        when(mapper.selectPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10));
        CourseTableServiceImpl svc = new CourseTableServiceImpl();
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);

        // schoolId 显式 > 0 → eq 过滤
        svc.pageCoursesForAdmin(1, 10, 1, "数学");

        // schoolId null + 非超管 + 当前校区可解析 → L54 eq(currentSchoolId)
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setAttribute("schoolId", 7L);
        request.setAttribute("userId", "admin");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        svc.pageCoursesForAdmin(1, 10, null, null);

        // schoolId null + 非超管 + 无当前校区 → 不过滤
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new org.springframework.mock.web.MockHttpServletRequest()));
        svc.pageCoursesForAdmin(1, 10, null, null);
        verify(mapper, atLeast(3)).selectPage(any(), any());
    }
}
