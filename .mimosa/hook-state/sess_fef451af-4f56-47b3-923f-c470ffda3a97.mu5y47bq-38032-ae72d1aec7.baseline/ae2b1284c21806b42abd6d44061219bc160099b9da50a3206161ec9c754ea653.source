package com.feige.web.validation;

import com.feige.web.controller.AdmireController;
import com.feige.web.controller.PaymentController;
import com.feige.web.controller.WalletController;
import jakarta.validation.MessageInterpolator;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.hibernate.validator.messageinterpolation.ResourceBundleMessageInterpolator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DIM-I18N C 表修复端到端测试: 高曝光（支付/打赏/提现）DTO 的 {key} 校验消息
 * 必须由 Hibernate Validator 从 ValidationMessages bundle 实际插值，
 * 而不是把 "{payment.appid.not_blank}" 占位原文返回给用户。
 *
 * 插值 locale 显式固定（覆盖 JVM 默认 Locale 差异），分别验证 zh-CN 与 en-US 变体。
 */
class PaymentFlowValidationMessageTest {

    private static ValidatorFactory zhFactory;
    private static ValidatorFactory enFactory;
    private static Validator zhValidator;
    private static Validator enValidator;

    @BeforeAll
    static void setUp() {
        // 每个 locale 一个独立 base 插值器: Hibernate 的消息缓存键不含 locale，
        // 共享实例会导致先跑的 locale 污染后跑的插值结果
        zhFactory = Validation.byDefaultProvider().configure()
                .messageInterpolator(new LocaleFixedInterpolator(new ResourceBundleMessageInterpolator(), Locale.SIMPLIFIED_CHINESE))
                .buildValidatorFactory();
        enFactory = Validation.byDefaultProvider().configure()
                .messageInterpolator(new LocaleFixedInterpolator(new ResourceBundleMessageInterpolator(), Locale.US))
                .buildValidatorFactory();
        zhValidator = zhFactory.getValidator();
        enValidator = enFactory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        if (zhFactory != null) zhFactory.close();
        if (enFactory != null) enFactory.close();
    }

    /** 把插值 locale 固定下来，测试不再依赖 JVM 默认 Locale */
    private record LocaleFixedInterpolator(MessageInterpolator delegate, Locale locale) implements MessageInterpolator {
        @Override
        public String interpolate(String messageTemplate, Context context) {
            return delegate.interpolate(messageTemplate, context, locale);
        }

        @Override
        public String interpolate(String messageTemplate, Context context, Locale targetLocale) {
            return delegate.interpolate(messageTemplate, context, targetLocale);
        }
    }

    /** 按 JavaBean 属性名选取违规消息（violations 是无序集合，不能取 iterator().next()） */
    private static String messageFor(Validator validator, Object bean, String property) {
        var violations = validator.validate(bean);
        assertFalse(violations.isEmpty(), () -> "应产生校验违规: " + bean);
        return violations.stream()
                .filter(v -> v.getPropertyPath().toString().equals(property))
                .map(v -> v.getMessage())
                .findFirst()
                .orElseThrow(() -> new AssertionError("属性 " + property + " 无校验违规"));
    }

    @Test
    @DisplayName("CreatePaymentRequest — appId/bizType 缺失返回四语言插值文案而非 {key} 占位")
    void createPaymentRequest_messagesInterpolated() {
        var bad = new PaymentController.CreatePaymentRequest();
        assertEquals("appId不能为空", messageFor(zhValidator, bad, "appId"));
        assertEquals("appId is required", messageFor(enValidator, bad, "appId"));
        assertFalse(messageFor(zhValidator, bad, "appId").startsWith("{"));

        var noBizType = new PaymentController.CreatePaymentRequest();
        noBizType.setAppId("mini");
        assertTrue(zhValidator.validate(noBizType).stream()
                .anyMatch(v -> "业务类型不能为空".equals(v.getMessage()) && "bizType".equals(v.getPropertyPath().toString())));
    }

    @Test
    @DisplayName("RefundRequest — 金额缺失/金额过小/订单号缺失 各自命中独立文案")
    void refundRequest_messagesInterpolated() {
        var empty = new PaymentController.RefundRequest();
        assertEquals("退款金额不能为空", messageFor(zhValidator, empty, "amount"));
        assertEquals("Refund amount is required", messageFor(enValidator, empty, "amount"));

        var tooSmall = new PaymentController.RefundRequest();
        tooSmall.setAmount(new BigDecimal("0.001"));
        tooSmall.setOrderNum("ON1");
        assertEquals("退款金额必须大于0", messageFor(zhValidator, tooSmall, "amount"));

        var noOrder = new PaymentController.RefundRequest();
        noOrder.setAmount(BigDecimal.ONE);
        assertEquals("订单号不能为空", messageFor(zhValidator, noOrder, "orderNum"));
    }

    @Test
    @DisplayName("TipRequest — 打赏金额缺失/过小 命中 admiring 域文案")
    void tipRequest_messagesInterpolated() {
        var bad = new AdmireController.TipRequest();
        bad.setAppId("mini");
        bad.setTargetId("c1");
        bad.setAuthorId("u1");
        assertEquals("打赏金额不能为空", messageFor(zhValidator, bad, "amount"));
        assertEquals("Tip amount is required", messageFor(enValidator, bad, "amount"));

        bad.setAmount(new BigDecimal("0"));
        assertEquals("打赏金额必须大于0", messageFor(zhValidator, bad, "amount"));
    }

    @Test
    @DisplayName("WithdrawRequest — 提现金额缺失/过小 命中 wallet 域文案")
    void withdrawRequest_messagesInterpolated() {
        var empty = new WalletController.WithdrawRequest();
        assertEquals("提现金额不能为空", messageFor(zhValidator, empty, "amount"));
        assertEquals("Withdrawal amount is required", messageFor(enValidator, empty, "amount"));

        var tooSmall = new WalletController.WithdrawRequest();
        tooSmall.setAmount(new BigDecimal("0"));
        assertEquals("提现金额必须大于0", messageFor(zhValidator, tooSmall, "amount"));
    }
}
