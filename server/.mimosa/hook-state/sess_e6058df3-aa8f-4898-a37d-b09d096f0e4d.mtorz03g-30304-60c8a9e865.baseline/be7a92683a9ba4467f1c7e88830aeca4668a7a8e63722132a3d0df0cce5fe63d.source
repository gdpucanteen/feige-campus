package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.rating.entity.RatingCategory;
import com.feige.service.domain.rating.entity.RatingObject;
import com.feige.service.domain.rating.service.RatingService;
import com.feige.service.domain.social.entity.UserRating;

import java.util.List;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("评分系统控制器测试")
class RatingControllerTest {

    @Mock private RatingService ratingService;
    @InjectMocks private RatingController controller;
    private SecurityContext originalContext;

    @BeforeEach void saveContext() { originalContext = SecurityContextHolder.getContext(); }
    @AfterEach void restoreContext() { SecurityContextHolder.setContext(originalContext); }

    private void setAdminContext() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(ctx);
    }

    @Test
    @DisplayName("获取分类列表-正常应返回数据")
    void testGetCategoryList_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(ratingService.getCategoryList(1)).thenReturn(List.of(new RatingCategory()));
        CommonResult<List<RatingCategory>> result = controller.getCategoryList(1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取分类列表-跨校应抛出FORBIDDEN")
    void testGetCategoryList_crossSchool() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        assertThrows(BusinessException.class,
                () -> controller.getCategoryList(1, request));
    }

    @Test
    void testGetCategoryList_stringSchoolId_isParsedSafely() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn("2");
        assertThrows(BusinessException.class,
                () -> controller.getCategoryList(1, request));
    }

    @Test
    @DisplayName("创建分类-正常应成功")
    void testCreateCategory_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(ratingService.createCategory(any(RatingCategory.class), eq("user001")))
                .thenReturn(new RatingCategory());
        CommonResult<RatingCategory> result = controller.createCategory(new RatingCategory(), request);
        assertEquals(200, result.getCode());
        assertEquals("创建成功", result.getMessage());
    }

    @Test
    @DisplayName("删除分类-管理员应成功")
    void testDeleteCategory_admin_success() {
        setAdminContext();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("admin001");
        doNothing().when(ratingService).deleteCategory(1L, "admin001", true);
        CommonResult<Void> result = controller.deleteCategory(1L, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取评分对象列表-正常应返回数据")
    void testGetObjectList_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(ratingService.getObjectList(1, null, null)).thenReturn(List.of(new RatingObject()));
        CommonResult<Map<String, Object>> result = controller.getObjectList(1, null, null, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取评分对象列表-跨校应抛出FORBIDDEN")
    void testGetObjectList_crossSchool() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        assertThrows(BusinessException.class,
                () -> controller.getObjectList(1, null, null, null, null, request));
    }

    @Test
    @DisplayName("获取评分对象详情-正常应返回数据")
    void testGetObjectDetail_success() {
        when(ratingService.getObjectDetail(1L)).thenReturn(new RatingObject());
        CommonResult<RatingObject> result = controller.getObjectDetail(1L);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("创建评分对象-正常应成功")
    void testCreateObject_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(ratingService.createObject(any(RatingObject.class), eq("user001")))
                .thenReturn(new RatingObject());
        CommonResult<RatingObject> result = controller.createObject(new RatingObject(), request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("用户评分-正常应成功")
    void testRate_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(ratingService.rate(any(UserRating.class), eq("user001")))
                .thenReturn(new UserRating());
        CommonResult<UserRating> result = controller.rate(new UserRating(), request);
        assertEquals(200, result.getCode());
        assertEquals("评分成功", result.getMessage());
    }

    @Test
    @DisplayName("获取对象评分列表-正常应返回数据")
    void testGetRatingList_success() {
        when(ratingService.getRatingList(1L)).thenReturn(List.of(new UserRating()));
        CommonResult<List<UserRating>> result = controller.getRatingList(1L);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
    }

    @Test
    @DisplayName("评分点赞-正常应成功")
    void testLikeRating_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(ratingService).likeRating(1L, "user001");
        CommonResult<Void> result = controller.likeRating(1L, request);
        assertEquals(200, result.getCode());
        assertEquals("点赞成功", result.getMessage());
    }

    @Test
    @DisplayName("评分点踩-正常应成功")
    void testDislikeRating_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(ratingService).dislikeRating(1L, "user001");
        CommonResult<Void> result = controller.dislikeRating(1L, request);
        assertEquals(200, result.getCode());
        assertEquals("点踩成功", result.getMessage());
    }

    @Test
    @DisplayName("搜索评分对象-正常应返回数据")
    void testSearchByCourseOrTeacher_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(ratingService.searchByCourseOrTeacher("数学", 1)).thenReturn(List.of(new RatingObject()));
        CommonResult<List<RatingObject>> result = controller.searchByCourseOrTeacher("数学", 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("搜索评分对象-跨校应抛出FORBIDDEN")
    void testSearchByCourseOrTeacher_crossSchool() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(2);
        assertThrows(BusinessException.class,
                () -> controller.searchByCourseOrTeacher("数学", 1, request));
    }

    // ==================== 补充分支覆盖 ====================

    @Test
    @DisplayName("获取分类列表-jwtSchoolId为null不校验跨校")
    void testGetCategoryList_jwtNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(ratingService.getCategoryList(1)).thenReturn(List.of(new RatingCategory()));
        CommonResult<List<RatingCategory>> result = controller.getCategoryList(1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取分类列表-schoolId为null不校验跨校")
    void testGetCategoryList_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(ratingService.getCategoryList(null)).thenReturn(List.of(new RatingCategory()));
        CommonResult<List<RatingCategory>> result = controller.getCategoryList(null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取评分对象列表-jwtSchoolId为null不校验跨校")
    void testGetObjectList_jwtNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(ratingService.getObjectList(1, null, null)).thenReturn(List.of(new RatingObject()));
        CommonResult<Map<String, Object>> result = controller.getObjectList(1, null, null, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取评分对象列表-schoolId为null不校验跨校")
    void testGetObjectList_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(ratingService.getObjectList(null, null, null)).thenReturn(List.of(new RatingObject()));
        CommonResult<Map<String, Object>> result = controller.getObjectList(null, null, null, null, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("搜索评分对象-jwtSchoolId为null不校验跨校")
    void testSearchByCourseOrTeacher_jwtNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(ratingService.searchByCourseOrTeacher("数学", 1)).thenReturn(List.of(new RatingObject()));
        CommonResult<List<RatingObject>> result = controller.searchByCourseOrTeacher("数学", 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("搜索评分对象-schoolId为null不校验跨校")
    void testSearchByCourseOrTeacher_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(ratingService.searchByCourseOrTeacher("数学", null)).thenReturn(List.of(new RatingObject()));
        CommonResult<List<RatingObject>> result = controller.searchByCourseOrTeacher("数学", null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("删除分类-非管理员应成功(isAdmin=false)")
    void testDeleteCategory_notAdmin() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                "user", null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        SecurityContextHolder.setContext(ctx);

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(ratingService).deleteCategory(1L, "user001", false);
        CommonResult<Void> result = controller.deleteCategory(1L, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("删除分类-无认证信息(isAdmin=false)")
    void testDeleteCategory_noAuth() {
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        SecurityContextHolder.setContext(ctx);

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(ratingService).deleteCategory(1L, "user001", false);
        CommonResult<Void> result = controller.deleteCategory(1L, request);
        assertEquals(200, result.getCode());
    }
}
