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
    @DisplayName("order：值域 = 两台状态机的并集（同名态只出现一次），两台的独有值都必须在内")
    void orderIsUnionOfBothMachines() {
        Set<String> union = new LinkedHashSet<>(names(TradeOrderState.values()));
        union.addAll(names(ErrandOrderState.values()));
        assertThat(AdminStateVocabulary.ORDER_STATE).containsExactlyInAnyOrderElementsOf(union);
        // 两台共有 CREATED/PAID/COMPLETED/CANCELLED 四格：值域里出现两次就是清单没去重，
        // 那会把同一个状态在下拉里摆两遍，也会让契约枚举与这份清单对不上。
        assertThat(union).as("并集已去重（7 + 8 − 4 个共有态）").hasSize(11);
        // 只有跑腿有的四格：最容易在"照二手抄清单"时被漏掉
        assertThat(AdminStateVocabulary.ORDER_STATE).contains("ACCEPTED", "PICKED_UP", "DELIVERED", "EXPIRED");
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
    @DisplayName("bizType：只有联合派生表那两枚常量")
    void bizTypeDomainIsExactlyTheUnionLabels() {
        assertThat(AdminStateVocabulary.ORDER_BIZ_TYPE).containsExactly("SECONDHAND", "ERRAND");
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
