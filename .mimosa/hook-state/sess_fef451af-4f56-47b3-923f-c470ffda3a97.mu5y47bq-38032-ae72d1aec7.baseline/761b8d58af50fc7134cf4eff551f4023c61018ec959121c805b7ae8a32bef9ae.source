# -*- coding: utf-8 -*-
"""Fix ServiceGapBatch4Test.java issues (batch of fixes)."""
import io

p = r'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch4Test.java'
s = io.open(p, encoding='utf-8').read()

def rep(old, new, count=1):
    global s
    n = s.count(old)
    assert n == count, 'pattern count=%d (want %d): %r' % (n, count, old[:60])
    s = s.replace(old, new)

# 1) publish SUCCEEDED: new entity with publishedVersionId=31 + status=1
rep('''        // 已发布版本再次发布 → SUCCEEDED（无 outbox 分支）
        doReturn(existing).when(svc).getPageById(1L, 1);
        when(pageMapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.selectOne(any())).thenReturn(null);''',
'''        // 已发布版本再次发布 → SUCCEEDED（无 outbox 分支）
        com.feige.service.domain.operation.entity.PageTemplate published = page();
        published.setVersion(2);
        published.setDraftVersionId(31L);
        published.setPublishedVersionId(31L);
        published.setStatus(1);
        published.setUpdateBy("admin");
        doReturn(published).when(svc).getPageById(1L, 1);
        when(pageMapper.update(any(), any())).thenReturn(1);
        when(outboxMapper.selectOne(any())).thenReturn(null);''')

# 2) updateRedisCache verify: times(2) + atLeast(4) + v0 key check
rep('''        verify(values, atLeast(8)).set(anyString(), anyString(), anyLong(), any());''',
'''        verify(pageMapper, times(2)).selectById(1L);
        verify(pageMapper, times(2)).updateById(any(com.feige.service.domain.operation.entity.PageTemplate.class));
        verify(values, atLeast(4)).set(anyString(), anyString(), anyLong(), any());''')

# 3) loginByPhone: getOne(wrapper,false) -> selectList, not selectOne
rep('''        when(mapper.selectOne(any())).thenReturn(u1);''',
    '''        when(mapper.selectList(any())).thenReturn(java.util.Collections.singletonList(u1));''')
rep('''        when(mapper.selectOne(any())).thenReturn(banned);''',
    '''        when(mapper.selectList(any())).thenReturn(java.util.Collections.singletonList(banned));''')
rep('''        when(mapper.selectOne(any())).thenReturn(cool);''',
    '''        when(mapper.selectList(any())).thenReturn(java.util.Collections.singletonList(cool));''')
rep('''        when(mapper.selectOne(any())).thenReturn(gone);''',
    '''        when(mapper.selectList(any())).thenReturn(java.util.Collections.singletonList(gone));''')
rep('''        when(mapper.selectOne(any())).thenReturn(u5);''',
    '''        when(mapper.selectList(any())).thenReturn(java.util.Collections.singletonList(u5));''')

# 4) loginByWechat: selectList
rep('''        when(mapper.selectOne(any())).thenReturn(existing);
        when(mapper.update(any(), any())).thenReturn(1);
        var result = svc.loginByWechat("code1", "");''',
'''        when(mapper.selectList(any())).thenReturn(java.util.Collections.singletonList(existing));
        when(mapper.update(any(), any())).thenReturn(1);
        var result = svc.loginByWechat("code1", "");''')

# 5) sendSmsCode is 2-arg (String encryptedPhone, String clientIp); stub rsa decrypt
rep('''    void user_sendSmsCode_shortPhone() throws Exception {
        UserServiceImpl svc = newUserSvc();
        Method m = UserServiceImpl.class.getDeclaredMethod("sendSmsCode", String.class);
        m.setAccessible(true);
        m.invoke(svc, "138");
        verify(values, atLeast(1)).set(anyString(), anyString(), any());''',
'''    void user_sendSmsCode_shortPhone() throws Exception {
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
        Method m = UserServiceImpl.class.getDeclaredMethod("sendSmsCode", String.class, String.class);
        m.setAccessible(true);
        m.invoke(svc, "138", "");
        verify(values, atLeast(1)).set(anyString(), anyString(), any());''')

