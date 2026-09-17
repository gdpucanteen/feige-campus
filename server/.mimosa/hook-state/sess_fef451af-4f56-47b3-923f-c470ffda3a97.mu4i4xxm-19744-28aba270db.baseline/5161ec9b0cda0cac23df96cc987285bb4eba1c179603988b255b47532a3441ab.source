package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.security.JwtUtils;
import com.feige.common.security.RsaUtils;
import com.feige.service.ai.ContentRecommendationService;
import com.feige.service.config.DynamicPayConfigManager;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.config.WeChatProperties;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.mapper.BbsConfigMapper;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.mapper.PlateMapper;
import com.feige.service.domain.content.service.ContentSecurityService;
import com.feige.service.domain.content.service.impl.BbsConfigServiceImpl;
import com.feige.service.domain.content.service.impl.CommentServiceImpl;
import com.feige.service.domain.content.service.impl.PlateServiceImpl;
import com.feige.service.domain.course.util.ZhengfangRsaEncryptor;
import com.feige.service.domain.social.entity.InviteCodeLottery;
import com.feige.service.domain.social.entity.InviteCodeParticipant;
import com.feige.service.domain.social.mapper.InviteCodeLotteryMapper;
import com.feige.service.domain.social.mapper.InviteCodeParticipantMapper;
import com.feige.service.domain.social.mapper.SevenDayCoupleMapper;
import com.feige.service.domain.social.mapper.SevenDayPersonMapper;
import com.feige.service.domain.social.mapper.SevenDaySquareMapper;
import com.feige.service.domain.social.service.impl.SocialFeatureServiceImpl;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.mapper.SecondHandChatMapper;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.trade.service.impl.SecondHandChatServiceImpl;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.PiiEncryptionService;
import com.feige.service.domain.user.service.impl.SchoolServiceImpl;
import com.feige.service.domain.user.service.impl.UserServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service 覆盖缺口批量补齐（第二批）：
 * incrementViewCount 双参 / publishComment 全分支 / unfollow 越权 / deleteAccount /
 * loginByPhone / wxCode2Session / inviteLotteryGetInfo / acceptOfferAndUpdatePrice+notifyUser /
 * BbsConfig decode+cleanup / PiiEncryption / ZhengfangRsa / SchoolServiceImpl / clearPlateCache /
 * WeChatPayConfig.getRefundService / ContentRecommendationService B 分支
 */
