package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.rating.entity.RatingCategory;
import com.feige.service.domain.rating.entity.RatingObject;
import com.feige.service.domain.rating.service.RatingService;
import com.feige.service.domain.social.entity.UserRating;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * RatingController：跨校校验/toSchoolId/分页与兼容列表/管理端权限 全分支
 */
class RatingControllerCoverage2Test {

    @Mock private RatingService ratingService;
    @Mock private HttpServletRequest request;

    private RatingController controller;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new RatingController(ratingService);
        when(request.getAttribute("userId")).thenReturn("u1");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getCategoryList_schoolMismatchAndOk() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        assertThrows(BusinessException.class, () -> controller.getCategoryList(2, request));
        when(request.getAttribute("schoolId")).thenReturn("1");
        when(ratingService.getCategoryList(1)).thenReturn(List.of(new RatingCategory()));
        assertEquals(1, controller.getCategoryList(1, request).getData().size());
        when(request.getAttribute("schoolId")).thenReturn(null);
        controller.getCategoryList(1, request);
    }

    @Test
    void getObjectList_branches() {
        when(request.getAttribute("schoolId")).thenReturn(1);
        // 跨校 → 拒绝
        assertThrows(BusinessException.class, () -> controller.getObjectList(2, null, null, null, null, request));
        // 分页
        Page<RatingObject> page = new Page<>(1, 10, 5);
        page.setRecords(List.of(new RatingObject()));
        when(ratingService.getObjectListPage(1, 9L, "k", 1, 10)).thenReturn(page);
        CommonResult<Map<String, Object>> r = controller.getObjectList(1, 9L, "k", 1, 10, request);
        assertEquals(5L, r.getData().get("total"));
        // 兼容全量
        when(ratingService.getObjectList(1, 9L, "k")).thenReturn(List.of(new RatingObject(), new RatingObject()));
        CommonResult<Map<String, Object>> legacy = controller.getObjectList(1, 9L, "k", null, null, request);
        assertEquals(2, legacy.getData().get("total"));
    }

    @Test
    void createAndDeleteCategory() {
        when(request.getAttribute("schoolId")).thenReturn(3);
        RatingCategory created = new RatingCategory();
        when(ratingService.createCategory(any(), eq("u1"))).thenReturn(created);
        RatingCategory cat = new RatingCategory();
        assertSame(created, controller.createCategory(cat, request).getData());
        assertEquals(3, cat.getSchoolId());

        // 普通用户删除
        SecurityContextHolder.getContext().setAuthentication(null);
        controller.deleteCategory(1L, request);
        verify(ratingService).deleteCategory(1L, "u1", false);
        // 管理员删除
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("u1", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        controller.deleteCategory(1L, request);
        verify(ratingService).deleteCategory(1L, "u1", true);
    }

    @Test
    void createObject_rate_ratingActions() {
        when(request.getAttribute("schoolId")).thenReturn(2);
        RatingObject obj = new RatingObject();
        when(ratingService.createObject(obj, "u1")).thenReturn(obj);
        assertSame(obj, controller.createObject(obj, request).getData());
        assertEquals(2, obj.getSchoolId());

        UserRating rating = new UserRating();
        when(ratingService.rate(rating, "u1")).thenReturn(rating);
        assertSame(rating, controller.rate(rating, request).getData());

        when(ratingService.getRatingList(7L)).thenReturn(List.of(rating));
        assertEquals(1, controller.getRatingList(7L).getData().size());

        controller.likeRating(7L, request);
        verify(ratingService).likeRating(7L, "u1");
        controller.dislikeRating(7L, request);
        verify(ratingService).dislikeRating(7L, "u1");

        RatingObject detail = new RatingObject();
        when(ratingService.getObjectDetail(8L)).thenReturn(detail);
        assertSame(detail, controller.getObjectDetail(8L).getData());
    }

    @Test
    void searchByCourseOrTeacher() {
        when(request.getAttribute("schoolId")).thenReturn(2);
        assertThrows(BusinessException.class, () -> controller.searchByCourseOrTeacher("k", 3, request));
        when(ratingService.searchByCourseOrTeacher("k", 2)).thenReturn(List.of(new RatingObject()));
        assertEquals(1, controller.searchByCourseOrTeacher("k", 2, request).getData().size());
        // jwt schoolId 是非法字符串 → toSchoolId 抛 FORBIDDEN
        when(request.getAttribute("schoolId")).thenReturn("abc");
        assertThrows(BusinessException.class, () -> controller.searchByCourseOrTeacher("k", 1, request));
    }

    @Test
    void requireCurrentSchoolId_branches() throws Exception {
        when(request.getAttribute("schoolId")).thenReturn(null);
        assertThrows(BusinessException.class, () -> controller.createCategory(new RatingCategory(), request));
        when(request.getAttribute("schoolId")).thenReturn(0);
        assertThrows(BusinessException.class, () -> controller.createCategory(new RatingCategory(), request));
    }
}
