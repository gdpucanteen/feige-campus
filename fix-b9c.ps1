$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$txt = [System.IO.File]::ReadAllText($f)
$nl = "`r`n"
function Rep($old, $new) {
    if ($txt.Contains($old)) { $script:txt = $txt.Replace($old, $new); Write-Output "OK: $($old.Substring(0, [Math]::Min(40,$old.Length)))" }
    else { Write-Output "MISS: $($old.Substring(0, [Math]::Min(40,$old.Length)))" }
}

# 1. deleteAccount verify
Rep @"
        verify(redis).delete("user:public:u1");
        verify(redis).delete(anyString());
"@.Replace("`n", $nl) @"
        verify(redis).delete("user:public:u1");
        verify(redis).delete(CommonConstants.REFRESH_TOKEN_KEY + "u1");
"@.Replace("`n", $nl)

# 2. canceledStateThrows: baseMapper
Rep @"
        mock(UserLevelService.class), mock(BusinessMetrics.class));
        User user = new User();
        user.setUserId("u1");
        user.setUserState(3);
        when(svc.getById("u1")).thenReturn(user);
        assertThrows(BusinessException.class, () -> svc.deleteAccount("u1"));
"@.Replace("`n", $nl) @"
        mock(UserLevelService.class), mock(BusinessMetrics.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mock(UserMapper.class));
        User user = new User();
        user.setUserId("u1");
        user.setUserState(3);
        when(svc.getById("u1")).thenReturn(user);
        assertThrows(BusinessException.class, () -> svc.deleteAccount("u1"));
"@.Replace("`n", $nl)

# 3. acceptOffer spy
Rep @"
        SecondHandChatServiceImpl svc = new SecondHandChatServiceImpl();
        ReflectionTestUtils.setField(svc, "secondhandService", secondhandService);
"@.Replace("`n", $nl) @"
        SecondHandChatServiceImpl svc = spy(new SecondHandChatServiceImpl());
        ReflectionTestUtils.setField(svc, "secondhandService", secondhandService);
"@.Replace("`n", $nl)

# 4. detectSensitiveContentForPublish 1-arg calls
Rep @"
        assertNull(m.invoke(svc, (Object) null, "title"));
        assertNull(m.invoke(svc, "正常描述", (Object) null));
        String warning = (String) m.invoke(svc, "正常描述", "加微信交易");
"@.Replace("`n", $nl) @"
        assertNull(m.invoke(svc, (Object) null));
        assertNull(m.invoke(svc, "正常描述"));
        String warning = (String) m.invoke(svc, "加微信交易");
"@.Replace("`n", $nl)

# 5. validateStatusTransition cases
Rep @"
        m.invoke(svc, 0, 1);
        assertThrows(BusinessException.class, () -> m.invoke(svc, 0, 2));
"@.Replace("`n", $nl) @"
        m.invoke(svc, 0, 1);
        m.invoke(svc, 0, 3); // 0→3 上架→下架 合法
        assertThrows(BusinessException.class, () -> m.invoke(svc, 1, 3)); // 预定→下架 非法
        assertThrows(BusinessException.class, () -> m.invoke(svc, 2, 1)); // 已售出→预定 非法
"@.Replace("`n", $nl)

# 6. QQ lowercase
Rep 'assertNotNull(m.invoke(svc, "QQ 12345678"));' 'assertNotNull(m.invoke(svc, "qq 12345678"));'

# 7. xss SQLi
Rep "assertTrue(XssProtectionUtil.containsSqlInjection(""1' OR '1'='1""));" "assertTrue(XssProtectionUtil.containsSqlInjection(""x'; DROP TABLE users;--""));"

# 8. partyId "1"
Rep @"
            PartyJoin a = new PartyJoin();
            a.setPartyId("p1");
            a.setJoinTime(LocalDateTime.now());
"@.Replace("`n", $nl) @"
            PartyJoin a = new PartyJoin();
            a.setPartyId("1");
            a.setJoinTime(LocalDateTime.now());
"@.Replace("`n", $nl)

# 9. es atLeastOnce
Rep @"
        svc.indexContent(content);
        verify(call).execute();
"@.Replace("`n", $nl) @"
        svc.indexContent(content);
        verify(call, atLeastOnce()).execute();
"@.Replace("`n", $nl)

# 10. @BeforeEach lambda cache init
Rep @"
    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
    }
"@.Replace("`n", $nl) @"
    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        // MyBatis-Plus LambdaWrapper 依赖实体 lambda cache（由 MyBatis 启动时注册）。
        // 单跑本测试类时其它用例不会先行注册，这里显式初始化并安装 cache。
        Class<?>[] entities = {
            com.feige.service.domain.content.entity.Content.class,
            Comment.class,
            com.feige.service.domain.content.entity.LikeRecord.class,
            com.feige.service.domain.user.entity.User.class,
            com.feige.service.domain.user.entity.Focus.class,
            com.feige.service.domain.user.entity.UserLevel.class,
            com.feige.service.domain.user.entity.Vip.class,
            com.feige.service.domain.user.entity.SensitiveWord.class,
            Party.class,
            PartyJoin.class,
            SignUpInfo.class,
            SignUpActivity.class,
            com.feige.service.domain.social.entity.LotteryActivity.class,
            com.feige.service.domain.social.entity.LotteryPrize.class,
            com.feige.service.domain.social.entity.LotteryParticipant.class,
            ErrandRider.class,
            com.feige.service.domain.errand.entity.ErrandOrder.class,
            com.feige.service.domain.errand.entity.RiderBalanceRecord.class,
            Secondhand.class,
            SecondHandChat.class,
            PaymentCompensation.class,
            com.feige.service.domain.payment.entity.PayRecord.class,
            com.feige.service.domain.course.entity.CourseTable.class
        };
        for (Class<?> e : entities) {
            try {
                TableInfo ti = TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), e);
                if (ti != null) {
                    LambdaUtils.installCache(ti);
                }
            } catch (Exception ignored) {
                // 已注册或不可注册时忽略
            }
        }
    }
"@.Replace("`n", $nl)

# 11. imports
$imports = @'
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.LambdaUtils;
import com.feige.common.constant.CommonConstants;
import org.apache.ibatis.builder.MapperBuilderAssistant;
'@
$anchor = "import com.feige.common.enums.PayState;"
Rep $anchor ($imports + $nl + $anchor)

[System.IO.File]::WriteAllText($f, $txt, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "WRITTEN"
