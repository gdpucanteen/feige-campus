package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Admire;
import com.feige.service.domain.content.entity.BlockRecord;
import com.feige.service.domain.content.entity.HotPostLibrary;
import com.feige.service.domain.content.entity.Inform;
import com.feige.service.domain.content.entity.Vote;
import com.feige.service.domain.content.mapper.AdmireMapper;
import com.feige.service.domain.content.mapper.BlockRecordMapper;
import com.feige.service.domain.content.mapper.HotPostLibraryMapper;
import com.feige.service.domain.content.mapper.HotPostUserMapper;
import com.feige.service.domain.content.mapper.InformMapper;
import com.feige.service.domain.content.mapper.VoteMapper;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.impl.AdmireServiceImpl;
import com.feige.service.domain.content.service.impl.BlockRecordServiceImpl;
import com.feige.service.domain.content.service.impl.HotPostServiceImpl;
import com.feige.service.domain.content.service.impl.InformServiceImpl;
import com.feige.service.domain.content.service.impl.VoteServiceImpl;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.mapper.ClockInActivityMapper;
import com.feige.service.domain.social.mapper.ClockInRecordMapper;
import com.feige.service.domain.social.service.impl.ClockInServiceImpl;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.mq.MessageProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service层补充测试 — 只测试项目自有业务逻辑
 *
 * 说明: MyBatis-Plus 框架透传用例(getById/count/list/save/removeById
 * 等未被子类重写的基类方法)已移除 — 它们不执行任何项目源码行, 属于框架回声测试。
 *
 * 覆盖(全部为项目自有方法):
 *  - AdmireService: 点赞状态查询(内容/评论/收藏三类)
 *  - BlockRecordService: 拉黑状态/自拉黑校验
 *  - VoteService: 投票查询/创建(默认截止时间)
 *  - InformService: 分页/处理举报
 *  - HotPostService: 热帖查询/添加热帖
 *  - ClockInService: 活动详情/列表/创建校验
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ServiceSupplementTest extends MybatisPlusTestBase {

    // ==================== AdmireService ====================

    @Nested
    @DisplayName("AdmireService 表白墙补充")
    class AdmireSupplementTest {

        @Mock private AdmireMapper admireMapper;
        @Mock private StringRedisTemplate redisTemplate;
        @Mock private SetOperations<String, String> setOperations;
        @Mock private ContentService contentService;
        @Mock private UserLevelService userLevelService;
        @Mock private ScoreRecordService scoreRecordService;
        @Mock private MessageProducer messageProducer;
        private AdmireServiceImpl admireService;

        @BeforeEach
        void setUp() {
            admireService = new AdmireServiceImpl(redisTemplate, contentService, userLevelService, scoreRecordService, messageProducer);
            ReflectionTestUtils.setField(admireService, "baseMapper", admireMapper);
            lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
        }

        @Test
        @DisplayName("isLiked-已点赞返回true")
        void isLiked_liked_returnsTrue() {
            when(setOperations.isMember(anyString(), eq("user001")))
                    .thenReturn(true);
            assertTrue(admireService.isLiked("target001", "user001", 1));
        }

        @Test
        @DisplayName("isLiked-未点赞返回false")
        void isLiked_notLiked_returnsFalse() {
            when(setOperations.isMember(anyString(), eq("user002")))
                    .thenReturn(false);
            assertFalse(admireService.isLiked("target001", "user002", 1));
        }

        @Test
        @DisplayName("isLiked-评论点赞类型")
        void isLiked_commentType_returnsFalse() {
            when(setOperations.isMember(anyString(), eq("user003")))
                    .thenReturn(false);
            assertFalse(admireService.isLiked("comment001", "user003", 0));
        }

        @Test
        @DisplayName("isLiked-收藏类型")
        void isLiked_collectType_returnsFalse() {
            when(setOperations.isMember(anyString(), eq("user004")))
                    .thenReturn(false);
            assertFalse(admireService.isLiked("content001", "user004", 2));
        }
    }

    // ==================== BlockRecordService ====================

    @Nested
    @DisplayName("BlockRecordService 拉黑记录补充")
    class BlockRecordSupplementTest {

        @Mock private BlockRecordMapper blockRecordMapper;
        @Mock private StringRedisTemplate redisTemplate;
        private BlockRecordServiceImpl blockRecordService;

        @BeforeEach
        void setUp() {
            blockRecordService = new BlockRecordServiceImpl(redisTemplate);
            ReflectionTestUtils.setField(blockRecordService, "baseMapper", blockRecordMapper);
        }

        @Test
        @DisplayName("isBlocked-已拉黑返回true")
        void isBlocked_blocked_returnsTrue() {
            when(blockRecordMapper.selectCount(any())).thenReturn(1L);
            assertTrue(blockRecordService.isBlocked("user001", "user002"));
        }

        @Test
        @DisplayName("isBlocked-未拉黑返回false")
        void isBlocked_notBlocked_returnsFalse() {
            when(blockRecordMapper.selectCount(any())).thenReturn(0L);
            assertFalse(blockRecordService.isBlocked("user001", "user003"));
        }

        @Test
        @DisplayName("toggleBlock-拉黑自己抛出异常")
        void toggleBlock_self_throwsException() {
            assertThrows(BusinessException.class, () -> blockRecordService.toggleBlock("user001", "user001"));
        }
    }

    // ==================== VoteService ====================

    @Nested
    @DisplayName("VoteService 投票补充")
    class VoteSupplementTest {

        @Mock private VoteMapper voteMapper;
        @Mock private StringRedisTemplate redisTemplate;
        @Mock private com.feige.service.domain.content.mapper.VoteResultMapper voteResultMapper;
        private VoteServiceImpl voteService;

        @BeforeEach
        void setUp() {
            voteService = new VoteServiceImpl(redisTemplate, voteResultMapper);
            ReflectionTestUtils.setField(voteService, "baseMapper", voteMapper);
        }

        @Test
        @DisplayName("getVotesByContentId-正常返回列表")
        void getVotesByContentId_normal_returnsList() {
            when(voteMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(voteService.getVotesByContentId("content001"));
        }

        @Test
        @DisplayName("createVote-正常创建投票")
        void createVote_normal_success() {
            when(voteMapper.insert(any(Vote.class))).thenReturn(1);
            Vote result = voteService.createVote("content001", 1, "选项A", 7);
            assertNotNull(result);
            assertEquals("content001", result.getContentId());
            assertEquals(0, result.getTicketNum());
        }

        @Test
        @DisplayName("createVote-默认7天截止时间")
        void createVote_defaultDeadline_success() {
            when(voteMapper.insert(any(Vote.class))).thenReturn(1);
            Vote result = voteService.createVote("content002", 0, "选项B", 0);
            assertNotNull(result);
            assertNotNull(result.getDeadline());
        }
    }

    // ==================== InformService ====================

    @Nested
    @DisplayName("InformService 举报")
    class InformSupplementTest {

        @Mock private InformMapper informMapper;
        private InformServiceImpl informService;

        @BeforeEach
        void setUp() {
            informService = new InformServiceImpl();
            ReflectionTestUtils.setField(informService, "baseMapper", informMapper);
        }

        @Test
        @DisplayName("pageInforms-正常分页查询返回页对象")
        void pageInforms_normal_success() {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform> mockPage =
                    new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>();
            when(informMapper.selectPage(any(), any())).thenReturn(mockPage);

            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform> result =
                    informService.pageInforms(1, 10, 1, 0);

            assertNotNull(result);
            verify(informMapper).selectPage(any(), any());
        }

        @Test
        @DisplayName("handleInform-无效状态抛出异常")
        void handleInform_invalidState_throwsException() {
            Inform inform = new Inform();
            inform.setInformId("i001");
            inform.setState(0);
            when(informMapper.selectById("i001")).thenReturn(inform);
            assertThrows(BusinessException.class, () -> informService.handleInform("i001", 3, "handler001"));
        }

        @Test
        @DisplayName("handleInform-举报不存在抛出异常")
        void handleInform_notFound_throwsException() {
            when(informMapper.selectById("nonexistent")).thenReturn(null);
            assertThrows(BusinessException.class, () -> informService.handleInform("nonexistent", 1, "handler001"));
        }
    }

    // ==================== HotPostService ====================

    @Nested
    @DisplayName("HotPostService 热帖")
    class HotPostSupplementTest {

        @Mock private HotPostLibraryMapper hotPostLibraryMapper;
        @Mock private HotPostUserMapper hotPostUserMapper;
        @Mock private com.feige.service.domain.content.service.ContentService contentService;
        private HotPostServiceImpl hotPostService;

        @BeforeEach
        void setUp() {
            hotPostService = new HotPostServiceImpl(hotPostLibraryMapper, hotPostUserMapper, contentService);
        }

        @Test
        @DisplayName("getHotPost-用户ID为null返回null")
        void getHotPost_nullUserId_returnsNull() {
            assertNull(hotPostService.getHotPost(1, null));
        }

        @Test
        @DisplayName("getHotPost-热帖库为空返回null")
        void getHotPost_emptyLibrary_returnsNull() {
            when(hotPostLibraryMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNull(hotPostService.getHotPost(1, "user001"));
        }

        @Test
        @DisplayName("getHotPostLibrary-正常返回热帖列表")
        void getHotPostLibrary_normal_returnsList() {
            HotPostLibrary hotPost = new HotPostLibrary();
            hotPost.setContentId("content001");
            when(hotPostLibraryMapper.selectList(any())).thenReturn(List.of(hotPost));
            List<HotPostLibrary> result = hotPostService.getHotPostLibrary(1);
            assertNotNull(result);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("addHotPost-重复添加抛出异常")
        void addHotPost_duplicate_throwsException() {
            when(contentService.getById("content001")).thenReturn(existingContent());
            when(hotPostLibraryMapper.selectCount(any())).thenReturn(1L);
            assertThrows(BusinessException.class, () -> hotPostService.addHotPost("content001", 1, 10));
        }

        @Test
        @DisplayName("addHotPost-正常添加成功")
        void addHotPost_normal_success() {
            when(contentService.getById("content002")).thenReturn(existingContent());
            when(hotPostLibraryMapper.selectCount(any())).thenReturn(0L);
            when(hotPostLibraryMapper.insert(any(HotPostLibrary.class))).thenReturn(1);
            assertDoesNotThrow(() -> hotPostService.addHotPost("content002", 1, 10));
            ArgumentCaptor<HotPostLibrary> captor = ArgumentCaptor.forClass(HotPostLibrary.class);
            verify(hotPostLibraryMapper).insert(captor.capture());
            assertEquals("content002", captor.getValue().getContentId());
            assertEquals(1, captor.getValue().getIsActive());
        }

        @Test
        @DisplayName("addHotPost-帖子不存在抛出NOT_FOUND")
        void addHotPost_contentNotFound_throwsNotFound() {
            when(contentService.getById("ghost")).thenReturn(null);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> hotPostService.addHotPost("ghost", 1, 10));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("addHotPost-已删除帖子不可加入热帖库")
        void addHotPost_deletedContent_throwsException() {
            com.feige.service.domain.content.entity.Content deleted = existingContent();
            deleted.setContentState(9); // 非正常状态
            when(contentService.getById("content003")).thenReturn(deleted);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> hotPostService.addHotPost("content003", 1, 10));
            assertEquals(ErrorCode.CONTENT_ALREADY_DELETED.getCode(), ex.getCode());
        }

        private com.feige.service.domain.content.entity.Content existingContent() {
            com.feige.service.domain.content.entity.Content c = new com.feige.service.domain.content.entity.Content();
            c.setContentId("content001");
            c.setContentState(0); // 正常
            return c;
        }
    }

    // ==================== ClockInService ====================

    @Nested
    @DisplayName("ClockInService 打卡")
    class ClockInSupplementTest {

        @Mock private ClockInActivityMapper clockInActivityMapper;
        @Mock private ClockInRecordMapper clockInRecordMapper;
        @Mock private com.feige.service.domain.payment.service.PaymentService paymentService;
        @Mock private com.feige.service.domain.payment.service.WalletService walletService;
        @Mock private StringRedisTemplate redisTemplate;
        @Mock private org.springframework.transaction.support.TransactionTemplate transactionTemplate;
        private ClockInServiceImpl clockInService;

        @BeforeEach
        void setUp() {
            clockInService = new ClockInServiceImpl(clockInActivityMapper, clockInRecordMapper,
                    paymentService, walletService, redisTemplate, transactionTemplate);
        }

        @Test
        @DisplayName("getActivityDetail-活动不存在抛出异常")
        void getActivityDetail_notFound_throwsException() {
            when(clockInActivityMapper.selectById("nonexistent")).thenReturn(null);
            assertThrows(BusinessException.class, () -> clockInService.getActivityDetail("nonexistent"));
        }

        @Test
        @DisplayName("getActivityDetail-正常返回活动详情")
        void getActivityDetail_normal_returnsActivity() {
            ClockInActivity activity = new ClockInActivity();
            activity.setId("cia001");
            activity.setActivityName("21天打卡");
            when(clockInActivityMapper.selectById("cia001")).thenReturn(activity);
            ClockInActivity result = clockInService.getActivityDetail("cia001");
            assertNotNull(result);
            assertEquals("21天打卡", result.getActivityName());
        }

        @Test
        @DisplayName("getActivityList-正常返回活动列表")
        void getActivityList_normal_returnsList() {
            ClockInActivity activity = new ClockInActivity();
            activity.setId("cia001");
            when(clockInActivityMapper.selectList(any())).thenReturn(List.of(activity));
            List<ClockInActivity> result = clockInService.getActivityList(1);
            assertNotNull(result);
            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("createActivity-活动名称为空抛出异常")
        void createActivity_emptyName_throwsException() {
            ClockInActivity activity = new ClockInActivity();
            assertThrows(BusinessException.class, () -> clockInService.createActivity(activity, "user001"));
        }

        @Test
        @DisplayName("createActivity-费用为负抛出异常")
        void createActivity_negativeFee_throwsException() {
            ClockInActivity activity = new ClockInActivity();
            activity.setActivityName("打卡活动");
            activity.setFee(java.math.BigDecimal.valueOf(-1));
            assertThrows(BusinessException.class, () -> clockInService.createActivity(activity, "user001"));
        }

        @Test
        @DisplayName("createActivity-正常创建成功")
        void createActivity_normal_success() {
            ClockInActivity activity = new ClockInActivity();
            activity.setActivityName("7天打卡挑战");
            activity.setFee(java.math.BigDecimal.ZERO);
            when(clockInActivityMapper.insert(any(ClockInActivity.class))).thenReturn(1);
            ClockInActivity result = clockInService.createActivity(activity, "creator001");
            assertNotNull(result);
            assertNotNull(result.getId());
            assertEquals(1, result.getState());
        }
    }
}
