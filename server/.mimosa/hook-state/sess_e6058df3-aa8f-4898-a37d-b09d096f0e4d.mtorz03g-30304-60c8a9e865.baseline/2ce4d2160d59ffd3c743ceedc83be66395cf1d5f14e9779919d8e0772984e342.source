package com.feige.web.config;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.constant.CommonConstants;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.apache.ibatis.plugin.Invocation;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PageSizeLimitInterceptorTest {

    @Test
    void capsPageSizeWhenMybatisPlusPassesPageAsParameter() throws Throwable {
        Page<Object> page = new Page<>(1, CommonConstants.MAX_PAGE_SIZE + 1L);
        Invocation invocation = invocationWithParameter(page);

        new PageSizeLimitInterceptor().intercept(invocation);

        assertEquals(CommonConstants.MAX_PAGE_SIZE, page.getSize());
    }

    @Test
    void appliesDefaultPageSizeToNonPositivePageParameters() throws Throwable {
        Page<Object> page = new Page<>(0, 0);
        Invocation invocation = invocationWithParameter(Map.of("page", page));

        new PageSizeLimitInterceptor().intercept(invocation);

        assertEquals(CommonConstants.DEFAULT_PAGE, page.getCurrent());
        assertEquals(CommonConstants.DEFAULT_PAGE_SIZE, page.getSize());
    }

    private Invocation invocationWithParameter(Object parameter) throws Throwable {
        Invocation invocation = mock(Invocation.class);
        when(invocation.getArgs()).thenReturn(new Object[]{
                mock(MappedStatement.class), parameter, RowBounds.DEFAULT, mock(ResultHandler.class)
        });
        when(invocation.proceed()).thenReturn(null);
        return invocation;
    }
}
