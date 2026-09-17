package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.ai.service.impl.EsSearchServiceImpl;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.LikeRecordMapper;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseImportServiceImpl;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.PageTemplateDraftCommand;
import com.feige.service.domain.operation.service.PageTemplateDraftResult;
import com.feige.service.domain.operation.service.PageTemplatePublishCommand;
import com.feige.service.domain.operation.service.PageTemplateRollbackCommand;
import com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.PiiEncryptionService;
import com.feige.service.domain.user.service.impl.UserServiceImpl;
import com.feige.service.mq.MessageProducer;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service 覆盖缺口批量补齐（第六批）：CourseSheetHandler Excel 行处理全分支、
 * PageTemplateServiceImpl 剩余分支、PiiEncryptionService 加密异常、wxCode2Session
 * 空响应、deleteAccount 缓存清理异常、EsSearchServiceImpl 异常分支、
 * ContentServiceImpl 剩余分支、SchoolEncryptConfig 兜底解密。
 */
class ServiceGapBatch6Test extends MybatisPlusTestBase {

    private static final String VALID_SCHEMA = "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b1\",\"type\":\"text\",\"props\":{\"text\":\"hello\"}}]}";

    // ================= CourseSheetHandler (Excel SAX 行处理) =================

    @SuppressWarnings("unchecked")
    @Test
    void courseSheetHandler_endRow_allBranches() throws Exception {
        CourseTableMapper mapper = mock(CourseTableMapper.class);
        CourseImportServiceImpl svc = new CourseImportServiceImpl(mapper, new ObjectMapper());

        Class<?> handlerCls = Class.forName(
                "com.feige.service.domain.course.service.impl.CourseImportServiceImpl$CourseSheetHandler");
        Constructor<?> ctor = handlerCls.getDeclaredConstructor(CourseImportServiceImpl.class, Set.class, String.class, Integer.class);
        ctor.setAccessible(true);
        Set<String> existingKeys = new java.util.HashSet<>();
        Object handler = ctor.newInstance(svc, existingKeys, "u1", 1);

        Method startRow = handlerCls.getDeclaredMethod("startRow", int.class); startRow.setAccessible(true);
        Method endRow = handlerCls.getDeclaredMethod("endRow", int.class); endRow.setAccessible(true);
        Method cell = handlerCls.getDeclaredMethod("cell", String.class, String.class, org.apache.poi.xssf.usermodel.XSSFComment.class); cell.setAccessible(true);
        Method headerFooter = handlerCls.getDeclaredMethod("headerFooter", String.class, boolean.class, String.class); headerFooter.setAccessible(true);
        Method getResults = handlerCls.getDeclaredMethod("getResults"); getResults.setAccessible(true);
        Method getCourses = handlerCls.getDeclaredMethod("getCoursesToInsert"); getCourses.setAccessible(true);

        // 表头行跳过
        startRow.invoke(handler, 0);
        endRow.invoke(handler, 0);

        // 成功行
        startRow.invoke(handler, 1);
        cell.invoke(handler, "A2", "数学", null);
        cell.invoke(handler, "B2", "M001", null);
        cell.invoke(handler, "C2", "张老师", null);
        cell.invoke(handler, "D2", "2.0", null);
        cell.invoke(handler, "E2", "必修", null);
        cell.invoke(handler, "F2", "1-16", null);
        cell.invoke(handler, "G2", "1", null);
        cell.invoke(handler, "H2", "1-2", null);
        cell.invoke(handler, "I2", "A101", null);
        endRow.invoke(handler, 1);
        List<Map<String, Object>> results = (List<Map<String, Object>>) getResults.invoke(handler);
        assertEquals(1, results.size());
        assertEquals("success", results.get(0).get("status"));
        assertEquals(1, ((List<?>) getCourses.invoke(handler)).size());

        // 重复行 → duplicate
        startRow.invoke(handler, 2);
        cell.invoke(handler, "A3", "数学", null);
        cell.invoke(handler, "F3", "1-16", null);
        cell.invoke(handler, "G3", "1", null);
        cell.invoke(handler, "H3", "1-2", null);
        endRow.invoke(handler, 2);
        results = (List<Map<String, Object>>) getResults.invoke(handler);
        assertEquals("duplicate", results.get(1).get("status"));

        // R07修复: 不规则离散周次 "1,2,5"（既非连续也非单双周）→ NumberFormatException → skipped
        // （旧的 "a-1" 清洗后 "-1"，残缺格式容错后不再抛错）
        startRow.invoke(handler, 3);
        cell.invoke(handler, "A4", "英语", null);
        cell.invoke(handler, "F4", "1,2,5", null);
        endRow.invoke(handler, 3);
        results = (List<Map<String, Object>>) getResults.invoke(handler);
        assertEquals("skipped", results.get(2).get("status"));

        // 空课程名 → 不产生结果
        startRow.invoke(handler, 4);
        endRow.invoke(handler, 4);
        assertEquals(3, results.size());

        // headerFooter 空实现
        headerFooter.invoke(handler, "x", true, "h");
    }

