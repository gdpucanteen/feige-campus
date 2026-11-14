package com.feige.v2.web.rest.admin;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.domain.Report;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.domain.GrowthReward;
import com.feige.v2.identity.domain.RewardRedemption;
import com.feige.v2.identity.domain.VerificationType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.media.MediaObject;
import com.feige.v2.platform.operation.Activity;
import com.feige.v2.platform.operation.ActivitySignup;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.ApprovalRequest;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.PageModel;
import com.feige.v2.platform.rating.CourseRating;

/**
 * 管理端列表筛选的<b>取值域</b>：每个 subject 那一列真能写哪些值。
 *
 * <p>为什么要在 Web 边界再钉一遍，而不是让 SQL 自己去比：契约里的 {@code state} 参数原先复用
 * {@code ReleaseState} / {@code ContentState} 两个"看着像"的枚举，而它们与被筛的列根本不是一回事
 * （台账 §69 实测：{@code activity.state} 真值域是 DRAFT/OPEN/FULL/CLOSED/CANCELLED/SETTLED，
 * {@code feedback_ticket.state} 是 OPEN/HANDLING/CLOSED，{@code course_rating.state} 是
 * PUBLISHED/HIDDEN/DELETED）。把参数接进 SQL 之后，域外的值不会报错，只会把管理员带到
 * 一个"筛过了但其实没有这一格"的空页上——比原先的本地筛选更难发现。这里把值域收口成一条 400：
 * 拼错的状态、别台状态机的状态、以及被契约里那个旧枚举骗出来的值，都在进 SQL 之前被拒。
 *
 * <p>每一条都写着<b>事实源</b>（领域常量或枚举的全限定名），并由
 * {@code AdminStateVocabularyTest} 用反射逐条比对：领域加一个状态而这里没跟上 ⇒ 测试当场变红。
 * {@code ACTIVITY} 是唯一例外——活动没有任何写入用例（能力登记表里那条 503 就是它），
 * 所以它的域只能以 V7 建表时的列声明域为准，测试里也按这条单独说明。
 *
 * <p><b>本类同时管出参</b>：{@link #EMITTED} 登记了契约里每一枚枚举属性（响应行 schema 名 + 属性名），
 * 交付层按必发/可选两种出口过闸（{@link #requireEmitted} / {@link #emitOrOmit}）。理由与入参那条对称：
 * 入参越界是客户端写错了词，出参越界是库里那一格写着契约说不出来的值——两边都收口在同一个地方，
 * 才有"契约 ⇄ 服务端 ⇄ 页面标签表"这条能对账的链。哪一格走哪个出口不由这里手写，
 * 由契约的 {@code required} 决定，判据见门禁 H 段。
 */
public final class AdminStateVocabulary {

    /** 出处：{@link ContentStatus}（content.state 的唯一写入方是内容域聚合）。 */
    public static final List<String> CONTENT = names(ContentStatus.values());

    /** 出处：{@link Announcement} 的公开状态常量（公告只有一个写入方：管理端发布用例）。 */
    public static final List<String> ANNOUNCEMENT = List.of(Announcement.DRAFT, Announcement.PUBLISHED,
            Announcement.EXPIRED, Announcement.WITHDRAWN);

    /** 出处：{@link Announcement} 的受众常量（ALL / VERIFIED_ONLY，BOARD_ONLY 没有成员事实源）。 */
    public static final List<String> ANNOUNCEMENT_AUDIENCE = List.of(Announcement.AUDIENCE_ALL,
            Announcement.AUDIENCE_VERIFIED_ONLY);

    /** 出处：{@link PageModel.Template} 的公开状态常量。 */
    public static final List<String> PAGE = List.of(PageModel.Template.DRAFT, PageModel.Template.PUBLISHED,
            PageModel.Template.ARCHIVED);

    /**
     * 出处：契约 {@code PageDraft.state} 的封闭枚举（只有 DRAFT 一格）。REST 草稿路由
     * （{@code /admin/pages/drafts} 与 {@code /admin/pages/{pageId}/drafts}）的
     * {@code toDraftView} 恒发 DRAFT——发布后的状态事实走 {@code PageReleaseReceipt.state}，
     * 不在这一格的值域里。
     */
    public static final List<String> PAGE_DRAFT_STATE = List.of(PageModel.Template.DRAFT);

    /** 出处：V72 自定义角色的启停状态（{@code AdminRole} 聚合的两个终态常量；内置行恒发 ACTIVE）。 */
    public static final List<String> ROLE_STATUS =
            List.of(com.feige.v2.identity.domain.AdminRole.STATUS_ACTIVE,
                    com.feige.v2.identity.domain.AdminRole.STATUS_DISABLED);

    /** 出处：契约 {@code AdminMediaAuditUrl.moderationState} 的封闭枚举（媒体对象审核态，顺序即契约）。 */
    public static final List<String> MEDIA_MODERATION_STATE =
            List.of(MediaObject.PENDING_UPLOAD, MediaObject.PENDING, MediaObject.APPROVED, MediaObject.REJECTED);

    /**
     * 出处：契约 {@code AdminMediaModerationItem.targetType} 的封闭枚举<b>只有 MEDIA 一格</b>。
     *
     * <p>为什么不给全队列类型（CONTENT / COMMENT / …）留位：媒体审核台的队列已在 SQL 层按
     * {@code target_type = MEDIA} 收窄，出这一格时恒为 MEDIA。登记成全集会让"服务端不小心
     * 把没过滤的队列直接吐出去"这件事在闸门这里合法——那一页里的 contentId 会被前端当媒体
     * ID 去签审核预览地址。所以这里只认 MEDIA，域外值当场 500。
     */
    public static final List<String> MODERATION_TARGET_TYPE_MEDIA = List.of("MEDIA");

    /**
     * 出处：{@link com.feige.v2.platform.moderation.ModerationItem.Machine} 三格。
     *
     * <p>与 {@link #MACHINE_DECISION}（{@code content.domain.MachineDecision}）同形但不同源：
     * 队列条目那一列的写入方是 {@code submitMachineDecision} / 媒体上传入队，而内容那一列是
     * 内容域的机审投影。两处共用一个常量会让"内容改了机审枚举"顺手改掉审核队列的值域。
     */
    public static final List<String> MODERATION_MACHINE_DECISION = names(
            com.feige.v2.platform.moderation.ModerationItem.Machine.values());

    /** 出处：{@link com.feige.v2.platform.moderation.ModerationItem.Human} 三格（含不结案的 ESCALATE）。 */
    public static final List<String> MODERATION_HUMAN_DECISION = names(
            com.feige.v2.platform.moderation.ModerationItem.Human.values());

    /**
     * 出处：{@code ModerationItem} 的两个状态常量（{@code state} 列非受约束 VARCHAR，
     * 值域只有构造工厂写的那两格）。今天队列只出 OPEN，CLOSED 仍登记：结案事实存在库里，
     * 闸门按两枚算才不会在将来真的下发 CLOSED 行时先把它打死。
     */
    public static final List<String> MODERATION_ITEM_STATE = List.of(
            com.feige.v2.platform.moderation.ModerationItem.STATE_OPEN,
            com.feige.v2.platform.moderation.ModerationItem.STATE_CLOSED);

