package com.feige.common.utils;

/**
 * Snowflake ID 生成器 — COMMON-ID-01修复
 * <p>
 * 结构 (64 bit):
 * ┌──────────────────────────────────────────────────────┐
 * │ 1 bit sign (0) │ 41 bit timestamp │ 10 bit machineId │ 12 bit sequence │
 * └──────────────────────────────────────────────────────┘
 * <ul>
 *   <li>41 bit timestamp: 毫秒级时间戳，可用约 69 年 (从 2024-01-01 起算)</li>
 *   <li>10 bit machineId: 最多 1024 个节点，可通过环境变量 SNOWFLAKE_MACHINE_ID 配置 (默认 1)</li>
 *   <li>12 bit sequence: 同一毫秒内最多 4096 个 ID，溢出则等待下一毫秒</li>
 * </ul>
 * <p>
 * 相比 UUID 的优势:
 * <ul>
 *   <li>有序: 趋势递增，减少 InnoDB B+ 树页分裂</li>
 *   <li>紧凑: 64 bit (long) 比 UUID 32 字符短 50%</li>
 *   <li>高性能: 纯内存计算，无 I/O 依赖</li>
 *   <li>去中心化: 各节点独立生成，无需协调</li>
 * </ul>
 */
public final class SnowflakeIdGenerator {

    /** 起始时间戳: 2024-01-01 00:00:00 UTC */
    private static final long EPOCH = 1704067200000L;

    /** machineId 占用的位数 */
    private static final long MACHINE_ID_BITS = 10L;

    /** sequence 占用的位数 */
    private static final long SEQUENCE_BITS = 12L;

    /** machineId 最大值 (1023) */
    private static final long MAX_MACHINE_ID = ~(-1L << MACHINE_ID_BITS);

    /** sequence 最大值 (4095) */
    private static final long MAX_SEQUENCE = ~(-1L << SEQUENCE_BITS);

    /** machineId 左移位数 */
    private static final long MACHINE_ID_SHIFT = SEQUENCE_BITS;

    /** timestamp 左移位数 */
    private static final long TIMESTAMP_SHIFT = SEQUENCE_BITS + MACHINE_ID_BITS;

    /** 从环境变量读取 machineId，默认 1 */
    private static final long MACHINE_ID;

    static {
        String envMachineId = System.getenv("SNOWFLAKE_MACHINE_ID");
        long machineId = 1L;
        if (envMachineId != null && !envMachineId.isEmpty()) {
            try {
                machineId = Long.parseLong(envMachineId);
            } catch (NumberFormatException ignored) {
                // 使用默认值 1
            }
        }
        if (machineId < 0 || machineId > MAX_MACHINE_ID) {
            machineId = 1L;
        }
        MACHINE_ID = machineId;
    }

    /** 上次生成 ID 的时间戳 */
    private static long lastTimestamp = -1L;

    /** 当前毫秒内的序列号 */
    private static long sequence = 0L;

    private SnowflakeIdGenerator() {}

    /**
     * 生成一个趋势递增的 Snowflake ID (long 类型)
     *
     * @return 64 bit Snowflake ID
     */
    public static synchronized long nextId() {
        long currentTimestamp = System.currentTimeMillis();

        if (currentTimestamp < lastTimestamp) {
            // 时钟回拨：等待到上次时间戳
            currentTimestamp = waitUntilNextMillis(lastTimestamp);
        }

        if (currentTimestamp == lastTimestamp) {
            sequence = (sequence + 1) & MAX_SEQUENCE;
            if (sequence == 0) {
                // 当前毫秒序列溢出，等待下一毫秒
                currentTimestamp = waitUntilNextMillis(lastTimestamp);
            }
        } else {
            sequence = 0L;
        }

        lastTimestamp = currentTimestamp;

        return ((currentTimestamp - EPOCH) << TIMESTAMP_SHIFT)
                | (MACHINE_ID << MACHINE_ID_SHIFT)
                | sequence;
    }

    /**
     * 生成一个趋势递增的 Snowflake ID (字符串类型)
     *
     * @return Snowflake ID 字符串
     */
    public static String nextIdStr() {
        return String.valueOf(nextId());
    }

    /**
     * 阻塞等待直到下一毫秒
     */
    private static long waitUntilNextMillis(long lastTs) {
        long timestamp = System.currentTimeMillis();
        while (timestamp <= lastTs) {
            timestamp = System.currentTimeMillis();
        }
        return timestamp;
    }
}