class ServiceGapBatch2Test extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private SetOperations<String, String> sets;
    @Mock private ListOperations<String, String> lists;
    @Mock private HashOperations<String, Object, Object> hashOps;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().when(redis.opsForSet()).thenReturn(sets);
        lenient().when(redis.opsForList()).thenReturn(lists);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        org.springframework.transaction.support.TransactionSynchronizationManager.clear();
    }

    // ============ SecondhandServiceImpl.incrementViewCount(id, userId) ============

    @Test
    void secondhand_incrementViewCount_twoArg_branches() {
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

        // userId 空 → 委托单参版本
        doNothing().when(svc).incrementViewCount("x1");
        svc.incrementViewCount("x1", null);
        svc.incrementViewCount("x1", "");
        verify(svc, times(2)).incrementViewCount("x1");

        // 商品不存在 → return
        when(mapper.selectById("x2")).thenReturn(null);
        svc.incrementViewCount("x2", "u1");
        verify(values, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));

        // 用户已浏览（SETNX false）→ 不计数
        Secondhand item = new Secondhand();
        item.setId("x3");
        item.setSchoolId(9);
        when(mapper.selectById("x3")).thenReturn(item);
        when(values.setIfAbsent("feige:secondhand:userview:9:x3:u1", "1", Duration.ofHours(24))).thenReturn(false);
        svc.incrementViewCount("x3", "u1");
        verify(values, never()).increment(anyString());

        // 首次浏览 + count=1 → expire
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(values.increment("feige:secondhand:views:9:x3")).thenReturn(1L);
        svc.incrementViewCount("x3", "u1");
        verify(redis).expire(eq("feige:secondhand:views:9:x3"), any(Duration.class));

        // 首次浏览 + count=10 → 同步 DB
        when(values.increment("feige:secondhand:views:9:x3")).thenReturn(10L);
        when(mapper.update(any(), any())).thenReturn(1);
        svc.incrementViewCount("x3", "u1");
        verify(mapper).update(any(), any());
    }

    // ============ CommentServiceImpl.publishComment ============

    private CommentServiceImpl newCommentSvc(ContentSecurityService sec, MessageProducer producer,
                                             com.feige.service.domain.content.service.ContentService contentSvc,
                                             com.feige.service.domain.user.service.UserLevelService level,
                                             com.feige.service.domain.social.service.ScoreRecordService score) {
        CommentMapper mapper = mock(CommentMapper.class);
        when(mapper.insert(any(Comment.class))).thenReturn(1);
        when(mapper.update(any(), any())).thenReturn(1);
        CommentServiceImpl svc = new CommentServiceImpl(redis, contentSvc, producer, sec, level, score,
                mock(com.feige.service.domain.user.service.UserService.class),
                mock(com.feige.service.config.BusinessMetrics.class),
                mock(com.feige.service.domain.content.mapper.CommentLikeMapper.class));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        return svc;
    }

    private Content normalContent(String id, String userId) {
        return new Content().setContentId(id).setUserId(userId).setContentState(0).setNoComment(0);
    }

    @Test
    void comment_publishComment_allBranches() {
        com.feige.service.domain.content.service.ContentService contentSvc = mock(com.feige.service.domain.content.service.ContentService.class);
        ContentSecurityService sec = mock(ContentSecurityService.class);
        MessageProducer producer = mock(MessageProducer.class);
        com.feige.service.domain.user.service.UserLevelService level = mock(com.feige.service.domain.user.service.UserLevelService.class);
        com.feige.service.domain.social.service.ScoreRecordService score = mock(com.feige.service.domain.social.service.ScoreRecordService.class);
        // 含 "alert" 视为违规，其余放行
        doAnswer(inv -> inv.getArgument(0, String.class).contains("alert") ? false : true)
                .when(sec).checkText(anyString(), anyString());
        CommentServiceImpl svc = newCommentSvc(sec, producer, contentSvc, level, score);

        // contentId 为空
        Comment c0 = new Comment().setContentId("").setUserId("u1").setCommentText("hi");
        assertThrows(BusinessException.class, () -> svc.publishComment(c0));
        // userId 为空
        Comment c1 = new Comment().setContentId("c1").setUserId("").setCommentText("hi");
        assertThrows(BusinessException.class, () -> svc.publishComment(c1));
        // 评论文本为空 → 跳过清洗/审核
        when(contentSvc.getById("c-empty")).thenReturn(normalContent("c-empty", "owner"));
        when(contentSvc.getContentDetail("c-empty")).thenReturn(normalContent("c-empty", "owner"));
        svc.publishComment(new Comment().setContentId("c-empty").setUserId("u1").setCommentText("   ").setIsMain(1));
        // 帖子不存在
        when(contentSvc.getById("c-missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.publishComment(new Comment().setContentId("c-missing").setUserId("u1").setCommentText("hi")));
        // 已关闭评论
        when(contentSvc.getById("c-closed")).thenReturn(new Content().setContentId("c-closed").setUserId("owner").setContentState(0).setNoComment(1));
        assertThrows(BusinessException.class, () -> svc.publishComment(new Comment().setContentId("c-closed").setUserId("u1").setCommentText("hi")));
        // 内容含违规（清洗后文本保留 "alert" → 审核拒绝）
        when(contentSvc.getById("c-bad")).thenReturn(normalContent("c-bad", "owner"));
        assertThrows(BusinessException.class, () -> svc.publishComment(new Comment().setContentId("c-bad").setUserId("u1").setCommentText("alert(1) 危险内容")));

        // 主评论成功：通知帖子作者
        when(contentSvc.getById("c-ok")).thenReturn(normalContent("c-ok", "owner"));
        when(contentSvc.getContentDetail("c-ok")).thenReturn(normalContent("c-ok", "owner"));
        when(contentSvc.update(any())).thenReturn(true);
        Comment main = new Comment().setContentId("c-ok").setUserId("u1").setCommentText(" 好内容 ").setIsMain(1);
        Comment saved = svc.publishComment(main);
        assertNotNull(saved.getCommentId());
        verify(producer, atLeast(1)).sendNotification(any(NotificationMessage.class));

        // 主评论成功：评论者即作者（不发通知）
        when(contentSvc.getContentDetail("c-own")).thenReturn(normalContent("c-own", "u1"));
        when(contentSvc.getById("c-own")).thenReturn(normalContent("c-own", "u1"));
        Comment own = new Comment().setContentId("c-own").setUserId("u1").setCommentText("自己评论").setIsMain(1);
        svc.publishComment(own);

        // 子评论：通知被回复者 + 更新主评论 childrenNum
        when(contentSvc.getById("c-child")).thenReturn(normalContent("c-child", "owner"));
        Comment child = new Comment().setContentId("c-child").setUserId("u2").setCommentText("回复").setIsMain(0)
                .setReplyCommentId("root-1").setReplyUserId("u1");
        svc.publishComment(child);
        verify(producer, atLeast(2)).sendNotification(any(NotificationMessage.class));

        // 通知内容超过 200 字符截断
        String longText = "长".repeat(250);
        when(contentSvc.getById("c-long")).thenReturn(normalContent("c-long", "owner"));
        when(contentSvc.getContentDetail("c-long")).thenReturn(normalContent("c-long", "owner"));
        svc.publishComment(new Comment().setContentId("c-long").setUserId("u9").setCommentText(longText).setIsMain(1));

        // 消息发送异常被吞
        when(contentSvc.getById("c-fail")).thenReturn(normalContent("c-fail", "owner"));
        when(contentSvc.getContentDetail("c-fail")).thenReturn(normalContent("c-fail", "owner"));
        doThrow(new RuntimeException("mq down")).when(producer).sendNotification(any(NotificationMessage.class));
        svc.publishComment(new Comment().setContentId("c-fail").setUserId("u3").setCommentText("x").setIsMain(1));
        reset(producer);

        // 成长值/积分发放异常被吞
        doThrow(new RuntimeException("level down")).when(level).addGrowth(anyString(), anyInt(), anyString(), anyInt());
        svc.publishComment(new Comment().setContentId("c-ok").setUserId("u1").setCommentText("再评").setIsMain(1));
    }

    // ============ FocusServiceImpl.unfollow 越权分支 ============

    @Test
    void focus_unfollow_forbiddenBranch() {
        com.feige.service.domain.user.mapper.FocusMapper focusMapper = mock(com.feige.service.domain.user.mapper.FocusMapper.class);
        com.feige.service.domain.user.service.impl.FocusServiceImpl svc = new com.feige.service.domain.user.service.impl.FocusServiceImpl(
                mock(com.feige.service.domain.user.mapper.UserMapper.class), redis, mock(MessageProducer.class));
        ReflectionTestUtils.setField(svc, "baseMapper", focusMapper);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("userId", "u1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertThrows(BusinessException.class, () -> svc.unfollow("u2", "t2"));

        // 当前用户与目标一致 → 放行
        when(focusMapper.delete(any())).thenReturn(1);
        svc.unfollow("u1", "t2");
        verify(focusMapper).delete(any());
    }

    // ============ UserServiceImpl.deleteAccount ============

    private UserServiceImpl newUserSvc() {
        UserServiceImpl svc = new UserServiceImpl(
                mock(JwtUtils.class), mock(RsaUtils.class), redis, new ObjectMapper(),
                mock(SchoolMapper.class), mock(com.feige.service.domain.user.service.SmsService.class),
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        UserMapper mapper = mock(UserMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        ReflectionTestUtils.setField(svc, "phoneHmacSecret", "test-secret");
        return svc;
    }

    @Test
    void user_deleteAccount_branches() {
        UserServiceImpl svc = newUserSvc();
        UserMapper mapper = (UserMapper) ReflectionTestUtils.getField(svc, "baseMapper");

        assertThrows(BusinessException.class, () -> svc.deleteAccount(""));
        when(mapper.selectById("u-missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.deleteAccount("u-missing"));

        User frozen = new User();
        frozen.setUserId("u-frozen");
        frozen.setUserState(3);
        when(mapper.selectById("u-frozen")).thenReturn(frozen);
        assertThrows(BusinessException.class, () -> svc.deleteAccount("u-frozen"));

        User normal = new User();
        normal.setUserId("u-ok");
        normal.setUserState(0);
        normal.setNickName("x");
        when(mapper.selectById("u-ok")).thenReturn(normal);
        // BUG-1修复: 匿名化改用 LambdaUpdateWrapper 显式置空（updateById 跳过 null 字段）
        when(mapper.update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1);
        svc.deleteAccount("u-ok");
        verify(mapper).update(isNull(), any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        verify(redis).delete("user:public:u-ok");
        verify(redis).delete(com.feige.common.constant.CommonConstants.REFRESH_TOKEN_KEY + "u-ok");

        // redis 删除异常被吞（新建用户避免前一次调用已把状态改成已注销）
        User normal2 = new User();
        normal2.setUserId("u-ok2");
        normal2.setUserState(0);
        normal2.setNickName("x");
        when(mapper.selectById("u-ok2")).thenReturn(normal2);
        doThrow(new RuntimeException("redis down")).when(redis).delete(anyString());
        svc.deleteAccount("u-ok2");
    }

    // ============ UserServiceImpl.loginByPhone ============

    @Test
    void user_loginByPhone_branches() throws Exception {
        RsaUtils rsa = mock(RsaUtils.class);
        UserServiceImpl svc = new UserServiceImpl(
                mock(JwtUtils.class), rsa, redis, new ObjectMapper(),
                mock(SchoolMapper.class), mock(com.feige.service.domain.user.service.SmsService.class),
                mock(com.feige.service.domain.user.service.UserLevelService.class),
                mock(com.feige.service.config.BusinessMetrics.class));
        UserMapper mapper = mock(UserMapper.class);
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        ReflectionTestUtils.setField(svc, "phoneHmacSecret", "test-secret");

        // RSA 解密失败
        when(rsa.decrypt("bad")).thenThrow(new RuntimeException("rsa"));
        assertThrows(BusinessException.class, () -> svc.loginByPhone("bad", "123456"));

        String phoneHash = RsaUtils.hmacSha256("13800000000", "test-secret");
        String codeKey = com.feige.common.constant.CommonConstants.VERIFY_CODE_KEY + phoneHash;
        String attemptKey = com.feige.common.constant.CommonConstants.VERIFY_CODE_KEY + "attempt:" + phoneHash;
        when(rsa.decrypt("enc")).thenReturn("13800000000");

        // 验证码过期
        when(values.get(codeKey)).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.loginByPhone("enc", "123456"));

        // 尝试次数超限
        when(values.get(codeKey)).thenReturn("123456");
        when(values.get(attemptKey)).thenReturn("7");
        assertThrows(BusinessException.class, () -> svc.loginByPhone("enc", "123456"));
        verify(redis).delete(codeKey);

        // 验证码错误 → 计数+过期
        when(values.get(codeKey)).thenReturn("123456");
        when(values.get(attemptKey)).thenReturn("1");
        when(values.increment(attemptKey)).thenReturn(2L);
        assertThrows(BusinessException.class, () -> svc.loginByPhone("enc", "999999"));
        verify(redis).expire(eq(attemptKey), any(Duration.class));

        // 验证码正确但用户不存在
        when(values.get(codeKey)).thenReturn("123456");
        when(values.get(attemptKey)).thenReturn("0");
        when(mapper.selectOne(any())).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.loginByPhone("enc", "123456"));

        // 用户被封禁
        User banned = new User();
        banned.setUserId("u1");
        banned.setUserState(2);
        when(mapper.selectOne(any())).thenReturn(banned);
        assertThrows(BusinessException.class, () -> svc.loginByPhone("enc", "123456"));

        // 已注销用户
        User frozen = new User();
        frozen.setUserId("u1");
        frozen.setUserState(4);
        when(mapper.selectOne(any())).thenReturn(frozen);
        assertThrows(BusinessException.class, () -> svc.loginByPhone("enc", "123456"));
    }

    // ============ UserServiceImpl.wxCode2Session ============

    @Test
    void user_wxCode2Session_branches() throws Exception {
        UserServiceImpl svc = newUserSvc();
        ReflectionTestUtils.setField(svc, "activeProfile", "prod");
        ReflectionTestUtils.setField(svc, "defaultAppSecret", "");
        Method m = UserServiceImpl.class.getDeclaredMethod("wxCode2Session", String.class, String.class);
        m.setAccessible(true);

        // prod + 无 appId/appSecret → 拒绝
        try {
            m.invoke(svc, "code1", "");
            fail("prod 应拒绝");
        } catch (java.lang.reflect.InvocationTargetException e) {
            assertTrue(e.getCause() instanceof BusinessException);
        }

        // dev + 无 secret → mock openid
        ReflectionTestUtils.setField(svc, "activeProfile", "dev");
        assertEquals("mock_open_id_code1", m.invoke(svc, "code1", ""));
    }

    // ============ SocialFeatureServiceImpl.inviteLotteryGetInfo ============

    @Test
    void social_inviteLotteryGetInfo_branches() {
        InviteCodeLotteryMapper lotteryMapper = mock(InviteCodeLotteryMapper.class);
        InviteCodeParticipantMapper participantMapper = mock(InviteCodeParticipantMapper.class);
        SocialFeatureServiceImpl svc = new SocialFeatureServiceImpl(
                mock(SevenDayPersonMapper.class), mock(SevenDayCoupleMapper.class),
                mock(SevenDaySquareMapper.class), lotteryMapper, participantMapper);

        // 无进行中活动
        when(lotteryMapper.selectOne(any())).thenReturn(null);
        Map<String, Object> none = svc.inviteLotteryGetInfo("u1", 1);
        assertEquals(false, none.get("hasLottery"));

        // 有活动 + 参与者已存在
        InviteCodeLottery lottery = new InviteCodeLottery();
        lottery.setId("L1");
        lottery.setSchoolId(1);
        InviteCodeParticipant existing = new InviteCodeParticipant();
        existing.setId("P1");
        existing.setInvitationCode("ABC12345");
        when(lotteryMapper.selectOne(any())).thenReturn(lottery);
        when(participantMapper.selectOne(any())).thenReturn(existing);
        Map<String, Object> found = svc.inviteLotteryGetInfo("u1", 1);
        assertEquals(true, found.get("hasLottery"));
        assertEquals("ABC12345", ((InviteCodeParticipant) found.get("participant")).getInvitationCode());

        // 参与者不存在 → 创建（首轮 code 唯一）
        when(participantMapper.selectOne(any())).thenReturn(null).thenReturn(null);
        when(participantMapper.insert(any(InviteCodeParticipant.class))).thenReturn(1);
        Map<String, Object> created = svc.inviteLotteryGetInfo("u2", 1);
        InviteCodeParticipant createdP = (InviteCodeParticipant) created.get("participant");
        assertNotNull(createdP.getInvitationCode());
        assertEquals(1, createdP.getTokenCount());

        // 并发创建 → DuplicateKeyException 兜底重查
        when(participantMapper.selectOne(any())).thenReturn(null);
        when(participantMapper.insert(any(InviteCodeParticipant.class))).thenThrow(new DuplicateKeyException("dup"));
        when(participantMapper.selectOne(any())).thenReturn(null).thenReturn(existing);
        Map<String, Object> dup = svc.inviteLotteryGetInfo("u3", 1);
        assertNotNull(dup.get("participant"));
    }

    // ============ SecondHandChatServiceImpl.acceptOfferAndUpdatePrice + notifyUser ============

    @Test
    void secondHandChat_acceptOffer_branches() {
        SecondHandChatMapper mapper = mock(SecondHandChatMapper.class);
        SecondhandService secondhandService = mock(SecondhandService.class);
        SecondhandMapper shMapper = mock(SecondhandMapper.class);
        when(secondhandService.getBaseMapper()).thenReturn(shMapper);
        when(shMapper.update(any(), any())).thenReturn(1);
        when(mapper.insert(any(SecondHandChat.class))).thenReturn(1);
        when(mapper.update(any(), any())).thenReturn(1);

        SecondHandChatServiceImpl svc = spy(new SecondHandChatServiceImpl());
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        ReflectionTestUtils.setField(svc, "secondhandService", secondhandService);
        MessageProducer producer = mock(MessageProducer.class);
        ReflectionTestUtils.setField(svc, "messageProducer", producer);

        // 消息不存在
        when(mapper.selectById("chat-1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.acceptOfferAndUpdatePrice("chat-1", "seller", BigDecimal.TEN, "item-1"));

        // 卖家身份不符
        SecondHandChat offer = new SecondHandChat();
        offer.setId("chat-2");
        offer.setSenderId("buyer");
        offer.setReceiverId("seller");
        when(mapper.selectById("chat-2")).thenReturn(offer);
        assertThrows(BusinessException.class, () -> svc.acceptOfferAndUpdatePrice("chat-2", "not-seller", BigDecimal.TEN, "item-1"));

        // 非出价消息(type≠2)不能被接受 — V3-R1-2(c)
        offer.setMessageType(1);
        offer.setMessageContent("10");
        assertThrows(BusinessException.class, () -> svc.acceptOfferAndUpdatePrice("chat-2", "seller", BigDecimal.TEN, "item-1"));

        // 出价消息但 itemId 与请求不一致 — V3-R1-2(c)
        offer.setMessageType(2);
        offer.setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(BigDecimal.TEN, "item-x"));
        assertThrows(BusinessException.class, () -> svc.acceptOfferAndUpdatePrice("chat-2", "seller", BigDecimal.TEN, "item-1"));

        // 接受金额与出价金额不一致 — V3-R1-2(a)
        offer.setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(BigDecimal.TEN, "item-1"));
        assertThrows(BusinessException.class, () -> svc.acceptOfferAndUpdatePrice("chat-2", "seller", BigDecimal.ONE, "item-1"));

        // 商品不存在
        offer.setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(BigDecimal.valueOf(88.50), "item-1"));
        when(secondhandService.getById("item-1")).thenReturn(null);
        assertThrows(BusinessException.class, () -> svc.acceptOfferAndUpdatePrice("chat-2", "seller", BigDecimal.valueOf(88.50), "item-1"));

        // 商品发布者不符
        Secondhand item = new Secondhand();
        item.setId("item-1");
        item.setPublisherId("other");
        when(secondhandService.getById("item-1")).thenReturn(item);
        assertThrows(BusinessException.class, () -> svc.acceptOfferAndUpdatePrice("chat-2", "seller", BigDecimal.valueOf(88.50), "item-1"));

        // 成功：委托 updatePrice 在售 CAS 改价 + 发通知 + 实时通知
        item.setPublisherId("seller");
        svc.acceptOfferAndUpdatePrice("chat-2", "seller", BigDecimal.valueOf(88.50), "item-1");
        verify(secondhandService).updatePrice("item-1", BigDecimal.valueOf(88.50), "seller");
        verify(producer).sendNotification(any(NotificationMessage.class));
        verify(mapper, atLeast(1)).insert(any(SecondHandChat.class));

        // 实时通知异常被吞
        doThrow(new RuntimeException("notify down")).when(producer).sendNotification(any(NotificationMessage.class));
        offer.setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(BigDecimal.valueOf(99), "item-1"));
        svc.acceptOfferAndUpdatePrice("chat-2", "seller", BigDecimal.valueOf(99), "item-1");
        reset(producer);

        // messageProducer == null → notifyUser 跳过
        ReflectionTestUtils.setField(svc, "messageProducer", null);
        offer.setMessageContent(com.feige.service.domain.trade.service.OfferMessageCodec.build(BigDecimal.valueOf(77), "item-1"));
        svc.acceptOfferAndUpdatePrice("chat-2", "seller", BigDecimal.valueOf(77), "item-1");
    }

    // ============ BbsConfigServiceImpl.decodeEncryptedFields + cleanup ============

    @Test
    void bbsConfig_decodeAndCleanup() throws Exception {
        BbsConfigMapper mapper = mock(BbsConfigMapper.class);
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.insert(any(BbsConfig.class))).thenReturn(1);
        when(mapper.update(any(), any())).thenReturn(1);
        BbsConfigServiceImpl svc = spy(new BbsConfigServiceImpl(new ObjectMapper()));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);

        Method decode = BbsConfigServiceImpl.class.getDeclaredMethod("decodeEncryptedFields", String.class);
        decode.setAccessible(true);

        // null / 无 enc: 前缀 → 原样
        assertNull(decode.invoke(svc, new Object[]{null}));
        assertEquals("plain", decode.invoke(svc, "plain"));
        // 含 enc: 敏感字段 → 解码
        String encoded = Base64.getEncoder().encodeToString("secret-value".getBytes());
        String json = "{\"aiApiKey\":\"enc:" + encoded + "\"}";
        String decoded = (String) decode.invoke(svc, json);
        assertTrue(decoded.contains("secret-value"));
        // 非敏感 key 的 enc: 值不动
        String json2 = "{\"otherKey\":\"enc:abc\"}";
        assertEquals(json2, decode.invoke(svc, json2));
        // 非法 Base64 → 保持原值
        String json3 = "{\"aiApiKey\":\"enc:!!!invalid!!!\"}";
        String out3 = (String) decode.invoke(svc, json3);
        assertTrue(out3.contains("enc:"));
        // 非 JSON → 原样
        String json4 = "not-json enc:abc";
        assertEquals(json4, decode.invoke(svc, json4));

        // cleanup lambda：过期条目被移除
        Method cleanup = BbsConfigServiceImpl.class.getDeclaredMethod("cleanupExpiredCacheEntries", long.class);
        cleanup.setAccessible(true);
        cleanup.invoke(svc, System.currentTimeMillis() + 10_000_000L);
    }

    // ============ PiiEncryptionService.encrypt ============

    @Test
    void pii_encrypt_branches() {
        // 未配置密钥 → 原样
        PiiEncryptionService dev = new PiiEncryptionService("", "dev");
        assertNull(dev.encrypt(null));
        assertEquals("plain", dev.encrypt("plain"));
        // 配置密钥 → 加密成功
        PiiEncryptionService prod = new PiiEncryptionService("0123456789abcdef0123456789abcdef", "test");
        String enc = prod.encrypt("13900001111");
        assertNotNull(enc);
        assertNotEquals("13900001111", enc);
    }

    // ============ ZhengfangRsaEncryptor.encrypt ============

    @Test
    void zhengfang_encrypt_branches() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> ZhengfangRsaEncryptor.encrypt(null, "abc", null));
        assertThrows(IllegalArgumentException.class, () -> ZhengfangRsaEncryptor.encrypt("pw", null, null));
        assertThrows(IllegalArgumentException.class, () -> ZhengfangRsaEncryptor.encrypt("pw", "   ", null));

        // 非法 modulus base64 → IllegalArgumentException（Base64 解码异常原样上抛）
        assertThrows(IllegalArgumentException.class, () -> ZhengfangRsaEncryptor.encrypt("pw", "###not-base64###", null));

        // 合法 RSA 密钥对 → 加密成功
        java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("RSA");
        kpg.initialize(1024);
        java.security.KeyPair kp = kpg.generateKeyPair();
        java.security.interfaces.RSAPublicKey pub = (java.security.interfaces.RSAPublicKey) kp.getPublic();
        String out = ZhengfangRsaEncryptor.encrypt("password",
                Base64.getEncoder().encodeToString(pub.getModulus().toByteArray()),
                Base64.getEncoder().encodeToString(pub.getPublicExponent().toByteArray()));
        assertNotNull(out);
        assertFalse(out.isEmpty());
    }

    // ============ SchoolServiceImpl.save / updateById ============

    @Test
    void schoolService_saveAndUpdate_encryptBranches() {
        SchoolMapper mapper = mock(SchoolMapper.class);
        when(mapper.insert(any(School.class))).thenReturn(1);
        when(mapper.updateById(any(School.class))).thenReturn(1);
        SchoolEncryptConfig enc = new SchoolEncryptConfig();
        ReflectionTestUtils.setField(enc, "aesKey", "0123456789abcdef");
        ReflectionTestUtils.invokeMethod(enc, "init");
        SchoolServiceImpl svc = spy(new SchoolServiceImpl(enc));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);

        School withSecret = new School();
        withSecret.setSchoolId(1);
        withSecret.setAppSecret("my-secret");
        assertTrue(svc.save(withSecret));
        assertTrue(withSecret.getAppSecret().startsWith("ENC:") || !withSecret.getAppSecret().equals("my-secret"));

        School noSecret = new School();
        noSecret.setSchoolId(2);
        assertTrue(svc.save(noSecret));
        assertNull(noSecret.getAppSecret());

        School updMasked = new School();
        updMasked.setSchoolId(3);
        updMasked.setAppSecret("****");
        assertTrue(svc.updateById(updMasked));
        assertNull(updMasked.getAppSecret());

        School updPlain = new School();
        updPlain.setSchoolId(4);
        updPlain.setAppSecret("plain-secret");
        assertTrue(svc.updateById(updPlain));
        assertNotEquals("plain-secret", updPlain.getAppSecret());

        School updEnc = new School();
        updEnc.setSchoolId(5);
        updEnc.setAppSecret("ENC:already");
        assertTrue(svc.updateById(updEnc));
        assertEquals("ENC:already", updEnc.getAppSecret());
    }

    // ============ PlateServiceImpl.clearPlateCache ============

    @Test
    void plate_clearPlateCache_branches() throws Exception {
        PlateMapper mapper = mock(PlateMapper.class);
        PlateServiceImpl svc = spy(new PlateServiceImpl(redis,
                mock(com.feige.service.domain.content.mapper.UserPlateMapper.class)));
        ReflectionTestUtils.setField(svc, "baseMapper", mapper);
        Method m = PlateServiceImpl.class.getDeclaredMethod("clearPlateCache", String.class);
        m.setAccessible(true);
        m.invoke(svc, "P1");
        verify(redis).delete("plate:detail:P1");
        doThrow(new RuntimeException("redis down")).when(redis).delete(anyString());
        m.invoke(svc, "P2");
    }

    // ============ WeChatPayConfig.getRefundService ============

    @Test
    void wechatPayConfig_getRefundService_branches() {
        DynamicPayConfigManager mgr = mock(DynamicPayConfigManager.class);
        WeChatPayConfig cfg = new WeChatPayConfig(mgr, mock(WeChatProperties.class));

        when(mgr.getSdkConfig()).thenReturn(null);
        assertNull(cfg.getRefundService());

        com.wechat.pay.java.core.Config config = mock(com.wechat.pay.java.core.Config.class);
        when(config.createCredential()).thenReturn(mock(com.wechat.pay.java.core.auth.Credential.class));
        when(config.createValidator()).thenReturn(mock(com.wechat.pay.java.core.auth.Validator.class));
        when(mgr.getSdkConfig()).thenReturn(config);
        assertNotNull(cfg.getRefundService());
    }

    // ============ ContentRecommendationService（B 实验组 + 相似度召回） ============

    @SuppressWarnings("unchecked")
    @Test
    void contentRecommendation_recommend_experimentB() {
        RedisTemplate<String, Object> r = mock(RedisTemplate.class);
        ListOperations<String, Object> lops = mock(ListOperations.class);
        SetOperations<String, Object> sops = mock(SetOperations.class);
        ZSetOperations<String, Object> zops = mock(ZSetOperations.class);
        ValueOperations<String, Object> vops = mock(ValueOperations.class);
        when(r.opsForList()).thenReturn(lops);
        when(r.opsForSet()).thenReturn(sops);
        when(r.opsForZSet()).thenReturn(zops);
        when(r.opsForValue()).thenReturn(vops);
        // userId=1L → hashCode 奇数 → 实验组 B
        when(lops.range("feige:cf:recommend:1", 0, 99)).thenReturn(List.<Object>of(10L));
        when(sops.members("feige:user:history:1")).thenReturn(Set.<Object>of(10L));
        when(zops.reverseRange("feige:hot:content", 0, 49)).thenReturn(Set.<Object>of(20L));
        when(zops.reverseRange("feige:hot:content", 0, 29)).thenReturn(Set.<Object>of(30L));
        when(sops.members("feige:follow:1")).thenReturn(Set.<Object>of(1L));
        when(lops.range("feige:user:content:1", 0, 10)).thenReturn(List.<Object>of(40L));
        when(vops.get(anyString())).thenReturn(null);

        ContentRecommendationService svc = new ContentRecommendationService();
        ReflectionTestUtils.setField(svc, "redisTemplate", r);
        List<Long> result = svc.recommend(1L, 0, 10);
        assertNotNull(result);
    }

    @SuppressWarnings("unchecked")
    @Test
    void contentRecommendation_recallByContentSimilarity_branches() throws Exception {
        RedisTemplate<String, Object> r = mock(RedisTemplate.class);
        ListOperations<String, Object> lops = mock(ListOperations.class);
        SetOperations<String, Object> sops = mock(SetOperations.class);
        ValueOperations<String, Object> vops = mock(ValueOperations.class);
        when(r.opsForList()).thenReturn(lops);
        when(r.opsForSet()).thenReturn(sops);
        when(r.opsForValue()).thenReturn(vops);
        ContentRecommendationService svc = new ContentRecommendationService();
        ReflectionTestUtils.setField(svc, "redisTemplate", r);
        Method m = ContentRecommendationService.class.getDeclaredMethod("recallByContentSimilarity", Long.class, int.class);
        m.setAccessible(true);

        // 无浏览历史 → 空
        when(sops.members("feige:user:history:1")).thenReturn(java.util.Collections.emptySet());
        assertEquals(0, ((List<?>) m.invoke(svc, 1L, 100)).size());

        // 有历史但无板块 → 空
        when(sops.members("feige:user:history:1")).thenReturn(Set.<Object>of(101L, 102L));
        when(vops.get("feige:content:plate:101")).thenReturn(null);
        when(vops.get("feige:content:plate:102")).thenReturn(null);
        assertEquals(0, ((List<?>) m.invoke(svc, 1L, 100)).size());

        // 有板块 → 聚合板块内容
        when(sops.members("feige:user:history:1")).thenReturn(Set.<Object>of(101L));
        when(vops.get("feige:content:plate:101")).thenReturn("P1");
        when(lops.range("feige:plate:content:P1", 0, 99)).thenReturn(List.<Object>of(201L, 202L));
        List<?> found = (List<?>) m.invoke(svc, 1L, 100);
        assertEquals(2, found.size());
        assertTrue(found.containsAll(List.of(201L, 202L)));

        // 异常 → 空
        when(sops.members("feige:user:history:2")).thenThrow(new RuntimeException("redis down"));
        assertEquals(0, ((List<?>) m.invoke(svc, 2L, 100)).size());
    }
}
