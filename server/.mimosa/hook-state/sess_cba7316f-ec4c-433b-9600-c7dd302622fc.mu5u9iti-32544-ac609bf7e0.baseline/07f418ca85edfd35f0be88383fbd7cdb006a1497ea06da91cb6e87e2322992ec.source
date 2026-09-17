package com.feige.common.result;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BUG-4修复守护测试: i18n 资源完整性
 *
 * 背景: GlobalExceptionHandler 对所有携带 ErrorCode 的异常统一走
 * MessageUtils.get(errorCode.getMessageKey())，ResourceBundleMessageSource
 * 的 useCodeAsDefaultMessage=true 会把缺失 key 原样返回给用户（如 "user.openid_duplicate"）。
 *
 * 校验:
 * 1. 每个 ErrorCode 的 messageKey 在全部 4 个语言 bundle（默认/en_US/zh_TW/ja_JP）中都存在；
 * 2. GlobalExceptionHandler 硬编码使用的 common.* key 同样齐全。
 */
@Tag("unit")
class ErrorCodeI18nCoverageTest {

    private static final List<String> BASENAMES = List.of(
            "i18n.messages",
            "i18n.messages_en_US",
            "i18n.messages_zh_TW",
            "i18n.messages_ja_JP"
    );

    /** GlobalExceptionHandler 中硬编码的 MessageUtils key（BUG-4 期间核实） */
    private static final List<String> HANDLER_HARDCODED_KEYS = List.of(
            "common.missing_param",
            "common.method_not_supported",
            "common.resource_not_found",
            "common.auth_failed",
            "common.system_error_retry",
            "common.duplicate_submit",
            "common.illegal_argument",
            "common.malformed_request",
            "common.type_mismatch",
            "common.unsupported_media_type"
    );

    @Test
    @DisplayName("每个ErrorCode的messageKey在全部4个bundle中都存在")
    void everyErrorCodeMessageKeyExistsInAllBundles() {
        for (ErrorCode errorCode : ErrorCode.values()) {
            for (String basename : BASENAMES) {
                ResourceBundle bundle = ResourceBundle.getBundle(basename, Locale.ROOT);
                assertTrue(bundle.containsKey(errorCode.getMessageKey()),
                        () -> errorCode.name() + " 的 messageKey=[" + errorCode.getMessageKey()
                                + "] 在 " + basename + " 缺失（useCodeAsDefaultMessage 会原样返回key给用户）");
            }
        }
    }

    @Test
    @DisplayName("GlobalExceptionHandler硬编码key在全部4个bundle中都存在")
    void handlerHardcodedKeysExistInAllBundles() {
        for (String key : HANDLER_HARDCODED_KEYS) {
            for (String basename : BASENAMES) {
                ResourceBundle bundle = ResourceBundle.getBundle(basename, Locale.ROOT);
                assertTrue(bundle.containsKey(key),
                        () -> "硬编码 key=[" + key + "] 在 " + basename + " 缺失");
            }
        }
    }
}
