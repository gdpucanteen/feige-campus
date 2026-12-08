package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.operation.Announcement;
import com.feige.v2.platform.operation.FeedbackTicket;
import com.feige.v2.platform.operation.PageModel;
import com.feige.v2.platform.rating.CourseRating;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 筛选值域的<b>事实源</b>核对：{@link AdminStateVocabulary} 的每一条必须等于对应领域类/枚举真能写的值。
 *
 * <p>为什么用反射而不是手抄一份清单：手抄的清单只能证明"我抄的时候是对的"。领域里加一个状态
 * 而值域没跟上，管理端就会把那个状态筛成空页——本类当场变红，而不是等管理员在生产上点一个
 * 筛不出东西的下拉。
 *
 * <p>识别规则是"<b>常量名与常量值同形</b>"（{@code public static final String DRAFT = "DRAFT"}）。
 * 这条规则不是随手定的：被核对的类里都有别的 {@code String} 常量
 * （如 {@code CourseRating#SUBJECT_TYPE_COURSE = "COURSE"}、{@code METRIC_RATING_COUNT = "rating_count"}），
 * 它们不是状态；而所有状态常量都写成"名字即值"，因为落库的就是 {@code name()}。
 * 规则一旦失效率是零，本类会先因为"一个都没反射到"而红。
 */
class AdminStateVocabularyTest {

    @Test
    @DisplayName("content：值域 = ContentStatus 全部枚举常量（少一个、多一个都算漂移）")
    void contentMatchesDomainEnum() {
        assertThat(AdminStateVocabulary.CONTENT)
                .as("内容状态的唯一写入方是内容域聚合，值域必须与枚举逐一对应")
                .containsExactlyInAnyOrderElementsOf(names(ContentStatus.values()));
    }

    @Test
    @DisplayName("announcement/page/rating/feedback：值域 = 各自领域类里的状态常量")
    void operationSubjectsMatchTheirConstants() {
        assertThat(AdminStateVocabulary.ANNOUNCEMENT)
                .containsExactlyInAnyOrderElementsOf(stateConstants(Announcement.class));
        assertThat(AdminStateVocabulary.PAGE)
                .containsExactlyInAnyOrderElementsOf(stateConstants(PageModel.Template.class));
        assertThat(AdminStateVocabulary.RATING)
                .containsExactlyInAnyOrderElementsOf(stateConstants(CourseRating.class));
        assertThat(AdminStateVocabulary.FEEDBACK)
                .containsExactlyInAnyOrderElementsOf(stateConstants(FeedbackTicket.class));
    }

    @Test
    @DisplayName("二手渠道投诉响应状态与人工工作流封闭词表一致")
    void secondhandChannelComplaintsUseClosedWorkflowVocabularies() {
        assertThat(AdminStateVocabulary.SECONDHAND_COMPLAINT_CHANNEL)
                .containsExactlyInAnyOrder("WECHAT", "TIANQUE");
        assertThat(AdminStateVocabulary.SECONDHAND_COMPLAINT_LOCAL)
                .containsExactlyInAnyOrder("OPEN", "IN_PROGRESS", "CLOSED");
        assertThat(AdminStateVocabulary.SECONDHAND_COMPLAINT_CHANNEL_STATUS)
                .containsExactlyInAnyOrder("RECEIVED", "ACTION_REQUIRED", "PROCESSING", "CLOSED");
    }

    @Test
    @DisplayName("order：值域 = 两台状态机的并集（同名态只出现一次），两台的独有值都必须在内")
    void orderIsUnionOfBothMachines() {
        Set<String> union = new LinkedHashSet<>(names(TradeOrderState.values()));
        union.addAll(names(ErrandOrderState.values()));
        assertThat(AdminStateVocabulary.ORDER_STATE).containsExactlyInAnyOrderElementsOf(union);
        // V4 起两台只有 PAID/CANCELLED 两格同名（跑腿 CREATED→UNPAID、COMPLETED 拆三、
        // DELIVERED→DELIVERED_AWAITING_CONFIRMATION、EXPIRED 折叠进 CANCELLED）：
        // 值域里出现两次就是清单没去重，也会让契约枚举与这份清单对不上。
        assertThat(union).as("并集已去重（7 + 11 − 2 个共有态）").hasSize(16);
        // 只有跑腿有的格：最容易在"照二手抄清单"时被漏掉
        assertThat(AdminStateVocabulary.ORDER_STATE).contains("UNPAID", "ACCEPTED", "PICKED_UP",
                "DELIVERED_AWAITING_CONFIRMATION", "COMPLETED_MANUAL", "COMPLETED_AUTO", "COMPLETED_ADMIN",
                "DISPUTED", "POST_COMPLETION_DISPUTE");
        // 只有二手有的三格
        assertThat(AdminStateVocabulary.ORDER_STATE).contains("RESERVED", "SHIPPED", "CLOSED");
    }

    @Test
    @DisplayName("activity：没有写入方 ⇒ 值域按 V7 列声明域，这条是记录在案的例外")
    void activityIsDeclaredDomainNotCodeDomain() {
        // 全仓没有任何一处写 activity.state（能力登记表里 POST /admin/activities 恒 503 就是它）。
        // 这条不比对代码，比的是"这个例外是被记录下来的例外"：一旦活动开始落库，值域必须改挂领域枚举。
        assertThat(AdminStateVocabulary.ACTIVITY)
                .containsExactly("DRAFT", "OPEN", "FULL", "CLOSED", "CANCELLED", "SETTLED");
    }

    @Test
    @DisplayName("requireState：值合法就原样通过（两端空白归一），空白不参与查询，域外值 400")
    void acceptsOnlyWhatTheColumnCanHold() {
        assertThat(AdminStateVocabulary.requireState("content", "PUBLISHED")).isEqualTo("PUBLISHED");
        assertThat(AdminStateVocabulary.requireState("content", "  UNDER_REVIEW  ")).isEqualTo("UNDER_REVIEW");
        assertThat(AdminStateVocabulary.requireState("announcement", "")).as("空白 = 不过滤").isNull();
        assertThat(AdminStateVocabulary.requireState("announcement", null)).isNull();

        // 下面四枚都是本切片之前下拉里真实摆着、但被筛那一列写不出来的值
        for (String fabricated : List.of("OFFLINE", "PENDING_REVIEW", "FOLDED", "REMOVED")) {
            assertThatThrownBy(() -> AdminStateVocabulary.requireState("content", fabricated))
                    .as("content.state 没有 %s 这一格", fabricated)
                    .isInstanceOf(V2Exception.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
        // 公告列没有 OFFLINE，活动列没有 PUBLISHED/OFFLINE，反馈列没有 RESOLVED/REJECTED，评价列没有 REMOVED
        assertThatThrownBy(() -> AdminStateVocabulary.requireState("announcement", "OFFLINE"))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> AdminStateVocabulary.requireState("activity", "PUBLISHED"))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> AdminStateVocabulary.requireState("feedback", "RESOLVED"))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> AdminStateVocabulary.requireState("rating", "REMOVED"))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("拒绝的信息里必须念出真值域；未登记 subject（board/course）一律拒收 state")
    void refusalNamesTheAcceptedValues() {
        assertThatThrownBy(() -> AdminStateVocabulary.requireState("feedback", "REJECTED"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("OPEN").hasMessageContaining("HANDLING").hasMessageContaining("CLOSED");

        // board 的 state 是 active 位推导、course 表上没有这一列：没有事实源就不收这个参数
        assertThatThrownBy(() -> AdminStateVocabulary.requireState("board", "ACTIVE"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("未登记取值域");
        assertThatThrownBy(() -> AdminStateVocabulary.requireState("course", "ACTIVE"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("未登记取值域");
    }

    @Test
    @DisplayName("bizType：联合派生表的两枚常量 + 会员支付单（VIP）三枚，不多不少")
    void bizTypeDomainIsExactlyTheUnionLabels() {
        assertThat(AdminStateVocabulary.ORDER_BIZ_TYPE).containsExactly("SECONDHAND", "ERRAND", "VIP");
        assertThat(AdminStateVocabulary.requireBizType(" VIP ")).isEqualTo("VIP");
        assertThat(AdminStateVocabulary.requireBizType(" ERRAND ")).isEqualTo("ERRAND");
        assertThat(AdminStateVocabulary.requireBizType("  ")).isNull();
        assertThat(AdminStateVocabulary.requireBizType(null)).isNull();
        assertThatThrownBy(() -> AdminStateVocabulary.requireBizType("CATERING"))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("domainOf 与 requireState 同源：用例读到的域就是运行时守住的那道闸")
    void domainAccessorAgreesWithValidator() {
        for (String subject : List.of("content", "announcement", "page", "activity", "rating", "feedback", "order")) {
            List<String> domain = AdminStateVocabulary.domainOf(subject);
            assertThat(domain).as("%s 的取值域非空", subject).isNotEmpty();
            for (String value : domain) {
                assertThat(AdminStateVocabulary.requireState(subject, value)).isEqualTo(value);
            }
            assertThatThrownBy(() -> AdminStateVocabulary.requireState(subject, "__NOT_A_STATE__"))
                    .as("%s 的域外值不能通过", subject)
                    .isInstanceOf(V2Exception.class);
        }
    }

    @Test
    @DisplayName("verification：值域 = 共用的 VerificationStatus；UNVERIFIED 是推导兜底，不是某一行写得出的值")
    void verificationDomainIsTheSharedEnum() {
        assertThat(AdminStateVocabulary.VERIFICATION)
                .as("这一格与身份侧、认证队列说的是同一套词：值域必须挂在同一枚枚举上")
                .containsExactlyInAnyOrderElementsOf(names(VerificationStatus.values()));
        assertThat(AdminStateVocabulary.requireVerification(" VERIFIED ")).isEqualTo("VERIFIED");
        assertThat(AdminStateVocabulary.requireVerification("   ")).as("空白 = 不过滤").isNull();
        assertThat(AdminStateVocabulary.requireVerification(null)).isNull();
        for (String foreign : List.of("APPROVED", "verified", "ACTIVE", "NONE")) {
            assertThatThrownBy(() -> AdminStateVocabulary.requireVerification(foreign))
                    .as("%s 不在这一格的取值域里（ACTIVE 是账号状态：收下它只会筛出一空页）", foreign)
                    .isInstanceOf(V2Exception.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
        // 六格 vs 五格：student_verification.status 那一列写得出的只有后五格（见 V1 建表注释），
        // UNVERIFIED 是"这个账号在本校没有任何认证记录"时 coalesce 出来的推导值。
        // 它是可筛的（真库 IT 证），但审核动作写不出它——把这条不对称记在这儿，
        // 免得后来人拿列声明域去"修正"这个值域，那样 UNVERIFIED 那一档下拉就没了。
        assertThat(AdminStateVocabulary.VERIFICATION).contains("UNVERIFIED");
        assertThat(AdminStateVocabulary.VERIFICATION).hasSize(VerificationStatus.values().length)
                .doesNotContain("PENDING_APPROVAL", "APPROVED");
    }

    @Test
    @DisplayName("出参闸的必发格：方向反过来时不许共用 400——库里的陌生值是数据事故，不是客户端写错词")
    void emittedValuesAreHeldToTheSameDomain() {
        com.feige.v2.kernel.id.PublicId account = com.feige.v2.kernel.id.PublicId.random();
        assertThat(AdminStateVocabulary.requireEmitted("AdminUserRecord.verification", "VERIFIED", account))
                .isEqualTo("VERIFIED");
        // 六格里每一格都发得出去（UNVERIFIED 是推导兜底，也是合法下发值）
        for (String value : AdminStateVocabulary.VERIFICATION) {
            assertThat(AdminStateVocabulary.requireEmitted("AdminUserRecord.verification", value, account))
                    .isEqualTo(value);
        }
        for (String corrupt : List.of("GRADUATED", "verified", "PENDING ", "")) {
            assertThatThrownBy(() -> AdminStateVocabulary.requireEmitted(
                    "AdminUserRecord.verification", corrupt, account))
                    .as("\"%s\" 不能原样发给页面（页面按契约枚举建标签表，收到陌生值只会渲染成空白）", corrupt)
                    .isInstanceOf(V2Exception.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INTERNAL_ERROR);
        }
        assertThatThrownBy(() -> AdminStateVocabulary.requireEmitted(
                "AdminUserRecord.verification", null, account))
                .as("这一格是必发项：网关没交上来同样是数据事故，不许静默补一个 UNVERIFIED")
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    /**
     * 出参闸的两种出口按契约的 required/optional 分道：必发格域外⇒500，可选格域外⇒省略。
     *
     * <p>为什么可选格不能也 500：{@code feedback_ticket.kind} 是用户自己写的类型文本（列上无声明域、
     * 写入方只校验非空）。一枚历史值就能把整个反馈队列打成 500，等于让一行脏数据获得拒绝服务的能力，
     * 而契约本来就说这一格可以缺席。反过来，必发格不许省略：那等于替管理员抹掉一列事实。
     */
    @Test
    @DisplayName("可选格域外⇒省略（不是 500）；域内原样发；缺席就是缺席")
    void optionalCellsOmitInsteadOfFailingThePage() {
        assertThat(AdminStateVocabulary.emitOrOmit("Feedback.category", "BUG")).isEqualTo("BUG");
        assertThat(AdminStateVocabulary.emitOrOmit("Feedback.category", "外卖太慢了"))
                .as("自由文本进不了契约的五桶：省略，让页面显示「—」而不是把整页打死")
                .isNull();
        assertThat(AdminStateVocabulary.emitOrOmit("Feedback.category", null)).isNull();
        assertThat(AdminStateVocabulary.emitOrOmit("AuditLog.actorRole", "NOT_A_ROLE")).isNull();
    }

    /** 键拼错不等于少一道闸：未登记的格必须自己响，而不是把值原样发出去。 */
    @Test
    @DisplayName("闸门只认识登记过的格：键拼错时两种出口都 500，不是放行")
    void unknownCellFailsClosed() {
        com.feige.v2.kernel.id.PublicId row = com.feige.v2.kernel.id.PublicId.random();
        assertThatThrownBy(() -> AdminStateVocabulary.requireEmitted("AdminUserRecord.rolee", "STUDENT", row))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThatThrownBy(() -> AdminStateVocabulary.emitOrOmit("Feedback.categoryy", "BUG"))
                .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    /**
     * 登记面本身可审计：每一枚登记都要有事实源，且值域非空、无重复。
     *
     * <p>契约 ⇄ 这里的键集与值集由门禁 H 段与 {@code AdminStateContractVocabularyTest} 分别从两侧对账；
     * 这一条管的是"登记不是空壳"——一枚指向空列表的登记会让必发格永远 500、可选格永远省略，
     * 看起来像"闸门在工作"，其实那一格已经再也发不出值了。
     */
    @Test
    @DisplayName("登记的每一格都有非空值域，且各事实源逐字对上领域枚举/常量")
    void everyRegisteredCellHasANonEmptyFactSource() {
        assertThat(AdminStateVocabulary.emittedCells()).isNotEmpty();
        for (String cell : AdminStateVocabulary.emittedCells()) {
            assertThat(AdminStateVocabulary.emittedDomainOf(cell))
                    .as("%s 的值域是空的：闸门会把这一格永远打死", cell)
                    .isNotEmpty().doesNotContainNull().doesNotHaveDuplicates();
        }
        // 领域枚举一侧：加一格而这里没跟上 ⇒ 本条当场红（顺序也同源，读法与入参那批一致）
        assertThat(AdminStateVocabulary.CONTENT_KIND).containsExactly(
                java.util.Arrays.stream(com.feige.v2.content.domain.ContentType.values())
                        .map(Enum::name).toArray(String[]::new));
        assertThat(AdminStateVocabulary.ROLE).containsExactly(
                java.util.Arrays.stream(com.feige.v2.contracts.tenant.ActorRole.values())
                        .map(Enum::name).toArray(String[]::new));
        assertThat(AdminStateVocabulary.ACCOUNT_STATUS).containsExactly(
                java.util.Arrays.stream(com.feige.v2.identity.domain.AccountStatus.values())
                        .map(Enum::name).toArray(String[]::new));
        assertThat(AdminStateVocabulary.VERIFICATION_TYPE).containsExactly(
                java.util.Arrays.stream(com.feige.v2.identity.domain.VerificationType.values())
                        .map(Enum::name).toArray(String[]::new));
        assertThat(AdminStateVocabulary.ACCESS_MODE).containsExactly(
                java.util.Arrays.stream(com.feige.v2.contracts.access.SchoolAccessPolicyMode.values())
                        .map(Enum::name).toArray(String[]::new));
        // 发布单：领域侧是字符串常量而不是枚举，所以走反射那条helper
        assertThat(AdminStateVocabulary.PAGE_RELEASE_STATE).containsExactlyInAnyOrderElementsOf(
                stateConstants(com.feige.v2.platform.operation.PageModel.Release.class));
    }

    @Test
    void reportTargetsIncludeMessageReportsAndDmEvidenceStateIsRegistered() {
        assertThat(AdminStateVocabulary.REPORT_TARGET_TYPE).containsExactly(
                "CONTENT", "COMMENT", "USER", "LISTING", "DIRECT_MESSAGE");
        var row = com.feige.v2.kernel.id.PublicId.random();
        for (String value : List.of("CONTENT", "COMMENT", "USER", "LISTING", "DIRECT_MESSAGE")) {
            assertThat(AdminStateVocabulary.requireEmitted("AdminReport.targetType", value, row)).isEqualTo(value);
        }
        for (String invalid : java.util.Arrays.asList("COURSE", "UNKNOWN", null)) {
            assertThatThrownBy(() -> AdminStateVocabulary.requireEmitted("AdminReport.targetType", invalid, row))
                    .isInstanceOf(V2Exception.class).extracting("errorCode").isEqualTo(ErrorCode.INTERNAL_ERROR);
        }
        assertThat(AdminStateVocabulary.requireEmitted("AdminDmReportEvidence.contentState", "AVAILABLE", row))
                .isEqualTo("AVAILABLE");
        assertThat(AdminStateVocabulary.requireEmitted("AdminDmReportEvidence.contentState", "REVOKED", row))
                .isEqualTo("REVOKED");
        assertThat(AdminStateVocabulary.requireEmitted("AdminDmReportEvidence.contentState", "DESTROYED", row))
                .isEqualTo("DESTROYED");
    }

    private static List<String> names(Enum<?>[] values) {
        return List.of(values).stream().map(Enum::name).toList();
    }

    /** 反射取"名字即值"的字符串常量；不依赖声明顺序，所以调用方一律用 containsExactlyInAnyOrder。 */
    private static Set<String> stateConstants(Class<?> owner) {
        Set<String> states = new LinkedHashSet<>();
        for (Field field : owner.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != String.class) {
                continue;
            }
            try {
                if (field.get(null) instanceof String text && text.equals(field.getName())) {
                    states.add(text);
                }
            }
            catch (IllegalAccessException e) {
                throw new IllegalStateException("无法读取 " + owner.getName() + "#" + field.getName(), e);
            }
        }
        assertThat(states).as("%s 上一个状态常量都没反射到——识别规则失效了", owner.getSimpleName()).isNotEmpty();
        return states;
    }
}
