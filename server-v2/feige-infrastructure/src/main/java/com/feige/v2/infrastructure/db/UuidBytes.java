package com.feige.v2.infrastructure.db;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.UUID;

import com.feige.v2.kernel.id.PublicId;

/**
 * UUID ↔ BINARY(16) 大端转换：库里的字节序与 {@code UUID.getMostSignificantBits()} 一致，
 * 因此 {@code ORDER BY id} 天然等于按 UUIDv7 的创建时间排序，可直接做游标分页的排序键。
 *
 * <p>不要用 {@code UUID.randomUUID()} 之外的字符串化存储（CHAR(36) 会放大索引 2.25 倍，
 * 并且 MySQL 的字符串排序受 collation 影响，时间序可能被打乱）。
 */
public final class UuidBytes {

    private UuidBytes() {
    }

    public static byte[] toBytes(String uuid) {
        return toBytes(UUID.fromString(Objects.requireNonNull(uuid, "uuid")));
    }

    public static byte[] toBytes(UUID uuid) {
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(uuid.getMostSignificantBits());
        buffer.putLong(uuid.getLeastSignificantBits());
        return buffer.array();
    }

    public static String toString(byte[] bytes) {
        return fromBytes(bytes).toString();
    }

    public static UUID fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length != 16) {
            throw new IllegalArgumentException("BINARY(16) 主键长度必须是 16 字节");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    /** 可空列的转换：数据库 NULL 必须映射成 Java null，而不是全零 UUID。 */
    public static String toNullableString(byte[] bytes) {
        return bytes == null ? null : toString(bytes);
    }

    public static byte[] toNullableBytes(String uuid) {
        return uuid == null || uuid.isBlank() ? null : toBytes(uuid);
    }
}
