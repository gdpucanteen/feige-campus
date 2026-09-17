package com.feige.web.config;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.feige.common.constant.CommonConstants;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Enforces pagination bounds before MyBatis executes a query.
 * MyBatis-Plus carries Page as the mapper parameter, not RowBounds.
 */
@Component
@Intercepts({
        @Signature(type = Executor.class, method = "query",
                args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class})
})
public class PageSizeLimitInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(PageSizeLimitInterceptor.class);

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        Object[] args = invocation.getArgs();
        IPage<?> page = findPage(args.length > 1 ? args[1] : null);
        if (page == null && args.length > 2 && args[2] instanceof IPage<?> rowBoundsPage) {
            page = rowBoundsPage;
        }
        if (page != null) {
            long size = page.getSize();
            if (size > CommonConstants.MAX_PAGE_SIZE) {
                page.setSize(CommonConstants.MAX_PAGE_SIZE);
                log.warn("pageSize被自动限制: {} -> {}", size, CommonConstants.MAX_PAGE_SIZE);
            } else if (size < 1) {
                page.setSize(CommonConstants.DEFAULT_PAGE_SIZE);
            }
            if (page.getCurrent() < 1) {
                page.setCurrent(CommonConstants.DEFAULT_PAGE);
            }
        }
        return invocation.proceed();
    }

    private IPage<?> findPage(Object parameter) {
        if (parameter instanceof IPage<?> page) return page;
        if (parameter instanceof Map<?, ?> map) {
            for (Object value : map.values()) {
                if (value instanceof IPage<?> page) return page;
            }
        }
        return null;
    }
}