    // ================= PageTemplateServiceImpl 剩余分支 =================

    private PageTemplateServiceImpl newPageSvc(PageTemplateMapper pageMapper,
            PageTemplateRevisionMapper revisionMapper, PageTemplateReleaseOutboxMapper outboxMapper) {
        PageTemplateServiceImpl svc = spy(new PageTemplateServiceImpl(
                mock(StringRedisTemplate.class), new ObjectMapper(), revisionMapper, outboxMapper));
        ReflectionTestUtils.setField(svc, "baseMapper", pageMapper);
        return svc;
    }

    private PageTemplate ptPage() {
        return new PageTemplate().setId(1L).setPageName("p").setPageKey("home").setPageType(1).setSchoolId(1)
                .setSchema(VALID_SCHEMA).setVersion(1).setStatus(0).setUpdateBy("admin");
    }

    @Test
    void pageTemplate_saveDraft_defaults_andRollback() {
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        PageTemplateRevisionMapper revisionMapper = mock(PageTemplateRevisionMapper.class);
        PageTemplateServiceImpl svc = newPageSvc(pageMapper, revisionMapper, mock(PageTemplateReleaseOutboxMapper.class));

        // 新建：pageType/schoolId 均为 null → 默认 1 / 0
        when(pageMapper.insert(any(PageTemplate.class)))
                .thenAnswer(inv -> { ((PageTemplate) inv.getArgument(0)).setId(9L); return 1; });
        when(pageMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((PageTemplateRevision) inv.getArgument(0)).setId(91L); return 1; });
        PageTemplate persisted9 = ptPage();
        persisted9.setId(9L);
        when(pageMapper.selectById(9L)).thenReturn(persisted9);
        PageTemplateDraftResult r = svc.saveDraft(new PageTemplateDraftCommand(
                null, "np", "npk", null, null, VALID_SCHEMA, null, null, "admin"));
        assertEquals(9L, r.template().getId());

