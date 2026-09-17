package com.feige.service;

import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.entity.HotPostLibrary;
import com.feige.service.domain.content.entity.Inform;
import com.feige.service.domain.content.mapper.HotPostLibraryMapper;
import com.feige.service.domain.content.mapper.HotPostUserMapper;
import com.feige.service.domain.content.mapper.InformMapper;
import com.feige.service.domain.content.service.impl.HotPostServiceImpl;
import com.feige.service.domain.content.service.impl.InformServiceImpl;
import com.feige.service.domain.social.entity.ClockInActivity;
import com.feige.service.domain.social.mapper.ClockInActivityMapper;
import com.feige.service.domain.social.mapper.ClockInRecordMapper;
import com.feige.service.domain.social.service.impl.ClockInServiceImpl;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Service层补充测试 — 只测试项目自有业务逻辑
 *
 * 说明: 原文件中的 MyBatis-Plus 框架透传用例(getById/count/list/save/removeById
 * 等未被子类重写的基类方法)已移除 — 它们不执行任何项目源码行, 属于框架回声测试。
 *
 * 覆盖(全部为项目自有方法):
 *  - InformService: 分页/处理举报
 *  - HotPostService: 热帖查询/添加热帖
 *  - ClockInService: 活动详情/列表/创建校验
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class ServiceSupplementTest extends MybatisPlusTestBase {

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
            when(hotPostLibraryMapper.selectCount(any())).thenReturn(1L);
            assertThrows(BusinessException.class, () -> hotPostService.addHotPost("content001", 1, 10));
        }

        @Test
        @DisplayName("addHotPost-正常添加成功")
        void addHotPost_normal_success() {
            when(hotPostLibraryMapper.selectCount(any())).thenReturn(0L);
            when(hotPostLibraryMapper.insert(any(HotPostLibrary.class))).thenReturn(1);
            assertDoesNotThrow(() -> hotPostService.addHotPost("content002", 1, 10));
            verify(hotPostLibraryMapper).insert(any(HotPostLibrary.class));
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
        @Mock private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
        private ClockInServiceImpl clockInService;

        @BeforeEach
        void setUp() {
            clockInService = new ClockInServiceImpl(clockInActivityMapper, clockInRecordMapper,
                    paymentService, walletService, redisTemplate);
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
