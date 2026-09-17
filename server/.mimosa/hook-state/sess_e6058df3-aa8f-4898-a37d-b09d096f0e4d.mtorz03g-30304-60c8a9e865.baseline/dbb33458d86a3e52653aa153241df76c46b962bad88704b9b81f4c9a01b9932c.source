package com.feige.common.utils;

import java.util.UUID;

/**
 * ID生成工具类 — 消除多个Service/Controller中重复的 ID 生成方法
 * <p>
 * 提供两种 ID 生成方案:
 * <ul>
 *   <li>{@link #generateId()} — UUID (兼容旧数据, @deprecated)</li>
 *   <li>{@link #generateOrderedId()} — Snowflake ID (推荐, 趋势递增)</li>
 * </ul>
 */
public final class IdUtils {

    private IdUtils() {}

/**
     * 生成不带连字符的UUID字符串
     * <p>
     * COMMON-ID-01修复: 保留 UUID 生成用于兼容现有数据和需要 32 字符固定长度 ID 的场景。
     * 新代码应优先使用 {@link #generateOrderedId()} 获取趋势递增的 Snowflake ID，
     * 以获得更好的 InnoDB B+ 树索引性能。
     *
     * @return 32 字符无连字符 UUID 字符串
     * @deprecated 使用 {@link #generateOrderedId()} 获取有序 ID
     */
    @Deprecated(since = "2026.08", forRemoval = false)
    public static String generateId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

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
