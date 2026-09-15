package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.rating.entity.RatingCategory;
import com.feige.service.domain.rating.entity.RatingLike;
import com.feige.service.domain.rating.entity.RatingObject;
import com.feige.service.domain.social.entity.UserRating;
import com.feige.service.domain.rating.mapper.RatingCategoryMapper;
import com.feige.service.domain.rating.mapper.RatingLikeMapper;
import com.feige.service.domain.rating.mapper.RatingObjectMapper;
import com.feige.service.domain.social.service.UserRatingService;
import com.feige.service.domain.rating.service.impl.RatingServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.*;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 评分系统服务单元测试 — 纯Mockito @InjectMocks
 *
 * 覆盖核心业务逻辑:
 *  - createCategory: 参数校验/字段初始化
 *  - deleteCategory: 不存在校验/权限校验(创建者or管理员)/CAS软删除
 *  - getObjectDetail: 不存在校验/原子浏览量递增
 *  - createObject: 字段初始化
 *  - rate: 参数校验/分数范围/幂等防重/CAS唯一约束兜底/聚合更新
 *  - likeRating: 评分不存在/已点赞/已点踩切换点赞/首次点赞
 *  - dislikeRating: 已点踩/已点赞切换点踩/首次点踩
 *  - searchByCourseOrTeacher: 关键词搜索
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class RatingServiceUnitTest extends MybatisPlusTestBase {

    @Mock private RatingCategoryMapper ratingCategoryMapper;
    @Mock private RatingObjectMapper ratingObjectMapper;
    @Mock private UserRatingService userRatingService;
    @Mock private RatingLikeMapper ratingLikeMapper;
    // A-4修复(dim-consistency): 点赞/点踩并发防重守卫依赖
    @Mock private org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;
    @Mock private org.springframework.data.redis.core.ValueOperations<String, String> valueOperations;

    private RatingServiceImpl ratingService;

    @BeforeEach
    void setUp() {
        // 初始化 MyBatis-Plus Lambda 缓存，防止 LambdaUpdateWrapper 报 can not find lambda cache
        com.baomidou.mybatisplus.core.MybatisConfiguration configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        org.apache.ibatis.builder.MapperBuilderAssistant assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "");
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, RatingLike.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, RatingCategory.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, RatingObject.class);
        // 手动创建实例确保依赖正确注入
        ratingService = new RatingServiceImpl(ratingObjectMapper, userRatingService, ratingLikeMapper, stringRedisTemplate);
        ReflectionTestUtils.setField(ratingService, "baseMapper", ratingCategoryMapper);
        // selectOne 和 list 内部调用 selectList (default 方法 fallback)
        lenient().when(ratingCategoryMapper.selectList(any())).thenReturn(java.util.Collections.emptyList());
        // A-4修复: 默认放行并发守卫（守卫专项用例在 LikeGuardTests 单独覆盖）
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(anyString(), anyString(), any(java.time.Duration.class)))
                .thenReturn(true);
    }

    // ==================== createCategory ====================

    @Nested
    @DisplayName("createCategory 创建评分分类")
    class CreateCategoryTests {

        @Test
        @DisplayName("schoolId为null时抛出异常")
        void nullSchoolId_throwsException() {
            RatingCategory category = new RatingCategory();
            category.setCategoryName("测试分类");
            // schoolId为null

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.createCategory(category, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("分类名称为空时抛出异常")
        void emptyName_throwsException() {
            RatingCategory category = new RatingCategory();
            category.setSchoolId(1);
            category.setCategoryName(""); // 空名称

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.createCategory(category, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常创建: 设置创建者/状态/时间戳")
        void normalCreate_success() {
            RatingCategory category = new RatingCategory();
            category.setSchoolId(1);
            category.setCategoryName("教师评价");
            category.setCategoryIcon("icon.png");

            when(ratingCategoryMapper.insert(any(RatingCategory.class))).thenReturn(1);

            RatingCategory result = ratingService.createCategory(category, "user001");

            assertNotNull(result);
            assertEquals("user001", result.getCreatorId());
            assertEquals(1, result.getStatus());
            assertNotNull(result.getCreateTime());
            assertNotNull(result.getUpdateTime());
            verify(ratingCategoryMapper).insert(any(RatingCategory.class));
        }
    }

    // ==================== deleteCategory ====================

    @Nested
    @DisplayName("deleteCategory 删除评分分类")
    class DeleteCategoryTests {

        @Test
        @DisplayName("分类不存在时抛出NOT_FOUND")
        void notFound_throwsException() {
            when(ratingCategoryMapper.selectById(1L)).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.deleteCategory(1L, "user001", false));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("非创建者非管理员删除时抛出FORBIDDEN")
        void notOwner_notAdmin_throwsForbidden() {
            RatingCategory cat = new RatingCategory();
            cat.setId(1L);
            cat.setCreatorId("creator001");

            when(ratingCategoryMapper.selectById(1L)).thenReturn(cat);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.deleteCategory(1L, "user002", false)); // 非创建者非管理员
            assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("创建者可以删除自己的分类")
        void owner_canDelete() {
            RatingCategory cat = new RatingCategory();
            cat.setId(1L);
            cat.setCreatorId("user001");

            when(ratingCategoryMapper.selectById(1L)).thenReturn(cat);
            when(ratingCategoryMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> ratingService.deleteCategory(1L, "user001", false));
            verify(ratingCategoryMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("管理员可以删除任何分类")
        void admin_canDeleteAny() {
            RatingCategory cat = new RatingCategory();
            cat.setId(1L);
            cat.setCreatorId("creator001"); // 别人创建的

            when(ratingCategoryMapper.selectById(1L)).thenReturn(cat);
            when(ratingCategoryMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> ratingService.deleteCategory(1L, "admin001", true));
            verify(ratingCategoryMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("creatorId为null时非管理员不能删除")
        void nullCreator_notAdmin_throwsForbidden() {
            RatingCategory cat = new RatingCategory();
            cat.setId(1L);
            cat.setCreatorId(null); // 创建者为null

            when(ratingCategoryMapper.selectById(1L)).thenReturn(cat);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.deleteCategory(1L, "user001", false));
            assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        }
    }

    // ==================== getObjectDetail ====================

    @Nested
    @DisplayName("getObjectDetail 获取评分对象详情")
    class GetObjectDetailTests {

        @Test
        @DisplayName("对象不存在时抛出NOT_FOUND")
        void notFound_throwsException() {
            when(ratingObjectMapper.selectById(1L)).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.getObjectDetail(1L));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("正常获取: 浏览量原子递增+1")
        void normalGet_incrementsViewCount() {
            RatingObject obj = new RatingObject();
            obj.setId(1L);
            obj.setObjectName("测试课程");
            obj.setViewCount(10);

            when(ratingObjectMapper.selectById(1L)).thenReturn(obj);
            when(ratingObjectMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            RatingObject result = ratingService.getObjectDetail(1L);

            assertNotNull(result);
            assertEquals(11, result.getViewCount()); // 内存中+1
            verify(ratingObjectMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("viewCount为null时安全处理为1")
        void nullViewCount_treatedAsOne() {
            RatingObject obj = new RatingObject();
            obj.setId(1L);
            obj.setViewCount(null);

            when(ratingObjectMapper.selectById(1L)).thenReturn(obj);
            when(ratingObjectMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            RatingObject result = ratingService.getObjectDetail(1L);
            assertEquals(1, result.getViewCount());
        }
    }

    // ==================== createObject ====================

    @Test
    @DisplayName("createObject: 正常创建时初始化评分/浏览量/状态字段")
    void createObject_initializesFields() {
        RatingObject obj = new RatingObject();
        obj.setObjectName("测试课程");
        obj.setSchoolId(1);

        when(ratingObjectMapper.insert(any(RatingObject.class))).thenReturn(1);

        RatingObject result = ratingService.createObject(obj, "user001");

        assertNotNull(result);
        assertEquals("user001", result.getCreatorId());
        assertEquals(1, result.getStatus());
        assertEquals(0.0, result.getAverageScore());
        assertEquals(0, result.getRatingCount());
        assertEquals(0, result.getViewCount());
        assertNotNull(result.getCreateTime());
        verify(ratingObjectMapper).insert(any(RatingObject.class));
    }

    // ==================== rate ====================

    @Nested
    @DisplayName("rate 用户评分")
    class RateTests {

        @Test
        @DisplayName("objectId为null时抛出异常")
        void nullObjectId_throwsException() {
            UserRating rating = new UserRating();
            rating.setScore(8.0);
            // objectId为null

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.rate(rating, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("score为null时抛出异常")
        void nullScore_throwsException() {
            UserRating rating = new UserRating();
            rating.setObjectId(1L);
            // score为null

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.rate(rating, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("分数超过10时抛出异常")
        void scoreTooHigh_throwsException() {
            UserRating rating = new UserRating();
            rating.setObjectId(1L);
            rating.setScore(11.0);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.rate(rating, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("0-10"));
        }

        @Test
        @DisplayName("分数小于0时抛出异常")
        void scoreNegative_throwsException() {
            UserRating rating = new UserRating();
            rating.setObjectId(1L);
            rating.setScore(-1.0);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.rate(rating, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
        }

        @Test
        void objectNotFound_throwsException() {
            UserRating rating = new UserRating();
            rating.setObjectId(404L);
            rating.setScore(8.0);
            when(ratingObjectMapper.selectById(404L)).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.rate(rating, "user001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
            verify(userRatingService, never()).save(any(UserRating.class));
        }

        @Test
        @DisplayName("已评分过(幂等校验)时抛出异常")
        void alreadyRated_throwsException() {
            UserRating rating = new UserRating();
            rating.setObjectId(1L);
            rating.setScore(8.0);

            UserRating existing = new UserRating();
            existing.setId(1L);
            RatingObject object = new RatingObject();
            object.setId(1L);
            object.setStatus(1);
            when(ratingObjectMapper.selectById(1L)).thenReturn(object);
            when(userRatingService.getByObjectAndUser(any(), any())).thenReturn(existing);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.rate(rating, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("重复评分"));
        }

        @Test
        @DisplayName("正常评分: 插入记录+聚合更新对象平均分")
        void normalRate_success() {
            UserRating rating = new UserRating();
            rating.setObjectId(1L);
            rating.setScore(8.5);

            RatingObject object = new RatingObject();
            object.setId(1L);
            object.setSchoolId(1);
            object.setStatus(1);
            when(ratingObjectMapper.selectById(1L)).thenReturn(object);

            when(userRatingService.getByObjectAndUser(any(), any())).thenReturn(null); // 未评过
            doNothing().when(userRatingService).save(any(UserRating.class));

            // 模拟聚合查询结果
            Map<String, Object> agg = new HashMap<>();
            agg.put("avg_score", 8.5);
            agg.put("cnt", 1L);
            when(userRatingService.getScoreAggregate(any())).thenReturn(agg);

            when(ratingObjectMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            UserRating result = ratingService.rate(rating, "user001");

            assertNotNull(result);
            assertEquals("user001", result.getUserId());
            assertEquals(1, result.getStatus());
            assertEquals(0, result.getLikeCount());

            // 验证聚合更新被调用
            verify(ratingObjectMapper).update(isNull(), any(Wrapper.class));
        }

        @Test
        @DisplayName("并发评分触发唯一约束(DuplicateKeyException)时抛出重复评分异常")
        void concurrentRate_duplicateKey_throwsException() {
            UserRating rating = new UserRating();
            rating.setObjectId(1L);
            rating.setScore(8.0);
            RatingObject object = new RatingObject();
            object.setId(1L);
            object.setStatus(1);
            when(ratingObjectMapper.selectById(1L)).thenReturn(object);

            when(userRatingService.getByObjectAndUser(any(), any())).thenReturn(null); // 先查没有
            doThrow(new org.springframework.dao.DuplicateKeyException("Duplicate"))
                    .when(userRatingService).save(any(UserRating.class));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.rate(rating, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("重复评分"));
        }

        @Test
        @DisplayName("聚合查询返回空列表时平均分设为0")
        void emptyAggregation_avgIsZero() {
            UserRating rating = new UserRating();
            rating.setObjectId(1L);
            rating.setScore(8.0);
            RatingObject object = new RatingObject();
            object.setId(1L);
            object.setStatus(1);
            when(ratingObjectMapper.selectById(1L)).thenReturn(object);

            when(userRatingService.getByObjectAndUser(any(), any())).thenReturn(null);
            doNothing().when(userRatingService).save(any(UserRating.class));
            when(userRatingService.getScoreAggregate(any())).thenReturn(null);
            when(ratingObjectMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            assertDoesNotThrow(() -> ratingService.rate(rating, "user001"));
            verify(ratingObjectMapper).update(isNull(), any(Wrapper.class));
        }
    }

    // ==================== likeRating ====================

    @Nested
    @DisplayName("likeRating 点赞评分")
    class LikeRatingTests {

        @Test
        @DisplayName("评分不存在时抛出NOT_FOUND")
        void ratingNotFound_throwsException() {
            when(userRatingService.getById(1L)).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.likeRating(1L, "user001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("已点赞过时抛出异常")
        void alreadyLiked_throwsException() {
            UserRating rating = new UserRating();
            rating.setId(1L);

            RatingLike existing = new RatingLike();
            existing.setIsDislike(0); // 已点赞

            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(existing);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.likeRating(1L, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已点赞"));
        }

        @Test
        @DisplayName("已点踩→切换为点赞: 更新like+1")
        void dislikeToLike_switchesAndIncrements() {
            UserRating rating = new UserRating();
            rating.setId(1L);

            RatingLike existing = new RatingLike();
            existing.setIsDislike(1); // 已点踩
            existing.setId("100");

            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(existing);
            // 源码使用 update(null, LambdaUpdateWrapper) 而非 updateById
            doReturn(1).when(ratingLikeMapper).update(isNull(), any());
            doNothing().when(userRatingService).incrementLikeCount(any());

            assertDoesNotThrow(() -> ratingService.likeRating(1L, "user001"));

            // 验证 CAS update 被调用（从点踩切换为点赞）
            verify(ratingLikeMapper).update(isNull(), any());
            // 验证点赞数+1
            verify(userRatingService).incrementLikeCount(any());
        }

        @Test
        @DisplayName("首次点赞: 插入记录+like_count+1")
        void firstLike_insertsAndIncrements() {
            UserRating rating = new UserRating();
            rating.setId(1L);

            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(null); // 无记录
            doReturn(1).when(ratingLikeMapper).insert((RatingLike) any());
            doNothing().when(userRatingService).incrementLikeCount(any());

            assertDoesNotThrow(() -> ratingService.likeRating(1L, "user001"));

            verify(ratingLikeMapper).insert(argThat((RatingLike like) ->
                    like.getUserId().equals("user001") && like.getIsDislike() == 0));
            verify(userRatingService).incrementLikeCount(any());
        }

        @Test
        @DisplayName("并发点赞触发唯一约束时抛出已点赞异常")
        void concurrentLike_duplicateKey_throwsException() {
            UserRating rating = new UserRating();
            rating.setId(1L);

            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(null);
            when(ratingLikeMapper.insert(any(RatingLike.class)))
                    .thenThrow(new org.springframework.dao.DuplicateKeyException("Duplicate"));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.likeRating(1L, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已点赞"));
        }
    }

    // ==================== dislikeRating ====================

    @Nested
    @DisplayName("dislikeRating 点踩评分")
    class DislikeRatingTests {

        @Test
        @DisplayName("评分不存在时抛出NOT_FOUND")
        void ratingNotFound_throwsException() {
            when(userRatingService.getById(1L)).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.dislikeRating(1L, "user001"));
            assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("已点踩过时抛出异常")
        void alreadyDisliked_throwsException() {
            UserRating rating = new UserRating();
            rating.setId(1L);

            RatingLike existing = new RatingLike();
            existing.setIsDislike(1); // 已点踩

            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(existing);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.dislikeRating(1L, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已点踩"));
        }

        @Test
        @DisplayName("已点赞→切换为点踩: like_count-1(不低于0)")
        void likeToDislike_switchesAndDecrements() {
            UserRating rating = new UserRating();
            rating.setId(1L);

            RatingLike existing = new RatingLike();
            existing.setIsDislike(0); // 已点赞

            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(existing);
            doReturn(1).when(ratingLikeMapper).updateById((RatingLike) any());
            assertDoesNotThrow(() -> ratingService.dislikeRating(1L, "user001"));

            // 验证点赞被切换为点踩
            verify(ratingLikeMapper).update(isNull(), argThat((Wrapper<RatingLike> wrapper) -> wrapper != null));
            // 点踩不再修改点赞数，避免将 like_count 错误地当作净互动数
            verify(userRatingService, never()).decrementLikeCount(any());
        }

        @Test
        @DisplayName("首次点踩: 插入记录(不修改like_count)")
        void firstDislike_insertsOnly() {
            UserRating rating = new UserRating();
            rating.setId(1L);

            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(null);
            doReturn(1).when(ratingLikeMapper).insert((RatingLike) any());

            assertDoesNotThrow(() -> ratingService.dislikeRating(1L, "user001"));

            verify(ratingLikeMapper).insert(argThat((RatingLike like) ->
                    like.getUserId().equals("user001") && like.getIsDislike() == 1));
            // 首次点踩不修改like_count
            verify(userRatingService, never()).decrementLikeCount(any());
        }

        @Test
        @DisplayName("并发点踩触发唯一约束时抛出已点踩异常")
        void concurrentDislike_duplicateKey_throwsException() {
            UserRating rating = new UserRating();
            rating.setId(1L);

            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(null);
            when(ratingLikeMapper.insert(any(RatingLike.class)))
                    .thenThrow(new org.springframework.dao.DuplicateKeyException("Duplicate"));

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.dislikeRating(1L, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已点踩"));
        }
    }

    // ==================== A-4修复: 点赞/点踩并发守卫 ====================

    @Nested
    @DisplayName("点赞并发守卫(Redis SETNX, 无唯一索引的代码级缓解)")
    class LikeGuardTests {

        @Test
        @DisplayName("并发点赞守卫生效: SETNX失败判定重复点赞, 不插入不计数")
        void like_guardHeld_rejectsAsDuplicate() {
            UserRating rating = new UserRating();
            rating.setId(1L);
            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(null); // 无DB行(并发窗口)
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(java.time.Duration.class)))
                    .thenReturn(false); // 他请求持守卫在途

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.likeRating(1L, "user001"));
            assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("已点赞"));
            // 关键断言: 不落行、不计数（双行插入 + like_count 双计被拦下）
            verify(ratingLikeMapper, never()).insert(any(RatingLike.class));
            verify(userRatingService, never()).incrementLikeCount(any());
        }

        @Test
        @DisplayName("并发电踩守卫生效: SETNX失败判定重复点踩, 不插入")
        void dislike_guardHeld_rejectsAsDuplicate() {
            UserRating rating = new UserRating();
            rating.setId(1L);
            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(null);
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(java.time.Duration.class)))
                    .thenReturn(false);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ratingService.dislikeRating(1L, "user001"));
            assertTrue(ex.getMessage().contains("已点踩"));
            verify(ratingLikeMapper, never()).insert(any(RatingLike.class));
        }

        @Test
        @DisplayName("守卫键口径: rating:like:{ratingId}:{userId}, TTL 30天")
        void guardKey_andTtl_matchConvention() {
            UserRating rating = new UserRating();
            rating.setId(1L);
            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(null);
            doReturn(1).when(ratingLikeMapper).insert((RatingLike) any());
            doNothing().when(userRatingService).incrementLikeCount(any());

            assertDoesNotThrow(() -> ratingService.likeRating(1L, "user001"));

            verify(valueOperations).setIfAbsent(eq("rating:like:1:user001"), eq("1"),
                    eq(java.time.Duration.ofDays(30)));
        }

        @Test
        @DisplayName("Redis异常时降级放行保持原行为: 照常插入并计数")
        void redisDown_degradesToOriginalBehavior() {
            UserRating rating = new UserRating();
            rating.setId(1L);
            when(userRatingService.getById(1L)).thenReturn(rating);
            when(ratingLikeMapper.selectOne(any(Wrapper.class))).thenReturn(null);
            // Redis 不可用: opsForValue 本身抛异常 → 降级放行（可用性优先）
            when(stringRedisTemplate.opsForValue()).thenThrow(new RuntimeException("redis down"));
            doReturn(1).when(ratingLikeMapper).insert((RatingLike) any());
            doNothing().when(userRatingService).incrementLikeCount(any());

            assertDoesNotThrow(() -> ratingService.likeRating(1L, "user001"));
            verify(ratingLikeMapper).insert(any(RatingLike.class));
            verify(userRatingService).incrementLikeCount(any());
        }
    }

    // ==================== getCategoryList ====================

    @Test
    @DisplayName("getCategoryList: 查询指定学校启用的分类列表")
    void getCategoryList_success() {
        RatingCategory cat = new RatingCategory();
        cat.setId(1L);
        cat.setCategoryName("教师评价");
        cat.setStatus(1);

        when(ratingCategoryMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(cat));

        List<RatingCategory> result = ratingService.getCategoryList(1);

        assertNotNull(result);
        assertEquals(1, result.size());
        verify(ratingCategoryMapper).selectList(any(Wrapper.class));
    }

    // ==================== getObjectList ====================

    @Test
    @DisplayName("getObjectList: 按学校+分类+关键词查询对象")
    void getObjectList_withKeyword_success() {
        RatingObject obj = new RatingObject();
        obj.setId(1L);
        obj.setObjectName("高等数学");

        when(ratingObjectMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(obj));

        List<RatingObject> result = ratingService.getObjectList(1, 5L, "数学");

        assertNotNull(result);
        assertEquals(1, result.size());
        verify(ratingObjectMapper).selectList(any(Wrapper.class));
    }

    @Test
    @DisplayName("getObjectList: 无关键词无分类时返回全部")
    void getObjectList_noFilter_success() {
        when(ratingObjectMapper.selectList(any(Wrapper.class)))
                .thenReturn(Collections.emptyList());

        List<RatingObject> result = ratingService.getObjectList(1, null, null);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    // ==================== getRatingList ====================

    @Test
    @DisplayName("getRatingList: 按点赞数降序查询评分列表")
    void getRatingList_success() {
        UserRating r1 = new UserRating();
        r1.setId(1L);
        r1.setLikeCount(10);

        Page<UserRating> page = new Page<>(1, 50);
        page.setRecords(List.of(r1));
        when(userRatingService.pageByObject(eq(1L), eq(1), eq(50))).thenReturn(page);

        List<UserRating> result = ratingService.getRatingList(1L);

        assertNotNull(result);
        assertEquals(1, result.size());
        verify(userRatingService).pageByObject(1L, 1, 50);
    }

    // ==================== searchByCourseOrTeacher ====================

    @Test
    @DisplayName("searchByCourseOrTeacher: 有关键词时按名称或描述模糊搜索")
    void searchWithKeyword_success() {
        RatingObject obj = new RatingObject();
        obj.setId(1L);
        obj.setObjectName("线性代数");
        obj.setDescription("张老师");

        Page<RatingObject> page = new Page<>(1, 100);
        page.setRecords(List.of(obj));
        when(ratingObjectMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        List<RatingObject> result = ratingService.searchByCourseOrTeacher("张老师", 1);

        assertNotNull(result);
        assertEquals(1, result.size());
        verify(ratingObjectMapper).selectPage(any(Page.class), any(Wrapper.class));
    }

    @Test
    @DisplayName("searchByCourseOrTeacher: 无关键词时返回全部启用对象")
    void searchNoKeyword_returnsAll() {
        Page<RatingObject> page = new Page<>(1, 100);
        page.setRecords(Collections.emptyList());
        when(ratingObjectMapper.selectPage(any(Page.class), any(Wrapper.class))).thenReturn(page);

        List<RatingObject> result = ratingService.searchByCourseOrTeacher("", 1);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }
}
