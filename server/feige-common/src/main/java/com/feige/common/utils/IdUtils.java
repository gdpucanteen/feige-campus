package com.feige.common.utils;

/**
 * ID生成工具类 — 消除多个Service/Controller中重复的 ID 生成方法
 * <p>
 * 统一使用 Snowflake ID（趋势递增）：
 * <ul>
 *   <li>{@link #generateOrderedId()} — Snowflake ID，有序减少 InnoDB 页分裂</li>
 * </ul>
 */
public final class IdUtils {

    private IdUtils() {}

    /**
     * 生成趋势递增的 Snowflake ID 字符串 — COMMON-ID-01修复
     * <p>
     * Snowflake ID 相比 UUID 的优势:
     * <ul>
     *   <li>有序: 趋势递增，减少 InnoDB 页分裂</li>
     *   <li>紧凑: long 类型比 32 字符 UUID 短</li>
     *   <li>高性能: 纯内存计算，无 I/O 依赖</li>
     * </ul>
     *
     * @return Snowflake ID 字符串
     */
    public static String generateOrderedId() {
        return SnowflakeIdGenerator.nextIdStr();
    }
}
