package com.feige.web.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.feige.common.security.SecurityUtils;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * MyBatis-Plus 配置
 * 分页插件 + 乐观锁插件 + 多租户插件 + 自动填充 createdAt/updatedAt
 *
 * 修复:
 * - 注册 OptimisticLockerInnerInterceptor 以支持 @Version 乐观锁
 * - 注册 TenantLineInnerInterceptor 实现多租户自动隔离（school_id）
 */
@Configuration
public class MybatisPlusConfig {

/**
 * 不需要多租户隔离的表（全局表/系统表/无 school_id 列的表）
 * SEC-MP-02注释: 此列表是静态维护的。新增表时如果无 school_id 列但未加入此列表，
 * 多租户拦截器会注入 `WHERE school_id = ?` 导致 SQL 错误。
 * 维护建议:
 * 1. 新建表时，如果不需要多租户隔离，必须在创建 PR 中同步更新此列表
 * 2. 可在 CI 流水线中添加检查：扫描所有 @TableName 实体，对比此列表
 * 3. 或者使用 @TableField(exist = false) 标注非数据库字段，但 school_id 必须真实存在
 */
    private static final Set<String> IGNORE_TABLES = Set.of(
            "bbs_page_template_revision",
            "bbs_page_template_release_outbox",
            "bbs_school",           // 学校表本身
            "bbs_user",             // 用户表（用户跨校登录）
            "bbs_pay_record",       // 支付记录（通过 userId 关联）
            "bbs_pay_config",       // 支付配置
            "bbs_page_template",    // 页面模板
            "bbs_check_record",     // 审核记录（管理员操作）
            "bbs_block_record",     // 拉黑记录（用户维度）
            "bbs_rider_balance_record",   // 骑手余额流水（通过 userId 关联）
            "bbs_secondhand_balance_record", // 二手余额流水
            "bbs_score_record",     // 积分记录（通过 userId 关联）
            "bbs_admire",           // 点赞记录（通过 targetId 关联）
            "bbs_remind",           // 提醒消息（通过 userId 关联）
            "bbs_chat",             // 聊天消息（通过 userId 关联）
            "bbs_secondhand_chat",  // 二手聊天（通过 userId 关联）
            "bbs_errand_rider",     // 骑手信息（通过 userId 关联）
            "bbs_task_order_applicant", // 任务申请（通过 orderId 关联）
            // 修复: 以下表无 school_id 列，必须加入忽略列表，否则多租户拦截器会注入不存在的列导致SQL错误
            "bbs_subscription_log",  // 订阅消息日志（全局表，无 school_id 列）
            "bbs_exchange_item",      // 积分兑换商品（全局表，无 school_id 列）
            "bbs_exchange_record",    // 积分兑换记录（通过 userId 关联，无 school_id 列）
            "bbs_sign",               // 签到记录（通过 userId 关联，无 school_id 列）
            "bbs_hot_post_user",      // 热帖推送记录（通过 userId 关联，无 school_id 列）
            // V2复审修复(V2-D2-01): 实际表名为 bbs_loginrecord（LoginRecord @TableName，无下划线分隔），
            // 原条目误写为 bbs_login_record 导致精确匹配不命中，
            // 租户拦截器对该表所有 SQL 注入 school_id 条件/列 → recordLogin 的 INSERT 必然失败
            "bbs_loginrecord",        // 登录记录（通过 userId 关联，无 school_id 列）
            // 修复: 以下表支持全局+学校级数据(school_id=0或NULL)，多租户拦截器会破坏手动过滤逻辑
            "bbs_examine_question",   // 答题题库（支持 school_id=NULL 的全局题 + 学校级题）
            "bbs_bbsconfig",          // 系统配置（支持 school_id=0 的全局配置 + 学校级配置）
            // R07-BUG-2修复: 公告表支持全局公告(schoolId=0)+学校级公告，Service 层手动实现"本校+全局"合并过滤，
            // TenantLine 注入 `AND school_id = ?` 会使 OR school_id=0 分支永远无法命中；
            // 且该表 DDL 列名为 camelCase(schoolId)，拦截器注入的 school_id 列并不存在，会导致 SQL 直接报错
            "bbs_announcement",
            // R07-BUG-2修复: 广告表同理支持全局广告(school_id=0，adminCreateAdv DTO 缺省即为 0)，
            // 全局/本校过滤由 Service 层手动控制
            "bbs_adv",
            // O1修复: 移除 bbs_lottery_participant — 该实体有 school_id 列，应在 IGNORE_TABLES 外以启用多租户隔离
            // V3-R4-01/02修复: AI 会话/消息表 — 行归属由 service 层 user_id 归属校验保证（getOwnedSession），
            // school_id 冗余列仅作审计不参与行级过滤；且 SSE 流式二次校验与 ai-chat-persist 异步落库
            // 运行在无 RequestContextHolder 的线程中，getCurrentSchoolId() 返回 null → 租户 ID 恒为 0，
            // 若两表参与租户过滤会导致 school_id≠0 用户的会话校验必然失败（误判 404 → 退费）、
            // 消息表本身无 school_id 列更会被注入不存在的列直接 SQL 报错。两表统一忽略租户拦截。
            "bbs_ai_chat_session",   // AI 会话（通过 userId 归属校验；异步线程无请求上下文）
            "bbs_ai_chat_message",   // AI 消息（无 school_id 列；通过 sessionId+user_id 关联）
            // V5-R1-5修复(P2): 以下 V32~V34 新表均无 school_id 列且此前未忽略 —
            // TenantLineInnerInterceptor 对其全部 SQL 注入不存在的 school_id 列，
            // 真实 MySQL 下必然 Unknown column 报错。行级安全由 user/activity 归属过滤保证：
            "bbs_signupinfo",            // 活动报名信息（归属由 SignUpActivity.schoolId+ownerId 及 userId 保证）
            "bbs_secondhand_favorite",   // 二手收藏（user_id+item_id 归属，商品行已有租户隔离）
            "bbs_secondhand_view_history", // 二手浏览历史（user_id+item_id 归属，同上）
            "flyway_schema_history"      // Flyway 迁移表
    );

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        // 多租户插件（必须放在分页之前）
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantLineHandler() {
            @Override
            public Expression getTenantId() {
                Long schoolId = SecurityUtils.getCurrentSchoolId();
                // SEC-MP-01修复: 未登录或无学校信息时返回 0
                // 注意: school_id=0 表示全局数据，IGNORE_TABLES 中已将全局表排除
                // 对于有 school_id 列的表，0 表示跨校查询场景（如管理员操作），
                // 这些场景已在 IGNORE_TABLES 中排除或通过 Service 层手动控制
                return new LongValue(schoolId != null ? schoolId : 0L);
            }

            @Override
            public String getTenantIdColumn() {
                return "school_id";
            }

            @Override
            public boolean ignoreTable(String tableName) {
                return IGNORE_TABLES.contains(tableName);
            }
        }));
        // 分页插件
        // 性能审计 A-P1-2: 设置全局 pageSize 上限 — 仅 5/45 个控制器显式夹紧 pageSize，
        // 公共端点（如首页 @PublicApi）pageSize 直通 DB，pageSize=100000 即可一次拉全表。
        // maxLimit 由 PaginationInnerInterceptor 在 SQL 改写阶段强制截断（超限取 100）。
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor();
        pagination.setMaxLimit(100L);
        interceptor.addInnerInterceptor(pagination);
        // 乐观锁插件（支持 @Version 防并发丢更新）
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        return interceptor;
    }

    @Bean
    public MetaObjectHandler metaObjectHandler() {
        return new MetaObjectHandler() {
            @Override
            public void insertFill(MetaObject metaObject) {
                this.strictInsertFill(metaObject, "createTime", LocalDateTime.class, LocalDateTime.now());
                this.strictInsertFill(metaObject, "updateTime", LocalDateTime.class, LocalDateTime.now());
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                this.strictUpdateFill(metaObject, "updateTime", LocalDateTime.class, LocalDateTime.now());
            }
        };
    }
}
