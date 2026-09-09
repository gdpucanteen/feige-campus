package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.social.entity.UserRating;
import com.feige.service.domain.social.mapper.UserRatingMapper;
import com.feige.service.domain.social.service.impl.UserRatingServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * UserRatingServiceImpl：pageByObject 排序查询 / getById / 点赞增减计数
 *
 * DIM 测试质量审计 B3-8 修复: 原用例对 increment/decrement 共用 times(2) 的盲 verify，
 * 两者实现互换（+/- 调换）测试仍绿。现分别捕获 Wrapper 断言 setSql 的实际增量方向。
 */
class UserRatingServiceCoverage2Test extends MybatisPlusTestBase {

    @Mock private UserRatingMapper userRatingMapper;

    private UserRatingServiceImpl service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new UserRatingServiceImpl(userRatingMapper);
    }

    @Test
    void pageByObject() {
        Page<UserRating> page = new Page<>(1, 10, 3);
        page.setRecords(java.util.Collections.singletonList(new UserRating()));
        when(userRatingMapper.selectPage(any(), any())).thenReturn(page);
        assertSame(page, service.pageByObject(9L, 1, 10));
    }

    @Test
    void getByIdAndCounts() {
        UserRating r = new UserRating().setId(1L);
        when(userRatingMapper.selectById(1L)).thenReturn(r);
        assertSame(r, service.getById(1L));

        when(userRatingMapper.update(isNull(), any())).thenReturn(1);
        service.incrementLikeCount(1L);
        service.decrementLikeCount(1L);

        // 分别捕获两次 update 的 Wrapper，断言增量方向与目标 id
        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<Wrapper<UserRating>> captor =
                (ArgumentCaptor) ArgumentCaptor.forClass(Wrapper.class);
        verify(userRatingMapper, times(2)).update(isNull(), captor.capture());

        LambdaUpdateWrapper<UserRating> inc = (LambdaUpdateWrapper<UserRating>) captor.getAllValues().get(0);
        LambdaUpdateWrapper<UserRating> dec = (LambdaUpdateWrapper<UserRating>) captor.getAllValues().get(1);

        String incSql = inc.getSqlSet();
        String decSql = dec.getSqlSet();
        assertNotNull(incSql);
        assertNotNull(decSql);
        // MP 3.5.12: eq 条件参数在 WHERE 片段渲染时才写入 paramNameValuePairs，先渲染再断言
        inc.getSqlSegment();
        dec.getSqlSegment();
        // 增量方向必须正确且互为镜像（防 +/- 实现互换）
        assertTrue(incSql.contains("like_count = like_count + 1"), "increment 必须 +1，实际: " + incSql);
        assertFalse(incSql.contains("like_count - 1"));
        assertTrue(decSql.contains("GREATEST(0, like_count - 1)"), "decrement 必须下限保护 -1，实际: " + decSql);
        assertFalse(decSql.contains("like_count + 1"));
        // 两次更新都必须限定在目标记录上
        assertTrue(inc.getParamNameValuePairs().values().stream().map(String::valueOf).anyMatch("1"::equals),
                "increment 必须限定 id=1，实际: " + inc.getParamNameValuePairs());
        assertTrue(dec.getParamNameValuePairs().values().stream().map(String::valueOf).anyMatch("1"::equals),
                "decrement 必须限定 id=1，实际: " + dec.getParamNameValuePairs());
    }
}
