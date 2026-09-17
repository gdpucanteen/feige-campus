package com.feige.common.utils;

import java.util.UUID;

/**
 * ID生成工具类 — 消除多个Service/Controller中重复的 generateId() 方法
 *
 * 生成不带连字符的32位UUID字符串
 */
public final class IdUtils {

    private IdUtils() {}

    /**
     * 生成不带连字符的UUID字符串
     */
    public static String generateId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
