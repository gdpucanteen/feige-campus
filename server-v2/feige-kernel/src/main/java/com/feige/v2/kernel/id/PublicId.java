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
        long randA = ((long) (entropy[0] & 0x0F) << 8) | (entropy[1] & 0xFFL);
        long randB = ((long) (entropy[2] & 0x3F) << 56) | ((long) (entropy[3] & 0xFF) << 48)
                | ((long) (entropy[4] & 0xFF) << 40) | ((long) (entropy[5] & 0xFF) << 32)
                | ((long) (entropy[6] & 0xFF) << 24) | ((long) (entropy[7] & 0xFF) << 16)
                | ((long) (entropy[8] & 0xFF) << 8) | (entropy[9] & 0xFFL);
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
