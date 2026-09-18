package com.feige.v2.identity.domain;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 领域前置校验：所有不变量违例必须转成带稳定错误码的 {@link V2Exception}。
 *
 * <p>之所以集中在这里，是因为 domain 不允许抛裸 {@code RuntimeException}（错误协议会退化成 500），
 * 而每个聚合各自拼异常会让同一违例在不同入口返回不同错误码。
 */
public final class DomainGuard {

    private DomainGuard() {
    }

    public static void requireText(String value, ErrorCode code, String field) {
        if (value == null || value.isBlank()) {
            throw code.of(field + " 不得为空");
        }
    }

    public static void requireMaxLength(String value, int maxLength, ErrorCode code, String field) {
        requireText(value, code, field);
        if (value.length() > maxLength) {
            throw code.of(field + " 长度不得超过 " + maxLength);
        }
    }

    public static <T> T requireNotNull(T value, ErrorCode code, String field) {
        if (value == null) {
            throw code.of(field + " 缺失");
        }
        return value;
    }

    public static void requireState(boolean holds, ErrorCode code, String detail) {
        if (!holds) {
            throw code.of(detail);
        }
    }
}
