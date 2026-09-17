package com.feige.web.config;

import org.apache.ibatis.plugin.Invocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.constant.CommonConstants;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PageSizeLimitInterceptor：分页参数兜底/超限钳制 全分支
 */
class PageSizeLimitInterceptorCoverageTest {

    @Mock private Invocation invocation;

    private final PageSizeLimitInterceptor interceptor = new PageSizeLimitInterceptor();

    @BeforeEach
    void setUp() throws Exception {
        MockitoAnnotations.openMocks(this);
        when(invocation.proceed()).thenReturn("ok");
    }

    @Test
    void directPage_oversize() throws Throwable {
        Page<Object> page = new Page<>(1, 500);
        when(invocation.getArgs()).thenReturn(new Object[]{mock(org.apache.ibatis.mapping.MappedStatement.class), page, null, null});
        assertEquals("ok", interceptor.intercept(invocation));
        assertEquals(CommonConstants.MAX_PAGE_SIZE, page.getSize());
        // size < 1 → DEFAULT
        Page<Object> page2 = new Page<>(1, 0);
        when(invocation.getArgs()).thenReturn(new Object[]{null, page2, null, null});
        interceptor.intercept(invocation);
        assertEquals(CommonConstants.DEFAULT_PAGE_SIZE, page2.getSize());
        // current < 1 → DEFAULT_PAGE
        Page<Object> page3 = new Page<>(0, 20);
        when(invocation.getArgs()).thenReturn(new Object[]{null, page3, null, null});
        interceptor.intercept(invocation);
        assertEquals(CommonConstants.DEFAULT_PAGE, page3.getCurrent());
    }

    @Test
    void pageInMap_andRowBounds() throws Throwable {
        Page<Object> page = new Page<>(2, 10);
        Map<String, Object> map = new HashMap<>();
        map.put("p", page);
        when(invocation.getArgs()).thenReturn(new Object[]{null, map, null, null});
        interceptor.intercept(invocation);
        assertEquals(2, page.getCurrent());

        // args[1] 非 page，args[2] 是 IPage（RowBounds 传分页）
        Page<Object> rbPage = new Page<>(1, 1000);
        when(invocation.getArgs()).thenReturn(new Object[]{null, "not-page", rbPage, null});
        interceptor.intercept(invocation);
        assertEquals(CommonConstants.MAX_PAGE_SIZE, rbPage.getSize());
    }

    @Test
    void noPage_proceeds() throws Throwable {
        when(invocation.getArgs()).thenReturn(new Object[]{null, "x", null, null});
        assertEquals("ok", interceptor.intercept(invocation));
    }
}
