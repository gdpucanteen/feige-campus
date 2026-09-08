package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.feige.common.constant.CommonConstants;
import java.lang.reflect.InvocationTargetException;
import org.mockito.ArgumentCaptor;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.LambdaUtils;
import com.feige.common.constant.CommonConstants;
import java.lang.reflect.InvocationTargetException;
import org.mockito.ArgumentCaptor;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.feige.common.enums.PayState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.service.ai.AIModerationClient;
import com.feige.service.ai.ContentRecommendationService;
import com.feige.service.ai.SmartCustomerService;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.ai.service.impl.CozeServiceImpl;
import com.feige.service.domain.ai.service.impl.EsSearchServiceImpl;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.SensitiveWord;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.mapper.SensitiveWordMapper;
import com.feige.service.domain.content.service.BbsConfigService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.content.service.impl.CommentServiceImpl;
import com.feige.service.domain.content.service.impl.ContentServiceImpl;
import com.feige.service.domain.content.service.impl.SearchServiceImpl;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseImportServiceImpl;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.entity.ErrandRider;
import com.feige.service.domain.errand.service.RiderBalanceRecordService;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.errand.service.ErrandRiderService;

import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.payment.entity.PaymentCompensation;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.mapper.PaymentCompensationMapper;
import com.feige.service.domain.payment.service.PayConfigService;
import com.feige.service.domain.payment.service.PayRecordService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.impl.PaymentCompensationServiceImpl;
import com.feige.service.domain.payment.service.impl.WalletServiceImpl;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyJoin;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.entity.SignUpInfo;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.mapper.SignUpActivityMapper;
import com.feige.service.domain.social.mapper.SignUpInfoMapper;
import com.feige.service.domain.social.mapper.SubscriptionLogMapper;
import com.feige.service.domain.operation.service.PopupNoRemindService;
import com.feige.service.domain.social.service.impl.PartyServiceImpl;
import com.feige.service.domain.social.service.impl.SignUpServiceImpl;
import com.feige.service.domain.social.service.impl.WeChatSubscribeServiceImpl;
import com.feige.service.domain.social.service.impl.WeChatWorkServiceImpl;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.social.mapper.LotteryActivityMapper;
import com.feige.service.domain.social.mapper.LotteryParticipantMapper;
import com.feige.service.domain.social.mapper.LotteryPrizeMapper;
import com.feige.service.domain.trade.mapper.SecondHandChatMapper;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.social.service.impl.LotteryServiceImpl;
import com.feige.service.domain.trade.service.impl.SecondHandChatServiceImpl;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.Focus;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.entity.UserLevel;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.user.mapper.BadgeMapper;
import com.feige.service.domain.user.mapper.FocusMapper;

import com.feige.service.domain.user.mapper.UserBadgeMapper;
import com.feige.service.domain.user.mapper.UserLevelMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.mapper.VipMapper;
import com.feige.service.domain.user.service.MinorProtectionService;
import com.feige.service.domain.user.service.SmsService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.impl.FocusServiceImpl;
import com.feige.service.domain.user.service.impl.UserLevelServiceImpl;
import com.feige.service.domain.user.service.impl.UserServiceImpl;
import com.feige.service.domain.user.service.impl.VipServiceImpl;
import com.feige.service.domain.content.util.SpamDetectionUtil;
import com.feige.service.domain.user.util.UserLevelUtil;
import com.feige.service.domain.content.util.XssProtectionUtil;
import com.feige.service.mq.MessageProducer;
import com.feige.service.saga.ErrandOrderSaga;
import com.feige.service.saga.SagaOrchestrator;
import com.feige.service.saga.SagaResult;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.impl.SensitiveWordServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/**
 * Batch9: 针对 service 模块剩余未覆盖行(99.4858% → 100% 目标)的真实行为补测。
 * 覆盖: 删号会话清理、评论提及通知异常、二手敏感检测、家长监护、报名/组局、
 * ES 索引、学校加密、FAQ 降级、钱包余额调整、搜索降级、补偿重试、指标埋点、
 * 协同过滤、企微/公众号、粉丝数缓存、脏标记同步、敏感词导入、商户号动态配置、
 * 抽奖、课程 Excel 导入、Coze 流式兜底、Saga 建单等。
 */
// BUG-2修复: activateVip 新增 LambdaUpdateWrapper<Vip> 过期 CAS，需要 MyBatis-Plus 实体 lambda 缓存
class ServiceGapBatch9Test extends MybatisPlusTestBase {

