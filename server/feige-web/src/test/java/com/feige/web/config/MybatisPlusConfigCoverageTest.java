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
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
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
        // V5-R1-5修复(P2): V32~V34 新表无 school_id 列且行级安全由归属过滤保证，
        // 必须忽略租户拦截 — 否则全部 SQL 注入不存在的 school_id 列必然运行期报错
        assertTrue(handler.ignoreTable("bbs_signupinfo"),
                "bbs_signupinfo(V32 建表, camelCase 列无 school_id) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_secondhand_favorite"),
                "bbs_secondhand_favorite(V34 建表, 无 school_id 列) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_secondhand_view_history"),
                "bbs_secondhand_view_history(V34 建表, 无 school_id 列) 必须忽略租户拦截");
        // 反向断言: 有 school_id 列的表必须保持租户过滤（防止误加进忽略清单）
        assertFalse(handler.ignoreTable("bbs_party_join"));
        assertFalse(handler.ignoreTable("bbs_clock_in_activity"));
        assertFalse(handler.ignoreTable("bbs_clock_in_record"));
        assertFalse(handler.ignoreTable("bbs_reward"));
        assertFalse(handler.ignoreTable("bbs_userplate"));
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

    @Test
    void paginationInterceptor_globalMaxLimit() {
        // 性能审计 A-P1-2: 全局 pageSize 上限 — 仅少数控制器显式夹紧 pageSize，
        // 公共端点（@PublicApi）pageSize 直通 DB，需由分页插件在 SQL 改写阶段兜底截断
        MybatisPlusInterceptor interceptor = new MybatisPlusConfig().mybatisPlusInterceptor();
        assertEquals(3, interceptor.getInterceptors().size(), "拦截器顺序: 租户→分页→乐观锁");
        assertInstanceOf(PaginationInnerInterceptor.class, interceptor.getInterceptors().get(1),
                "第二个内部拦截器必须是分页插件");
        PaginationInnerInterceptor pagination = (PaginationInnerInterceptor) interceptor.getInterceptors().get(1);
        assertEquals(100L, pagination.getMaxLimit(),
                "全局 pageSize 上限必须为 100（超限请求如 pageSize=100000 被截断为 100）");
    }
}
