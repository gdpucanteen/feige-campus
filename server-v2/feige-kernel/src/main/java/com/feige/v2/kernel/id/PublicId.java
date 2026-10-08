package com.feige.v2.kernel.id;

import java.security.SecureRandom;
import java.util.Objects;
import java.util.UUID;

/**
 * V2 对外标识：UUIDv7（前 48 位为创建毫秒时间戳），按创建时间可排序。
 *
 * <p>数据库自增主键不得出现在任何 API 契约、事件负载或缓存 key 中。
 */
public record PublicId(UUID uuid) {

    private static final int VERSION = 7;
    private static final long VARIANT_BITS = 0x8000_0000_0000_0000L;
    private static final long VARIANT_MASK = 0xC000_0000_0000_0000L;

    /**
     * 同毫秒单调序守卫（fullaudit-20261006 D-FA-095）：高 20 位存毫秒时间戳、低 12 位存
     * 同毫秒递增计数器。同毫秒内第二次调用时 counter+1，保证 rand_a 严格递增 →
     * 所有 `ORDER BY id` 查询（THREAD 链读叙事序、feed 分页、审计序）在同毫秒双写时
     * 仍保创建序，不再依赖 rand 位恰好同序的运气。新毫秒自动重置计数器。
     */
    private static final java.util.concurrent.atomic.AtomicLong MONOTONIC_STATE =
            new java.util.concurrent.atomic.AtomicLong();

    public PublicId {
        Objects.requireNonNull(uuid, "uuid");
        if (uuid.version() != VERSION) {
            throw new IllegalArgumentException("PublicId 只接受 UUIDv7，实际版本 " + uuid.version());
        }
        if ((uuid.getLeastSignificantBits() & VARIANT_MASK) != VARIANT_BITS) {
            throw new IllegalArgumentException("PublicId 只接受 RFC4122 variant");
        }
    }

    public static PublicId random() {
        return random(System.currentTimeMillis(), new SecureRandom());
    }

    public static PublicId random(long createdAtMillis, SecureRandom random) {
        byte[] entropy = new byte[10];
        random.nextBytes(entropy);
        long randB = ((long) (entropy[2] & 0x3F) << 56) | ((long) (entropy[3] & 0xFF) << 48)
                | ((long) (entropy[4] & 0xFF) << 40) | ((long) (entropy[5] & 0xFF) << 32)
                | ((long) (entropy[6] & 0xFF) << 24) | ((long) (entropy[7] & 0xFF) << 16)
                | ((long) (entropy[8] & 0xFF) << 8) | (entropy[9] & 0xFFL);

        // 单调 UUIDv7（fullaudit-20261006 D-FA-095）：同毫秒内 rand_a 递增替代随机，
        // 消除同毫秒双写时 ORDER BY id 叙事序/分页序随机翻转。rand_a 12 位够 4096 id/ms。
        long state = MONOTONIC_STATE.get();
        long prevMs = state >>> 20;
        long prevCounter = state & 0xFFFFF;
        long counter;
        if (createdAtMillis == prevMs) {
            counter = prevCounter + 1;
            if (counter > 0x0FFF) {
                // 同毫秒超 4096 个 id：极罕见，跳毫秒保持单调
                createdAtMillis++;
                counter = 0;
            }
        } else {
            counter = 0;
        }
        MONOTONIC_STATE.set((createdAtMillis << 20) | counter);
        long randA = counter & 0x0FFF;

        long msb = ((createdAtMillis & 0x0000_FFFF_FFFF_FFFFL) << 16) | 0x7000L | randA;
        long lsb = VARIANT_BITS | randB;
        return new PublicId(new UUID(msb, lsb));
    }

    public static PublicId parse(String text) {
        if (text == null || !isValid(text)) {
            throw new IllegalArgumentException("非法 PublicId: " + text);
        }
        return new PublicId(UUID.fromString(text));
    }

    public static boolean isValid(String text) {
        if (text == null || text.length() != 36) {
            return false;
        }
        try {
            UUID uuid = UUID.fromString(text);
            return uuid.version() == VERSION
                    && (uuid.getLeastSignificantBits() & VARIANT_MASK) == VARIANT_BITS;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /** 由数据库/外部系统已存在的 UUID 构造；非 v7 时拒绝，避免历史自增 ID 泄漏。 */
    public static PublicId of(UUID uuid) {
        return new PublicId(uuid);
    }

    public long createdAtMillis() {
        return uuid.getMostSignificantBits() >>> 16;
    }

    public String value() {
        return uuid.toString();
    }

    /** 创建时间优先，其次随机位；与 MySQL {@code ORDER BY id} 语义一致。 */
    public static int compare(PublicId left, PublicId right) {
        return Long.compareUnsigned(left.uuid.getMostSignificantBits(), right.uuid.getMostSignificantBits()) != 0
                ? Long.compareUnsigned(left.uuid.getMostSignificantBits(), right.uuid.getMostSignificantBits())
                : Long.compareUnsigned(left.uuid.getLeastSignificantBits(), right.uuid.getLeastSignificantBits());
    }

    @Override
    public String toString() {
        return uuid.toString();
    }
}