    private StringRedisTemplate redis;

    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        Class<?>[] entities = {
            com.feige.service.domain.content.entity.Content.class,
            Comment.class,
            com.feige.service.domain.content.entity.LikeRecord.class,
            com.feige.service.domain.user.entity.User.class,
            com.feige.service.domain.user.entity.Focus.class,
            com.feige.service.domain.user.entity.UserLevel.class,
            com.feige.service.domain.user.entity.Vip.class,
            com.feige.service.domain.content.entity.SensitiveWord.class,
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
                // already registered or not registrable: ignore
            }
        }
    }

    // ============ 1. UserServiceImpl.deleteAccount ============
    @Test
    void user_deleteAccount_anonymizesAndClearsCaches() {
        UserMapper userMapper = mock(UserMapper.class);
        JwtUtils jwtUtils = mock(JwtUtils.class);
        RsaUtils rsaUtils = mock(RsaUtils.class);
        SchoolMapper schoolMapper = mock(SchoolMapper.class);
        SmsService smsService = mock(SmsService.class);
        UserLevelService userLevelService = mock(UserLevelService.class);
        BusinessMetrics metrics = mock(BusinessMetrics.class);
        UserServiceImpl svc = new UserServiceImpl(jwtUtils, rsaUtils, redis, new ObjectMapper(), schoolMapper, smsService, userLevelService, metrics);
        ReflectionTestUtils.setField(svc, "baseMapper", userMapper);

        User user = new User();
        user.setUserId("u1");
        user.setUserState(1);
        user.setOpenId("openid-1");
        user.setNickName("原始昵称");
        user.setPhone("13800000000");
        when(svc.getById("u1")).thenReturn(user);
        // BUG-1修复: 匿名化改用 LambdaUpdateWrapper 显式置空（updateById 跳过 null 字段），
        // 实体不再被改写，PII 清理以 wrapper 形式下发
        when(userMapper.update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1);
        when(redis.delete(anyString())).thenReturn(true);

        svc.deleteAccount("u1");

        // 断言匿名化 UPDATE 以 wrapper 形式下发，且不再走 updateById 全量覆盖
        verify(userMapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        org.mockito.Mockito.verify(userMapper, org.mockito.Mockito.never())
                .updateById(org.mockito.ArgumentMatchers.any(User.class));
        verify(redis).delete("user:public:u1");
        verify(redis).delete(CommonConstants.REFRESH_TOKEN_KEY + "u1");
        // BUG-7修复: openId 在置空前读出，session 缓存按原 openId 清理
        verify(redis).delete("wechat:session:openid-1");
    }

    @Test
    void user_deleteAccount_canceledStateThrows() {
        UserServiceImpl svc = new UserServiceImpl(mock(JwtUtils.class), mock(RsaUtils.class), redis,
                new ObjectMapper(), mock(SchoolMapper.class), mock(SmsService.class),
                mock(UserLevelService.class), mock(BusinessMetrics.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mock(UserMapper.class));
        User user = new User();
        user.setUserId("u1");
        user.setUserState(3);
        when(svc.getById("u1")).thenReturn(user);
        assertThrows(BusinessException.class, () -> svc.deleteAccount("u1"));
    }

    // ============ 2. CommentServiceImpl.publishComment — 提及通知异常被吞 ============
    @Test
    void comment_publishComment_mentionNotifyErrorCaught() {
        ContentService contentService = mock(ContentService.class);
        MessageProducer messageProducer = mock(MessageProducer.class);
        ContentSecurityService contentSecurityService = mock(ContentSecurityService.class);
        UserLevelService userLevelService = mock(UserLevelService.class);
        ScoreRecordService scoreRecordService = mock(ScoreRecordService.class);
        UserService userService = mock(UserService.class);
        BusinessMetrics metrics = mock(BusinessMetrics.class);
        CommentServiceImpl svc = new CommentServiceImpl(redis, contentService, messageProducer,
                contentSecurityService, userLevelService, scoreRecordService, userService, metrics);
        CommentMapper baseMapper = mock(CommentMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);

        Comment comment = new Comment();
        comment.setContentId("c1");
        comment.setUserId("u1");
        comment.setCommentText("@小明 你好呀");
        comment.setIsMain(1);
        Content post = new Content();
        post.setContentId("c1");
        post.setUserId("u2");
        post.setContentState(com.feige.common.enums.ContentState.NORMAL.getCode());
        when(contentService.getById("c1")).thenReturn(post);
        when(contentService.update(any())).thenReturn(true);
        when(contentSecurityService.checkText(anyString(), anyString())).thenReturn(true);
        when(baseMapper.insert(any(Comment.class))).thenReturn(1);
        when(contentService.getContentDetail("c1")).thenReturn(post);
        doNothing().when(messageProducer).sendNotification(any());
        doNothing().when(userLevelService).addGrowth(anyString(), anyInt(), anyString(), anyInt());
        doNothing().when(scoreRecordService).addScore(anyString(), anyInt(), anyString(), anyInt());
        // @提及查询用户抛异常 → 被 publishComment 的 try/catch 吞掉
        when(userService.getOne(any(LambdaQueryWrapper.class))).thenThrow(new RuntimeException("db down"));

        Comment result = svc.publishComment(comment);
        assertNotNull(result);
        verify(userService).getOne(any(LambdaQueryWrapper.class));
    }

    // ============ 3. SecondHandChatServiceImpl ============
    @Test
    void secondHandChat_acceptOffer_notifyErrorCaught() {
        SecondhandService secondhandService = mock(SecondhandService.class);
        MessageProducer messageProducer = mock(MessageProducer.class);
        SecondHandChatServiceImpl svc = spy(new SecondHandChatServiceImpl());
        ReflectionTestUtils.setField(svc, "secondhandService", secondhandService);
        ReflectionTestUtils.setField(svc, "messageProducer", messageProducer);
        SecondHandChatMapper baseMapper = mock(SecondHandChatMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);

        SecondHandChat offer = new SecondHandChat();
        offer.setId("msg1");
        offer.setSenderId("buyer1");
        offer.setReceiverId("seller1");
        offer.setMessageContent("请问可以便宜点吗");
        when(svc.getById("msg1")).thenReturn(offer);
        Secondhand item = new Secondhand();
        item.setId("item1");
        item.setPublisherId("seller1");
        when(secondhandService.getById("item1")).thenReturn(item);
        SecondhandMapper sm = mock(SecondhandMapper.class);
        when(secondhandService.getBaseMapper()).thenReturn(sm);
        when(sm.update(any(), any())).thenReturn(1);
        when(baseMapper.insert(any(SecondHandChat.class))).thenReturn(1);
        when(baseMapper.selectById(anyString())).thenReturn(null);
        doThrow(new RuntimeException("mq down")).when(messageProducer).sendNotification(any());

        svc.acceptOfferAndUpdatePrice("msg1", "seller1", new BigDecimal("10.00"), "item1");
        verify(messageProducer).sendNotification(any());
    }

    @Test
    void secondHandChat_detectSensitiveContent_cases() throws Exception {
        SecondHandChatServiceImpl svc = new SecondHandChatServiceImpl();
        Method m = SecondHandChatServiceImpl.class.getDeclaredMethod("detectSensitiveContent", String.class);
        m.setAccessible(true);
        assertNull(m.invoke(svc, (Object) null));
        assertNull(m.invoke(svc, "你好，这台电脑多少钱"));
        assertNotNull(m.invoke(svc, "加微信详聊"));
        assertNotNull(m.invoke(svc, "电话 13800138000"));
        assertNotNull(m.invoke(svc, "qq 12345678"));
    }

    // ============ 4. SecondhandServiceImpl ============
    @Test
    void secondhand_detectProhibitedItems_nullAndProhibited() throws Exception {
        SecondhandServiceImpl svc = new SecondhandServiceImpl(mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.payment.service.WalletService.class),
                mock(com.feige.service.domain.payment.service.PaymentCompensationService.class),
                mock(PaymentService.class),
                mock(com.feige.service.domain.social.service.WeChatSubscribeService.class),
                mock(com.feige.service.domain.content.service.BlockRecordService.class),
                mock(com.feige.service.domain.content.service.InformService.class),
                mock(BusinessMetrics.class));
        Method m = SecondhandServiceImpl.class.getDeclaredMethod("detectProhibitedItems", String.class, String.class);
        m.setAccessible(true);
        assertNull(m.invoke(svc, "九成新笔记本", (Object) null));
        String banned = (String) m.invoke(svc, "卖个锂电池组", "48V 电池");
        assertNotNull(banned);
    }

    @Test
    void secondhand_detectSensitiveContentForPublish_nullAndWarning() throws Exception {
        SecondhandServiceImpl svc = new SecondhandServiceImpl(mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.payment.service.WalletService.class),
                mock(com.feige.service.domain.payment.service.PaymentCompensationService.class),
                mock(PaymentService.class),
                mock(com.feige.service.domain.social.service.WeChatSubscribeService.class),
                mock(com.feige.service.domain.content.service.BlockRecordService.class),
                mock(com.feige.service.domain.content.service.InformService.class),
                mock(BusinessMetrics.class));
        Method m = SecondhandServiceImpl.class.getDeclaredMethod("detectSensitiveContentForPublish", String.class);
        m.setAccessible(true);
        assertNull(m.invoke(svc, (Object) null));
        assertNull(m.invoke(svc, "正常描述"));
        String warning = (String) m.invoke(svc, "加微信交易");
        assertNotNull(warning);
    }

    @Test
    void secondhand_pageUserSecondhand_statusFiltered() {
        SecondhandServiceImpl svc = new SecondhandServiceImpl(mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.payment.service.WalletService.class),
                mock(com.feige.service.domain.payment.service.PaymentCompensationService.class),
                mock(PaymentService.class),
                mock(com.feige.service.domain.social.service.WeChatSubscribeService.class),
                mock(com.feige.service.domain.content.service.BlockRecordService.class),
                mock(com.feige.service.domain.content.service.InformService.class),
                mock(BusinessMetrics.class));
        SecondhandMapper baseMapper = mock(SecondhandMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);
        Secondhand s = new Secondhand();
        s.setId("s1");
        when(baseMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenAnswer(inv -> {
            Page<Secondhand> p = inv.getArgument(0);
            p.setRecords(List.of(s));
            p.setTotal(1);
            return p;
        });
        Page<Secondhand> page = svc.pageUserSecondhand(1, 10, "u1", 2);
        assertEquals(1, page.getTotal());
    }

    @Test
    void secondhand_validateStatusTransition_moreCases() throws Exception {
        SecondhandServiceImpl svc = new SecondhandServiceImpl(mock(StringRedisTemplate.class),
                mock(WalletService.class), mock(PaymentCompensationService.class),
                mock(PaymentService.class),
                mock(com.feige.service.domain.social.service.WeChatSubscribeService.class),
                mock(com.feige.service.domain.content.service.BlockRecordService.class),
                mock(com.feige.service.domain.content.service.InformService.class),
                mock(BusinessMetrics.class));
        Method m = SecondhandServiceImpl.class.getDeclaredMethod("validateStatusTransition", int.class, int.class);
        m.setAccessible(true);
        m.invoke(svc, 0, 1);
        m.invoke(svc, 0, 3); // 0->3 legal
        m.invoke(svc, 1, 2); // 1->2 legal
        m.invoke(svc, 3, 0); // 3->0 legal
        InvocationTargetException ite = assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 1, 3)); // 1->3 invalid
        assertTrue(ite.getCause() instanceof BusinessException);
        ite = assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 2, 1)); // 2->1 invalid
        assertTrue(ite.getCause() instanceof BusinessException);
        ite = assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 3, 1)); // 3->1 invalid
        assertTrue(ite.getCause() instanceof BusinessException);
        assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 4, 1)); // invalid status code
    }

    // ============ 5. VipServiceImpl ============
    @Test
    void vip_activateVip_yearCardHappyPath() {
        PayRecordService payRecordService = mock(PayRecordService.class);
        PayConfigService payConfigService = mock(PayConfigService.class);
        PaymentService paymentService = mock(PaymentService.class);
        VipServiceImpl svc = new VipServiceImpl(payRecordService, payConfigService, paymentService);
        VipMapper baseMapper = mock(VipMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);

        PayRecord payRecord = new PayRecord();
        payRecord.setOrderNum("ord1");
        payRecord.setUserId("u1");
        payRecord.setPayState(PayState.PAID.getCode());
        payRecord.setAmount(new BigDecimal("100"));
        when(payRecordService.getByOrderNum("ord1", "u1")).thenReturn(payRecord);
        when(payConfigService.getVipPrices()).thenReturn(new BigDecimal[]{BigDecimal.ZERO, new BigDecimal("30"), new BigDecimal("80"), new BigDecimal("100")});
        when(payRecordService.claimIfUnused(eq("ord1"), eq("u1"), anyString())).thenReturn(true);
        when(baseMapper.insertIfNoActiveVip(any(Vip.class))).thenReturn(1);
        doNothing().when(payRecordService).saveRelatedId(any(PayRecord.class));

        Vip vip = svc.activateVip("u1", 3, "ord1");
        assertEquals(3, vip.getVipType());
        assertNotNull(vip.getExpireTime());
        verify(baseMapper).insertIfNoActiveVip(any(Vip.class));
    }

    @Test
    void vip_getVipTypeName_yearCard() throws Exception {
        VipServiceImpl svc = new VipServiceImpl(mock(PayRecordService.class), mock(PayConfigService.class), mock(PaymentService.class));
        Method m = VipServiceImpl.class.getDeclaredMethod("getVipTypeName", int.class);
        m.setAccessible(true);
        assertEquals("年卡", m.invoke(svc, 3));
    }

    // ============ 6. UserLevelServiceImpl — 满级信息 ============
    @Test
    void userLevel_getUserLevelInfo_maxLevel() {
        UserLevelMapper mapper = mock(UserLevelMapper.class);
        BadgeMapper badgeMapper = mock(BadgeMapper.class);
        UserBadgeMapper userBadgeMapper = mock(UserBadgeMapper.class);
        UserLevelServiceImpl svc = new UserLevelServiceImpl(badgeMapper, userBadgeMapper, redis, new ObjectMapper());
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        UserLevel level = new UserLevel();
        level.setLevel(10);
        level.setGrowthValue(100000);
        when(mapper.selectById("u1")).thenReturn(level);
        ValueOperations<String, String> vo = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vo);
        when(vo.get(anyString())).thenReturn(null);

        Map<String, Object> info = svc.getUserLevelInfo("u1");
        assertEquals(10, info.get("level"));
        assertNull(info.get("nextLevel"));
    }

    // ============ 7. AIModerationClient — 成功映射分支 ============
    @Test
    void aiModeration_moderate_successMap() {
        AIModerationClient client = new AIModerationClient();
        ReflectionTestUtils.setField(client, "enabled", true);
        ReflectionTestUtils.setField(client, "apiUrl", "http://localhost:9999/moderate");
        ReflectionTestUtils.setField(client, "apiKey", "k");
        RestTemplate rt = mock(RestTemplate.class);
        ReflectionTestUtils.setField(client, "restTemplate", rt);
        Map<String, Object> body = new HashMap<>();
        body.put("decision", "REJECTED");
        body.put("reason", "违规内容");
        body.put("confidence", 0.98);
        body.put("categories", List.of("gambling"));
        when(rt.exchange(anyString(), any(), any(), any(org.springframework.core.ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(body, HttpStatus.OK));

        com.feige.service.ai.ModerationResult result = client.moderate("test content", "comment");
        assertEquals(com.feige.service.ai.ModerationResult.Decision.REJECTED, result.getDecision());
        assertTrue(result.getReason().contains("违规"));
    }

    // ============ 8. UserLevelUtil — 中间等级进度 ============
    @Test
    void userLevelUtil_getLevelInfo_midLevel() {
        UserLevelUtil.LevelInfo info = UserLevelUtil.getLevelInfo(500);
        assertEquals(3, info.getLevel());
        assertTrue(info.getProgressPercent() >= 0 && info.getProgressPercent() <= 100);
    }

    // ============ 9. SpamDetectionUtil — 数字字符计数 ============
    @Test
    void spamDetectionUtil_digitCharacterBranch() {
        // 长度>20 且含数字 → 触发 Character.isDigit 分支；无关键词/链接/重复 → 判定安全
        SpamDetectionUtil.SpamResult result = SpamDetectionUtil.detect("这是一段正常描述内容包含数字12345和一些中文文字");
        assertFalse(result.isSpam());
    }

    // ============ 10. XssProtectionUtil — 空值早退 ============
    @Test
    void xssProtectionUtil_nullAndEmptyBranches() {
        assertNull(XssProtectionUtil.escapeHtml(null));
        assertEquals("", XssProtectionUtil.escapeHtml(""));
        assertNull(XssProtectionUtil.sanitizeHtml(null));
        assertEquals("", XssProtectionUtil.sanitizeHtml(""));
        assertFalse(XssProtectionUtil.containsSqlInjection(null));
        assertFalse(XssProtectionUtil.containsXss(null));
        assertNull(XssProtectionUtil.cleanInput(null));
        assertNull(XssProtectionUtil.truncate(null, 5));
        assertNull(XssProtectionUtil.removeInvisibleChars(null));
        assertNull(XssProtectionUtil.processInput(null, 5));
    }

    @Test
    void xssProtectionUtil_realAttackBehaviors() {
        assertTrue(XssProtectionUtil.containsSqlInjection("x'; DROP TABLE users;--"));
        assertTrue(XssProtectionUtil.containsXss("<script>alert(1)</script>"));
        assertFalse(XssProtectionUtil.sanitizeHtml("<script>alert(1)</script>").contains("<script>"));
        assertEquals("&lt;a&gt;", XssProtectionUtil.escapeHtml("<a>"));
        assertEquals("ab", XssProtectionUtil.removeInvisibleChars("a\u200Bb"));
        assertEquals("123", XssProtectionUtil.processInput("12345", 3));
    }

    // ============ 11. MinorProtectionService ============
    @Test
    void minorProtection_validatePayment_incrementNull() {
        BbsConfigService bbsConfigService = mock(BbsConfigService.class);
        when(bbsConfigService.getConfigValue(anyString(), any())).thenReturn(null);
        when(bbsConfigService.getConfigValue("minor_mode_enabled", null)).thenReturn("1");
        when(bbsConfigService.getConfigValue("minor_user:u1", null)).thenReturn("1");
        MinorProtectionService svc = new MinorProtectionService(bbsConfigService, redis);
        ValueOperations<String, String> vo = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vo);
        when(vo.increment(anyString(), anyLong())).thenReturn(null); // 返回 null → 按 0 处理

        svc.validatePayment("u1", 100);
        verify(vo).increment(anyString(), anyLong());
    }

    @Test
    void minorProtection_validateTimeRestriction_withinDayCurfew() {
        BbsConfigService bbsConfigService = mock(BbsConfigService.class);
        when(bbsConfigService.getConfigValue("minor_mode_enabled", null)).thenReturn("1");
        when(bbsConfigService.getConfigValue("minor_user:u1", null)).thenReturn("1");
        when(bbsConfigService.getConfigValue("minor_curfew_start", null)).thenReturn("08:00");
        when(bbsConfigService.getConfigValue("minor_curfew_end", null)).thenReturn("22:00");
        MinorProtectionService svc = new MinorProtectionService(bbsConfigService, redis);
        // validateTimeRestriction 使用 LocalTime.now() 真实时钟（不便静态mock：LocalTime 静态间相互调用）。
        // 以当前时钟动态构造禁用窗口，确定性覆盖 start<end 分支两侧：窗口含当前时刻 → 拒绝；窗口在当前时刻之后 → 放行
        java.time.LocalTime now = java.time.LocalTime.now();
        when(bbsConfigService.getConfigValue("minor_curfew_start", null))
                .thenReturn(now.minusMinutes(1).toString());
        when(bbsConfigService.getConfigValue("minor_curfew_end", null))
                .thenReturn(now.plusMinutes(1).toString());
        com.feige.common.exception.BusinessException ex =
                org.junit.jupiter.api.Assertions.assertThrows(
                        com.feige.common.exception.BusinessException.class,
                        () -> svc.validateTimeRestriction("u1"));
        org.junit.jupiter.api.Assertions.assertTrue(ex.getMessage().contains("禁用时段"));

        // start<end 且窗口不含当前时刻 → 放行
        when(bbsConfigService.getConfigValue("minor_curfew_start", null))
                .thenReturn(now.plusMinutes(2).toString());
        when(bbsConfigService.getConfigValue("minor_curfew_end", null))
                .thenReturn(now.plusMinutes(3).toString());
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> svc.validateTimeRestriction("u1"));
    }

    @Test
    void minorProtection_getStringConfig_nullValue() throws Exception {
        BbsConfigService bbsConfigService = mock(BbsConfigService.class);
        MinorProtectionService svc = new MinorProtectionService(bbsConfigService, redis);
        Method m = MinorProtectionService.class.getDeclaredMethod("getStringConfig", String.class, String.class);
        m.setAccessible(true);
        when(bbsConfigService.getConfigValue("minor_test_key", null)).thenReturn(null);
        assertEquals("fallback", m.invoke(svc, "minor_test_key", "fallback"));
    }

    // ============ 12. SignUpServiceImpl.getMyActivities ============
    @Test
    void signUp_getMyActivities_orderedByJoinTime() {
        SignUpInfoMapper signUpInfoMapper = mock(SignUpInfoMapper.class);
        SignUpServiceImpl svc = new SignUpServiceImpl(signUpInfoMapper,
                mock(com.feige.service.domain.payment.service.PayRecordService.class));
        SignUpActivityMapper baseMapper = mock(SignUpActivityMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);

        when(signUpInfoMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenAnswer(inv -> {
            Page<SignUpInfo> p = inv.getArgument(0);
            SignUpInfo a = new SignUpInfo();
            a.setActivityId("act1");
            a.setCreateTime(LocalDateTime.now());
            p.setRecords(List.of(a));
            p.setTotal(1);
            return p;
        });
        SignUpActivity act = new SignUpActivity();
        act.setId("act1");
        act.setTitle("夜跑");
        when(baseMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(act));

        Page<SignUpActivity> page = svc.getMyActivities("u1", 1, 10);
        assertEquals(1, page.getRecords().size());
        assertEquals("夜跑", page.getRecords().get(0).getTitle());
    }

    // ============ 13. PartyServiceImpl ============
    @Test
    void party_joinParty_nullCounts() {
        PartyKindMapper kindMapper = mock(PartyKindMapper.class);
        PartyJoinMapper joinMapper = mock(PartyJoinMapper.class);
        UserService userService = mock(UserService.class);
        PartyServiceImpl svc = new PartyServiceImpl(redis, kindMapper, joinMapper, userService);
        PartyMapper baseMapper = mock(PartyMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);

        Party party = new Party();
        party.setId(1);
        party.setStatus(1);
        party.setNum(null);     // 空 → 0
        party.setNumJoin(null); // 空 → 0
        party.setSexId(0);
        when(svc.getById("p1")).thenReturn(party);
        when(joinMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        when(joinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        when(baseMapper.update(any(), any())).thenReturn(1);

        // 事务外直接调用 → registerSynchronization 抛 IllegalStateException，之前行已覆盖
        assertThrows(java.lang.IllegalStateException.class, () -> svc.joinParty("p1", "u1"));
    }

    @Test
    void party_myJoins_orderedParties() {
        PartyKindMapper kindMapper = mock(PartyKindMapper.class);
        PartyJoinMapper joinMapper = mock(PartyJoinMapper.class);
        UserService userService = mock(UserService.class);
        PartyServiceImpl svc = new PartyServiceImpl(redis, kindMapper, joinMapper, userService);
        PartyMapper baseMapper = mock(PartyMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);

        when(joinMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenAnswer(inv -> {
            Page<PartyJoin> p = inv.getArgument(0);
            PartyJoin a = new PartyJoin();
            a.setPartyId("1");
            a.setJoinTime(LocalDateTime.now());
            p.setRecords(List.of(a));
            p.setTotal(1);
            return p;
        });
        Party party = new Party();
        party.setId(1);
        party.setTitle("周末桌游");
        when(baseMapper.selectByIds(any())).thenReturn(List.of(party));

        Page<Party> page = svc.myJoins("u1", 1, 10);
        assertEquals(1, page.getRecords().size());
        assertEquals("周末桌游", page.getRecords().get(0).getTitle());
    }

    // ============ 14. EsSearchServiceImpl — createTime 空值 ============
    @Test
    void es_batchIndex_createTimeNull() throws Exception {
        OkHttpClient httpClient = mock(OkHttpClient.class);
        EsSearchServiceImpl svc = new EsSearchServiceImpl(new ObjectMapper(), httpClient);
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "scheme", "http");
        ReflectionTestUtils.setField(svc, "host", "localhost");
        ReflectionTestUtils.setField(svc, "port", 9200);
        okhttp3.Call call = mock(okhttp3.Call.class);
        okhttp3.Response response = mock(okhttp3.Response.class);
        when(httpClient.newCall(any())).thenReturn(call);
        when(call.execute()).thenReturn(response);
        when(response.isSuccessful()).thenReturn(true);
        when(response.body()).thenReturn(okhttp3.ResponseBody.create("{}", okhttp3.MediaType.get("application/json")));

        Content content = new Content();
        content.setContentId("c-null-time");
        content.setTitle("标题");
        content.setContentText("正文");
        content.setUserId("u1");
        content.setSchoolId(1);
        content.setPlateId("pl1");
        content.setCreateTime(null); // createTime 空 → ""
        svc.indexContent(content);
        verify(call, atLeastOnce()).execute();
    }

    // ============ 15. SchoolEncryptConfig — 旧 ECB 数据兜底 ============
    @Test
    void schoolEncrypt_decrypt_legacyEcbFallback() throws Exception {
        SchoolEncryptConfig svc = new SchoolEncryptConfig();
        Method init = SchoolEncryptConfig.class.getDeclaredMethod("init");
        init.setAccessible(true);
        ReflectionTestUtils.setField(svc, "aesKey", "0123456789abcdef");
        init.invoke(svc);

        // 短数据（<16字节）→ 走 ECB 兜底失败 → 返回原文
        String shortCipher = "ENC:" + java.util.Base64.getEncoder().encodeToString(new byte[]{1, 2, 3});
        assertEquals(shortCipher, svc.decrypt(shortCipher));
        // 非 ENC: 前缀原样返回
        assertEquals("plain", svc.decrypt("plain"));
    }

    // ============ 16. SmartCustomerService ============
    @Test
    void smartCustomer_handleFAQ_redisFailure() throws Exception {
        RedisTemplate<String, Object> rt = mock(RedisTemplate.class);
        SmartCustomerService svc = new SmartCustomerService();
        ReflectionTestUtils.setField(svc, "errandOrderService", mock(ErrandOrderService.class));
        ReflectionTestUtils.setField(svc, "paymentService", mock(PaymentService.class));
        ReflectionTestUtils.setField(svc, "redisTemplate", rt);
        HashOperations<String, Object, Object> ho = mock(HashOperations.class);
        when(rt.opsForHash()).thenReturn(ho);
        when(ho.keys(anyString())).thenThrow(new RuntimeException("redis down"));

        Method m = SmartCustomerService.class.getDeclaredMethod("handleFAQ", String.class);
        m.setAccessible(true);
        Object result = m.invoke(svc, "注册问题");
        assertNotNull(result);
    }

    @Test
    void smartCustomer_mapPayStatus_allStates() throws Exception {
        SmartCustomerService svc = new SmartCustomerService();
        ReflectionTestUtils.setField(svc, "errandOrderService", mock(ErrandOrderService.class));
        ReflectionTestUtils.setField(svc, "paymentService", mock(PaymentService.class));
        ReflectionTestUtils.setField(svc, "redisTemplate", mock(RedisTemplate.class));
        Method m = SmartCustomerService.class.getDeclaredMethod("mapPayStatus", Integer.class);
        m.setAccessible(true);
        assertEquals("未知", m.invoke(svc, (Object) null));
        assertEquals("待支付", m.invoke(svc, 0));
        assertEquals("已支付", m.invoke(svc, 1));
        assertEquals("已退款", m.invoke(svc, 2));
        assertEquals("支付失败", m.invoke(svc, 3));
    }

    // ============ 17. WalletServiceImpl — 骑手余额为空 ============
    @Test
    void wallet_adjustBalance_nullBalance() {
        ErrandRiderService errandRiderService = mock(ErrandRiderService.class);
        RiderBalanceRecordService rbrService = mock(RiderBalanceRecordService.class);
        UserWalletService userWalletService = mock(UserWalletService.class);
        WeChatPayConfig weChatPayConfig = mock(WeChatPayConfig.class);
        PayRecordMapper payRecordMapper = mock(PayRecordMapper.class);
        UserService userService = mock(UserService.class);
        WalletServiceImpl svc = new WalletServiceImpl(errandRiderService, rbrService, userWalletService,
                weChatPayConfig, payRecordMapper, userService, redis);
        ErrandRider rider = new ErrandRider();
        rider.setId("r1");
        rider.setUserId("u1");
        rider.setBalance(null); // 空余额 → 按 0 处理
        when(errandRiderService.getRiderByUserId("u1")).thenReturn(rider);
        com.feige.service.domain.errand.mapper.ErrandRiderMapper rm = mock(com.feige.service.domain.errand.mapper.ErrandRiderMapper.class);
        when(errandRiderService.getBaseMapper()).thenReturn(rm);
        when(rm.update(any(), any())).thenReturn(1);
        doNothing().when(rbrService).save(any(com.feige.service.domain.errand.entity.RiderBalanceRecord.class));

        svc.adjustBalance("u1", new BigDecimal("5.00"), "test adjust", "op");
        ArgumentCaptor<com.feige.service.domain.errand.entity.RiderBalanceRecord> captor =
                ArgumentCaptor.forClass(com.feige.service.domain.errand.entity.RiderBalanceRecord.class);
        verify(rbrService).save(captor.capture());
        com.feige.service.domain.errand.entity.RiderBalanceRecord record = captor.getValue();
        assertEquals(new BigDecimal("5.00"), record.getBalanceAfter());
        assertEquals(new BigDecimal("5.00"), record.getAmount());
        assertEquals("u1", record.getUserId());
        assertEquals(4, record.getChangeType());
    }

    // ============ 18. SearchServiceImpl — ES 异常降级 MySQL ============
    @Test
    void search_searchContent_esThrowsFallsBack() {
        ContentService contentService = mock(ContentService.class);
        EsSearchService es = mock(EsSearchService.class);
        PlateService plateService = mock(PlateService.class);
        SearchServiceImpl svc = new SearchServiceImpl(contentService, es, redis, plateService,
                org.mockito.Mockito.mock(com.feige.service.domain.user.service.UserService.class));
        when(es.isAvailable()).thenReturn(true);
        when(es.search(anyString(), anyInt(), anyInt(), anyInt(), any())).thenThrow(new RuntimeException("es down"));
        when(contentService.page(any(Page.class), any(LambdaQueryWrapper.class)))
                .thenReturn(new Page<Content>(1, 10));
        ZSetOperations<String, String> zo = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zo);
        when(zo.incrementScore(anyString(), anyString(), anyDouble())).thenReturn(1.0);

        Map<String, Object> result = svc.searchContent("手机", 1, 1, 10, 30, "u1");
        assertEquals("mysql", result.get("source"));
    }

    // ============ 19. PaymentCompensationServiceImpl — 重试次数为空 ============
    @Test
    void paymentCompensation_incrementRetryCount_nullRetryCount() {
        PaymentCompensationServiceImpl svc = new PaymentCompensationServiceImpl();
        PaymentCompensationMapper baseMapper = mock(PaymentCompensationMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);
        PaymentCompensation comp = new PaymentCompensation();
        comp.setId(1L);
        comp.setRetryCount(null);
        when(svc.getById(1L)).thenReturn(comp);

        svc.incrementRetryCount(1L);
        verify(baseMapper).update(any(), any());
    }

    // ============ 20. BusinessMetrics — 内容类型为空 ============
    @Test
    void businessMetrics_stopPublishTimer_nullContentType() {
        MeterRegistry meterRegistry = new SimpleMeterRegistry();
        BusinessMetrics metrics = new BusinessMetrics(meterRegistry);
        metrics.init(); // @PostConstruct, plain new() will not invoke it
        Timer.Sample sample = Timer.start(meterRegistry);
        metrics.stopPublishTimer(sample, null);
        assertNotNull(meterRegistry.find("feige_content_publish_duration").tags("type", "unknown").timer());
    }

    // ============ 21. ContentRecommendationService — 协同过滤 Redis 异常 ============
    @Test
    void contentRecommendation_collabRecall_redisFailure() throws Exception {
        RedisTemplate<String, Object> rt = mock(RedisTemplate.class);
        ContentRecommendationService svc = new ContentRecommendationService();
        ReflectionTestUtils.setField(svc, "redisTemplate", rt);
        ListOperations<String, Object> lo = mock(ListOperations.class);
        when(rt.opsForList()).thenReturn(lo);
        when(lo.range(anyString(), anyLong(), anyLong())).thenThrow(new RuntimeException("redis down"));
        Method m = ContentRecommendationService.class.getDeclaredMethod("recallByCollaborativeFiltering", Long.class, int.class);
        m.setAccessible(true);
        assertEquals(Collections.emptyList(), m.invoke(svc, 1L, 10));
    }

    // ============ 22. WeChatWorkServiceImpl — expires_in 非数字 ============
    @Test
    void weChatWork_getAccessToken_expiresInNonNumber() {
        BbsConfigService bbsConfigService = mock(BbsConfigService.class);
        PopupNoRemindService popupNoRemindService = mock(PopupNoRemindService.class);
        WeChatWorkServiceImpl svc = new WeChatWorkServiceImpl(bbsConfigService, popupNoRemindService, redis);
        RestClient restClient = mock(RestClient.class);
        RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
        RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
        ReflectionTestUtils.setField(svc, "restClient", restClient);
        when(restClient.get()).thenReturn(uriSpec);
        when(uriSpec.uri(anyString(), any(), any())).thenReturn(uriSpec);
        when(uriSpec.retrieve()).thenReturn(responseSpec);
        Map<String, Object> body = new HashMap<>();
        body.put("errcode", 0);
        body.put("access_token", "token-abc");
        body.put("expires_in", "7200"); // 非 Number → 默认 7200
        when(responseSpec.body(any(org.springframework.core.ParameterizedTypeReference.class))).thenReturn(body);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));

        assertEquals("token-abc", svc.getAccessToken("corp1", "secret1"));
    }

    // ============ 23. WeChatSubscribeServiceImpl — 配额非数字 ============
    @Test
    void weChatSubscribe_getSubscriptionQuota_quotaNotNumber() {
        WeChatProperties props = new WeChatProperties();
        SubscriptionLogMapper logMapper = mock(SubscriptionLogMapper.class);
        RestTemplate restTemplate = mock(RestTemplate.class);
        WeChatSubscribeServiceImpl svc = spy(new WeChatSubscribeServiceImpl(props, redis, logMapper, restTemplate, new ObjectMapper()));
        ValueOperations<String, String> vo = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vo);
        when(vo.get("wechat:subscription_count:u1")).thenReturn("5");
        when(svc.getAccessToken()).thenReturn("at");
        Map<String, Object> body = new HashMap<>();
        body.put("errcode", 0);
        List<Map<String, Object>> categories = new ArrayList<>();
        Map<String, Object> c1 = new HashMap<>();
        c1.put("quota", "not-a-number");
        categories.add(c1);
        body.put("category_list", categories);
        when(restTemplate.exchange(anyString(), any(), any(), any(org.springframework.core.ParameterizedTypeReference.class)))
                .thenReturn(new ResponseEntity<>(body, HttpStatus.OK));

        assertEquals(5, svc.getSubscriptionQuota("u1", "tpl1"));
    }

    // ============ 24. FocusServiceImpl ============
    @Test
    void focus_getFollowerCount_redisHit() {
        UserMapper userMapper = mock(UserMapper.class);
        MessageProducer messageProducer = mock(MessageProducer.class);
        FocusServiceImpl svc = new FocusServiceImpl(userMapper, redis, messageProducer);
        ValueOperations<String, String> vo = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vo);
        when(vo.get("feige:fans:count:tid1")).thenReturn("10");
        assertEquals(10L, svc.getFollowerCount("tid1"));
    }

    @Test
    void focus_getFollowerCount_redisErrorFallbackToDb() {
        UserMapper userMapper = mock(UserMapper.class);
        MessageProducer messageProducer = mock(MessageProducer.class);
        FocusServiceImpl svc = new FocusServiceImpl(userMapper, redis, messageProducer);
        FocusMapper baseMapper = mock(FocusMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);
        ValueOperations<String, String> vo = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vo);
        when(vo.get(anyString())).thenThrow(new RuntimeException("redis down"));
        when(baseMapper.selectCount(any())).thenReturn(7L);
        assertEquals(7L, svc.getFollowerCount("tid1"));
    }

    @Test
    void focus_invalidateCountCaches_redisFailure() throws Exception {
        UserMapper userMapper = mock(UserMapper.class);
        MessageProducer messageProducer = mock(MessageProducer.class);
        FocusServiceImpl svc = new FocusServiceImpl(userMapper, redis, messageProducer);
        when(redis.delete(anyString())).thenThrow(new RuntimeException("redis down"));
        Method m = FocusServiceImpl.class.getDeclaredMethod("invalidateCountCaches", String.class, String.class);
        m.setAccessible(true);
        m.invoke(svc, "uid1", "tid1"); // 异常被吞，不应抛出
    }

    // ============ 25. ContentServiceImpl — 脏标记同步 ============
    @Test
    void content_syncLikeRecordsToDb_dirtyFlagSynced() {
        com.feige.service.domain.content.service.BlockRecordService blockRecordService = mock(com.feige.service.domain.content.service.BlockRecordService.class);
        com.feige.common.event.DomainEventPublisher eventPublisher = mock(com.feige.common.event.DomainEventPublisher.class);
        EsSearchService esSearchService = mock(EsSearchService.class);
        com.feige.service.domain.content.mapper.LikeRecordMapper likeRecordMapper = mock(com.feige.service.domain.content.mapper.LikeRecordMapper.class);
        MessageProducer messageProducer = mock(MessageProducer.class);
        ContentSecurityService contentSecurityService = mock(ContentSecurityService.class);
        com.feige.service.domain.user.service.FocusService focusService = mock(com.feige.service.domain.user.service.FocusService.class);
        com.feige.service.domain.content.service.AdmireService admireService = mock(com.feige.service.domain.content.service.AdmireService.class);
        com.feige.service.domain.content.service.TopicService topicService = mock(com.feige.service.domain.content.service.TopicService.class);
        BusinessMetrics metrics = mock(BusinessMetrics.class);
        ContentServiceImpl svc = new ContentServiceImpl(redis, blockRecordService, eventPublisher, esSearchService,
                likeRecordMapper, new ObjectMapper(), messageProducer, contentSecurityService,
                focusService, admireService, topicService,
                mock(com.feige.service.domain.user.service.UserService.class), metrics);
        SetOperations<String, String> so = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(so);
        when(so.members("feige:like:dirty")).thenReturn(Set.of("c1"));
        when(so.members("feige:like:content:c1")).thenReturn(Set.of("u1"));
        when(likeRecordMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());
        when(likeRecordMapper.insert(any(com.feige.service.domain.content.entity.LikeRecord.class))).thenReturn(1);
        // BUG-10: 同步删除 DB 前校验 Redis 键存在；处理成功后逐个 SREM 脏标记
        when(redis.hasKey(anyString())).thenReturn(true);

        svc.syncLikeRecordsToDb();
        verify(so).remove("feige:like:dirty", "c1");
    }

    // ============ 26. SensitiveWordServiceImpl — 带分类导入 ============
    @Test
    void sensitiveWord_batchImport_withCategory() {
        SensitiveWordServiceImpl svc = new SensitiveWordServiceImpl();
        SensitiveWordMapper baseMapper = mock(SensitiveWordMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);
        when(baseMapper.insert(any(SensitiveWord.class))).thenReturn(1);

        int count = svc.batchImport(List.of(" 敏感词A ", "", "   "), "scam");
        assertEquals(1, count);
        verify(baseMapper).insert(any(SensitiveWord.class));
    }

    // ============ 27. WeChatPayConfig — 动态商户号优先 ============
    @Test
    void weChatPayConfig_getMerchantId_dynamic() {
        WeChatProperties props = new WeChatProperties();
        props.getMch().setId("static-mch");
        DynamicPayConfigManager mgr = mock(DynamicPayConfigManager.class);
        when(mgr.getMerchantId()).thenReturn("dynamic-mch");
        WeChatPayConfig svc = new WeChatPayConfig(mgr, props);
        assertEquals("dynamic-mch", svc.getMerchantId());
    }

    // ============ 28. LotteryServiceImpl ============
    @Test
    void lottery_createLottery_isoDeadline() {
        LotteryPrizeMapper prizeMapper = mock(LotteryPrizeMapper.class);
        LotteryParticipantMapper participantMapper = mock(LotteryParticipantMapper.class);
        // BUG-12修复: createLottery 校验帖子存在且归属当前用户，一帖一抽奖查重需通过
        ContentService contentService = mock(ContentService.class);
        when(contentService.getContentById("c1")).thenReturn(
                new com.feige.service.domain.content.entity.Content().setContentId("c1").setUserId("u1"));
        LotteryServiceImpl svc = new LotteryServiceImpl(prizeMapper, participantMapper, contentService);
        LotteryActivityMapper baseMapper = mock(LotteryActivityMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);
        when(baseMapper.insert(any(LotteryActivity.class))).thenReturn(1);
        when(baseMapper.selectCount(any())).thenReturn(0L);

        String id = svc.createLottery("u1", "c1", 1, "抽奖活动", "大奖", "点赞抽奖",
                10, "2026-09-01 10:00:00", List.of());
        assertNotNull(id);
    }

    @Test
    void lottery_drawLottery_minParticipantsDefault() {
        LotteryPrizeMapper prizeMapper = mock(LotteryPrizeMapper.class);
        LotteryParticipantMapper participantMapper = mock(LotteryParticipantMapper.class);
        LotteryServiceImpl svc = new LotteryServiceImpl(prizeMapper, participantMapper, mock(ContentService.class));
        LotteryActivityMapper baseMapper = mock(LotteryActivityMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", baseMapper);
        LotteryActivity activity = new LotteryActivity();
        activity.setLotteryId("l1");
        activity.setUserId("u1");
        activity.setMinParticipants(null); // 默认 1
        when(svc.getById("l1")).thenReturn(activity);
        when(baseMapper.update(any(), any())).thenReturn(1); // CAS 抢锁成功
        when(prizeMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());
        when(participantMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        BusinessException ex = assertThrows(BusinessException.class, () -> svc.drawLottery("l1", "u1"));
        assertTrue(ex.getMessage().contains("参与人数不足"));
    }

    // ============ 29. CourseImportServiceImpl — 51 行 + schoolId 空 ============
    @Test
    void courseImport_importFromExcel_51RowsAndNullSchoolId() throws Exception {
        CourseTableMapper courseTableMapper = mock(CourseTableMapper.class);
        CourseImportServiceImpl svc = new CourseImportServiceImpl(courseTableMapper, new ObjectMapper());
        when(courseTableMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());
        when(courseTableMapper.insert(any(CourseTable.class))).thenReturn(1);

        org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
        org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("courses");
        org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
        header.createCell(0).setCellValue("课程名称");
        for (int i = 0; i < 51; i++) {
            org.apache.poi.ss.usermodel.Row r = sheet.createRow(i + 1);
            r.createCell(0).setCellValue("高等数学" + i);
            r.createCell(1).setCellValue("MATH" + i);
            r.createCell(2).setCellValue("张老师");
            r.createCell(3).setCellValue(3.0);
            r.createCell(4).setCellValue("必修");
            r.createCell(5).setCellValue("1-16周");
            r.createCell(6).setCellValue(1);
            r.createCell(7).setCellValue("1-2节");
            r.createCell(8).setCellValue("教学楼A-101");
        }
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        wb.write(bos);
        wb.close();
        MockMultipartFile file = new MockMultipartFile("file", "courses.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bos.toByteArray());

        List<Map<String, Object>> results = svc.importFromExcel(file, "u1", null);
        assertEquals(51, results.size());
        verify(courseTableMapper, atLeast(51)).insert(any(CourseTable.class));
    }

    // ============ 30. CozeServiceImpl — 流式异常兜底 ============
    @Test
    void coze_chatStream_sendFallbackOnError() throws Exception {
        OkHttpClient httpClient = mock(OkHttpClient.class);
        CozeServiceImpl svc = new CozeServiceImpl(httpClient, new ObjectMapper());
        ReflectionTestUtils.setField(svc, "cozeToken", "tok");
        ReflectionTestUtils.setField(svc, "botId", "bot1");
        ReflectionTestUtils.setField(svc, "apiUrl", "http://localhost:9999/chat");
        ReflectionTestUtils.setField(svc, "redisTemplate", redis);
        ValueOperations<String, String> vo = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vo);
        when(vo.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        okhttp3.Call call = mock(okhttp3.Call.class);
        when(httpClient.newCall(any())).thenReturn(call);
        when(call.execute()).thenThrow(new IOException("network"));

        // 预置已完成 emitter → sendFallbackResponse 内部 send 失败走兜底 catch
        SseEmitter emitter = new SseEmitter();
        emitter.complete();
        svc.chatStream("你好", "u1", emitter); // 不应抛出
    }

    // ============ 31. ErrandOrderSaga — 建单成功 ============
    @Test
    void errandOrderSaga_createWithPayment_success() {
        SagaOrchestrator orchestrator = new SagaOrchestrator();
        ReflectionTestUtils.setField(orchestrator, "redisTemplate", redis);
        ValueOperations<String, String> vo = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(vo);

        ErrandOrderService errandOrderService = mock(ErrandOrderService.class);
        PaymentService paymentService = mock(PaymentService.class);
        ErrandOrderSaga svc = new ErrandOrderSaga();
        ReflectionTestUtils.setField(svc, "sagaOrchestrator", orchestrator);
        ReflectionTestUtils.setField(svc, "errandOrderService", errandOrderService);
        ReflectionTestUtils.setField(svc, "paymentService", paymentService);

        ErrandOrder order = new ErrandOrder();
        order.setId("e1");
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(order);
        when(errandOrderService.getById("e1")).thenReturn(order);
        when(errandOrderService.updateById(order)).thenReturn(true);
        PaymentService.PaymentResult payResult = new PaymentService.PaymentResult("n", "s", "t", "ST", "pkg", "PN1");
        when(paymentService.createPayment(any(), anyString(), anyString(), anyString(), any(BigDecimal.class), anyString()))
                .thenReturn(payResult);

        SagaResult result = svc.createErrandOrderWithPayment("u1", 1, new BigDecimal("10"), "帮我带饭");
        assertTrue(result.isSuccess());
    }
}
