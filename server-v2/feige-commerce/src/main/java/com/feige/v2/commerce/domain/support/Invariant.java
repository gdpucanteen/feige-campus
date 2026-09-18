package com.feige.v2.commerce.domain.support;

import java.time.Duration;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;

/**
 * 不变量断言：领域内所有失败都必须带稳定错误码抛出，禁止裸 {@code RuntimeException}，
 * 否则适配器无法把失败映射成对客户端可分支的错误协议。
 */
public final class Invariant {

    private Invariant() {
    }

    public static void check(boolean holds, ErrorCode code, String detail) {
        if (!holds) {
            throw code.of(detail);
        }
    }

    public static <T> T requireNonNull(T value, ErrorCode code, String detail) {
        if (value == null) {
            throw code.of(detail);
        }
        return value;
    }

    public static String requireText(String value, ErrorCode code, String detail) {
        if (value == null || value.isBlank()) {
            throw code.of(detail);
        }
        return value.trim();
    }

    /** 超时窗口为 null 或非正数会把"永不到期"和"立刻到期"变成同一种配置错误，必须在构造期失败。 */
    public static void checkPositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of("超时窗口 " + name + " 必须为正: " + value);
        }
    }

    public static void checkSameCurrency(com.feige.v2.kernel.money.Money left,
                                         com.feige.v2.kernel.money.Money right, String detail) {
        if (left != null && right != null && !left.currency().equals(right.currency())) {
            throw ErrorCode.VALIDATION_FAILED.of(detail + "（" + left.currency() + " vs " + right.currency() + "）");
        }
    }

    public static void checkNonNegative(com.feige.v2.kernel.money.Money value, String name) {
        if (value == null || value.isNegative()) {
            throw ErrorCode.VALIDATION_FAILED.of(name + " 必须为非负金额: " + value);
        }
    }
}