        // 更新：expectedVersion null → 取 existing.version
        PageTemplate existing = ptPage();
        existing.setVersion(3);
        existing.setUpdateBy("admin");
        doReturn(existing).when(svc).getPageById(1L, 1);
        when(revisionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((PageTemplateRevision) inv.getArgument(0)).setId(92L); return 1; });
        when(pageMapper.update(any(), any())).thenReturn(1);
        PageTemplateDraftResult r2 = svc.saveDraft(new PageTemplateDraftCommand(
                1L, "p", "home", 1, 1, VALID_SCHEMA, null, null, "admin"));
        assertNotNull(r2);

        // rollback：expectedVersion null → 取 page.version
        PageTemplate page = ptPage();
        page.setVersion(4);
        page.setUpdateBy("admin");
        PageTemplateRevision target = new PageTemplateRevision();
        target.setId(41L); target.setTemplateId(1L); target.setSchema(VALID_SCHEMA);
        when(revisionMapper.selectById(41L)).thenReturn(target);
        doReturn(page).when(svc).getPageById(1L, 1);
        when(revisionMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(revisionMapper.insert(any(PageTemplateRevision.class)))
                .thenAnswer(inv -> { ((PageTemplateRevision) inv.getArgument(0)).setId(42L); return 1; });
        when(pageMapper.update(any(), any())).thenReturn(1);
        PageTemplateDraftResult roll = svc.rollback(new PageTemplateRollbackCommand(1L, 1, null, 41L, "admin"));
        assertNotNull(roll);
    }

    @Test
    void pageTemplate_publish_nullPage_andExpectedNull() {
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        // 旧路径：revisionMapper null + 页面不存在 → NOT_FOUND
        PageTemplateServiceImpl oldSvc = newPageSvc(pageMapper, null, null);
        doReturn(null).when(oldSvc).getPageById(1L, 1);
        assertThrows(BusinessException.class, () -> oldSvc.publish(1L, 1));

        // 新路径 publish(command)：expectedVersion null → valueOrZero(page.version)
        PageTemplateRevisionMapper revisionMapper = mock(PageTemplateRevisionMapper.class);
        PageTemplateReleaseOutboxMapper outboxMapper = mock(PageTemplateReleaseOutboxMapper.class);
        PageTemplateServiceImpl svc = newPageSvc(pageMapper, revisionMapper, outboxMapper);
        PageTemplate existing = ptPage();
        existing.setVersion(2);
        existing.setDraftVersionId(31L);
        existing.setUpdateBy("admin");
        doReturn(existing).when(svc).getPageById(1L, 1);
        PageTemplateRevision rev = new PageTemplateRevision();
        rev.setId(31L); rev.setTemplateId(1L); rev.setSchema(VALID_SCHEMA);
        when(revisionMapper.selectById(31L)).thenReturn(rev);
        when(outboxMapper.selectOne(any())).thenReturn(null);
        when(pageMapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.insert(any(com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox.class))).thenReturn(1);
        svc.publish(new PageTemplatePublishCommand(1L, 1, null, 31L, "r-new", null, "admin"));
        verify(pageMapper).update(any(), any());
    }

    @Test
    void pageTemplate_updateRedisCache_legacyZero_andSchemaTooLarge() {
        PageTemplateMapper pageMapper = mock(PageTemplateMapper.class);
        PageTemplateServiceImpl svc = newPageSvc(pageMapper, null, null);
        when(pageMapper.updateById(any(PageTemplate.class))).thenReturn(1);

        // 旧路径发布 + updateTime null → legacy "0"
        PageTemplate noTime = ptPage();
        noTime.setUpdateTime(null);
        when(pageMapper.selectById(1L)).thenReturn(noTime);
        svc.publish(1L, 1);

        // canonicalSchema：输入 < 500KB 但转义后 > 500KB → VALIDATION
        StringBuilder blocks = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            String text = "\\".repeat(3000); // 3000 个反斜杠 → 转义后 6000，翻倍
            blocks.append("{\"id\":\"b").append(i).append("\",\"type\":\"text\",\"props\":{\"text\":\"").append(text).append("\"}},");
        }
        String bigSchema = "{\"schemaVersion\":1,\"blocks\":[" + blocks.substring(0, blocks.length() - 1) + "]}";
        assertThrows(BusinessException.class, () -> svc.saveDraft(new PageTemplateDraftCommand(
                null, "big", "big", 1, 1, bigSchema, null, null, "admin")));
    }

    // ================= PiiEncryptionService 加密异常 =================

    @Test
    void piiEncryption_encryptCatch() {
        PiiEncryptionService svc = new PiiEncryptionService("0123456789abcdef", "dev");
        // 用错误算法密钥触发 InvalidKeyException → catch → RuntimeException
        ReflectionTestUtils.setField(svc, "keySpec", new SecretKeySpec(new byte[16], "DES"));
        assertThrows(RuntimeException.class, () -> svc.encrypt("x"));
    }

    // ================= UserServiceImpl wxCode2Session + deleteAccount =================

    @Test
    void user_wxCode2Session_emptyBody_andSessionDeleteCatch() throws Exception {
        StringRedisTemplate rtp = mock(StringRedisTemplate.class);
        doThrow(new RuntimeException("redis down")).when(rtp).delete(anyString());
        com.feige.service.domain.user.mapper.SchoolMapper schoolMapper = mock(com.feige.service.domain.user.mapper.SchoolMapper.class);
        UserMapper mapper = mock(UserMapper.class);
        UserServiceImpl svc = new UserServiceImpl(
                mock(com.feige.common.security.JwtUtils.class), mock(com.feige.common.security.RsaUtils.class),
                rtp, new ObjectMapper(), schoolMapper,
                mock(com.feige.service.domain.user.service.SmsService.class),
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        ReflectionTestUtils.setField(svc, "defaultAppSecret", "secret1");
        ReflectionTestUtils.setField(svc, "activeProfile", "dev");
        com.feige.service.domain.user.entity.School school = new com.feige.service.domain.user.entity.School();
        school.setAppSecret("secret1");
        when(schoolMapper.selectOne(any())).thenReturn(school);

        // 微信返回空 body → BusinessException（L488-489）
        RestClient restClient = mock(RestClient.class);
        RestClient.RequestHeadersUriSpec<?> spec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
        doReturn(spec).when(restClient).get();
        doReturn(spec).when(spec).uri(anyString());
        doReturn(responseSpec).when(spec).retrieve();
        doReturn(ResponseEntity.ok((Map<String, Object>) null))
                .when(responseSpec).toEntity(any(org.springframework.core.ParameterizedTypeReference.class));
        ReflectionTestUtils.setField(svc, "sharedRestClient", restClient);
        Method m = UserServiceImpl.class.getDeclaredMethod("wxCode2Session", String.class, String.class);
        m.setAccessible(true);
        try {
            m.invoke(svc, "code1", "app1");
            fail("应抛出 BusinessException");
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertTrue(e.getCause() instanceof BusinessException);
        }

        // deleteAccount：openId 非空 + Redis 删除抛异常 → 被吞（L614-617）
        User ok = new User();
        ok.setUserId("u-ok2");
        ok.setOpenId("open2");
        when(mapper.selectById("u-ok2")).thenReturn(ok);
        // BUG-1修复: 匿名化改用 LambdaUpdateWrapper 显式置空（updateById 跳过 null 字段）
        when(mapper.update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1);
        svc.deleteAccount("u-ok2");
        verify(mapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    // ================= EsSearchServiceImpl 异常分支 =================

    @Test
    void esSearch_batchIndex_nullCreateTime_andCatchBranches() throws Exception {
        OkHttpClient http = mock(OkHttpClient.class);
        Call call = mock(Call.class);
        Response ok = mock(Response.class);
        when(ok.isSuccessful()).thenReturn(true);
        when(ok.code()).thenReturn(200);
        when(ok.body()).thenReturn(mock(okhttp3.ResponseBody.class));
        when(http.newCall(any())).thenReturn(call);

        EsSearchServiceImpl svc = new EsSearchServiceImpl(new ObjectMapper(), http);
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "scheme", "http");
        ReflectionTestUtils.setField(svc, "host", "localhost");
        ReflectionTestUtils.setField(svc, "port", 9200);
        ReflectionTestUtils.setField(svc, "username", "");
        ReflectionTestUtils.setField(svc, "password", "");

        // batchIndex：createTime null → "" 分支
        doReturn(ok).doReturn(ok).doReturn(ok).doReturn(ok).when(call).execute();
        Content c = new Content();
        c.setContentId("c1"); c.setTitle("t"); c.setContentText("<p>x</p>"); c.setUserId("u"); c.setSchoolId(1);
        c.setCreateTime(null);
        svc.batchIndex(Collections.singletonList(c));

        // indexSecondhand：PUT 抛异常 → catch
        EsSearchServiceImpl svc2 = new EsSearchServiceImpl(new ObjectMapper(), http);
        ReflectionTestUtils.setField(svc2, "enabled", true);
        ReflectionTestUtils.setField(svc2, "scheme", "http");
        ReflectionTestUtils.setField(svc2, "host", "localhost");
        ReflectionTestUtils.setField(svc2, "port", 9200);
        ReflectionTestUtils.setField(svc2, "username", "");
        ReflectionTestUtils.setField(svc2, "password", "");
        doReturn(ok).doReturn(ok).doReturn(ok).doThrow(new java.io.IOException("es down")).when(call).execute();
        Secondhand item = new Secondhand();
        item.setId("i1"); item.setOrderTitle("t"); item.setOrderContent("c"); item.setOrderKind("1");
        item.setSchoolId(1); item.setOrderState(0); item.setPublisherId("p");
        svc2.indexSecondhand(item);

        // deleteSecondhand：DELETE 抛异常 → catch
        EsSearchServiceImpl svc3 = new EsSearchServiceImpl(new ObjectMapper(), http);
        ReflectionTestUtils.setField(svc3, "enabled", true);
        ReflectionTestUtils.setField(svc3, "scheme", "http");
        ReflectionTestUtils.setField(svc3, "host", "localhost");
        ReflectionTestUtils.setField(svc3, "port", 9200);
        ReflectionTestUtils.setField(svc3, "username", "");
        ReflectionTestUtils.setField(svc3, "password", "");
        doReturn(ok).doReturn(ok).doThrow(new java.io.IOException("es down")).when(call).execute();
        svc3.deleteSecondhand("i2");
    }

    // ================= ContentServiceImpl 剩余分支 =================

    private ContentServiceImpl newContentSvc(
            StringRedisTemplate redis, EsSearchService es, LikeRecordMapper likeMapper,
            com.feige.service.domain.content.service.AdmireService admireSvc) {
        ContentServiceImpl svc = spy(new ContentServiceImpl(
                redis,
                mock(BlockRecordService.class),
                mock(com.feige.common.event.DomainEventPublisher.class),
                es,
                likeMapper,
                new ObjectMapper(),
                mock(MessageProducer.class),
                mock(ContentSecurityService.class),
                mock(com.feige.service.domain.user.service.FocusService.class),
                admireSvc,
                mock(com.feige.service.domain.content.service.TopicService.class),
                mock(com.feige.service.domain.user.service.UserService.class),
                mock(com.feige.service.config.BusinessMetrics.class)));
        ReflectionTestUtils.setField(svc, "baseMapper", mock(com.feige.service.domain.content.mapper.ContentMapper.class));
        return svc;
    }

    @Test
    void content_pageContents_delegate_andMergeLambdas() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        EsSearchService es = mock(EsSearchService.class);
        com.feige.service.domain.content.service.AdmireService admireSvc = mock(com.feige.service.domain.content.service.AdmireService.class);
        LikeRecordMapper likeMapperMock = mock(LikeRecordMapper.class);
        ContentServiceImpl svc = newContentSvc(redis, es, likeMapperMock, admireSvc);

        // pageContents：schoolId/plateId null → 默认值
        doReturn(new Page<Content>().setRecords(new ArrayList<Content>()))
                .when(svc).page(any(com.baomidou.mybatisplus.core.metadata.IPage.class),
                any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        Page<Content> p = svc.pageContents(1, 10, null, null, "", "new");
        assertNotNull(p);

        // getLikeList：重复 contentId → toMap merge 分支（BUG-7 修复后读 bbs_like_record）
        com.feige.service.domain.content.entity.LikeRecord lr1 =
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c1");
        com.feige.service.domain.content.entity.LikeRecord lr2 =
                new com.feige.service.domain.content.entity.LikeRecord().setContentId("c1");
        Page<com.feige.service.domain.content.entity.LikeRecord> recordPage =
                new Page<>(1, 10);
        recordPage.setRecords(List.of(lr1, lr2));
        when(likeMapperMock.selectPage(any(Page.class), any())).thenReturn(recordPage);
        Content c1 = new Content(); c1.setContentId("c1");
        doReturn(Collections.singletonList(c1)).when(svc).list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        Page<Content> likes = svc.getLikeList("u1", 1, 10);
        assertEquals(2, likes.getRecords().size());
    }

    @Test
    void content_cleanXss_andSearchFallback() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        EsSearchService es = mock(EsSearchService.class);
        ContentServiceImpl svc = newContentSvc(redis, es, mock(LikeRecordMapper.class),
                mock(com.feige.service.domain.content.service.AdmireService.class));

        // cleanXss 空值早退 + 正常清洗
        Method cx = ContentServiceImpl.class.getDeclaredMethod("cleanXss", String.class);
        cx.setAccessible(true);
        assertNull(cx.invoke(svc, new Object[]{null}));
        assertEquals("<b>x</b>", cx.invoke(svc, "<b>x</b>"));

        // searchContents：ES 抛异常 → MySQL 降级 catch
        doReturn(new Page<Content>().setRecords(new ArrayList<Content>()))
                .when(svc).page(any(com.baomidou.mybatisplus.core.metadata.IPage.class),
                any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        when(es.isAvailable()).thenReturn(true);
        when(es.search(anyString(), anyInt(), anyInt(), anyInt(), isNull()))
                .thenThrow(new RuntimeException("es broken"));
        Page<Content> fallback = svc.searchContents(1, 10, 1, "k", -1, "u");
        assertNotNull(fallback);
    }

    // ================= SchoolEncryptConfig 兜底解密 =================

    @Test
    void schoolEncrypt_legacyFallback_andEncryptCatch() {
        SchoolEncryptConfig cfg = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(cfg, "aesKey", "0123456789abcdef");
        cfg.init();

        // 短密文 → legacy 解密失败 → 返回原文
        String shortCipher = "ENC:" + Base64.getEncoder().encodeToString("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(shortCipher, cfg.decrypt(shortCipher));

        // 17字节垃圾（IV 16 + 密文 1，无法解填充）→ CBC 解密失败 → legacy 失败 → 返回原文
        byte[] garbage = new byte[17];
        new java.security.SecureRandom().nextBytes(garbage);
        String badCipher = "ENC:" + Base64.getEncoder().encodeToString(garbage);
        assertEquals(badCipher, cfg.decrypt(badCipher));

        // 加密异常 → RuntimeException
        ReflectionTestUtils.setField(cfg, "secretKey", new SecretKeySpec(new byte[16], "DES"));
        assertThrows(RuntimeException.class, () -> cfg.encrypt("x"));
    }
}
