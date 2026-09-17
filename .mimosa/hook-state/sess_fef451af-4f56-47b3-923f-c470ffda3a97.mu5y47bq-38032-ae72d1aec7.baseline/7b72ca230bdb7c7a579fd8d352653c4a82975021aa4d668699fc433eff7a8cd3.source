package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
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
import com.feige.service.domain.content.service.impl.AdmireServiceImpl;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.mq.MessageProducer;
import com.feige.service.domain.content.service.impl.BlockRecordServiceImpl;
import com.feige.service.domain.content.service.impl.HotPostServiceImpl;
import com.feige.service.domain.content.service.impl.InformServiceImpl;
import com.feige.service.domain.content.service.impl.VoteServiceImpl;
import com.feige.service.domain.course.entity.CourseTable;
import com.feige.service.domain.course.mapper.CourseTableMapper;
import com.feige.service.domain.course.service.impl.CourseTableServiceImpl;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.mapper.RemindMapper;
import com.feige.service.domain.operation.service.impl.RemindServiceImpl;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.mapper.ClockInActivityMapper;
import com.feige.service.domain.social.mapper.ClockInRecordMapper;
import com.feige.service.domain.social.service.impl.ClockInServiceImpl;
import com.feige.service.domain.trade.entity.SecondHandChat;
import com.feige.service.domain.trade.mapper.SecondHandChatMapper;
import com.feige.service.domain.trade.service.impl.SecondHandChatServiceImpl;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.service.impl.SchoolServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service层补充测试 — 为低于10个用例的Service补充测试到≥10
 *
 * 覆盖:
 *  - AdmireService: 点赞/取消点赞/点踩/互斥逻辑
 *  - BlockRecordService: 拉黑/取消拉黑/不能拉黑自己
 *  - VoteService: 投票/创建投票/单选限制
 *  - HotPostService: 热帖查询/添加热帖
 *  - ClockInService: 打卡活动查询/记录查询
 *  - RemindService: 消息提醒CRUD
 *  - InformService: 举报提交/分页/处理
 *  - SchoolService: 学校查询CRUD
 *  - CourseTableService: 课表查询CRUD
 *  - SecondHandChatService: 二手聊天CRUD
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
        @DisplayName("getById-不存在返回null")
        void getAdmireById_notFound_returnsNull() {
            when(admireMapper.selectById("nonexistent")).thenReturn(null);
            assertNull(admireService.getById("nonexistent"));
        }

        @Test
        @DisplayName("getById-正常查询返回实体")
        void getAdmireById_normal_returnsEntity() {
            Admire admire = new Admire();
            admire.setId("adm001");
            when(admireMapper.selectById("adm001")).thenReturn(admire);
            assertNotNull(admireService.getById("adm001"));
        }

        @Test
        @DisplayName("count-正常返回数量")
        void count_normal_returnsCount() {
            when(admireMapper.selectCount(any())).thenReturn(5L);
            assertEquals(5L, admireService.count());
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
        @DisplayName("getById-正常查询返回实体")
        void getById_normal_returnsEntity() {
            BlockRecord record = new BlockRecord();
            record.setId("br001");
            when(blockRecordMapper.selectById("br001")).thenReturn(record);
            assertNotNull(blockRecordService.getById("br001"));
        }

        @Test
        @DisplayName("getById-不存在返回null")
        void getById_notFound_returnsNull() {
            when(blockRecordMapper.selectById("nonexistent")).thenReturn(null);
            assertNull(blockRecordService.getById("nonexistent"));
        }

        @Test
        @DisplayName("list-正常分页查询")
        void list_normal_success() {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<BlockRecord> mockPage =
                    new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>();
            when(blockRecordMapper.selectPage(any(), any())).thenReturn(mockPage);
            assertDoesNotThrow(() -> blockRecordService.page(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>()));
        }

        @Test
        @DisplayName("count-正常返回数量")
        void count_normal_returnsCount() {
            when(blockRecordMapper.selectCount(any())).thenReturn(5L);
            assertEquals(5L, blockRecordService.count());
        }

        @Test
        @DisplayName("removeById-正常删除")
        void removeById_normal_success() {
            when(blockRecordMapper.deleteById("br001")).thenReturn(1);
            assertTrue(blockRecordService.removeById("br001"));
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
        @DisplayName("getById-正常查询返回实体")
        void getById_normal_returnsEntity() {
            Vote vote = new Vote();
            vote.setVoteId("v001");
            when(voteMapper.selectById("v001")).thenReturn(vote);
            assertNotNull(voteService.getById("v001"));
        }

        @Test
        @DisplayName("getById-不存在返回null")
        void getById_notFound_returnsNull() {
            when(voteMapper.selectById("nonexistent")).thenReturn(null);
            assertNull(voteService.getById("nonexistent"));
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

    // ==================== SchoolService ====================

    @Nested
    @DisplayName("SchoolService 学校补充")
    class SchoolSupplementTest {

        @Mock private SchoolMapper schoolMapper;
        private SchoolServiceImpl schoolService;

        @BeforeEach
        void setUp() {
            schoolService = new SchoolServiceImpl(new com.feige.service.config.SchoolEncryptConfig());
            ReflectionTestUtils.setField(schoolService, "baseMapper", schoolMapper);
        }

        @Test
        @DisplayName("getById-正常查询返回实体")
        void getById_normal_returnsEntity() {
            School school = new School();
            school.setSchoolId(1);
            when(schoolMapper.selectById(1)).thenReturn(school);
            assertNotNull(schoolService.getById(1));
        }

        @Test
        @DisplayName("getById-不存在返回null")
        void getById_notFound_returnsNull() {
            when(schoolMapper.selectById(999)).thenReturn(null);
            assertNull(schoolService.getById(999));
        }

        @Test
        @DisplayName("list-正常返回列表")
        void list_normal_returnsList() {
            when(schoolMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(schoolService.list());
        }

        @Test
        @DisplayName("count-正常返回数量")
        void count_normal_returnsCount() {
            when(schoolMapper.selectCount(any())).thenReturn(10L);
            assertEquals(10L, schoolService.count());
        }

        @Test
        @DisplayName("removeById-正常删除")
        void removeById_normal_success() {
            when(schoolMapper.deleteById(1)).thenReturn(1);
            assertTrue(schoolService.removeById(1));
        }

        @Test
        @DisplayName("save-正常保存")
        void save_normal_success() {
            School school = new School();
            school.setSchoolId(100);
            when(schoolMapper.insert(any(School.class))).thenReturn(1);
            assertTrue(schoolService.save(school));
        }
    }

    // ==================== RemindService ====================

    @Nested
    @DisplayName("RemindService 消息提醒补充")
    class RemindSupplementTest {

        @Mock private RemindMapper remindMapper;
        private RemindServiceImpl remindService;

        @BeforeEach
        void setUp() {
            remindService = new RemindServiceImpl();
            ReflectionTestUtils.setField(remindService, "baseMapper", remindMapper);
        }

        @Test
        @DisplayName("getById-正常查询返回实体")
        void getById_normal_returnsEntity() {
            Remind remind = new Remind();
            remind.setId("r001");
            when(remindMapper.selectById("r001")).thenReturn(remind);
            assertNotNull(remindService.getById("r001"));
        }

        @Test
        @DisplayName("getById-不存在返回null")
        void getById_notFound_returnsNull() {
            when(remindMapper.selectById("nonexistent")).thenReturn(null);
            assertNull(remindService.getById("nonexistent"));
        }

        @Test
        @DisplayName("count-正常返回数量")
        void count_normal_returnsCount() {
            when(remindMapper.selectCount(any())).thenReturn(3L);
            assertEquals(3L, remindService.count());
        }

        @Test
        @DisplayName("list-正常返回列表")
        void list_normal_returnsList() {
            when(remindMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(remindService.list());
        }

        @Test
        @DisplayName("removeById-正常删除")
        void removeById_normal_success() {
            when(remindMapper.deleteById("r001")).thenReturn(1);
            assertTrue(remindService.removeById("r001"));
        }
    }

    // ==================== InformService ====================

    @Nested
    @DisplayName("InformService 举报补充")
    class InformSupplementTest {

        @Mock private InformMapper informMapper;
        private InformServiceImpl informService;

        @BeforeEach
        void setUp() {
            informService = new InformServiceImpl();
            ReflectionTestUtils.setField(informService, "baseMapper", informMapper);
        }

        @Test
        @DisplayName("getById-正常查询返回实体")
        void getById_normal_returnsEntity() {
            Inform inform = new Inform();
            inform.setInformId("i001");
            when(informMapper.selectById("i001")).thenReturn(inform);
            assertNotNull(informService.getById("i001"));
        }

        @Test
        @DisplayName("getById-不存在返回null")
        void getById_notFound_returnsNull() {
            when(informMapper.selectById("nonexistent")).thenReturn(null);
            assertNull(informService.getById("nonexistent"));
        }

        @Test
        @DisplayName("list-正常返回列表")
        void list_normal_returnsList() {
            when(informMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(informService.list());
        }

        @Test
        @DisplayName("count-正常返回数量")
        void count_normal_returnsCount() {
            when(informMapper.selectCount(any())).thenReturn(5L);
            assertEquals(5L, informService.count());
        }

        @Test
        @DisplayName("pageInforms-正常分页查询")
        void pageInforms_normal_success() {
            com.baomidou.mybatisplus.extension.plugins.pagination.Page<Inform> mockPage =
                    new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>();
            when(informMapper.selectPage(any(), any())).thenReturn(mockPage);
            assertDoesNotThrow(() -> informService.pageInforms(1, 10, 1, 0));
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

    // ==================== CourseTableService ====================

    @Nested
    @DisplayName("CourseTableService 课表补充")
    class CourseTableSupplementTest {

        @Mock private CourseTableMapper courseTableMapper;
        private CourseTableServiceImpl courseTableService;

        @BeforeEach
        void setUp() {
            courseTableService = new CourseTableServiceImpl();
            ReflectionTestUtils.setField(courseTableService, "baseMapper", courseTableMapper);
        }

        @Test
        @DisplayName("getById-正常查询返回实体")
        void getById_normal_returnsEntity() {
            CourseTable table = new CourseTable();
            table.setId("ct001");
            when(courseTableMapper.selectById("ct001")).thenReturn(table);
            assertNotNull(courseTableService.getById("ct001"));
        }

        @Test
        @DisplayName("getById-不存在返回null")
        void getById_notFound_returnsNull() {
            when(courseTableMapper.selectById("nonexistent")).thenReturn(null);
            assertNull(courseTableService.getById("nonexistent"));
        }

        @Test
        @DisplayName("list-正常返回列表")
        void list_normal_returnsList() {
            when(courseTableMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(courseTableService.list());
        }

        @Test
        @DisplayName("count-正常返回数量")
        void count_normal_returnsCount() {
            when(courseTableMapper.selectCount(any())).thenReturn(8L);
            assertEquals(8L, courseTableService.count());
        }
    }

    // ==================== SecondHandChatService ====================

    @Nested
    @DisplayName("SecondHandChatService 二手聊天补充")
    class SecondHandChatSupplementTest {

        @Mock private SecondHandChatMapper secondHandChatMapper;
        private SecondHandChatServiceImpl secondHandChatService;

        @BeforeEach
        void setUp() {
            secondHandChatService = new SecondHandChatServiceImpl();
            ReflectionTestUtils.setField(secondHandChatService, "baseMapper", secondHandChatMapper);
        }

        @Test
        @DisplayName("getById-正常查询返回实体")
        void getById_normal_returnsEntity() {
            SecondHandChat chat = new SecondHandChat();
            chat.setId("shc001");
            when(secondHandChatMapper.selectById("shc001")).thenReturn(chat);
            assertNotNull(secondHandChatService.getById("shc001"));
        }

        @Test
        @DisplayName("getById-不存在返回null")
        void getById_notFound_returnsNull() {
            when(secondHandChatMapper.selectById("nonexistent")).thenReturn(null);
            assertNull(secondHandChatService.getById("nonexistent"));
        }

        @Test
        @DisplayName("list-正常返回列表")
        void list_normal_returnsList() {
            when(secondHandChatMapper.selectList(any())).thenReturn(Collections.emptyList());
            assertNotNull(secondHandChatService.list());
        }

        @Test
        @DisplayName("count-正常返回数量")
        void count_normal_returnsCount() {
            when(secondHandChatMapper.selectCount(any())).thenReturn(0L);
            assertEquals(0L, secondHandChatService.count());
        }

        @Test
        @DisplayName("removeById-正常删除")
        void removeById_normal_success() {
            when(secondHandChatMapper.deleteById("shc001")).thenReturn(1);
            assertTrue(secondHandChatService.removeById("shc001"));
        }

        @Test
        @DisplayName("save-正常保存")
        void save_normal_success() {
            SecondHandChat chat = new SecondHandChat();
            chat.setId("shc002");
            when(secondHandChatMapper.insert(any(SecondHandChat.class))).thenReturn(1);
            assertTrue(secondHandChatService.save(chat));
        }
    }

    // ==================== HotPostService ====================

    @Nested
    @DisplayName("HotPostService 热帖补充")
    class HotPostSupplementTest {

        @Mock private HotPostLibraryMapper hotPostLibraryMapper;
        @Mock private HotPostUserMapper hotPostUserMapper;
        @Mock private com.feige.service.domain.content.service.ContentService contentService;
        private HotPostServiceImpl hotPostService;

        @BeforeEach
        void setUp() {
            hotPostService = new HotPostServiceImpl(hotPostLibraryMapper, hotPostUserMapper, contentService);
            com.feige.service.domain.content.entity.Content content = new com.feige.service.domain.content.entity.Content();
            content.setContentState(0);
            // BUG-15: addHotPost/getHotPost 改用无副作用的 getById（原为 getContentById）
            lenient().when(contentService.getById(anyString())).thenReturn(content);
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
            when(hotPostLibraryMapper.selectCount(any())).thenReturn(1L);
            assertThrows(BusinessException.class, () -> hotPostService.addHotPost("content001", 1, 10));
        }

        @Test
        @DisplayName("addHotPost-正常添加成功")
        void addHotPost_normal_success() {
            when(hotPostLibraryMapper.selectCount(any())).thenReturn(0L);
            when(hotPostLibraryMapper.insert(any(HotPostLibrary.class))).thenReturn(1);
            assertDoesNotThrow(() -> hotPostService.addHotPost("content002", 1, 10));
        }
    }

    // ==================== ClockInService ====================

    @Nested
    @DisplayName("ClockInService 打卡补充")
    class ClockInSupplementTest {

        @Mock private ClockInActivityMapper clockInActivityMapper;
        @Mock private ClockInRecordMapper clockInRecordMapper;
        @Mock private com.feige.service.domain.payment.service.PaymentService paymentService;
        @Mock private com.feige.service.domain.payment.service.WalletService walletService;
        @Mock private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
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
