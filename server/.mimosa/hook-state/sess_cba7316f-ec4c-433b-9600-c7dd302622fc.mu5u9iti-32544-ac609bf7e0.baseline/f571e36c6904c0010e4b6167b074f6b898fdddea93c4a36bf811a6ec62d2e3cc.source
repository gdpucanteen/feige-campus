package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.rating.entity.RatingCategory;
import com.feige.service.domain.rating.entity.RatingLike;
import com.feige.service.domain.rating.entity.RatingObject;
import com.feige.service.domain.rating.mapper.RatingCategoryMapper;
import com.feige.service.domain.rating.mapper.RatingLikeMapper;
import com.feige.service.domain.rating.mapper.RatingObjectMapper;
import com.feige.service.domain.rating.service.impl.RatingServiceImpl;
import com.feige.service.domain.social.entity.UserRating;
import com.feige.service.domain.social.service.UserRatingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * RatingServiceImpl 剩余缺口覆盖
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RatingServiceImplCoverage2Test extends MybatisPlusTestBase {
    @Mock private RatingObjectMapper ratingObjectMapper;
    @Mock private UserRatingService userRatingService;
    @Mock private RatingLikeMapper ratingLikeMapper;
    @Mock private RatingCategoryMapper ratingCategoryMapper;
    @Mock private org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;
    @Mock private org.springframework.data.redis.core.ValueOperations<String, String> valueOperations;

    private RatingServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new RatingServiceImpl(ratingObjectMapper, userRatingService, ratingLikeMapper, stringRedisTemplate));
        ReflectionTestUtils.setField(service, "baseMapper", ratingCategoryMapper);
        // A-4修复: 默认放行点赞并发守卫（本文件不针对守卫做专项断言）
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.setIfAbsent(anyString(), anyString(), any(java.time.Duration.class)))
                .thenReturn(true);
    }

    private RatingObject obj(Long id) {
        return new RatingObject().setId(id).setSchoolId(1).setStatus(1).setObjectName("name")
                .setDescription("desc").setViewCount(5);
    }

    @Test
    void createCategory_validationAndSuccess() {
        assertThrows(BusinessException.class, () -> service.createCategory(new RatingCategory(), "u"));
        assertThrows(BusinessException.class,
                () -> service.createCategory(new RatingCategory().setSchoolId(1), "u"));
        RatingCategory cat = new RatingCategory().setSchoolId(1).setCategoryName("美食");
        when(service.save(cat)).thenReturn(true);
        assertEquals(1, service.createCategory(cat, "u").getStatus());
    }

    @Test
    void deleteCategory_branches() {
        doReturn(null).when(service).getById(1L);
        assertThrows(BusinessException.class, () -> service.deleteCategory(1L, "u", false));
        doReturn(new RatingCategory().setCreatorId("other")).when(service).getById(1L);
        assertThrows(BusinessException.class, () -> service.deleteCategory(1L, "u", false));
        doReturn(new RatingCategory().setCreatorId("u")).when(service).getById(1L);
        service.deleteCategory(1L, "u", false);
        doReturn(new RatingCategory().setCreatorId("other")).when(service).getById(1L);
        service.deleteCategory(1L, "admin", true);
        verify(service, times(2)).update(any());
    }

    @Test
    void getObjectList_branches() {
        when(ratingObjectMapper.selectList(any())).thenReturn(List.of(obj(1L)));
        assertEquals(1, service.getObjectList(1, null, null).size());
        assertEquals(1, service.getObjectList(1, 2L, "kw").size());
    }

    @Test
    void getObjectListPage_branches() {
        when(ratingObjectMapper.selectPage(any(), any())).thenReturn(new Page<RatingObject>(1, 10));
        assertNotNull(service.getObjectListPage(1, null, null, 1, 10));
        assertNotNull(service.getObjectListPage(1, 2L, "kw", 1, 10));
    }

    @Test
    void getObjectDetail_branches() {
        when(ratingObjectMapper.selectById(1L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.getObjectDetail(1L));
        when(ratingObjectMapper.selectById(2L)).thenReturn(obj(2L).setViewCount(null));
        RatingObject detail = service.getObjectDetail(2L);
        assertEquals(1, detail.getViewCount());
        verify(ratingObjectMapper).update(isNull(), any());
    }

    @Test
    void createObject_initializesFields() {
        RatingObject o = new RatingObject();
        when(ratingObjectMapper.insert(o)).thenReturn(1);
        RatingObject saved = service.createObject(o, "u");
        assertEquals(1, saved.getStatus());
        assertEquals(0, saved.getRatingCount());
        assertEquals(0.0, saved.getAverageScore());
    }

    @Test
    void rate_validationBranches() {
        assertThrows(BusinessException.class, () -> service.rate(new UserRating(), "u"));
        assertThrows(BusinessException.class,
                () -> service.rate(new UserRating().setObjectId(1L).setScore(11.0), "u"));
        assertThrows(BusinessException.class,
                () -> service.rate(new UserRating().setObjectId(1L).setScore(-1.0), "u"));
        when(ratingObjectMapper.selectById(1L)).thenReturn(null);
        assertThrows(BusinessException.class,
                () -> service.rate(new UserRating().setObjectId(1L).setScore(5.0), "u"));
        when(ratingObjectMapper.selectById(1L)).thenReturn(obj(1L).setStatus(0));
        assertThrows(BusinessException.class,
                () -> service.rate(new UserRating().setObjectId(1L).setScore(5.0), "u"));
        when(ratingObjectMapper.selectById(1L)).thenReturn(obj(1L));
        when(userRatingService.getByObjectAndUser(1L, "u")).thenReturn(new UserRating());
        assertThrows(BusinessException.class,
                () -> service.rate(new UserRating().setObjectId(1L).setScore(5.0), "u"));
    }

    @Test
    void rate_successAndDuplicateKey() {
        when(ratingObjectMapper.selectById(1L)).thenReturn(obj(1L));
        when(userRatingService.getByObjectAndUser(1L, "u")).thenReturn(null);
        UserRating rating = new UserRating().setObjectId(1L).setScore(8.0);
        service.rate(rating, "u");
        assertEquals("u", rating.getUserId());
        verify(userRatingService).save(rating);
        verify(ratingObjectMapper).update(isNull(), any());

        when(ratingObjectMapper.selectById(2L)).thenReturn(obj(2L));
        when(userRatingService.getByObjectAndUser(2L, "u")).thenReturn(null);
        doThrow(new DuplicateKeyException("dup")).when(userRatingService).save(any(UserRating.class));
        assertThrows(BusinessException.class,
                () -> service.rate(new UserRating().setObjectId(2L).setScore(5.0), "u"));
    }

    @Test
    void ratingListAndPageCaps() {
        when(userRatingService.pageByObject(1L, 1, 50)).thenReturn(
                new Page<UserRating>(1, 50).setRecords(List.of(new UserRating())));
        assertEquals(1, service.getRatingList(1L).size());
        when(userRatingService.pageByObject(1L, 1, 1000)).thenReturn(new Page<UserRating>(1, 100));
        service.getRatingListPage(1L, 1, 1000);
        verify(userRatingService).pageByObject(1L, 1, 100);
    }

    @Test
    void likeRating_branches() {
        when(userRatingService.getById(1L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.likeRating(1L, "u"));
        UserRating r = new UserRating().setId(1L).setSchoolId(1);
        when(userRatingService.getById(1L)).thenReturn(r);
        RatingLike dislike = new RatingLike().setId("11").setIsDislike(1);
        when(ratingLikeMapper.selectOne(any())).thenReturn(dislike);
        when(ratingLikeMapper.update(isNull(), any())).thenReturn(1);
        service.likeRating(1L, "u");
        verify(userRatingService).incrementLikeCount(1L);
        when(ratingLikeMapper.update(isNull(), any())).thenReturn(0);
        service.likeRating(1L, "u");
        RatingLike like = new RatingLike().setId("12").setIsDislike(0);
        when(ratingLikeMapper.selectOne(any())).thenReturn(like);
        assertThrows(BusinessException.class, () -> service.likeRating(1L, "u"));
        when(ratingLikeMapper.selectOne(any())).thenReturn(null);
        when(ratingLikeMapper.insert(any(RatingLike.class))).thenReturn(1);
        service.likeRating(1L, "u");
        when(ratingLikeMapper.insert(any(RatingLike.class))).thenThrow(new DuplicateKeyException("dup"));
        // DIMC-06修复(V50): 唯一索引落地后 DuplicateKey = 并发已插入，幂等成功且不重复计数
        //（此前点踩切换 +1、首次点赞 +1，共 2 次；幂等命中不追加）
        assertDoesNotThrow(() -> service.likeRating(1L, "u"));
        verify(userRatingService, times(2)).incrementLikeCount(1L);
    }

    @Test
    void dislikeRating_branches() {
        when(userRatingService.getById(1L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.dislikeRating(1L, "u"));
        UserRating r = new UserRating().setId(1L).setSchoolId(1);
        when(userRatingService.getById(1L)).thenReturn(r);
        RatingLike dislike = new RatingLike().setId("11").setIsDislike(1);
        when(ratingLikeMapper.selectOne(any())).thenReturn(dislike);
        assertThrows(BusinessException.class, () -> service.dislikeRating(1L, "u"));
        RatingLike like = new RatingLike().setId("12").setIsDislike(0);
        when(ratingLikeMapper.selectOne(any())).thenReturn(like);
        when(ratingLikeMapper.update(isNull(), any())).thenReturn(1);
        service.dislikeRating(1L, "u");
        verify(userRatingService).decrementLikeCount(1L);
        when(ratingLikeMapper.update(isNull(), any())).thenReturn(0);
        service.dislikeRating(1L, "u");
        when(ratingLikeMapper.selectOne(any())).thenReturn(null);
        when(ratingLikeMapper.insert(any(RatingLike.class))).thenReturn(1);
        service.dislikeRating(1L, "u");
        when(ratingLikeMapper.insert(any(RatingLike.class))).thenThrow(new DuplicateKeyException("dup"));
        // DIMC-06修复(V50): 唯一索引落地后 DuplicateKey = 并发已插入，幂等成功返回
        assertDoesNotThrow(() -> service.dislikeRating(1L, "u"));
        verify(userRatingService, times(1)).decrementLikeCount(1L);
    }

    @Test
    void searchByCourseOrTeacher_branches() {
        when(ratingObjectMapper.selectPage(any(), any()))
                .thenReturn(new Page<RatingObject>(1, 100).setRecords(List.of(obj(1L))));
        assertEquals(1, service.searchByCourseOrTeacher("kw", 1).size());
        assertEquals(1, service.searchByCourseOrTeacher("", 1).size());
        service.searchByCourseOrTeacherPage("kw", 1, 1, 1000);
        verify(ratingObjectMapper, times(3)).selectPage(any(), any());
    }

    @Test
    void enforceSchoolAccess_forbidsCrossSchool() {
        try (org.mockito.MockedStatic<SecurityUtils> utils = org.mockito.Mockito.mockStatic(SecurityUtils.class)) {
            utils.when(SecurityUtils::getCurrentSchoolId).thenReturn(99L);
            when(ratingObjectMapper.selectById(1L)).thenReturn(obj(1L));
            assertThrows(BusinessException.class,
                    () -> service.rate(new UserRating().setObjectId(1L).setScore(5.0), "u"));
        }
    }
}
