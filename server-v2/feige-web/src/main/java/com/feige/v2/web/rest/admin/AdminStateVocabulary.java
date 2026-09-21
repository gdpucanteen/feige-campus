package com.feige.v2.web.rest.admin;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.Announcement;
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
 */
public final class AdminStateVocabulary {

    /** 出处：{@link ContentStatus}（content.state 的唯一写入方是内容域聚合）。 */
    public static final List<String> CONTENT = names(ContentStatus.values());

    /** 出处：{@link Announcement} 的公开状态常量（公告只有一个写入方：管理端发布用例）。 */
    public static final List<String> ANNOUNCEMENT = List.of(Announcement.DRAFT, Announcement.PUBLISHED,
            Announcement.EXPIRED, Announcement.WITHDRAWN);

    /** 出处：{@link PageModel.Template} 的公开状态常量。 */
    public static final List<String> PAGE = List.of(PageModel.Template.DRAFT, PageModel.Template.PUBLISHED,
            PageModel.Template.ARCHIVED);

    /** 出处：{@link FeedbackTicket} 的公开状态常量。 */
    public static final List<String> FEEDBACK = List.of(FeedbackTicket.OPEN, FeedbackTicket.HANDLING,
            FeedbackTicket.CLOSED);

    /** 出处：{@link CourseRating} 的公开状态常量。 */
    public static final List<String> RATING = List.of(CourseRating.PUBLISHED, CourseRating.HIDDEN,
            CourseRating.DELETED);

    /**
     * 出处：{@code V7__community_operation_course_ai.sql} 里 {@code activity.state} 的列声明域。
     * 活动没有领域类也没有写入用例（{@code POST /admin/activities} 恒 503），所以这里只能以列为准；
     * 一旦活动真的开始落库，这一条必须改成引用领域枚举，否则它就是下一个编造值域。
     */
    public static final List<String> ACTIVITY = List.of("DRAFT", "OPEN", "FULL", "CLOSED", "CANCELLED",
            "SETTLED");

    /**
     * 订单是两台状态机共用一列（{@code secondhand_order.order_state} ⋃ {@code errand_order.order_state}），
     * 所以这里取并集：值合法但属于另一台机器时结果就是空集——那是真事实，不是"筛不动"。
     * 想避免这种跨机器的空页，把 {@code bizType} 一起带上（同一列上也就能筛了）。
     */
    public static final List<String> ORDER_STATE = concat(names(TradeOrderState.values()),
            names(ErrandOrderState.values()));

    /** 出处：联合派生表里那两枚常量（{@code JooqAdminReadGateway} 的 {@code order} 登记项）。 */
    public static final List<String> ORDER_BIZ_TYPE = List.of("SECONDHAND", "ERRAND");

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

    /** subjectType → 该 subject 的 state 取值域；没登记的 subject 不允许接受 state 参数。 */
    private static final Map<String, List<String>> BY_SUBJECT = Map.of(
            "content", CONTENT,
            "announcement", ANNOUNCEMENT,
            "page", PAGE,
            "activity", ACTIVITY,
            "rating", RATING,
            "feedback", FEEDBACK,
            "order", ORDER_STATE);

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
     * 某个 subject 的取值域（<b>保持声明顺序</b>：那同时是管理端下拉的显示顺序，
     * 契约 ⇄ 服务端 ⇄ 前端三处按同一顺序对账才有"逐序相等"这条断言）。
     */
    static List<String> domainOf(String subjectType) {
        List<String> domain = BY_SUBJECT.get(subjectType);
        return domain == null ? List.of() : domain;
    }

    /**
     * 交付侧的同一道闸，方向反过来：入参越界是客户端写错了词（400），
     * 出参越界是<b>库里那一格写着契约写不出的值</b>（人工修数、历史导入、新状态忘了同步枚举）。
     *
     * <p>两个方向不许共用一个码，也不许在这里"顺手兜一下"：兜成 UNVERIFIED 等于替一次可能被撤回的
     * 认证出具"从未提交"，兜成原样发给页面则让标签表按契约枚举建的那一侧渲染成空白——
     * 只剩"响亮失败并点名是哪一枚账号"这一条路。
     */
    public static String requireEmittedVerification(String raw, com.feige.v2.kernel.id.PublicId account) {
        if (raw == null || !VERIFICATION.contains(raw)) {
            // 文案里刻意不写表名/列名：5xx 的 detail 会原样进响应体（RestErrorHandler#onDomain），
            // 而堆栈与 code 已经由那一道记进日志——修数要看的"是哪一枚账号"留在这里就够了。
            throw ErrorCode.INTERNAL_ERROR.of("账号 " + account + " 的认证状态是契约说不出来的值 \""
                    + raw + "\"，这一页无法下发（六枚可说的值是 " + VERIFICATION + "）");
        }
        return raw;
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
