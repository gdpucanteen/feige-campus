package com.feige.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.social.entity.UserRating;
import com.feige.service.domain.social.mapper.UserRatingMapper;
import com.feige.service.domain.social.service.impl.UserRatingServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * UserRatingServiceImpl：pageByObject 排序查询 / getById / 点赞增减计数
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
        verify(userRatingMapper, times(2)).update(isNull(), any());
    }
}