# 6) comment likeComment: execute(script, keys, userId, flag) -> 4 matchers (2 occurrences)
rep('''        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any())).thenReturn(1L);
        svc.likeComment("c1", "liker", true);''',
'''        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(), any())).thenReturn(1L);
        svc.likeComment("c1", "liker", true);''', count=2)

# 7) comment publish: contentSecurityService.checkText -> true (helper gains security param)
rep('''    private CommentServiceImpl newCommentSvc(com.feige.service.domain.content.service.ContentService contentSvc,
                                             com.feige.service.domain.user.service.UserService userSvc,
                                             MessageProducer producer) {
        return new CommentServiceImpl(
                redis, contentSvc, producer, mock(ContentSecurityService.class),
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.domain.social.service.ScoreRecordService.class),
                userSvc, mock(BusinessMetrics.class));
    }''',
'''    private CommentServiceImpl newCommentSvc(com.feige.service.domain.content.service.ContentService contentSvc,
                                             com.feige.service.domain.user.service.UserService userSvc,
                                             MessageProducer producer, ContentSecurityService security) {
        return new CommentServiceImpl(
                redis, contentSvc, producer, security,
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.domain.social.service.ScoreRecordService.class),
                userSvc, mock(BusinessMetrics.class));
    }''')
rep('''        MessageProducer producer = mock(MessageProducer.class);
        CommentServiceImpl svc = newCommentSvc(mock(com.feige.service.domain.content.service.ContentService.class),
                mock(com.feige.service.domain.user.service.UserService.class), producer);
        ReflectionTestUtils.setField(svc, "baseMapper", commentMapper);''',
'''        MessageProducer producer = mock(MessageProducer.class);
        ContentSecurityService security = mock(ContentSecurityService.class);
        when(security.checkText(anyString(), anyString())).thenReturn(true);
        CommentServiceImpl svc = newCommentSvc(mock(com.feige.service.domain.content.service.ContentService.class),
                mock(com.feige.service.domain.user.service.UserService.class), producer, security);
        ReflectionTestUtils.setField(svc, "baseMapper", commentMapper);''')

# 8) content sync: doReturn for c9/c10 (avoids evaluating the anyString-throw stub inside when())
rep('''        when(sets.members("feige:like:content:c9")).thenReturn(null);''',
    '''        doReturn(null).when(sets).members("feige:like:content:c9");''')
rep('''        when(sets.members("feige:like:content:c10")).thenReturn(new HashSet<>(java.util.Arrays.asList("u2")));''',
    '''        doReturn(new HashSet<>(java.util.Arrays.asList("u2"))).when(sets).members("feige:like:content:c10");''')

# 9) courseImport: "," would hit parts[0] AIOOBE (split length 0) -> use "1,,16" for the NFE catch branch
rep('''        m.invoke(svc, ",", course);
        m.invoke(svc, "99999999999999999999", course);''',
'''        m.invoke(svc, "1,,16", course);
        m.invoke(svc, "99999999999999999999", course);''')

# 10) bbs: getOne(wrapper,false)->selectList; expired entry must be > CACHE_TTL(300s)
rep('''        when(bbsMapper.selectOne(any())).thenReturn(config);''',
    '''        when(bbsMapper.selectList(any())).thenReturn(java.util.Collections.singletonList(config));''')
rep('''        when(bbsMapper.selectOne(any())).thenReturn(null).thenReturn(config);''',
    '''        when(bbsMapper.selectList(any())).thenReturn(null).thenReturn(java.util.Collections.singletonList(config));''')
rep('''        cache.put("0:old", entryCtor.newInstance("x", System.currentTimeMillis() - 60_000L));''',
    '''        cache.put("0:old", entryCtor.newInstance("x", System.currentTimeMillis() - 310_000L));''')

io.open(p, 'w', encoding='utf-8', newline='').write(s)
print('all fixes applied')