    /** 出处：{@link FeedbackTicket} 的公开状态常量。 */
    public static final List<String> FEEDBACK = List.of(FeedbackTicket.OPEN, FeedbackTicket.HANDLING,
            FeedbackTicket.CLOSED);

    /** 出处：{@link FeedbackTicket} 的结单结论常量（仅 CLOSED 行有值）。 */
    public static final List<String> FEEDBACK_OUTCOME = List.of(FeedbackTicket.OUTCOME_RESOLVED,
            FeedbackTicket.OUTCOME_REJECTED);

    /** 出处：{@link CourseRating} 的公开状态常量。 */
    public static final List<String> RATING = List.of(CourseRating.PUBLISHED, CourseRating.HIDDEN,
            CourseRating.DELETED);

    /** 出处：{@link ApprovalRequest.State}（V129 审批单状态机：申请→复核→执行，读取时惰性过期）。 */
    public static final List<String> APPROVAL_STATE = names(ApprovalRequest.State.values());

    /**
     * 出处：审批动作目录（V129，{@code AdminAuditService.SensitiveAction} 中 requiresApproval=true 的订单族），
     * 与契约 {@code AdminApprovalAction} 逐字同序。申请入口按同一目录收型，故库里不可能出现域外值；
     * 域外值仍当场 500，防止未来有人直接把别的动作码写进审批行。
     */
    public static final List<String> APPROVAL_ACTION = List.of("FORCE_REFUND", "ESCROW_RELEASE",
            "ORDER_FORCE_COMPLETE", "ORDER_FORCE_CANCEL", "ORDER_CLOSE", "ARBITRATION_RULE",
            "ARBITRATION_EXECUTE", "ERRAND_DISPUTE_RESOLVE", "ERRAND_RIDER_DEFAULT");

    /**
     * 出处：审批目标的出参表名（V129）。与 {@code operation_audit.target_type}、
     * {@code trade_order_move.aggregate_type} 以及订单路由的 {@code bizType} 同一口径；
     * 申请入参的 {@code SECONDHAND_ORDER/ERRAND_ORDER} 在控制器折算成这里的真实表名。
     */
    public static final List<String> APPROVAL_TARGET_TYPE = List.of("secondhand_order", "errand_order");

    /**
     * 出处：{@link GrowthReward} 的上下架常量（V135 积分商城目录）。
     * 顺序即管理端下拉顺序：在架在前（默认视图），下架是终态动作。
     */
    public static final List<String> REWARD_STATE = List.of(GrowthReward.ACTIVE, GrowthReward.CLOSED);

    /** 出处：{@link RewardRedemption} 的状态机（V135）：待核销 → 已核销 / 已撤销。 */
    public static final List<String> REWARD_REDEMPTION_STATE = List.of(RewardRedemption.REDEEMED,
            RewardRedemption.FULFILLED, RewardRedemption.CANCELLED);

    /**
     * 出处：{@link Activity} 的公开状态常量（V94 起活动有了领域类与写入用例，值域改挂领域枚举——
     * 这正是 V7 当时留下的"一旦活动开始落库，这一条必须改成引用领域枚举"那句注解要求的事）。
     * SETTLED 目前没有写入方（结算要有资金出口，属未交付能力），保留它是为了不把契约值域收窄，
     * 不是"将来会写"的承诺。
     */
    public static final List<String> ACTIVITY = List.of(Activity.STATE_DRAFT, Activity.STATE_OPEN,
            Activity.STATE_FULL, Activity.STATE_CLOSED, Activity.STATE_CANCELLED, Activity.STATE_SETTLED);

    /** 出处：{@link ActivitySignup} 的公开状态常量（V94；V132 补待支付/已失效）。 */
    public static final List<String> ACTIVITY_SIGNUP = List.of(ActivitySignup.SIGNED_UP,
            ActivitySignup.WAITLISTED, ActivitySignup.CANCELLED, ActivitySignup.CHECKED_IN,
            ActivitySignup.PENDING_PAYMENT, ActivitySignup.EXPIRED);

    /**
     * 订单是两台状态机共用一列（{@code secondhand_order.order_state} ⋃ {@code errand_order.order_state}），
     * 所以这里取并集：值合法但属于另一台机器时结果就是空集——那是真事实，不是"筛不动"。
     * 想避免这种跨机器的空页，把 {@code bizType} 一起带上（同一列上也就能筛了）。
     */
    public static final List<String> ORDER_STATE = concat(names(TradeOrderState.values()),
            names(ErrandOrderState.values()));

    /**
     * 资金流水（{@code AdminFundsLedgerEntry}）三枚格的事实源：分录的来源/方向/槽位都是
     * money 域枚举在落账时固化的值（money_ledger_entry 对应列），管理端只读不改——
     * 值域直接挂领域枚举，任何新来源都必须先在 money 域登记才会出现在管理端。
     */
    public static final List<String> LEDGER_SOURCE_TYPE = names(
            com.feige.v2.money.domain.ledger.LedgerSourceType.values());
    public static final List<String> LEDGER_DIRECTION = names(
            com.feige.v2.money.domain.ledger.LedgerDirection.values());
    public static final List<String> LEDGER_SLOT = names(
            com.feige.v2.money.domain.ledger.LedgerBalanceSlot.values());
    /** 补偿/资金差异工单：类别与状态直接挂 money 域枚举（工单落库时固化）。 */
    public static final List<String> COMPENSATION_CASE_KIND = names(
            com.feige.v2.money.domain.reconciliation.CompensationKind.values());
    public static final List<String> COMPENSATION_CASE_STATE = names(
            com.feige.v2.money.domain.reconciliation.CompensationCase.State.values());
    /** 事实源：com.feige.v2.commerce.domain.errand.RiderProfile.State（骑手生命周期，派生态）。 */
    public static final List<String> RIDER_STATE = names(
            com.feige.v2.commerce.domain.errand.RiderProfile.State.values());
    /** 事实源：com.feige.v2.commerce.domain.errand.RiderQualification.Level（资质等级）。 */
    public static final List<String> RIDER_QUALIFICATION = names(
            com.feige.v2.commerce.domain.errand.RiderQualification.Level.values());

    /** 出处：{@link com.feige.v2.commerce.domain.trade.SecondhandListing.State} 全部枚举（含 DRAFT——保留枚举但无入口）。 */
    public static final List<String> SECONDHAND_LISTING_STATE =
            names(com.feige.v2.commerce.domain.trade.SecondhandListing.State.values());

    /** 审核队列的筛选值域（契约 {@code AdminSecondhandListingState}）：全集去掉不可筛的 DRAFT。 */
    public static final List<String> SECONDHAND_LISTING_FILTER = SECONDHAND_LISTING_STATE.stream()
            .filter(value -> !"DRAFT".equals(value))
            .toList();

    /** 出处：{@link com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel} 全部枚举。 */
    public static final List<String> SECONDHAND_LISTING_CONDITION =
            names(com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.values());

    /** 出处：{@link com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy} 全部枚举。 */
    public static final List<String> SECONDHAND_LISTING_CONTACT_POLICY =
            names(com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy.values());

