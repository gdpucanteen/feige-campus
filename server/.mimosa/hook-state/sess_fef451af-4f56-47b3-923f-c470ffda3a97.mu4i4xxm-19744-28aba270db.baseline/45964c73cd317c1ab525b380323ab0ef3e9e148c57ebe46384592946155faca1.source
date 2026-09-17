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
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.schema.Table;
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
        assertTrue(handler.ignoreTable("bbs_secondhand_want"),
                "bbs_secondhand_want(V43 建表, 无 school_id 列) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_feedback"),
                "bbs_feedback 由服务层按用户/学校隔离，必须忽略通用租户条件");
        // C-8-TENANT修复: 无 school 列的 V42 基线表必须忽略租户拦截
        assertTrue(handler.ignoreTable("bbs_second_hand_chat"),
                "bbs_second_hand_chat(V42 基线, 无 school 列, userId 归属过滤) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_subscription_count"),
                "bbs_subscription_count(V42 基线, 无 school 列) 必须忽略租户拦截");
        // V12-1修复: V47 收藏夹两表 + V39~V51 扫描补齐的无 school 列新表必须忽略租户拦截 —
        // 否则 SELECT/UPDATE/DELETE 注入 school_id、INSERT 追加租户列，表上无该列
        // → 运行期 Unknown column，收藏夹等全链路 500（DOA）
        assertTrue(handler.ignoreTable("bbs_collect_folder"),
                "bbs_collect_folder(V47 建表, 无 school_id 列, user_id 归属) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_collect_folder_item"),
                "bbs_collect_folder_item(V47 建表, 无 school_id 列, folder_id+user_id 归属) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_vote"),
                "bbs_vote(V42 建表, camelCase 列无 school 列, 经 contentId 关联帖子) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_invite_participant"),
                "bbs_invite_participant(V42 建表, 无 school 列, lottery_id+user_id 归属) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_ratinglike"),
                "bbs_ratinglike(V42 建表, 无 school 列, rating_id+user_id 归属) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("template"),
                "template(V42 建表, 无 school 列, user_id 归属) 必须忽略租户拦截");
        assertTrue(handler.ignoreTable("bbs_plate_moderator"),
                "bbs_plate_moderator(V51 建表, 无 school 列, plate_id+user_id 归属) 必须忽略租户拦截");
        // C-8-TENANT修复: 错误表名 bbs_secondhand_chat 已删除，不再命中忽略清单
        assertFalse(handler.ignoreTable("bbs_secondhand_chat"),
                "bbs_secondhand_chat 为从未存在的错误表名，不应再被忽略");
        // C-8-TENANT修复: camelCase 租户列表不忽略（走按表列名映射 schoolId，保持租户隔离）
        assertFalse(handler.ignoreTable("bbs_inform"));
        assertFalse(handler.ignoreTable("bbs_activityowner"));
        assertFalse(handler.ignoreTable("bbs_userschool"));
        // 反向断言: 有 school_id 列的表必须保持租户过滤（防止误加进忽略清单）
        assertFalse(handler.ignoreTable("bbs_party_join"));
        assertFalse(handler.ignoreTable("bbs_clock_in_activity"));
        assertFalse(handler.ignoreTable("bbs_clock_in_record"));
        assertFalse(handler.ignoreTable("bbs_reward"));
        assertFalse(handler.ignoreTable("bbs_userplate"));
    }

    /**
     * C-8-TENANT修复: 租户列名按表解析 —
     * camelCase 租户列表(bbs_inform/bbs_activityowner/bbs_userschool)注入 schoolId，
     * 默认表注入 school_id，忽略表不生成租户条件（buildTableExpression 返回 null）
     */
    @Test
    void tenantHandler_perTableTenantColumn() {
        when(request.getAttribute("schoolId")).thenReturn(5L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        TenantLineInnerInterceptor tenant =
                (TenantLineInnerInterceptor) new MybatisPlusConfig().mybatisPlusInterceptor().getInterceptors().get(0);

        // camelCase 租户列表: WHERE 注入列名为 schoolId
        Expression camel = tenant.buildTableExpression(new Table("bbs_userschool"), null, "");
        assertInstanceOf(EqualsTo.class, camel);
        assertEquals("schoolId", ((EqualsTo) camel).getLeftExpression().toString(),
                "bbs_userschool 物理列为 camelCase(schoolId)，注入列名必须为 schoolId");
        // 带别名的表: 列名需带别名前缀（与父类 getAliasColumn 一致）
        Table aliased = new Table("bbs_inform");
        aliased.setAlias(new Alias("i"));
        Expression aliasedCamel = tenant.buildTableExpression(aliased, null, "");
        assertEquals("i.schoolId", ((EqualsTo) aliasedCamel).getLeftExpression().toString());
        Table aliasedOwner = new Table("bbs_activityowner");
        aliasedOwner.setAlias(new Alias("ao"));
        assertEquals("ao.schoolId",
                ((EqualsTo) tenant.buildTableExpression(aliasedOwner, null, "")).getLeftExpression().toString());

        // 默认表（有 school_id 列）: 保持原生 school_id 列名
        assertEquals("school_id",
                ((EqualsTo) tenant.buildTableExpression(new Table("bbs_party_join"), null, "")).getLeftExpression().toString());

        // 忽略表（无 school 列）: 不生成租户条件
        assertNull(tenant.buildTableExpression(new Table("bbs_second_hand_chat"), null, ""));
        assertNull(tenant.buildTableExpression(new Table("bbs_subscription_count"), null, ""));
        assertNull(tenant.buildTableExpression(new Table("bbs_ai_chat_message"), null, ""));
    }

    /**
     * C-8-TENANT修复: SQL 改写端到端 — INSERT 列/值追加与 SELECT/UPDATE WHERE 注入按表解析列名
     */
    @Test
    void tenantHandler_sqlRewrite_perTableColumn() {
        when(request.getAttribute("schoolId")).thenReturn(5L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        TenantLineInnerInterceptor tenant =
                (TenantLineInnerInterceptor) new MybatisPlusConfig().mybatisPlusInterceptor().getInterceptors().get(0);

        // INSERT: camel 租户列表追加 schoolId 列 + 租户值
        String camelInsert = tenant.parserSingle("INSERT INTO bbs_inform (informId, userId) VALUES (?, ?)", null);
        assertFalse(camelInsert.toLowerCase().contains("school_id"),
                "camel 租户列表 INSERT 不得注入 school_id 列: " + camelInsert);
        assertTrue(camelInsert.contains("schoolId"), "camel 租户列表 INSERT 应追加 schoolId 列: " + camelInsert);
        // INSERT: 已含租户列的 camel 表不重复追加
        String camelInsertWithCol = tenant.parserSingle(
                "INSERT INTO bbs_inform (informId, userId, schoolId) VALUES (?, ?, ?)", null);
        assertEquals(1, countOccurrences(camelInsertWithCol, "schoolId"),
                "已含 schoolId 列的 INSERT 不应重复追加: " + camelInsertWithCol);
        // INSERT: 默认表仍追加 school_id
        String defaultInsert = tenant.parserSingle("INSERT INTO bbs_party_join (id, userId) VALUES (?, ?)", null);
        assertTrue(defaultInsert.toLowerCase().contains("school_id"),
                "默认表 INSERT 应追加 school_id 列: " + defaultInsert);
        // INSERT: 忽略表原样不改写
        String ignoredInsert = tenant.parserSingle("INSERT INTO bbs_second_hand_chat (id, userId) VALUES (?, ?)", null);
        assertFalse(ignoredInsert.toLowerCase().contains("school"),
                "忽略表 INSERT 不应注入任何租户列: " + ignoredInsert);
        // V12-1修复: 收藏夹两表 INSERT/SELECT 均不得注入 school 列（V47 建表无该列，注入即 Unknown column）
        String collectFolderInsert = tenant.parserSingle(
                "INSERT INTO bbs_collect_folder (id, user_id, name) VALUES (?, ?, ?)", null);
        assertFalse(collectFolderInsert.toLowerCase().contains("school"),
                "bbs_collect_folder INSERT 不应注入任何租户列: " + collectFolderInsert);
        String collectFolderItemInsert = tenant.parserSingle(
                "INSERT INTO bbs_collect_folder_item (id, folder_id, user_id, content_id) VALUES (?, ?, ?, ?)", null);
        assertFalse(collectFolderItemInsert.toLowerCase().contains("school"),
                "bbs_collect_folder_item INSERT 不应注入任何租户列: " + collectFolderItemInsert);
        String collectFolderSelect = tenant.parserSingle(
                "SELECT * FROM bbs_collect_folder WHERE user_id = 'u'", null);
        assertFalse(collectFolderSelect.toLowerCase().contains("school"),
                "bbs_collect_folder SELECT 不应注入任何租户条件: " + collectFolderSelect);

        // SELECT: camel 租户列表 WHERE 注入 schoolId
        String camelSelect = tenant.parserSingle("SELECT * FROM bbs_activityowner WHERE state = 0", null);
        assertFalse(camelSelect.toLowerCase().contains("school_id"),
                "camel 租户列表 SELECT 不得注入 school_id: " + camelSelect);
        assertTrue(camelSelect.contains("schoolId = 5"), "camel 租户列表 SELECT 应注入 schoolId = 5: " + camelSelect);
        // UPDATE: camel 租户列表 WHERE 注入 schoolId
        String camelUpdate = tenant.parserSingle("UPDATE bbs_userschool SET state = 1 WHERE id = 'x'", null);
        assertFalse(camelUpdate.toLowerCase().contains("school_id"));
        assertTrue(camelUpdate.contains("schoolId = 5"), "camel 租户列表 UPDATE 应注入 schoolId = 5: " + camelUpdate);
        // DELETE: 忽略表不改写
        String ignoredSelect = tenant.parserSingle("SELECT * FROM bbs_subscription_count WHERE user_id = 'u'", null);
        assertFalse(ignoredSelect.toLowerCase().contains("school"),
                "忽略表 SELECT 不应注入任何租户条件: " + ignoredSelect);
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(token, idx)) >= 0) {
            count++;
            idx += token.length();
        }
        return count;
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
