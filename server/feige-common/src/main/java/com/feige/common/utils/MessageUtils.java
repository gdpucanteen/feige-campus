package com.feige.common.utils;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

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
 */
@Component
public class MessageUtils {

    private static MessageSource messageSource;

    public MessageUtils(MessageSource messageSource) {
        MessageUtils.messageSource = messageSource;
    }

    /**
     * 获取当前 Locale 下的国际化消息
     *
     * @param key  消息 key (对应 messages_*.properties 中的 key)
     * @param args 占位符参数 (如 {0}, {1})
     * @return 国际化消息文本; 若 key 不存在则返回 key 本身
     */
    public static String get(String key, Object... args) {
        if (messageSource == null) {
            return key;
        }
        Locale locale = LocaleContextHolder.getLocale();
        return messageSource.getMessage(key, args, key, locale);
    }

    /**
     * 获取指定 Locale 下的国际化消息
     */
    public static String get(String key, Locale locale, Object... args) {
        if (messageSource == null) {
            return key;
        }
        return messageSource.getMessage(key, args, key, locale);
    }
}
