package com.feige.common.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * I18nConfig 国际化配置单元测试
 *
 * 覆盖:
 *  - messageSource Bean 创建与配置
 *  - localeResolver Bean 创建与默认语言
 *  - 支持的语言列表
 */
@Tag("unit")
class I18nConfigTest {

    @Test
    @DisplayName("messageSource-创建成功且非null")
    void messageSource_notNull() {
        I18nConfig config = new I18nConfig();
        MessageSource source = config.messageSource();
        assertNotNull(source);
    }

    @Test
    @DisplayName("localeResolver-创建成功且为AcceptHeaderLocaleResolver")
    void localeResolver_correctType() {
        I18nConfig config = new I18nConfig();
        LocaleResolver resolver = config.localeResolver();
        assertInstanceOf(AcceptHeaderLocaleResolver.class, resolver);
    }

    @Test
    @DisplayName("localeResolver-默认语言为简体中文")
    void localeResolver_defaultLocale_chinese() {
        I18nConfig config = new I18nConfig();
        AcceptHeaderLocaleResolver resolver = (AcceptHeaderLocaleResolver) config.localeResolver();
        // getDefaultLocale() 在 Spring 6.x 中是 protected 方法，通过反射获取
        Locale defaultLocale = (Locale) ReflectionTestUtils.getField(resolver, "defaultLocale");
        assertNotNull(defaultLocale);
        assertEquals(Locale.SIMPLIFIED_CHINESE, defaultLocale);
    }

    @Test
    @DisplayName("localeResolver-支持4种语言")
    void localeResolver_supportedLocales_contains4() {
        I18nConfig config = new I18nConfig();
        AcceptHeaderLocaleResolver resolver = (AcceptHeaderLocaleResolver) config.localeResolver();
        assertNotNull(resolver.getSupportedLocales());
        assertEquals(4, resolver.getSupportedLocales().size());
    }

    @Test
    @DisplayName("localeResolver-支持的语言包含zh-CN/en-US/zh-TW/ja-JP")
    void localeResolver_supportedLocales_containsExpected() {
        I18nConfig config = new I18nConfig();
        AcceptHeaderLocaleResolver resolver = (AcceptHeaderLocaleResolver) config.localeResolver();
        var supported = resolver.getSupportedLocales();
        assertTrue(supported.contains(Locale.SIMPLIFIED_CHINESE));
        assertTrue(supported.contains(Locale.US));
        assertTrue(supported.contains(Locale.TRADITIONAL_CHINESE));
        assertTrue(supported.contains(Locale.JAPAN));
    }

    @Test
    @DisplayName("messageSource-多次调用返回不同实例")
    void messageSource_multipleCalls_notSameInstance() {
        I18nConfig config = new I18nConfig();
        MessageSource s1 = config.messageSource();
        MessageSource s2 = config.messageSource();
        assertNotSame(s1, s2);
    }

    @Test
    @DisplayName("localeResolver-多次调用返回不同实例")
    void localeResolver_multipleCalls_notSameInstance() {
        I18nConfig config = new I18nConfig();
        LocaleResolver r1 = config.localeResolver();
        LocaleResolver r2 = config.localeResolver();
        assertNotSame(r1, r2);
    }

    @Test
    @DisplayName("I18nConfig-无参构造成功")
    void constructor_noArgs_success() {
        assertDoesNotThrow(() -> new I18nConfig());
    }
}
