package com.feige.web.service;

import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.CommentMapper;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.PlateService;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.mapper.UserMapper;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminDashboardServiceImplTest {

    @Mock private UserService userService;
    @Mock private ContentService contentService;
    @Mock private CommentService commentService;
    @Mock private PlateService plateService;
    @Mock private PaymentService paymentService;
    @Mock private UserMapper userMapper;
    @Mock private ContentMapper contentMapper;
    @Mock private CommentMapper commentMapper;
    @Mock private PayRecordMapper payRecordMapper;

    private AdminDashboardServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AdminDashboardServiceImpl(userService, contentService, commentService,
                plateService, paymentService);
        lenient().when(userService.getBaseMapper()).thenReturn(userMapper);
        lenient().when(contentService.getBaseMapper()).thenReturn(contentMapper);
        lenient().when(commentService.getBaseMapper()).thenReturn(commentMapper);
        lenient().when(paymentService.getBaseMapper()).thenReturn(payRecordMapper);
    }

    @Test
    void dashboardStatsCombinesCountsAndBigDecimalRevenue() {
        when(userService.count(any())).thenReturn(7L);
        when(userService.count()).thenReturn(70L);
        when(contentService.count(any())).thenReturn(8L);
        when(contentService.count()).thenReturn(80L);
        when(commentService.count(any())).thenReturn(9L);
        Map<String, Object> revenue = new HashMap<>();
        revenue.put("total", "12.345");
        when(payRecordMapper.selectMaps(any())).thenReturn(List.of(revenue));

        Map<String, Object> result = service.getDashboardStats();

        assertEquals(7L, result.get("dau"));
        assertEquals(8L, result.get("todayPosts"));
        assertEquals(9L, result.get("todayComments"));
        assertEquals("12.35", result.get("todayRevenue"));
        assertEquals(70L, result.get("totalUsers"));
        assertEquals(80L, result.get("totalPosts"));
    }

    @Test
    void dashboardStatsUsesZeroWhenRevenueAggregateIsEmpty() {
        when(userService.count(any())).thenReturn(0L);
        when(userService.count()).thenReturn(0L);
        when(contentService.count(any())).thenReturn(0L);
        when(contentService.count()).thenReturn(0L);
        when(commentService.count(any())).thenReturn(0L);
        when(payRecordMapper.selectMaps(any())).thenReturn(List.of());

        Map<String, Object> result = service.getDashboardStats();

        assertEquals("0.00", result.get("todayRevenue"));
    }

    @Test
    void dashboardTrendClampsRequestedDaysAndFillsKnownDates() {
        Map<String, Object> post = new HashMap<>();
        post.put("dt", java.time.LocalDate.now().toString());
        post.put("cnt", 4L);
        Map<String, Object> comment = new HashMap<>();
        comment.put("dt", java.time.LocalDate.now().toString());
        comment.put("cnt", 3L);
        Map<String, Object> user = new HashMap<>();
        user.put("dt", java.time.LocalDate.now().toString());
        user.put("cnt", 2L);
        when(contentMapper.selectMaps(any())).thenReturn(List.of(post));
        when(commentMapper.selectMaps(any())).thenReturn(List.of(comment));
        when(userMapper.selectMaps(any())).thenReturn(List.of(user));

        Map<String, Object> result = service.getDashboardTrend(0);

        assertEquals(7, ((List<?>) result.get("dates")).size());
        assertEquals(7, ((List<?>) result.get("posts")).size());
        assertEquals(4L, ((List<?>) result.get("posts")).get(6));
        assertEquals(3L, ((List<?>) result.get("comments")).get(6));
        assertEquals(2L, ((List<?>) result.get("newUsers")).get(6));

        Map<String, Object> capped = service.getDashboardTrend(120);
        assertEquals(90, ((List<?>) capped.get("dates")).size());
    }

    @Test
    void plateDistributionMapsKnownNamesAndUnknownIds() {
        Map<String, Object> known = new HashMap<>();
        known.put("plateId", "p1");
        known.put("count", 4L);
        Map<String, Object> unknown = new HashMap<>();
        unknown.put("plateId", "p2");
        unknown.put("count", 1L);
        when(contentMapper.selectMaps(any())).thenReturn(List.of(known, unknown));
        when(plateService.listByIds(List.of("p1", "p2")))
                .thenReturn(List.of(new Plate().setPlateId("p1").setName("学习")));

        List<Map<String, Object>> result = service.getPlateDistribution();

        assertEquals("学习", result.get(0).get("plateName"));
        assertEquals("未知", result.get(1).get("plateName"));
    }

    @Test
    void plateDistributionMarksRowsWithoutIdsAsUnknown() {
        Map<String, Object> row = new HashMap<>();
        row.put("plateId", null);
        when(contentMapper.selectMaps(any())).thenReturn(List.of(row));

        List<Map<String, Object>> result = service.getPlateDistribution();

        assertEquals("未知", result.get(0).get("plateName"));
        verifyNoInteractions(plateService);
    }
}
