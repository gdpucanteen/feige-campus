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
     */
    private static final Set<String> IGNORE_TABLES = Set.of(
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
            "bbs_login_record",       // 登录记录（通过 userId 关联，无 school_id 列）
            // 修复: 以下表支持全局+学校级数据(school_id=0或NULL)，多租户拦截器会破坏手动过滤逻辑
            "bbs_examine_question",   // 答题题库（支持 school_id=NULL 的全局题 + 学校级题）
            "bbs_bbsconfig",          // 系统配置（支持 school_id=0 的全局配置 + 学校级配置）
            // O1修复: 移除 bbs_lottery_participant — 该实体有 school_id 列，应在 IGNORE_TABLES 外以启用多租户隔离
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
                // 未登录或无学校信息时返回 0（不影响公开接口的查询）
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
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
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
