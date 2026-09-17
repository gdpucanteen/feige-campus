package com.feige.web.config;

import com.feige.web.controller.PaymentController;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * V10-2(P2)修复回归: 校验消息插值 locale 必须随 {@link LocaleContextHolder}（请求
 * Accept-Language 的 Spring 载体）切换，四语言 ValidationMessages 变体在运行时真实生效。
 * 此前 Spring Boot 默认装配按 JVM 默认 locale 插值，bundle 化形同虚设。
 *
 * <p>真实 Web 请求中 Accept-Language → LocaleContextHolder 由 DispatcherServlet 完成；
 * 单测中直接 set LocaleContextHolder 等价触发同一插值路径。
 */
@DisplayName("ValidationConfig-运行时插值locale闭环(V10-2)")
class ValidationConfigI18nTest {

    private static Validator validator;

    @BeforeAll
    static void setUp() throws Exception {
        // 单测无 Spring 容器，需手动触发 afterPropertiesSet 完成 Validator 引导
        LocalValidatorFactoryBean factoryBean = new ValidationConfig().defaultValidator();
        factoryBean.afterPropertiesSet();
        validator = factoryBean;
    }

    @AfterAll
    static void tearDown() {
        LocaleContextHolder.resetLocaleContext();
        if (validator instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                // ignore
            }
        }
    }

    @AfterEach
    void resetContext() {
        LocaleContextHolder.resetLocaleContext();
    }

    private static String appIdMessage() {
        var violations = validator.validate(new PaymentController.CreatePaymentRequest());
        assertFalse(violations.isEmpty(), "空 CreatePaymentRequest 应产生校验违规");
        return violations.stream()
                .filter(v -> v.getPropertyPath().toString().equals("appId"))
                .map(v -> v.getMessage())
                .findFirst()
                .orElseThrow(() -> new AssertionError("appId 无校验违规"));
    }

    @Test
    @DisplayName("LocaleContextHolder=en_US 时插值出英文文案")
    void enUsContext_producesEnglishMessage() {
        LocaleContextHolder.setLocale(Locale.US);
        assertEquals("appId is required", appIdMessage());
    }

    @Test
    @DisplayName("LocaleContextHolder=zh_CN 时插值出中文文案")
    void zhCnContext_producesChineseMessage() {
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertEquals("appId不能为空", appIdMessage());
    }

    @Test
    @DisplayName("同一实例跨 locale 切换不串语言（先 en 后 zh 再 en）")
    void sharedValidator_switchesLocaleWithoutCrosstalk() {
        LocaleContextHolder.setLocale(Locale.US);
        assertEquals("appId is required", appIdMessage());
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertEquals("appId不能为空", appIdMessage());
        LocaleContextHolder.setLocale(Locale.US);
        assertEquals("appId is required", appIdMessage());
    }

    @Test
    @DisplayName("未设置 locale 时回退 JVM 默认且不输出 {key} 占位原文")
    void noContext_fallsBackWithoutPlaceholder() {
        LocaleContextHolder.resetLocaleContext();
        String message = appIdMessage();
        assertFalse(message.startsWith("{"), "不应把 {payment.appid.not_blank} 占位原文返回给用户");
        assertFalse(message.isBlank());
    }
}