    /** 出处：{@link com.feige.v2.commerce.domain.trade.SecondhandListing.TradeMode} 全部枚举（P2-8 交易方式，可选格）。 */
    public static final List<String> SECONDHAND_LISTING_TRADE_MODE =
            names(com.feige.v2.commerce.domain.trade.SecondhandListing.TradeMode.values());

    /**
     * 出处：{@code JooqAdminReadGateway} 的 {@code order} 登记项里的三枚来源常量——
     * 二手订单表、跑腿订单表，以及 {@code payment_order} 中 {@code business_type='VIP'} 的会员支付单
     * （该分支的支付态已逐值映射进订单态域，见网关注释；不映射就会往 AdminOrderState 里写域外值）。
     */
    public static final List<String> ORDER_BIZ_TYPE = List.of("SECONDHAND", "ERRAND", "VIP");

    /**
     * 出处：{@link VerificationStatus}——认证域的唯一词汇。
     *
     * <p>它不在 {@link #BY_SUBJECT} 里：那一族说的是"某个 subject 的 state 列能写哪些值"，
     * 而 {@code users#verification} 筛的是 {@code student_verification} 的跨表推导值
     * （最新一条提交记录的状态，无记录 = UNVERIFIED）。词汇不同源，判据就得各写一条：
     * 由 {@code AdminStateContractVocabularyTest#verificationVocabularyIsTheSharedEnumAndRequiredOnTheRow}
     * 与 {@code AdminStateVocabularyTest#verificationDomainIsTheSharedEnum} 一起钉住。
     */
    public static final List<String> VERIFICATION = names(VerificationStatus.values());

    /** 评论状态（举报目标预览 B1.5）：裁决台展示被举报评论本体的状态格。 */
    public static final List<String> COMMENT_STATE = names(CommentStatus.values());

    /** subjectType → 该 subject 的 state 取值域；没登记的 subject 不允许接受 state 参数。 */
    private static final Map<String, List<String>> BY_SUBJECT = Map.ofEntries(
            Map.entry("content", CONTENT),
            Map.entry("announcement", ANNOUNCEMENT),
            Map.entry("page", PAGE),
            Map.entry("activity", ACTIVITY),
            Map.entry("rating", RATING),
            Map.entry("feedback", FEEDBACK),
            Map.entry("order", ORDER_STATE),
            // 二手商品审核队列（V43）：筛的是可筛选值域（无 DRAFT——草稿无入口，库里没有那一格）
            Map.entry("secondhand_listing", SECONDHAND_LISTING_FILTER),
            // 骑手生命周期（契约 AdminRiderState = RiderProfile.State 逐字同序，无 NONE：列表只可能有档案行）
            Map.entry("riders", RIDER_STATE),
            // 审批单状态机（V129）：筛选侧与响应行共用 AdminApprovalState
            Map.entry("approval", APPROVAL_STATE),
            // 积分商城（V135）：目录上下架 + 兑换状态机，筛选侧与响应行共用同一枚枚举
            Map.entry("reward", REWARD_STATE),
            Map.entry("rewardRedemption", REWARD_REDEMPTION_STATE));

    private AdminStateVocabulary() {
    }

    /**
     * 校验并归一一个状态值：空白 = 不参与查询（返回 {@code null}），域外 = 400。
     *
     * <p>未登记 subject 也一律 400，而不是"那就放行"：放行等于给未来的新路由留一条
     * "参数收了、值域没人管"的暗路，而这条暗路正是本类要堵死的那件事。
     */
    public static String requireState(String subjectType, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        List<String> domain = BY_SUBJECT.get(subjectType);
        String value = raw.trim();
        if (domain == null || !domain.contains(value)) {
            throw ErrorCode.VALIDATION_FAILED.of("subject " + subjectType + " 的 state 取值只能是 "
                    + (domain == null ? "（该 subject 未登记取值域）" : domain) + "，收到 " + value);
        }
        return value;
    }

