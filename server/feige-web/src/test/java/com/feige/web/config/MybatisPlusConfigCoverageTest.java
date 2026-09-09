package com.feige.web.config;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.MybatisMapperBuilderAssistant;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * MybatisPlusConfig：拦截器租户隔离 + MetaObjectHandler 自动填充 全分支
 */
class MybatisPlusConfigCoverageTest {

    @Mock private HttpServletRequest request;

    @TableName("bbs_fill_test")
    private static class FillEntity {
        @TableField(fill = FieldFill.INSERT)
        private LocalDateTime createTime;
        @TableField(fill = FieldFill.INSERT_UPDATE)
        private LocalDateTime updateTime;
        public LocalDateTime getCreateTime() { return createTime; }
        public void setCreateTime(LocalDateTime v) { createTime = v; }
        public LocalDateTime getUpdateTime() { return updateTime; }
        public void setUpdateTime(LocalDateTime v) { updateTime = v; }
    }

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        TableInfoHelper.initTableInfo(new MybatisMapperBuilderAssistant(new MybatisConfiguration(), ""), FillEntity.class);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void interceptor_tenantHandler_branches() {
        MybatisPlusConfig config = new MybatisPlusConfig();
        MybatisPlusInterceptor interceptor = config.mybatisPlusInterceptor();
        assertNotNull(interceptor);
        TenantLineHandler handler = ((TenantLineInnerInterceptor) interceptor.getInterceptors().get(0)).getTenantLineHandler();
        // schoolId null → 0
        when(request.getAttribute("schoolId")).thenReturn(null);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertEquals("0", handler.getTenantId().toString());
        // schoolId 5 → 5
        when(request.getAttribute("schoolId")).thenReturn(5L);
        assertEquals("5", handler.getTenantId().toString());
        assertEquals("school_id", handler.getTenantIdColumn());
        assertTrue(handler.ignoreTable("bbs_user"));
        assertTrue(handler.ignoreTable("bbs_school"));
        assertFalse(handler.ignoreTable("bbs_content"));
        // R07-BUG-2修复: 公告/广告表支持全局(schoolId=0)+学校级数据，必须排除多租户注入
        assertTrue(handler.ignoreTable("bbs_announcement"));
        assertTrue(handler.ignoreTable("bbs_adv"));
        // V3-R4-01/02修复: AI 会话/消息表必须忽略租户拦截 —
        // bbs_ai_chat_message 无 school_id 列（注入即 Unknown column），
        // bbs_ai_chat_session 在 SSE/异步落库线程中无请求上下文会被误注入 school_id=0
        assertTrue(handler.ignoreTable("bbs_ai_chat_session"));
        assertTrue(handler.ignoreTable("bbs_ai_chat_message"));
    }

    @Test
    void metaObjectHandler_fill() {
        MybatisPlusConfig config = new MybatisPlusConfig();
        MetaObjectHandler handler = config.metaObjectHandler();
        FillEntity entity = new FillEntity();
        MetaObject meta = SystemMetaObject.forObject(entity);
        handler.insertFill(meta);
        assertNotNull(entity.getCreateTime());
        assertNotNull(entity.getUpdateTime());
        // 已存在值 → 不覆盖
        LocalDateTime before = entity.getCreateTime();
        handler.insertFill(meta);
        assertEquals(before, entity.getCreateTime());
        // updateFill
        FillEntity e2 = new FillEntity();
        handler.updateFill(SystemMetaObject.forObject(e2));
        assertNotNull(e2.getUpdateTime());
    }
}
