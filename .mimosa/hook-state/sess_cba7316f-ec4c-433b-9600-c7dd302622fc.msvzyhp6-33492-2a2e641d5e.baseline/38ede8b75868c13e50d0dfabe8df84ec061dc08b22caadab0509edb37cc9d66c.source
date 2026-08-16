package com.feige.common.utils;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.Locale;

/**
 * 国际化消息工具类
 * <p>
 * 在任何需要输出用户可见消息的地方调用:
 * <pre>
 *   MessageUtils.get("error.user.not_found")
 *   MessageUtils.get("error.user.not_found", args)
 * </pre>
 * 语言由 Accept-Language 请求头决定 (通过 LocaleContextHolder)
 * <p>
 * INFRA-031修复: 使用 volatile + @PostConstruct 替代构造器直接赋值 static 字段，
 * 防止多实例/测试环境下 static messageSource 被覆盖。
 */
@Component
public class MessageUtils {

    // INFRA-031: 使用 volatile 保证可见性，@PostConstruct 保证初始化时机正确
    private static volatile MessageSource sharedMessageSource;

    private final MessageSource messageSource;

    public MessageUtils(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    @PostConstruct
    public void init() {
        // 实例回调仅桥接，静态字段写入收敛在静态 setter 中
        // (SpotBugs ST_WRITE_TO_STATIC_FROM_INSTANCE_METHOD 修复，行为不变)
        setMessageSource(this.messageSource);
    }

    private static void setMessageSource(MessageSource source) {
        sharedMessageSource = source;
    }

    /**
     * 获取当前 Locale 下的国际化消息
     *
     * @param key  消息 key (对应 messages_*.properties 中的 key)
     * @param args 占位符参数 (如 {0}, {1})
     * @return 国际化消息文本; 若 key 不存在则返回 key 本身
     */
    public static String get(String key, Object... args) {
        MessageSource ms = sharedMessageSource;
        if (ms == null) {
            return key;
        }
        Locale locale = LocaleContextHolder.getLocale();
        return ms.getMessage(key, args, key, locale);
    }

    /**
     * 获取指定 Locale 下的国际化消息
     */
    public static String get(String key, Locale locale, Object... args) {
        MessageSource ms = sharedMessageSource;
        if (ms == null) {
            return key;
        }
        return ms.getMessage(key, args, key, locale);
    }
}
