package com.feige.web.config;

import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.constant.CommonConstants;
import net.sf.jsqlparser.parser.JSqlParser;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.apache.ibatis.plugin.*;

import java.sql.Statement;
import java.util.Properties;

/**
 * 全局分页上限拦截器 — 在 MyBatis 执行前自动限制 pageSize
 * 防止恶意请求 pageSize=999999 导致内存溢出
 * 
 * 使用 MyBatis Interceptor 而非逐个Controller修改，一劳永逸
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
        // 获取参数中的 RowBounds
        Object[] args = invocation.getArgs();
        Object rowBoundsObj = args[2];
        
        // 如果是 MyBatis-Plus 的 Page 对象（通过 RowBounds 传入）
        if (rowBoundsObj instanceof Page) {
            Page<?> page = (Page<?>) rowBoundsObj;
            long size = page.getSize();
            if (size > CommonConstants.MAX_PAGE_SIZE) {
                page.setSize(CommonConstants.MAX_PAGE_SIZE);
                log.warn("pageSize被自动限制: {} -> {}", size, CommonConstants.MAX_PAGE_SIZE);
            }
            if (page.getCurrent() < 1) {
                page.setCurrent(CommonConstants.DEFAULT_PAGE);
            }
        }
        
        return invocation.proceed();
    }
}
