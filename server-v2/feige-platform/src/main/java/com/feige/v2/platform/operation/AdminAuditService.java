package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 管理动作审计服务（附录B Task 11 "强制退款、放款、余额调整、封禁和认证审核写入审计表并支持查询"）。
 *
 * <p>这些动作的共同点：它们改变或绕过了正常业务流，因此**没有理由就能执行**是不可接受的。
 * 本服务把这条要求变成构造期约束：
 * <ul>
 *   <li>{@link SensitiveAction#requiresApproval()} 的动作必须带 {@code approval_ref}
 *       （审批单/工单号），否则拒绝执行审计登记；</li>
 *   <li>理由非空白，长度下限与服务侧契约同源（{@link #REASON_MINIMUM}），见本类 javadoc 末段；</li>
 *   <li>IP 只登记 /24 前缀（{@code ip_prefix} 列），完整 IP 属 PII；</li>
 *   <li>审计行 append-only：本服务没有 update/delete 方法。</li>
 * </ul>
 *
 * <p><b>一次请求 = 一行审计</b>，包括幂等重放与"结算命令已投递过（NO_OP）"那两次：
 * 审计记的是"某管理员在某时刻对某目标发起了某动作，结局如何"，业务结局写进
 * {@code after_summary}。幂等重放不产生第二份资金事实，但确实是一次真实的按钮操作，
 * 抹掉它等于让重试过的管理员动作查不到痕迹。
 *
 * <p><b>为什么不设"理由至少 8 字"这类长度门槛</b>：交付层的 {@code reason} 由契约
 * （{@code AdminUserActionRequest}/{@code AdminContentModerationRequest}/{@code AdminOrderActionRequest}
 * 的 {@code minLength}）承诺，审计侧要求更多就等于在**动作已经提交之后**才判请求非法——
 * 封禁已经生效、退款已经投递，回执却是 500 且没有审计行，正是本服务要消灭的那一格。
 * 占位理由的真实闸门是 {@code approval_ref}（资金类必填）与身份侧 MFA，不是散文长度；
 * 理由按原文入表，"随便写两个字"本身在审计查询里就是可见证据。
 */
public final class AdminAuditService {

    /** 与契约 {@code reason.minLength} 同源；改一边必须改另一边。 */
    public static final int REASON_MINIMUM = 2;

    /** 动作码上限：契约 {@code action} 查询参数与 {@code operation_audit.action} 列同宽。 */
    public static final int ACTION_MAX_LENGTH = 64;

    /**
     * 敏感动作目录：管理员"代人处置"的那一类动作，取值直接成为 {@code operation_audit.action}。
     *
     * <p><b>它是"平台侧那个写入者"的值域，不是整张表的值域</b>（§38 我把它写成"就是值域"，那句话过头了，本轮改成实测）：
     * 同一列里还躺着第二套词汇——身份/领域侧经 {@code AuditTrailPort} → {@code JooqAuditTrail} 直插
     * {@code operation_audit}，动作码是<b>点号小写</b>（主代码实测 22 种 / 30 处写入点，其中 2 处是
     * {@code SystemActorFact} 走 {@code security_event}，其余 28 处与本平台目录同写一列：{@code identity.account.ban}、
     * {@code tenant.membership.revoke}、{@code verification.queue} …），另有 {@code AdminMfaService} 拼出的
     * {@code mfa.<高风险动作名>}（4 处，随 {@code HighRiskAction} 的 6 个取值展开）。全仓七个写入点（本类的 {@link #record}、
     * {@code AdminQueryService} 三处、{@code OperationApplicationService} 的私有 helper 六个动作、
     * {@code ModerationApplicationService} 两处）的动作码形参都是本枚举，编译器不再放行游离字符串。
     * 收口前不是这样——目录外躺着 10 个码，其中 {@code AD_SLOT_*} 的 targetType 被
     * {@code action.split("_")[0]} 切成 "AD"，跨校导出拼出过 {@code CROSS_TENANT_导出}
     * （按 action 精确匹配的审计查询查不到这种码）。另三个服务是"业务动作自带留痕"，
     * 不走本类的审批引用/理由门槛，但<b>管理员强动作先在这里登记</b>，别再造一个游离码；
     * 码的形状（大写下划线、≤64）由 {@code JooqOperationAuditGateway#requireActionCode} 守住，但要说清：
     * <b>那道闸挂在这一个写入者上，不挂在整个表上</b>——把它挪到公共路径会当场打断上面那批身份写入点
     * （28 处静态码 + 4 处 {@code mfa.<动作名>} 动态拼接）。
     * 两个直接后果：① {@code GET /admin/audit-logs?action=} 是精确匹配，按目录码查不到身份侧那些点号行；
     * ② {@code AuditTrailPort.AuditFact} 带 {@code outcome}（ALLOWED/DENIED），该表到 V27 为止<b>没有这一列</b>，
     * 主代码 11 处 {@code audit.deny(...)} 写进去的"被拒"因此与放行行结构上不可区分——
     * {@code mfa.<动作名>} 与 {@code mfa.enrollment.confirm} 更是<b>同一个动作码既写拒绝又写通过</b>，只能靠 reason
     * 文案读。V28 补了这列、{@code JooqAuditTrail} 写值，读侧也把它下发成契约的
     * {@code AuditLog.state}（ALLOWED→APPLIED / DENIED→DENIED / 列为 NULL→UNKNOWN）——台账 §49 收写侧、§52 收读侧。
     * 已经补齐的一件事：{@code /admin/audit-logs} 有 {@code state} 筛选参数（契约 {@code openapi.yaml}
     * 的 {@code state} 查询参数 + {@code V2AdminReadController} 把它收进 {@code AuditFilter}），
     * "只查被拒的"可以做到——该参数按上面那套三态取值（APPLIED / DENIED / UNKNOWN），
     * 由 {@code operation_audit.outcome} 落值，不是客户端自己判的。
     * （2026-10-12 全维度审查修正：此处原写"没有 {@code state} 筛选参数，'只查被拒的'还做不到"，
     * 与契约和读侧实现都相反；这类"登记说没有、实际有"的注释会劝退使用者，已按代码校正。）
     *
     * <p><b>{@code requiresApproval} 只标在资金类动作上，这是按契约定的而不是按"看着严重"定的</b>：
     * 全仓契约请求体里只有一个审批引用字段（{@code openapi.yaml} 全文 {@code approvalId} 命中 1 处、
     * {@code approval_ref} 0 处，就是 {@code AdminOrderActionRequest} 那个），管理端订单动作路由在进入
     * 领域前就用 {@code V2AdminOrderController#requireApproval} 校它并抛
     * {@code ADMIN_ACTION_REQUIRES_APPROVAL}。认证审核/撤销、访问策略变更这些身份类动作的请求体里没有
     * 任何审批字段可填，把它们标成 {@code true} 等于要求客户端发一个不存在的字段——动作已经在领域里生效，
     * 回执却是 {@code ADMIN_ACTION_REQUIRES_APPROVAL}，而且因为异常在 {@link #record} 里抛，
     * <b>这一次强操作连审计行都不会留下</b>，正是本类要消灭的那一格。
     * 身份侧的真实闸门是 MFA 二次因子（{@code StudentVerificationApplicationService#review/revoke}
     * 调 {@code adminMfa.requireSecondFactor(HighRiskAction.STUDENT_VERIFICATION_*)}）+ 必填理由。
     */
    public enum SensitiveAction {

        /** 管理员强制退款 */
        FORCE_REFUND(true),
        /** 担保资金放款 */
        ESCROW_RELEASE(true),
        /** 人工余额调整 */
        BALANCE_ADJUST(true),
        /** 管理员强制完成订单 */
        ORDER_FORCE_COMPLETE(true),
        /** 管理员强制取消订单 */
        ORDER_FORCE_CANCEL(true),
        /** 管理员关闭未成交订单 */
        ORDER_CLOSE(true),
        /** 仲裁裁决（给出裁决结论与裁决退款额，直接决定资金的去向） */
        ARBITRATION_RULE(true),
        /** 执行仲裁裁决（按裁决金额投递退款命令；可能真实出账） */
        ARBITRATION_EXECUTE(true),
        /** 发起管理端审批申请（订单强操作的二次确认单；申请动作自身不需要审批引用） */
        APPROVAL_REQUEST(false),
        /** 复核通过管理端审批单（四眼原则：申请人不得复核自己的单） */
        APPROVAL_APPROVE(false),
        /** 驳回管理端审批单（驳回理由必填） */
        APPROVAL_REJECT(false),
        /** 账号封禁 */
        ACCOUNT_BAN(false),
        /** 账号解封 */
        ACCOUNT_ENABLE(false),
        /** 账号禁言（只压发内容，不压登录） */
        ACCOUNT_MUTE(false),
        /** 账号解禁 */
        ACCOUNT_UNMUTE(false),
        /** 管理员吊销某账号的全部设备会话 */
        ACCOUNT_SESSIONS_REVOKE(false),
        /** 管理员重置账号登录凭据（一次性临时密码经短信投递，响应不含口令） */
        ACCOUNT_CREDENTIAL_RESET(false),
        /** 授予版主角色 */
        MODERATOR_GRANT(false),
        /** 回收版主角色 */
        MODERATOR_REVOKE(false),
        /** 学生认证审核通过 */
        VERIFICATION_APPROVE(false),
        /** 学生认证审核驳回 */
        VERIFICATION_REJECT(false),
        /** 认证撤销 */
        VERIFICATION_REVOKE(false),
        /** 学校访问策略变更（影响全校学生的发布/浏览门槛） */
        SCHOOL_ACCESS_POLICY_CHANGE(false),
        /** 内容审核通过 */
        CONTENT_APPROVE(false),
        /** 内容审核驳回 */
        CONTENT_REJECT(false),
        /** 内容置顶 */
        CONTENT_TOP(false),
        /** 内容取消置顶 */
        CONTENT_UNTOP(false),
        /** 内容折叠 */
        CONTENT_FOLD(false),
        /** 内容取消折叠 */
        CONTENT_UNFOLD(false),
        /** 内容强制删除 */
        CONTENT_FORCE_DELETE(false),
        /** 内容恢复可见 */
        CONTENT_RESTORE(false),
        /** 内容加精（标记为精华，只影响分发权重） */
        CONTENT_FEATURED(false),
        /** 内容取消精华 */
        CONTENT_UNFEATURED(false),
        /** 审核台揭示匿名内容作者的真实身份（PII 读取动作，必须留痕） */
        CONTENT_AUTHOR_REVEAL(false),
        /** 管理员删除评论（终态 DELETED，不冒充作者自删） */
        COMMENT_DELETE(false),
        /** 平台级跨校读取 */
        CROSS_TENANT_READ(false),
        /** 导出任务创建（明细行仍由各自的 subject 导出） */
        EXPORT_CREATE(false),
        /** 公告发布 */
        ANNOUNCEMENT_PUBLISH(false),
        /** 公告下线 */
        ANNOUNCEMENT_WITHDRAW(false),
        /** 公告编辑（仅草稿/已撤回） */
        ANNOUNCEMENT_EDIT(false),
        /** 广告位上线 */
        AD_SLOT_ACTIVATE(false),
        /** 广告位暂停 */
        AD_SLOT_PAUSE(false),
        /** 广告位创建（投放位/素材/链接/档期；V85 投放管理接线） */
        AD_SLOT_CREATE(false),
        /** 反馈工单接单处理 */
        FEEDBACK_HANDLE(false),
        /** 反馈工单结单 */
        FEEDBACK_CLOSE(false),
        /** 人工审核放行 */
        MODERATION_APPROVE(false),
        /** 人工审核驳回 */
        MODERATION_REJECT(false),
        /** 人工审核升级到上一级 */
        MODERATION_ESCALATE(false),
        /** 举报裁决成立（维持折叠/下架联动） */
        REPORT_UPHELD(false),
        /** 举报裁决驳回（误报，联动解封被折叠评论） */
        REPORT_REJECTED(false),
        /** 管理员改写评价正文（verdict=EDITED；审计只记"已改写"，原文与改写稿都不落审计——PII） */
        RATING_EDIT(false),
        /** 页面模板下线（线上 release 终止 + 模板归档，产物由渲染 worker 回收） */
        PAGE_OFFLINE(false),
        /** 页面发布（v1 发布即激活：红线预检通过后 release 同步生效；审计含 releaseId/revision 定位版本） */
        PAGE_PUBLISH(false),
        /** 页面回滚（新增 release 指向旧修订；审计含 releaseId/目标 revision） */
        PAGE_ROLLBACK(false),
        /** 新建板块 */
        BOARD_CREATE(false),
        /** 新建活动 */
        ACTIVITY_CREATE(false),
        /** 管理员核验活动签到（扫码核销；重复扫码幂等不重复记账） */
        ACTIVITY_CHECK_IN(false),
        /** 管理员敏感查看跑腿订单联系方式（真实手机号；理由必填，响应不含收货码） */
        ERRAND_CONTACT_VIEW(false),
        /** 管理员重置跑腿收货码（旧码作废，新明文只经发布者端点可见） */
        RECEIPT_CODE_RESET(true),
        /** 管理员敏感查看用户跑腿档案（用户维度的骑手状态/订单计数/最近订单聚合；理由必填） */
        ERRAND_PROFILE_VIEW(false),
        /** 管理员发布跑腿履约配置版本（DRAFT→PUBLISHED，旧版本置 SUPERSEDED；审批引用必带） */
        CONFIG_PUBLISH(true),
        /** 管理员回滚跑腿履约配置到历史版本（回滚即新发布，不覆盖旧行；审批引用必带） */
        CONFIG_ROLLBACK(true),
        /** 管理员撤销跑腿配置的定时生效（SCHEDULED→SUPERSEDED；当前发布不受影响，审批引用不强制——
         *  撤销只是让"尚未生效的变更"作废，不改变任何已生效行为） */
        CONFIG_SCHEDULE_CANCEL(false),
        /** 管理员关闭分层 SLA 救援任务（OPEN→DONE，处置结论即审计理由） */
        SLA_TASK_CLOSE(false),
        /** 管理员裁决风险误判申诉（UPHELD=维持高风险 / OVERTURNED=误判翻案，结论即审计理由） */
        RISK_APPEAL_RESOLVE(false),
        /** 管理员裁决跑腿待确认期异议 / 售后期争议（upholdUser 决定是否支持用户；结论即审计理由，审批引用必带） */
        ERRAND_DISPUTE_RESOLVE(true),
        /** 管理员登记跑腿订单风险等级（中高风险阻断自动完结；原因即审计理由，审批引用必带） */
        ERRAND_RISK_MARK(true),
        /** 管理员判定骑手违约回退（订单过期 + 用户全额退款 + 对骑手投递扣款；原因即审计理由，审批引用必带） */
        ERRAND_RIDER_DEFAULT(true),
        /** 管理员审批骑手资质（落 approved_at/approved_by，待审 → 可接单；重复审批 409，审批引用必带） */
        ERRAND_RIDER_APPROVE(true),
        /** 管理员停用 / 解除停用骑手（suspendedUntil 为空即解除；原因即审计理由，审批引用必带） */
        ERRAND_RIDER_SUSPEND(true),
        /** 管理员驳回骑手资质（落 denied_at/denied_by/denied_reason，待审 → 已驳回；重复驳回 409，审批引用必带） */
        ERRAND_RIDER_DENY(true),
        /**
         * 管理员调整骑手资质等级（P1-13：BASIC/VERIFIED/PRO，与订单 requiredRiderTier 同一尺度）。
         * 这一列此前恒为 BASIC，导致 requiredRiderTier>=2 的订单永久无人可接；调整直接改变
         * "谁能接哪类单"，因此按敏感动作记账，审批引用必带。
         */
        ERRAND_RIDER_QUALIFY(true),
        /**
         * 管理员配置骑手可服务时段（P3-29：active_from/active_to）。这两列此前零写入口、恒为 NULL，
         * 时段判定恒真；配置后直接决定"骑手哪些时刻能接单"，按敏感动作记账，审批引用必带。
         */
        ERRAND_RIDER_SERVICE_WINDOW(true),
        /**
         * 管理员配置骑手可服务校园区域（P3-29：allowed_zone）。这一列此前零写入口且零判定读者，
         * "骑手可服务校园"的限制根本没有实现；配置后直接决定"骑手能接哪些校园的单"，
         * 按敏感动作记账，审批引用必带。
         */
        ERRAND_RIDER_SERVICE_ZONE(true),
        /**
         * 管理端查看骑手证件照片（S1：审批盲审修复）。证件照含身份证/学生证等 PII，
         * 每次查看都必须留痕——签名 URL 短时效、对象仍在媒体上下文 ACL 管控下。
         */
        ERRAND_RIDER_DOCUMENTS_VIEW(false),
        /** 管理员更新二手闲置全局设置（额度/会员/毕业季/IM 保留口径；变更理由必填，随行落 before/after 摘要） */
        SECONDHAND_SETTINGS_UPDATE(false),
        /** 管理员审核二手商品（APPROVE=上架 / REJECT=驳回；审核说明必填，审批引用=商品 ID） */
        SECONDHAND_LISTING_REVIEW(false),
        /** 管理员敏感查看用户二手 360° 档案（认证/统计/信用/最近商品；理由必填，随访问审计双轨落库） */
        SECONDHAND_PROFILE_VIEW(false),
        /** 管理员查看二手订单买卖双方私信沟通记录（只读；理由必填，一次查看一行审计） */
        SECONDHAND_ORDER_CHAT_VIEW(false),
        /** 平台管理员新建校区（租户本身；名称与切校策略随审计落库） */
        SCHOOL_CREATE(false),
        /** 校区信息/切校策略变更（名称、启停、会员切校锁定；变更摘要落 after_summary） */
        SCHOOL_UPDATE(false),
        /** 提现放款（解冻槽位出款给用户；理由必填，资金侧另有结算审计双轨） */
        WITHDRAWAL_RELEASE(false),
        /** 提现驳回（解冻回可用余额；驳回理由必填，与身份侧 WITHDRAWAL_REJECTED 审计双轨） */
        WITHDRAWAL_REJECT(false),
        /** 平台级安全策略更新（V88：登录锁定/密码强度/异常告警阈值，GLOBAL 影响全部学校） */
        SECURITY_POLICY_UPDATE(false),
        /** 管理后台 IP 白名单新增（V88：GLOBAL 访问控制，放开一条 CIDR 即改变全平台管理端入口） */
        SECURITY_IP_WHITELIST_ADD(false),
        /** 管理后台 IP 白名单删除（V88：GLOBAL 访问控制，删错一条可能把运维自己挡在门外） */
        SECURITY_IP_WHITELIST_REMOVE(false),
        /** 查看登录安全审计（含明文登录名/设备指纹等 PII；一次查看一行审计） */
        SECURITY_LOGIN_LOGS_VIEW(false),
        /**
         * 敏感词新增 / 重新启用（V82 本地敏感词库）：把词放回生效池，直接改变发布链路的
         * 本地过滤行为（命中即转人工）。批量添加按"一次请求 = 一行审计"登记（targetId 空，
         * 明细在 after_summary）。
         */
        SENSITIVE_WORD_ADD(false),
        /** 敏感词删除 / 停用（V82）：把词移出生效池；停用留档可追溯，删除连同词表行一并移除 */
        SENSITIVE_WORD_REMOVE(false),
        /** 管理端创建话题（2026-10-24 补审计：契约 description 早已声称，实现此前缺席） */
        TOPIC_CREATE(false),
        /** 管理端话题改名（before/after 摘要落新旧名） */
        TOPIC_RENAME(false),
        /** 管理端话题停用（软删除；理由必填，停用后 C 端全部读路径立即不可见） */
        TOPIC_ARCHIVE(false),
        /** 管理员查看某用户参与的私信会话列表（理由必填；一次查看一行审计） */
        DM_CONVERSATIONS_VIEW(false),
        /** 管理员查看指定会话的私信正文（PII；理由必填，一次查看一行审计，销毁消息只回元数据） */
        DM_CHAT_VIEW(false),
        /** 管理员改写协议/政策文档标题/正文/版本（V109；仅 DRAFT/OFFLINE 态允许，理由必填） */
        AGREEMENT_UPDATE(false),
        /** 管理员发布协议/政策文档（V109；DRAFT 或 OFFLINE → PUBLISHED，C 端立即可见，理由必填） */
        AGREEMENT_PUBLISH(false),
        /** 管理员下线协议/政策文档（V109；PUBLISHED → OFFLINE，C 端立即 404，理由必填） */
        AGREEMENT_OFFLINE(false),
        /** 平台管理员保存支付渠道凭据（V119 保险柜；审计只记渠道与版本，绝不记材料本体） */
        PAYMENT_CONFIG_SAVE(false),
        /** 平台管理员启/停支付渠道收款（V119 kill switch；停用即时生效，在途退款不受影响） */
        PAYMENT_CONFIG_TOGGLE(false),
        /** 管理员把一条客户端错误上报标记为已处理（V120 monitoring/errors；只改状态，不改内容） */
        CLIENT_ERROR_RESOLVE(false),
        /** 管理员新建积分奖励目录行（V135；码/分值/库存都在这条审计的 after 摘要里） */
        REWARD_CREATE(false),
        /** 管理员改写积分奖励目录（V135；改价、改库存、上下架——不影响历史兑换凭证） */
        REWARD_UPDATE(false),
        /** 管理员核销积分兑换（V135；到店把东西给出去，状态 REDEEMED→FULFILLED） */
        REWARD_FULFILL(false),
        /** 管理员撤销积分兑换（V135；同事务还库存并退积分，只有待核销的单可撤） */
        REWARD_CANCEL(false),
        /** 管理员保存平台客服联系方式（V137；换/清客服二维码、改公告——C 端引导面全平台可见） */
        CONTACT_CONFIG_UPDATE(false);

        private final boolean requiresApproval;

        SensitiveAction(boolean requiresApproval) {
            this.requiresApproval = requiresApproval;
        }

        public boolean requiresApproval() {
            return requiresApproval;
        }

        public String actionCode() {
            return name();
        }
    }

    private final OperationAuditGateway audit;
    private final TimeProvider time;

    public AdminAuditService(OperationAuditGateway audit, TimeProvider time) {
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 登记一次敏感动作；校验不通过直接失败，调用方不得吞掉。 */
    public OperationAuditGateway.OperationAuditEntry record(ActiveTenant tenant, SensitiveAction action,
                                                            String targetType, PublicId targetId, String reason,
                                                            String approvalRef, String beforeSummary,
                                                            String afterSummary, String rawIp, String traceId) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(action, "action");
        require(reason != null && reason.trim().length() >= REASON_MINIMUM, ErrorCode.VALIDATION_FAILED,
                "敏感操作必须写明理由（至少 " + REASON_MINIMUM + " 字）");
        if (action.requiresApproval()) {
            require(approvalRef != null && !approvalRef.isBlank(), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                    action + " 必须携带审批引用（approval_ref）");
        }
        require(targetType != null && !targetType.isBlank(), ErrorCode.VALIDATION_FAILED, "审计目标类型缺失");
        Instant now = time.now();
        // 平台级动作以 tenant_id = NULL 表达"不属于任何单校"，校级动作强制带本校
        Long auditTenantId = tenant.isPlatformAdmin() && action == SensitiveAction.CROSS_TENANT_READ
                ? null
                : tenant.tenantId();
        OperationAuditGateway.OperationAuditEntry entry = new OperationAuditGateway.OperationAuditEntry(
                PublicId.random(), auditTenantId, tenant.actorId(), tenant.role(), action.actionCode(),
                targetType, targetId, beforeSummary, afterSummary, reason.trim(), approvalRef, traceId,
                ipPrefix(rawIp), now, OperationAuditGateway.Outcome.ALLOWED);
        audit.append(entry);
        return entry;
    }

    /**
     * 审计查询：两条分支共用"按操作者收窄"这一条规则。
     *
     * <p>校级管理员 = 本校该操作者的行；平台级管理员 = 本人（或指定操作者）在自己租户里的行
     * ∪ 平台级行（{@code tenant_id IS NULL}）。平台分支原先读的是"只有 {@code tenant_id IS NULL}
     * 的行集"，那样会同时犯两个错：漏掉平台管理员自己做的每一条强操作（那些行记在他的租户下，
     * 不是 NULL），又把 {@code actorId} 参数丢在地上不捡——留空查询本该是"只看本人"，
     * 结果返回的是别的平台管理员的动作，在审计场景里等于把别人的行为算到他头上。
     */
    public CursorPage<OperationAuditGateway.OperationAuditEntry> listForActor(ActiveTenant tenant, PublicId actorId,
                                                                             PublicId cursor, int limit,
                                                                             OperationAuditGateway.AuditFilter filter) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(actorId, "actorId");
        requirePaging(limit);
        OperationAuditGateway.AuditFilter effective = requireFilterShape(filter == null
                ? OperationAuditGateway.AuditFilter.NONE : filter);
        if (tenant.isPlatformAdmin()) {
            return audit.listVisibleToPlatformAdmin(actorId, tenant.tenantId(), cursor, limit, effective);
        }
        return audit.listByActor(tenant.tenantId(), actorId, cursor, limit, effective);
    }

    /**
     * 筛选条件本身也要校：动作码按契约上限 64（与 {@code operation_audit.action} 列同宽），
     * 时间窗必须同向——倒挂的窗口返回空页看起来像"这个人没做过任何事"，是最难被发现的错。
     */
    private static OperationAuditGateway.AuditFilter requireFilterShape(OperationAuditGateway.AuditFilter filter) {
        require(!filter.hasAction() || filter.action().trim().length() <= ACTION_MAX_LENGTH,
                ErrorCode.VALIDATION_FAILED, "动作码最长 " + ACTION_MAX_LENGTH + " 字符");
        require(filter.from() == null || filter.to() == null || filter.from().isBefore(filter.to()),
                ErrorCode.VALIDATION_FAILED, "审计时间窗方向倒挂：from 必须早于 to");
        return filter.hasAction() ? new OperationAuditGateway.AuditFilter(filter.action().trim(), filter.from(),
                filter.to(), filter.states()) : filter;
    }

    public Optional<OperationAuditGateway.OperationAuditEntry> entryOf(PublicId entryId) {
        return audit.findById(entryId);
    }

    /**
     * IPv4 归一到 /24 前缀（{@code a.b.c.0/24}）。
     *
     * <p>非法或 IPv6 输入统一记为 {@code unknown}，绝不回退成完整地址 —— 完整 IP 是 PII。
     */
    public static String ipPrefix(String rawIp) {
        if (rawIp == null || rawIp.isBlank()) {
            return null;
        }
        String ip = rawIp.trim();
        int v6 = ip.indexOf('%');
        if (v6 > 0) {
            ip = ip.substring(0, v6);
        }
        if (ip.indexOf(':') >= 0) {
            return "unknown";
        }
        String[] parts = ip.split("\\.");
        if (parts.length != 4) {
            return "unknown";
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return "unknown";
            }
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) {
                    return "unknown";
                }
            }
            if (Integer.parseInt(part) > 255) {
                return "unknown";
            }
        }
        return parts[0] + "." + parts[1] + "." + parts[2] + ".0/24";
    }

    private static void requirePaging(int limit) {
        if (limit < 1 || limit > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~200");
        }
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }
}
