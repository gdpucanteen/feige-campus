package com.feige.common.config;

import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

import java.util.List;
import java.util.Locale;

/**
 * 国际化配置
 * <p>
 * 通过 Accept-Language 请求头自动切换后端响应消息语言。
 * 支持的语言: zh-CN(默认), en-US, zh-TW, ja-JP
 * <p>
 * 消息文件位于 classpath:i18n/messages_*.properties
 */
@Configuration
public class I18nConfig {

    /**
     * MessageSource: 加载 i18n/messages_*.properties
     */
    @Bean
    public MessageSource messageSource() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasenames("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setUseCodeAsDefaultMessage(true);
        source.setFallbackToSystemLocale(false);
        return source;
    }

    /**
     * LocaleResolver: 基于 Accept-Language 头解析语言
     */
    @Bean
    public LocaleResolver localeResolver() {
        AcceptHeaderLocaleResolver resolver = new AcceptHeaderLocaleResolver();
        resolver.setDefaultLocale(Locale.SIMPLIFIED_CHINESE);
        resolver.setSupportedLocales(List.of(
                Locale.SIMPLIFIED_CHINESE,
                Locale.US,
                Locale.TRADITIONAL_CHINESE,
                Locale.JAPAN
        ));
        return resolver;
    }
}
