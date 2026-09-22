package com.feige.web.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.core.toolkit.CollectionUtils;
import com.baomidou.mybatisplus.core.toolkit.ExceptionUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.feige.common.security.SecurityUtils;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.update.UpdateSet;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * MyBatis-Plus 配置
 * 分页插件 + 乐观锁插件 + 多租户插件 + 自动填充 createdAt/updatedAt
 *
 * 修复:
 * - 注册 OptimisticLockerInnerInterceptor 以支持 @Version 乐观锁
 * - 注册 TenantLineInnerInterceptor 实现多租户自动隔离（school_id）
 * - C-8-TENANT: 租户列名按表解析 — 少数 legacy 命名表物理列为 camelCase(schoolId)，
 *   见 {@link #CAMEL_CASE_TENANT_TABLES}；其余表仍为默认 school_id
 */
@Configuration
public class MybatisPlusConfig {

    /**
     * 默认租户列名（snake_case 表）
     */
    static final String TENANT_COLUMN_DEFAULT = "school_id";

    /**
     * camelCase 租户列名（legacy 命名表，V42 基线建表对齐实体 @TableField("schoolId")）
     */
    static final String TENANT_COLUMN_CAMEL = "schoolId";

    /**
     * C-8-TENANT修复: 租户列为 camelCase(schoolId) 的表（实体 @TableField("schoolId")，
     * V42 基线建表物理列即 camelCase）。
     * 这些表不加入 IGNORE_TABLES——它们与普通 school_id 表一样需要租户行级隔离，
     * 仅注入的列名不同（schoolId 而非 school_id），由 {@link SchoolTenantLineInterceptor}
     * 按表名解析列名，否则拦截器注入不存在的 school_id 列必然运行期 Unknown column。
     */
    private static final Set<String> CAMEL_CASE_TENANT_TABLES = Set.of(
            "bbs_inform",        // Inform @TableField("schoolId")
            "bbs_activityowner", // ActivityOwner @TableField("schoolId")
            "bbs_userschool",    // UserSchool @TableField("schoolId")
            // Content/Plate @TableField("schoolId")，V42 基线建表物理列即 camelCase。
            // 漏在这两份名单之外时，拦截器注入的 school_id 不存在，真库实测
            // `SELECT ... FROM bbs_content WHERE deleted=0 AND school_id=0` → ERROR 1054，
            // 即整条内容/板块链路恒失败（H2 门照不出：test-schema.sql 根本不建 bbs_content）。
            "bbs_content",
            "bbs_plate"
    );

    /**
     * 按表名解析租户列名：camelCase 表返回 schoolId，其余返回默认 school_id
     */
    static String tenantColumnFor(String tableName) {
        return CAMEL_CASE_TENANT_TABLES.contains(tableName) ? TENANT_COLUMN_CAMEL : TENANT_COLUMN_DEFAULT;
    }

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
            // C-8-TENANT修复: 原条目误写为 bbs_secondhand_chat（从未命中任何真实表——实体
            // SecondHandChat @TableName 为 bbs_second_hand_chat，V42 基线亦按该名建表），
            // 导致该表全部 SQL 被注入不存在的 school_id 列必然 Unknown column。
            // 表无 school 列（senderId/receiverId/userId/chaterId 维度），行级安全由 service 层
            // userId 归属过滤保证（SecondHandChatServiceImpl: getChatListPage/markRead/
            // getUnreadCount 均 eq(userId)，acceptOfferAndUpdatePrice 校验 receiverId=卖家）
            "bbs_second_hand_chat", // 二手聊天（通过 userId 关联；消息双副本按 userId 读写）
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
            "bbs_secondhand_want",      // 二手购买意向（user_id+item_id 归属，同上）
            "bbs_feedback",             // 用户反馈按 user_id/school_id 在服务层隔离
            // V12-1修复(P1): V39~V51 新表全量扫描补齐 — 以下表 DDL 均无 school_id/schoolId 列而此前
            // 遗漏本清单，租户拦截器对其 SELECT/UPDATE/DELETE 注入 `school_id = ?`、INSERT 追加租户列，
            // 表上无该列 → MySQL Unknown column 必然运行期 SQL 异常（与 V43/V44 合流遗漏同型）。
            // 行级安全由归属过滤保证（与 bbs_secondhand_favorite 同型）:
            "bbs_vote",                 // 投票（V42 建表，经 contentId 关联帖子，帖子行已有租户隔离）
            "bbs_invite_participant",   // 邀请码抽奖参与者（V42 建表，lottery_id+user_id 归属）
            "bbs_ratinglike",           // 评价点赞（V42 建表，rating_id+user_id 归属）
            "template",                 // 代码模板示例表（V42 建表，user_id 归属）
            // V12-1修复(P1): V47 收藏夹两表 — 收藏夹功能全链路（/v1/collect-folder/* 8 端点）
            // user_id/folder_id 行级归属过滤，表无 school_id 列
            "bbs_collect_folder",       // 收藏夹文件夹（user_id 归属）
            "bbs_collect_folder_item",  // 收藏夹内容关联（folder_id+user_id 归属）
            "bbs_plate_moderator",      // 板块版主任免（V51 建表，plate_id+user_id 归属；V12-1 扫描追加）
            // C-8-TENANT修复: bbs_subscription_count 无 school 列（user_id+template_id 维度，
            // SubscriptionCount 实体全字段无 schoolId/school_id），且当前零 Mapper/Service 调用方
            // （仅 SubscriptionCountMapper 接口声明），加入忽略清单防止注入不存在的 school_id 列
            "bbs_subscription_count",    // 订阅消息计数（user_id 维度，无 school 列）
            // 全库穷尽审查(P0): 逐个 @TableName 实体 ↔ Flyway 建表列对过账，下列表
            // DDL 里既无 school_id 也无 schoolId，却不在本清单内 ⇒ 拦截器对其每条 SELECT/UPDATE/
            // DELETE 注入 `school_id = ?`、对 INSERT 追加该列，真实 MySQL 必然 ERROR 1054（Unknown column）。
            // 此前无人发现的三个原因：拦截器注册在 feige-web，而钱包单测全在 feige-service（不加载
            // 本配置）；pay_config 的失败被 DynamicPayConfigManager 吞掉并降级到静态 yml 配置；
            // 带真库的 V1 集成测试同时带 @Tag("integration") 与 @EnabledIfEnvironmentVariable，默认不跑。
            // 行级安全由归属列保证的：user_id / folder / 记录外键维度。
            // bbs_topic / bbs_sensitive_word / bbs_vip 是"本来就无法按校隔离"——本轮只做"不再报错"，
            // 是否要给它们加列并按校隔离，见 audit-evidence/full-sweep-2026-09-21/ 的待决口径。
            "bbs_user_wallet",           // 用户钱包（V15 建表，uk_user_id 行级唯一；充值到账链路）
            "bbs_user_wallet_record",    // 钱包流水（V15 建表，user_id 维度）
            "bbs_payment_compensation",  // 支付补偿工单（V15 建表，user_id/orderNum 维度）
            "pay_config",                // 支付配置（V2 建表，config_type 全局唯一；忽略清单里的 bbs_pay_config 是幽灵名，从未命中）
            "task_order_applicant",      // 任务报名（V42 建表，orderId+userId 维度；忽略清单里的 bbs_task_order_applicant 是幽灵名）
            "bbs_ai_token",              // AI 额度（user_id 维度）
            "bbs_vip",                   // VIP 权益（user_id 维度）
            "bbs_user_level",            // 用户等级（user_id 维度）
            "bbs_user_address",          // 收货地址（user_id 维度）
            "bbs_badge",                 // 徽章目录（全局字典）
            "bbs_user_badge",            // 用户徽章（user_id 维度）
            "bbs_focus",                 // 关注关系（userId→targetId 维度）
            "bbs_like_record",           // 点赞事实（userId→targetId 维度）
            "bbs_comment_like",          // 评论点赞（userId→commentId 维度）
            "bbs_voteresult",            // 投票结果（经 contentId 关联，帖子行已有租户隔离）
            "bbs_topic",                 // 话题（全局话题表，DDL 无学校列）
            "bbs_topic_subscribe",       // 话题订阅（userId+topicId 维度）
            "bbs_sensitive_word",        // 敏感词库（全局字典，无学校列）
            "flyway_schema_history"      // Flyway 迁移表
    );

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        // 多租户插件（必须放在分页之前）
        // C-8-TENANT: 使用按表解析租户列名的子类，camelCase 租户列表(bbs_inform等)注入 schoolId，
        // 其余表行为与 MP 原生 TenantLineInnerInterceptor 完全一致（注入 school_id）
        interceptor.addInnerInterceptor(new SchoolTenantLineInterceptor(new TenantLineHandler() {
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

    /**
     * C-8-TENANT修复: 按表解析租户列名的租户拦截器。
     * <p>MP 3.5.12 的 {@link TenantLineHandler} 接口只有无参 getTenantIdColumn()
     * （javap 核实: getTenantId/getTenantIdColumn()/ignoreTable/ignoreInsert 四方法，
     * 无按表名重载），故通过子类覆写实现按表列名:</p>
     * <ul>
     *   <li>{@link #getAliasColumn(Table)} — SELECT/UPDATE/DELETE 的 WHERE 注入路径
     *       （父类 buildTableExpression 调用本方法构造 EqualsTo）；</li>
     *   <li>{@link #processInsert} — INSERT 列/值注入路径（父类直接用无参
     *       getTenantIdColumn() 追加列名），camel 租户列表复刻父类逻辑仅替换列名解析，
     *       非 camel 表直接委托 super 保持原生行为。</li>
     * </ul>
     */
    static final class SchoolTenantLineInterceptor extends TenantLineInnerInterceptor {

        SchoolTenantLineInterceptor(TenantLineHandler tenantLineHandler) {
            super(tenantLineHandler);
        }

        /**
         * 租户条件列名按表解析（与父类一致: 有别名时需带别名前缀，兼容隐式内连接）
         */
        @Override
        protected Column getAliasColumn(Table table) {
            StringBuilder column = new StringBuilder();
            if (table.getAlias() != null) {
                column.append(table.getAlias().getName()).append('.');
            }
            column.append(tenantColumnFor(table.getName()));
            return new Column(column.toString());
        }

        @Override
        protected void processInsert(Insert insert, int index, String sql, Object obj) {
            if (!CAMEL_CASE_TENANT_TABLES.contains(insert.getTable().getName())) {
                // 非 camel 租户列表: 与 MP 原生行为一致（列名 school_id）
                super.processInsert(insert, index, sql, obj);
                return;
            }
            processInsertWithColumn(insert, tenantColumnFor(insert.getTable().getName()), obj);
        }

        /**
         * 复刻 TenantLineInnerInterceptor#processInsert（MP 3.5.12），仅租户列名按表解析
         */
        private void processInsertWithColumn(Insert insert, String tenantIdColumn, Object obj) {
            TenantLineHandler handler = getTenantLineHandler();
            if (handler.ignoreTable(insert.getTable().getName())) {
                return;
            }
            List<Column> columns = insert.getColumns();
            if (CollectionUtils.isEmpty(columns)) {
                // 针对不给列名的insert 不处理
                return;
            }
            if (handler.ignoreInsert(columns, tenantIdColumn)) {
                // 针对已给出租户列的insert 不处理
                return;
            }
            columns.add(new Column(tenantIdColumn));
            Expression tenantId = handler.getTenantId();
            // INSERT ... ON DUPLICATE KEY UPDATE 时同步追加租户列赋值
            List<UpdateSet> duplicateUpdateSets = insert.getDuplicateUpdateSets();
            if (CollectionUtils.isNotEmpty(duplicateUpdateSets)) {
                duplicateUpdateSets.add(new UpdateSet(new Column(tenantIdColumn), tenantId));
            }
            Select select = insert.getSelect();
            if (select instanceof PlainSelect) {
                processInsertSelectWithColumn(select, tenantIdColumn, (String) obj);
            } else if (insert.getValues() != null) {
                Values values = insert.getValues();
                ExpressionList<Expression> expressions = (ExpressionList<Expression>) values.getExpressions();
                if (expressions instanceof ParenthesedExpressionList) {
                    expressions.addExpression(tenantId);
                } else {
                    if (CollectionUtils.isNotEmpty(expressions)) {
                        int len = expressions.size();
                        for (int i = 0; i < len; i++) {
                            Expression expression = expressions.get(i);
                            if (expression instanceof ParenthesedExpressionList) {
                                ((ParenthesedExpressionList<Expression>) expression).addExpression(tenantId);
                            } else {
                                expressions.add(tenantId);
                            }
                        }
                    } else {
                        expressions.add(tenantId);
                    }
                }
            } else {
                throw ExceptionUtils.mpe("Failed to process multiple-table update, please exclude the tableName or statementId");
            }
        }

        /**
         * 复刻 processInsertSelect/appendSelectItem（INSERT ... SELECT 路径），仅追加的租户列名按表解析
         */
        private void processInsertSelectWithColumn(Select selectBody, String tenantIdColumn, String whereSegment) {
            if (selectBody instanceof PlainSelect plainSelect) {
                FromItem fromItem = plainSelect.getFromItem();
                if (fromItem instanceof Table) {
                    processPlainSelect(plainSelect, whereSegment);
                    appendSelectItemWithColumn(plainSelect.getSelectItems(), tenantIdColumn);
                } else if (fromItem instanceof Select subSelect) {
                    appendSelectItemWithColumn(plainSelect.getSelectItems(), tenantIdColumn);
                    processInsertSelectWithColumn(subSelect, tenantIdColumn, whereSegment);
                }
            } else if (selectBody instanceof ParenthesedSelect parenthesedSelect) {
                processInsertSelectWithColumn(parenthesedSelect.getSelect(), tenantIdColumn, whereSegment);
            }
        }

        private void appendSelectItemWithColumn(List<SelectItem<?>> selectItems, String tenantIdColumn) {
            if (CollectionUtils.isEmpty(selectItems)) {
                return;
            }
            if (selectItems.size() == 1) {
                Expression expression = selectItems.get(0).getExpression();
                if (expression instanceof AllColumns) {
                    return;
                }
            }
            selectItems.add(new SelectItem<>(new Column(tenantIdColumn)));
        }
    }
}
