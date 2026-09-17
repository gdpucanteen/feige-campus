package com.feige.web.config;

import org.hibernate.validator.messageinterpolation.ResourceBundleMessageInterpolator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import jakarta.validation.MessageInterpolator;
import java.util.Locale;

/**
 * V10-2(P2)修复: Bean Validation 校验消息运行时 locale 闭环。
 *
 * <p>背景：ValidationMessages*.properties 已 bundle 化（12 key × 4 语言，见 feige-common），
 * 但 Spring Boot 默认装配的 {@link LocalValidatorFactoryBean} 使用 Hibernate 默认的
 * {@code ResourceBundleMessageInterpolator}，插值 locale 取 JVM 默认而非请求 locale ——
 * 日文/英文用户提交支付/打赏/提现表单时，校验文案仍按 JVM locale（通常中文）输出。
 *
 * <p>本配置注册 Spring 管理的 {@link LocalValidatorFactoryBean}，把插值 locale 接到
 * {@link LocaleContextHolder}（Spring MVC 每次请求会依据 Accept-Language 填充，
 * 由 DispatcherServlet 的 locale 处理链写入），使 Accept-Language 真正生效。
 *
 * <p>实现说明：底座仍用 Hibernate 的 {@link ResourceBundleMessageInterpolator}——校验 key
 * （如 {@code payment.appid.not_blank}）位于 classpath 根的 ValidationMessages bundle，
 * 不在 Spring MessageSource 的 basename 里，故不能换用 {@code MessageSourceMessageInterpolator}。
 * 包装器仅负责"每次插值取当前请求 locale"。Hibernate Validator 8 的消息缓存键含 locale
 * （LocalizedMessage），同一插值器实例服务多语言请求不会串 locale。
 *
 * <p>Bean 名沿用 Boot 自动配置的 {@code defaultValidator}；本 Bean 实现了
 * jakarta.validation.Validator，Boot 的 ValidationAutoConfiguration
 * （@ConditionalOnMissingBean(Validator.class)）自动让位。
 */
@Configuration
public class ValidationConfig {

    @Bean
    public LocalValidatorFactoryBean defaultValidator() {
        LocalValidatorFactoryBean factoryBean = new LocalValidatorFactoryBean();
        factoryBean.setMessageInterpolator(new LocaleContextHolderMessageInterpolator(new ResourceBundleMessageInterpolator()));
        return factoryBean;
    }

    /**
     * 以 {@link LocaleContextHolder#getLocale()}（含 spring-web 对 Accept-Language 的解析）为
     * 插值 locale 的委托包装器；显式传 locale 的重载保持原样透传。
     */
    static final class LocaleContextHolderMessageInterpolator implements MessageInterpolator {

        private final MessageInterpolator delegate;

        LocaleContextHolderMessageInterpolator(MessageInterpolator delegate) {
            this.delegate = delegate;
        }

        @Override
        public String interpolate(String messageTemplate, Context context) {
            Locale locale = LocaleContextHolder.getLocale();
            return delegate.interpolate(messageTemplate, context, locale != null ? locale : Locale.getDefault());
        }

        @Override
        public String interpolate(String messageTemplate, Context context, Locale locale) {
            return delegate.interpolate(messageTemplate, context, locale);
        }
    }
}