    /**
     * 业务来源同样按值域校验：拼错的 bizType 也只会造出一个空页。
     */
    public static String requireBizType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (!ORDER_BIZ_TYPE.contains(value)) {
            throw ErrorCode.VALIDATION_FAILED.of("bizType 取值只能是 " + ORDER_BIZ_TYPE + "，收到 " + value);
        }
        return value;
    }

    /**
     * 认证状态按 {@link #VERIFICATION} 校验：这一格是跨表推导值，域外的值同样只会造出一个空页，
     * 所以与 state 一个待遇——进 SQL 之前判 400，而不是让管理员去猜"是不是这学校真没人处在这个状态"。
     */
    public static String requireVerification(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (!VERIFICATION.contains(value)) {
            throw ErrorCode.VALIDATION_FAILED.of("verification 取值只能是 " + VERIFICATION + "，收到 " + value);
        }
        return value;
    }

    /**
     * 跑腿来源类型按 {@link #ERRAND_SOURCE_KIND} 校验（V154 后台来源筛选）。
     *
     * <p>与 state 同待遇：来源是词表里的闭集（当前只有二手订单），域外的取值进 SQL 只会造出一个空页，
     * 管理员无法分辨"这学校真没有二手来的跑腿单"和"我把条件写错了"。所以进 SQL 之前判 400。
     */
    public static String requireSourceKind(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (!ERRAND_SOURCE_KIND.contains(value)) {
            throw ErrorCode.VALIDATION_FAILED.of("sourceKind 取值只能是 " + ERRAND_SOURCE_KIND
                    + "，收到 " + value);
        }
        return value;
    }

    /**
     * 某个 subject 的取值域（<b>保持声明顺序</b>：那同时是管理端下拉的显示顺序，
     * 契约 ⇄ 服务端 ⇄ 前端三处按同一顺序对账才有"逐序相等"这条断言）。
     */
    static List<String> domainOf(String subjectType) {
        List<String> domain = BY_SUBJECT.get(subjectType);
        return domain == null ? List.of() : domain;
    }

    // -------------------------------------------------------------- 出参值域闸（每一枚枚举格）

    /**
     * 交付侧的同一道闸，方向反过来：入参越界是客户端写错了词（400），
     * 出参越界是<b>库里那一格写着契约写不出的值</b>（人工修数、历史导入、新状态忘了同步枚举）。
     * 两个方向不许共用一个码，也不许在出口"顺手兜一下"——兜成一个看着合理的值，
     * 等于替一次可能根本没发生过的事实出具证明；原样发给页面则让按契约枚举建的标签表渲染成空白。
     *
     * <p>文案里刻意不写表名/列名：5xx 的 detail 会原样进响应体（RestErrorHandler#onDomain），
     * 而堆栈与 code 已经由那一道记进日志——修数要看的"是哪一行哪一格"留在这里就够了。
     */

    /** 出处：{@link ContentType}——{@code content.kind} 的唯一写入方是内容域聚合（逐字同名，顺序也同源）。 */
    public static final List<String> CONTENT_KIND = names(ContentType.values());

    /** 出处：{@link ActorRole}——{@code tenant_membership.role} 的唯一写入方是成员关系聚合。 */
    public static final List<String> ROLE = names(ActorRole.values());

    /** 出处：{@link AccountStatus}——{@code account.status} 的唯一写入方。 */
    public static final List<String> ACCOUNT_STATUS = names(AccountStatus.values());

    /** 出处：{@link SchoolAccessPolicyMode}——准入策略那一列的唯一写入方。 */
    public static final List<String> ACCESS_MODE = names(SchoolAccessPolicyMode.values());

    /**
     * 出处：{@link VerificationType}——认证方式列的唯一写入方。
     *
     * <p>{@code V1__v2_baseline.sql} 给这一列写的注释是 {@code 'STUDENT_ID/Education_Record/OCR_MANUAL'}，
     * 那是第三套词汇、与这里的五枚没有一对上（含大小写）。列上没有任何约束，注释也不是事实源：
     * 按注释拼值会先在 {@code VerificationType#fromStorage} 上炸。历史导入照的是这一枚枚举，不是注释。
     */
    public static final List<String> VERIFICATION_TYPE = names(VerificationType.values());

    /**
     * 出处：契约 {@code Rating.targetType} 四格。评价读路径今天只出 {@code COURSE}
     * （{@code V2AdminReadController#ratingView} 的常量），另外三格属于骑手/卖家/活动评价——
     * 那三台评价机今天没有读用例，所以这里按契约而不是按今天的投影登记：投影补上时不必改这一行。
     */
    public static final List<String> RATING_TARGET_TYPE = List.of("COURSE", "RIDER", "SELLER", "ACTIVITY");

    /** 出处：{@link Report.Status}——举报状态机的唯一写入方是社交举报聚合。 */
    public static final List<String> REPORT_STATUS = names(Report.Status.values());

    /** 出处：{@link ReactionTargetType} 的对外子集（举报目标只有内容与评论可及）。 */
    public static final List<String> REPORT_TARGET_TYPE = List.of("CONTENT", "COMMENT");

    /** 出处：{@link Report.Reason} 六格（8→6 入口映射后的存储域）。 */
    public static final List<String> REPORT_REASON = names(Report.Reason.values());

    /**
     * 出处：契约 {@code Feedback.category} 五格。这一列今天<b>没有任何值域约束</b>：
     * {@code feedback_ticket.kind VARCHAR(32)} 的建表语句里没有声明域，写入方
     * （{@code OperationApplicationService#submitFeedback}）只校验非空并原样 {@code trim()} 落库。
     * 所以这五枚是"口径"而不是"事实"——登记在这里的效果是：域外的历史值不再发给页面（这一格可选，
     * 省略是契约允许的表达），而不是让一条自由文本把整个反馈队列打成 500。
     */
    public static final List<String> FEEDBACK_CATEGORY = List.of("BUG", "SUGGESTION", "ABUSE", "PAYMENT", "OTHER",
            "APPEAL");

    /**
     * 出处：契约 {@code AuditLog.state} 四格。{@code FAILED} 今天写不出来（库里只有 APPLIED/DENIED
     * 与 V28 之前的 NULL→UNKNOWN），但这一格的下发判据仍按契约的四枚算——窄着登记会让将来真的
     * 出现失败态时，闸门先于契约把那一页打死。
     */
    public static final List<String> AUDIT_STATE = List.of("APPLIED", "DENIED", "FAILED", "UNKNOWN");

    /** 出处：{@code JooqAdminReadGateway.BOARD_STATE} 那条 CASE 的两个分支（表上没有 state 列）。 */
    public static final List<String> BOARD_STATE = List.of("ACTIVE", "INACTIVE");

    /** 出处：契约 {@code AdminStatsOverview.scope} 两格。本路由今天恒发 CURRENT_TENANT。 */
    public static final List<String> STATS_SCOPE = List.of("CURRENT_TENANT", "PLATFORM");

    /**
     * 出处：契约 {@code AdminActionReceipt.state} 四格。今天服务端只会写 {@code APPLIED}
     * （内容与账号处置）与结算回执那三格（{@code V2AdminOrderController#settlementReceipt} 的穷尽 switch）；
     * {@code PENDING_APPROVAL} 留着是因为契约宣传它——双签流程真接上时不必先改闸门。
     */
    public static final List<String> ACTION_RECEIPT_STATE = List.of("APPLIED", "PENDING_APPROVAL", "REJECTED", "NO_OP");

    /** 出处：契约 {@code CourseImportReceipt.state}。今天只会发 RUNNING/SUCCEEDED（dryRun 二分）。 */
    public static final List<String> IMPORT_RECEIPT_STATE = List.of("RUNNING", "SUCCEEDED", "PARTIAL", "FAILED");

    /** 出处：{@link PageModel.Release} 的五个状态常量（与契约 {@code PageReleaseReceipt.state} 同集）。 */
    public static final List<String> PAGE_RELEASE_STATE = List.of(PageModel.Release.PENDING,
            PageModel.Release.RENDERING, PageModel.Release.PUBLISHED, PageModel.Release.FAILED,
            PageModel.Release.ROLLED_BACK);

    /**
     * 出处：契约 {@code ExportJob.state} 五格。注意这是<b>线上词汇</b>，不是列里的词汇：
     * 库里的 {@code admin_export_job.state} 写的是 PENDING/RUNNING/DONE/EXPIRED/FAILED
     * （{@code ExportJob.STATE_*}），由 {@code V2AdminOperationController#mapState} 翻译。
     * 翻译表一旦漏一格，原来会走 {@code default -> state} 把库里的词直接透出去（DONE 而不是 SUCCEEDED），
     * 页面拿到一个契约里没有的字符串——登记这一格就是为了让那种穿透当场红。
     */
    /** 出处：契约 {@code NavItemConfig.badge} 的封闭枚举（V107 底部导航未读红点语义，只有 unread 一格）。 */
    public static final List<String> NAV_BADGE = List.of("unread");

    public static final List<String> EXPORT_JOB_STATE = List.of("QUEUED", "RUNNING", "SUCCEEDED", "FAILED", "EXPIRED");

    /** 出处：契约 {@code ExportJob.format} / {@code ExportCreateRequest.format} 两格（CSV 同步写出、XLSX 走 OOXML）。 */
    public static final List<String> EXPORT_JOB_FORMAT = List.of("CSV", "XLSX");

    /** 出处：契约 {@code ErrandAutoCompletionBlockReason} 十一格（逐字同序）。 */
    public static final List<String> ERRAND_BLOCK_REASON = List.of("NONE", "HIGH_RISK", "EVIDENCE_INCOMPLETE",
            "LOCATION_ANOMALY", "USER_DISPUTE", "REFUND_PENDING", "ARBITRATION_PENDING", "LOST_OR_DAMAGED",
            "RESPONSIBILITY_UNRESOLVED", "CONTACT_FAILURE", "MANUAL_HOLD");

    /** 出处：契约 {@code ErrandRiskLevel} 四格。 */
    public static final List<String> ERRAND_RISK = List.of("LOW", "MEDIUM", "HIGH", "CRITICAL");

    /** 出处：契约 {@code ErrandFulfillmentConfigView.status} 四格（配置版本链状态；V98 加 SCHEDULED）。 */
    public static final List<String> CONFIG_STATUS = List.of("DRAFT", "PUBLISHED", "SUPERSEDED", "SCHEDULED");

    /** 出处：契约 {@code ErrandFulfillmentConfigPayload.currency} 单格（V98 费用区间币种，恒 CNY）。 */
    public static final List<String> FEE_CURRENCY = List.of("CNY");

    /** 出处：契约 {@code ErrandRiderEarningsBucket.currency} 单格（收益桶币种，恒 CNY；管理端骑手收益页内嵌 lifetime 桶）。 */
    public static final List<String> EARNINGS_BUCKET_CURRENCY = List.of("CNY");

    /** 出处：契约 {@code ErrandFulfillmentConfigPayload} 证据策略三格（与领域 ErrandEvidenceRequirement 同序）。 */
    public static final List<String> EVIDENCE_REQUIREMENT = List.of("REQUIRED", "OPTIONAL", "DISABLED");

    /** 出处：契约 {@code ErrandCompletionMethod} 三格。 */
    public static final List<String> ERRAND_COMPLETION = List.of("RIDER_RECEIPT_CODE", "SYSTEM_AUTO_CONFIRM",
            "ADMIN_MANUAL");

    /** 出处：契约 {@code ErrandDisputeStatus} 四格。 */
    public static final List<String> ERRAND_DISPUTE = List.of("NONE", "OPEN", "RESOLVED", "REJECTED");

    /** 出处：契约 {@code AdminErrandOrderRow.closeKind} 行内五格（原 EXPIRED 折叠事实）。 */
    public static final List<String> ERRAND_CLOSE_KIND = List.of("NONE", "USER_CANCEL", "ADMIN_CANCEL",
            "EXPIRED_NO_PAYMENT", "EXPIRED_NO_RIDER", "RIDER_DEFAULT", "SOURCE_INVALIDATED");

    /** 出处：契约 {@code ErrandOrderCreateRequest.itemType} / {@code AdminErrandOrderRow.itemType} 九格（V74 物品类型，逐字同序）。 */
    public static final List<String> ERRAND_ITEM_TYPE = List.of("CATERING", "DOCUMENT", "FRESH", "CAKE",
            "FLOWER", "DIGITAL", "CLOTHING", "EXPRESS", "OTHER");

    /** 出处：契约 {@code AdminErrandOrderSourceKind} 两格（V154）：NONE = 直接发单，恒下发。 */
    public static final List<String> ERRAND_SOURCE_KIND = List.of("NONE", "SECONDHAND_ORDER");

    /** 出处：{@link com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind} 六格（6.2 任务类型）。 */
    public static final List<String> ERRAND_SLA_KIND =
            names(com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind.values());

    /** 出处：{@link com.feige.v2.commerce.domain.errand.ErrandSlaLayer} 三格（层内升级轴）。 */
    public static final List<String> ERRAND_SLA_LAYER =
            names(com.feige.v2.commerce.domain.errand.ErrandSlaLayer.values());

    /** 出处：{@link com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus} 三格（任务生命周期）。 */
    public static final List<String> ERRAND_SLA_TASK_STATUS =
            names(com.feige.v2.commerce.port.ErrandSlaTaskRepository.SlaTaskStatus.values());

    /** 出处：{@link com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus} 三格（申诉结论）。 */
    public static final List<String> ERRAND_APPEAL_STATUS =
            names(com.feige.v2.commerce.port.ErrandRiskAppealRepository.AppealStatus.values());

    /** 出处：{@link com.feige.v2.content.domain.MachineDecision} 三格（V69 机审结论，msg_sec_check 映射）。 */
    public static final List<String> MACHINE_DECISION =
            names(com.feige.v2.content.domain.MachineDecision.values());

    /** 出处：{@link com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility} 五格（V69 增 VERIFIED_ONLY）。 */
    public static final List<String> CONTENT_VISIBILITY =
            names(com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility.values());

    /** 出处：{@link com.feige.v2.identity.domain.School.MemberSwitchPolicy} 两格（V69 会员切校策略）。 */
    public static final List<String> MEMBER_SWITCH_POLICY =
            names(com.feige.v2.identity.domain.School.MemberSwitchPolicy.values());

    /** 出处：{@link com.feige.v2.identity.domain.SchoolStatus} 两格（校区启停）。 */
    public static final List<String> CAMPUS_STATUS = names(com.feige.v2.identity.domain.SchoolStatus.values());

    /** 出处：契约 {@code PaymentChannelSettings.channel} 两格（V69 支付渠道状态）。 */
    public static final List<String> PAYMENT_CHANNEL = List.of("WECHAT", "TIANQUE");

    /** 出处：{@link com.feige.v2.money.domain.settlement.SettlementRecord.State} 四格（V77 提现队列）。 */
    public static final List<String> WITHDRAWAL_STATE =
            names(com.feige.v2.money.domain.settlement.SettlementRecord.State.values());

    /** 出处：{@link com.feige.v2.platform.operation.AdSlot} 三格（V85 广告位投放）。 */
    public static final List<String> AD_SLOT_STATE = List.of(
            com.feige.v2.platform.operation.AdSlot.DRAFT,
            com.feige.v2.platform.operation.AdSlot.ACTIVE,
            com.feige.v2.platform.operation.AdSlot.PAUSED);

    /** 出处：V119 渠道保险柜运行时视图——渠道两格（历史 MD5 天阙不经保险柜，不出现在此格）。 */
    public static final List<String> PAYMENT_CHANNEL_RUNTIME = List.of("WECHAT", "TIANQUE");
    /** 出处：V119 渠道装配来源两格（部署环境 / 后台保险柜）。 */
    public static final List<String> PAYMENT_CHANNEL_SOURCE = List.of("ENV", "DB");

    /** 出处：契约 {@code ClientErrorReportType} 四格（V120 客户端错误上报类型白名单，与 client_error_report.error_type CHECK 同源）。 */
    public static final List<String> CLIENT_ERROR_TYPE =
            List.of("JS_ERROR", "API_FAILURE", "RENDER_ERROR", "UNHANDLED_REJECTION");

    /** 出处：契约 {@code ClientErrorReportStatus} 两格（V120 OPEN→RESOLVED）。 */
    public static final List<String> CLIENT_ERROR_STATUS = List.of("OPEN", "RESOLVED");

    /** 出处：{@link com.feige.v2.commerce.domain.support.ArbitrationCase.State} 三格（二手纠纷仲裁案件态）。 */
    public static final List<String> ARBITRATION_STATE = names(
            com.feige.v2.commerce.domain.support.ArbitrationCase.State.values());
    /** 出处：{@link com.feige.v2.commerce.domain.support.ArbitrationCase.Ruling} 五格（仲裁裁决结论）。 */
    public static final List<String> ARBITRATION_RULING = names(
            com.feige.v2.commerce.domain.support.ArbitrationCase.Ruling.values());

    /** 出处：契约 {@code AdminPushTaskView.state} 六格（V126 运营推送状态机；PREVIEW 为 dryRun 预览行）。 */
    public static final List<String> PUSH_TASK_STATE = List.of("PREVIEW", "PENDING", "RUNNING",
            "DONE", "FAILED");

    /** 出处：契约 {@code AdminPushTaskView.targetType} 三格（V126 目标范围类型）。 */
    public static final List<String> PUSH_TARGET_TYPE = List.of("ALL", "SCHOOLS", "TIER");

    /** 出处：契约 {@code AdminErrandRiderInviteRow.state} 两格（V175 定向邀约；过期不落库，见 EMITTED 注释）。 */
    public static final List<String> INVITE_STATE = List.of("PENDING", "DECLINED");

    /**
     * 出处：{@link com.feige.v2.kernel.anon.AnonymousPersonaCatalog#AVATARS} 16 个匿名头像 key。
     * 与 OpenAPI 的 {@code AuthorSnapshotPublic.anonymousAvatar} 枚举、两端素材一一对应；
     * 直接引用词池常量，避免在闸门里再手抄一份会漂移的清单。
     */
    public static final List<String> ANONYMOUS_AVATAR =
            com.feige.v2.kernel.anon.AnonymousPersonaCatalog.AVATARS;

    /** 出处：契约 {@code AgreementDocKey} 四格（V109 协议/政策文档键；新增键必须同步迁移与 AgreementService.KNOWN_KEYS）。 */
    public static final List<String> AGREEMENT_DOC_KEY = List.of(
            com.feige.v2.platform.operation.AgreementDocument.KEY_USER_AGREEMENT,
            com.feige.v2.platform.operation.AgreementDocument.KEY_PRIVACY_POLICY,
            com.feige.v2.platform.operation.AgreementDocument.KEY_RIDER_AGREEMENT,
            com.feige.v2.platform.operation.AgreementDocument.KEY_MEMBERSHIP_AGREEMENT);

    /** 出处：{@link com.feige.v2.platform.operation.AgreementDocument.Status} 三格（V109 文档状态机）。 */
    public static final List<String> AGREEMENT_STATUS =
            names(com.feige.v2.platform.operation.AgreementDocument.Status.values());

    /**
     * 出参枚举格登记表：键是<b>契约里的行 schema 名 + 属性名</b>，值是那一格的可发值。
     *
     * <p>行 schema 含<b>行内一层 $ref 指出去的那个子对象</b>：管理端一行里嵌着的枚举行同样发给页面，
     * 坐标按契约的名字记（如 {@code AuthorSnapshotPublic.verification} 来自
     * {@code AdminContentRecord.author}），否则"外层全过闸、内层原样透"就成了漏点。
     *
     * <p>为什么用契约的坐标当键：这张表要能被门禁逐条对上契约——"契约声明了几枚枚举属性"就是这里的分母，
     * 换成服务端自己的叫法就会变成两边各抄一份、谁也不知道对方删了哪一行。
     *
     * <p>没有登记的格只有两种合法去处：契约那一格是可选且服务端根本不发（进能力登记表的
     * {@code field} 类，由门禁 H 段按键追问），或者契约根本没声明过这一格。"发出去但不判值域"
     * 不在合法去处里——那正是本类要堵死的事，所以未登记的键在这里一律 500 而不是放行。
     */
    private static final Map<String, List<String>> EMITTED = Map.ofEntries(
            Map.entry("AdminContentRecord.kind", CONTENT_KIND),
            Map.entry("AdminContentRecord.state", CONTENT),
            Map.entry("AdminContentDetail.kind", CONTENT_KIND),
            Map.entry("AdminContentDetail.moderationState", CONTENT),
            Map.entry("AdminCommentDetail.state", COMMENT_STATE),
            // AdminContentRecord.author 这一枚子对象里的枚举格：契约把它列进 required，值出自身份侧枚举
            Map.entry("AuthorSnapshotPublic.verification", VERIFICATION),
            Map.entry("AuthorSnapshotPublic.anonymousAvatar", ANONYMOUS_AVATAR),
            Map.entry("AdminUserRecord.role", ROLE),
            Map.entry("AdminUserRecord.status", ACCOUNT_STATUS),
            Map.entry("AdminUserRecord.verification", VERIFICATION),
            // V72 细粒度 RBAC：角色行的启停状态（内置恒 ACTIVE；停用角色的指派保留但解析回退内置）
            Map.entry("AdminRoleView.status", ROLE_STATUS),
            Map.entry("AdminOrderRecord.bizType", ORDER_BIZ_TYPE),
            Map.entry("AdminOrderRecord.state", ORDER_STATE),
            // 资金流水：入款出款全账本（来源/方向/槽位三枚必发格）
            Map.entry("AdminFundsLedgerEntry.sourceType", LEDGER_SOURCE_TYPE),
            Map.entry("AdminFundsLedgerEntry.direction", LEDGER_DIRECTION),
            Map.entry("AdminFundsLedgerEntry.slot", LEDGER_SLOT),
            // 资金补偿工单：类别/状态两枚必发枚举格
            Map.entry("AdminCompensationCase.kind", COMPENSATION_CASE_KIND),
            Map.entry("AdminCompensationCase.state", COMPENSATION_CASE_STATE),
            Map.entry("AdminRiderRow.state", RIDER_STATE),
            Map.entry("AdminRiderRow.qualificationLevel", RIDER_QUALIFICATION),
            Map.entry("Announcement.state", ANNOUNCEMENT),
            Map.entry("Announcement.audience", ANNOUNCEMENT_AUDIENCE),
            Map.entry("PageTemplate.state", PAGE),
            Map.entry("Activity.state", ACTIVITY),
            Map.entry("ActivitySignupItem.state", ACTIVITY_SIGNUP),
            Map.entry("Rating.state", RATING),
            Map.entry("Rating.targetType", RATING_TARGET_TYPE),
            // V129 审批中心：状态机五格 + 动作码七格 + 目标真实表名两格（均必发）
            Map.entry("AdminApproval.state", APPROVAL_STATE),
            Map.entry("AdminApproval.action", APPROVAL_ACTION),
            Map.entry("AdminApproval.targetType", APPROVAL_TARGET_TYPE),
            // V135 积分商城：目录上下架格 + 兑换状态机三格（筛选侧与响应侧同一枚枚举）
            Map.entry("AdminRewardEntry.state", REWARD_STATE),
            Map.entry("AdminRewardRedemptionEntry.state", REWARD_REDEMPTION_STATE),
            Map.entry("AdminReport.status", REPORT_STATUS),
            Map.entry("AdminReport.targetType", REPORT_TARGET_TYPE),
            Map.entry("AdminReport.reason", REPORT_REASON),
            Map.entry("Feedback.state", FEEDBACK),
            Map.entry("Feedback.outcome", FEEDBACK_OUTCOME),
            Map.entry("Feedback.category", FEEDBACK_CATEGORY),
            Map.entry("Board.state", BOARD_STATE),
            Map.entry("AuditLog.actorRole", ROLE),
            // W2-T-P1-001 论坛设置变更历史：actorRole 是可选格，出参走 emitOrOmit（值域同审计页）
            Map.entry("AdminForumSettingChange.actorRole", ROLE),
            Map.entry("AuditLog.state", AUDIT_STATE),
            Map.entry("AdminStatsOverview.scope", STATS_SCOPE),
            Map.entry("AdminRetentionReport.scope", STATS_SCOPE),
            Map.entry("StudentVerification.status", VERIFICATION),
            Map.entry("AdminVerificationGrantResult.status", VERIFICATION),
            Map.entry("StudentVerification.verificationType", VERIFICATION_TYPE),
            Map.entry("SchoolAccessPolicy.mode", ACCESS_MODE),
            Map.entry("AdminActionReceipt.state", ACTION_RECEIPT_STATE),
            Map.entry("CourseImportReceipt.state", IMPORT_RECEIPT_STATE),
            Map.entry("PageReleaseReceipt.state", PAGE_RELEASE_STATE),
            Map.entry("PageDraft.state", PAGE_DRAFT_STATE),
            // 管理端审核预览（2026-10-08 产品拍板）：签发响应回带的媒体审核态
            Map.entry("AdminMediaAuditUrl.moderationState", MEDIA_MODERATION_STATE),
            // 媒体审核台（P0-4 接入层收尾）：行视图的机审结论 / 人工结论 / 条目状态 / 目标类型
            Map.entry("AdminMediaModerationItem.machineDecision", MODERATION_MACHINE_DECISION),
            Map.entry("AdminMediaModerationItem.decision", MODERATION_HUMAN_DECISION),
            Map.entry("AdminMediaModerationItem.state", MODERATION_ITEM_STATE),
            Map.entry("AdminMediaModerationItem.targetType", MODERATION_TARGET_TYPE_MEDIA),
            Map.entry("AdminMediaModerationReceipt.moderationState", MEDIA_MODERATION_STATE),
            // 跑腿工作台（V4 第二批）：行视图六枚 + 救援队列复用同一行形状
            // （ExportJob.state 保持登记表末条且以 `));` 收口——自证探针 S70/S71/S74 以它为锚点）
            Map.entry("AdminErrandOrderRow.state", ORDER_STATE),
            Map.entry("AdminErrandOrderRow.blockReason", ERRAND_BLOCK_REASON),
            // 二手商品（V41/V43 审核流）：管理端队列与决策回执共用 C 端商品行形状
            Map.entry("SecondhandListing.state", SECONDHAND_LISTING_STATE),
            Map.entry("SecondhandListing.conditionLevel", SECONDHAND_LISTING_CONDITION),
            Map.entry("SecondhandListing.contactPolicy", SECONDHAND_LISTING_CONTACT_POLICY),
            // P2-8 交易方式（可选格，emitOrOmit：历史商品无此口径，省略合法）
            Map.entry("SecondhandListing.tradeMode", SECONDHAND_LISTING_TRADE_MODE),
            // 二手用户 360° 档案（V45）：认证快照格与最近商品行状态格
            Map.entry("SecondhandUserProfile.verification", VERIFICATION),
            Map.entry("AdminErrandOrderRow.riskLevel", ERRAND_RISK),
            Map.entry("AdminErrandOrderRow.disputeStatus", ERRAND_DISPUTE),
            Map.entry("AdminErrandOrderRow.completionMethod", ERRAND_COMPLETION),
            Map.entry("AdminErrandOrderRow.closeKind", ERRAND_CLOSE_KIND),
            // V74 物品类型（跑腿行视图可选格：历史单省略）
            Map.entry("AdminErrandOrderRow.itemType", ERRAND_ITEM_TYPE),
        Map.entry("AdminErrandOrderRow.sourceKind", ERRAND_SOURCE_KIND),
            // 配置中心（E08）：行视图 status 与 payload 两个策略枚举格
            Map.entry("ErrandFulfillmentConfigView.status", CONFIG_STATUS),
            Map.entry("ErrandFulfillmentConfigPayload.pickupEvidenceReq", EVIDENCE_REQUIREMENT),
            Map.entry("ErrandFulfillmentConfigPayload.deliveryEvidenceReq", EVIDENCE_REQUIREMENT),
            // V98 费用区间币种（必发格，恒 CNY）
            Map.entry("ErrandFulfillmentConfigPayload.currency", FEE_CURRENCY),
            // 管理端骑手收益看板（GET /admin/errand/riders/{id}/earnings）：内嵌 lifetime 收益桶币种格
            Map.entry("ErrandRiderEarningsBucket.currency", EARNINGS_BUCKET_CURRENCY),
            // 分层 SLA 救援（6.2）/ 风险误判申诉（6.4）：行视图四枚
            Map.entry("AdminErrandSlaTaskRow.kind", ERRAND_SLA_KIND),
            Map.entry("AdminErrandSlaTaskRow.layer", ERRAND_SLA_LAYER),
            Map.entry("AdminErrandSlaTaskRow.status", ERRAND_SLA_TASK_STATUS),
            Map.entry("AdminErrandRiskAppealRow.status", ERRAND_APPEAL_STATUS),
            // V69：内容机审结论/帖级可见性（可选格，emitOrOmit）
            Map.entry("AdminContentRecord.machineDecision", MACHINE_DECISION),
            Map.entry("AdminContentRecord.visibility", CONTENT_VISIBILITY),
            // V69：校区管理（必发格，requireEmitted）
            Map.entry("CampusRecord.status", CAMPUS_STATUS),
            Map.entry("CampusRecord.memberSwitchPolicy", MEMBER_SWITCH_POLICY),
            // V69：支付渠道状态（必发格，requireEmitted）
            Map.entry("PaymentChannelSettings.channel", PAYMENT_CHANNEL),
            // V77：提现队列状态（必发格，requireEmitted）
            Map.entry("AdminWithdrawalRecord.state", WITHDRAWAL_STATE),
            Map.entry("AdminWithdrawalView.state", WITHDRAWAL_STATE),
            // V85：广告位投放状态（必发格，requireEmitted；契约队列行与动作回执同形，只此一枚键）
            Map.entry("AdminAdSlotRecord.state", AD_SLOT_STATE),
            // 治理视角评论列表（2026-10-24）：评论行状态三格（VISIBLE/DELETED/HIDDEN_BY_REPORT）
            Map.entry("AdminCommentRow.status", COMMENT_STATE),
            // V107 底部导航：槽位未读红点语义（可选格，emitOrOmit；只有 unread 一格）
            Map.entry("NavItemConfig.badge", NAV_BADGE),
            // V109 协议/政策文档：详情行（AgreementDocument）与列表行（AgreementDocumentSummary）
            // 故意差一格（operator vs updatedBy），但两枚行的 docKey/status 枚举格值域相同。
            Map.entry("AgreementDocument.docKey", AGREEMENT_DOC_KEY),
            Map.entry("AgreementDocument.status", AGREEMENT_STATUS),
            Map.entry("AgreementDocumentSummary.docKey", AGREEMENT_DOC_KEY),
            Map.entry("AgreementDocumentSummary.status", AGREEMENT_STATUS),
            Map.entry("ExportJob.state", EXPORT_JOB_STATE),
            Map.entry("ExportJob.format", EXPORT_JOB_FORMAT),
            // 二手纠纷仲裁：队列行与裁决回执的状态/结论枚举格
            Map.entry("DisputeQueueList.state", ARBITRATION_STATE),
            Map.entry("DisputeRuling.state", ARBITRATION_STATE),
            Map.entry("DisputeRuling.ruling", ARBITRATION_RULING),
            // V119 渠道保险柜：运行时行与保存/启停回执（渠道/来源两枚枚举格同域）
            Map.entry("PaymentChannelRuntimeRow.channel", PAYMENT_CHANNEL_RUNTIME),
            Map.entry("PaymentChannelRuntimeRow.source", PAYMENT_CHANNEL_SOURCE),
            Map.entry("PaymentChannelConfigReceipt.channel", PAYMENT_CHANNEL_RUNTIME),
            Map.entry("PaymentChannelConfigReceipt.source", PAYMENT_CHANNEL_SOURCE),
            // V120 客户端错误上报：行视图两枚必发格（错误类型 / 处理状态）
            Map.entry("ClientErrorReport.errorType", CLIENT_ERROR_TYPE),
            Map.entry("ClientErrorReport.status", CLIENT_ERROR_STATUS),
            // V126 运营推送：行视图状态机 + 目标范围类型两枚必发格
            // 状态格契约侧命名 pushState：与二手商品行 {id,title,state,createdAt} 形状消歧
            Map.entry("AdminPushTaskView.pushState", PUSH_TASK_STATE),
            Map.entry("AdminPushTaskView.targetType", PUSH_TARGET_TYPE),
            // V175 定向邀约：邀约行状态（PENDING/DECLINED）。过期不落库，故 EXPIRED 不在值域里——
            // 它由读时的 expiresAt 比较推导成 expired 布尔，不是这枚格的值。
            Map.entry("AdminErrandRiderInviteRow.state", INVITE_STATE));

    /**
     * 必发格（契约 {@code required} 里的那几枚）的下发闸：域外的值当场 500 并点名是哪一行。
     *
     * <p>{@code null} 也算域外：契约说这一格必有，缺席与说不出是同一种失败——把 null 序列化掉
     * 只会让页面在"没有这一格"和"这一格还没翻译"之间猜。
     */
    public static String requireEmitted(String cell, String raw, com.feige.v2.kernel.id.PublicId rowId) {
        List<String> domain = domainOfEmitted(cell);
        if (raw == null || !domain.contains(raw)) {
            throw ErrorCode.INTERNAL_ERROR.of(cellName(cell) + "是契约说不出来的值 \"" + raw
                    + "\"（行 " + rowId + "），这一页无法下发；可发的值是 " + domain + "）");
        }
        return raw;
    }

    /**
     * 必发格的另一枚入口：这一格不是从某一行里读出来的，而是本次响应自己的口径
     * （目前只有 {@code AdminStatsOverview.scope}——总览行不对应任何一条记录，没有"哪一行"可点名）。
     */
    public static String requireEmitted(String cell, String raw) {
        List<String> domain = domainOfEmitted(cell);
        if (raw == null || !domain.contains(raw)) {
            throw ErrorCode.INTERNAL_ERROR.of(cellName(cell) + "是契约说不出来的值 \"" + raw
                    + "\"，本次响应无法下发；可发的值是 " + domain + "）");
        }
        return raw;
    }

    /**
     * 必发格的<b>到场</b>闸（与值域无关的那一格）：契约写进 {@code required} 的每一格都必须带着值出去。
     *
     * <p>为什么列是 {@code NOT NULL} 还要在这一格设闸：发射点写的是 {@code field(row, "x")} 这种
     * <b>自承可空</b>的读法，而它读到 null 只有两种可能——读模型的投影没配这一列（subject 走错表、
     * 列改了名而读名没跟上），或者这一行根本不归这条投影管。两种都是"读模型在说谎"，
     * 都不是"这一格没有"。把 null 交给序列化只会让 {@code non_null} 整键省掉，
     * 于是响应体自己就违约，而页面按契约建的类型读到一个 {@code undefined}
     * （§75 那枚 {@code author:{authorId}} 空壳就是这个形状被真库 IT 抓出来的）。
     *
     * <p>反过来那两格（{@code Announcement.publishedAt}、{@code AdminContentRecord.submittedAt}）
     * <b>不该</b>接这一闸：它们的事实列本来就是 {@code NULL}（没有发布时刻的 DRAFT、V22 之前的历史行），
     * 要改的是契约的 required 清单，而不是替一条没发生过的事出时间戳。
     */
    public static <T> T requirePresent(String cell, T raw, com.feige.v2.kernel.id.PublicId rowId) {
        if (raw == null) {
            throw ErrorCode.INTERNAL_ERROR.of(cellName(cell) + "是契约声明必发的格，但读模型没有交出值（行 "
                    + rowId + "）：投影缺这一列、subject 走错表或列改了名，都不能当成\"这一格没有\"发出去");
        }
        return raw;
    }

    /**
     * 可选格（契约没写进 {@code required}）的下发闸：域外的值<b>省略</b>。
     *
     * <p>与必发格分开是因为契约自己就允许这两格说不一样多的话：可选格缺席是一句合法的话，
     * 为一枚页面本来就可以不显示的字段把整页打死，等于让一处历史脏数据获得拒绝服务的能力。
     * 省略也不是"藏起来"——库里那一格仍然是事实，导出与修数都还看得见它，这里只保证
     * 走线上格式的那一份不越出声明过的值域。
     */
    public static String emitOrOmit(String cell, String raw) {
        if (raw == null) {
            return null;
        }
        return domainOfEmitted(cell).contains(raw) ? raw : null;
    }

    /** 未登记的键一律失败：拼错一枚键不等于少一道闸，那等于这一格悄悄没人管了。 */
    private static List<String> domainOfEmitted(String cell) {
        List<String> domain = EMITTED.get(cell);
        if (domain == null) {
            throw ErrorCode.INTERNAL_ERROR.of("出参格 " + cell + " 没有登记值域：闸门只认识登记过的格");
        }
        return domain;
    }

    /** 错误文案里用可读的名字（{@code AdminUserRecord.role} → {@code AdminUserRecord 的 role 一格}）。 */
    private static String cellName(String cell) {
        int dot = cell.lastIndexOf('.');
        return dot < 0 ? cell + " 这一格" : cell.substring(0, dot) + " 的 " + cell.substring(dot + 1) + " 一格";
    }

    /**
     * 登记过的出参枚举格（<b>只读视图</b>，供门禁与对账用例用）。
     *
     * <p>暴露键集而不是值域：值域由各自的事实源钉（{@code AdminStateVocabularyTest}），
     * 而"契约声明的每一格都有人管"这件事只能靠键集与契约对账（{@code check-contract-sync.mjs} H 段）。
     */
    public static Set<String> emittedCells() {
        return EMITTED.keySet();
    }

    /** 某一格的值域（只读视图，供对账用例逐格比对契约）。 */
    static List<String> emittedDomainOf(String cell) {
        return EMITTED.get(cell);
    }

    /**
     * 登记了哪几个 subject（<b>只读视图</b>，供对账用例用）。
     *
     * <p>为什么要把键集暴露出来：往 {@code BY_SUBJECT} 里多登记一个 subject，本身不会让任何一条
     * 筛选变错，但它等于宣布"这一列可按值筛"——而那一列是不是真能筛由网关的 {@code filterable}
     * 判据决定。两边各自演进就会造出一格"边界放行、网关拒绝"的值域，所以键集必须能被契约对账。
     */
    public static Set<String> registeredSubjects() {
        return BY_SUBJECT.keySet();
    }

    private static List<String> names(Enum<?>[] values) {
        return List.of(values).stream().map(Enum::name).toList();
    }

    /** 并集且保持稳定顺序：二手在前、跑腿在后，便于台账与错误信息里读到同一串。 */
    private static List<String> concat(List<String> first, List<String> second) {
        Set<String> merged = new LinkedHashSet<>(first);
        merged.addAll(second);
        return List.copyOf(merged);
    }
}
