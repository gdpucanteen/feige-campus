package com.feige.v2.kernel.id;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * 学校级校区标识：由租户 ID 确定性派生，全端一致、可跨进程重建。
 *
 * <p>背景（M2-2）：跑腿订单的 {@code campusId} 是领域必填的 UUIDv7，而系统当前没有独立校区实体，
 * 小程序曾硬编码一个常量 UUID——后台配置的区域永远匹配不上，等于"填了不生效"。
 * 这里把"一校一校区"的事实编码成稳定标识：UUIDv7 的时间位放租户 ID 低 48 位，
 * 随机位放 {@code SHA-256("feige-campus:campus:<tenantId>")} 的前 62 位。
 * 因此：
 * <ul>
 *   <li>同一租户在任何进程/任何时刻得到同一个 ID，后台区域、订单、客户端无需各自抄一份常量；</li>
 *   <li>不同租户因时间位不同必然不同，不会出现两校共享一个区域配置；</li>
 *   <li>仍是合法 UUIDv7，能通过 {@link PublicId} 与数据库 BINARY(16) 的既有约束。</li>
 * </ul>
 *
 * <p>将来引入多校区实体时，本方法保留为"学校级默认校区"，真实校区 ID 由校区表下发。
 */
public final class SchoolCampusId {

    private static final long TENANT_BITS_MASK = 0x0000_FFFF_FFFF_FFFFL;
    private static final long VERSION_7 = 0x7000L;
    private static final long VARIANT_BITS = 0x8000_0000_0000_0000L;
    private static final long HASH_MASK = 0x3FFF_FFFF_FFFF_FFFFL;

    private SchoolCampusId() {
    }

    public static PublicId of(long tenantId) {
        if (tenantId <= 0 || tenantId > TENANT_BITS_MASK) {
            throw new IllegalArgumentException("租户 ID 必须落在 1..2^48-1 才能派生校区标识: " + tenantId);
        }
        long msb = ((tenantId & TENANT_BITS_MASK) << 16) | VERSION_7;
        long lsb = VARIANT_BITS | (hash(tenantId) & HASH_MASK);
        return PublicId.of(new UUID(msb, lsb));
    }

    private static long hash(long tenantId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(("feige-campus:campus:" + tenantId).getBytes(StandardCharsets.UTF_8));
            long value = 0L;
            for (int i = 0; i < Long.BYTES; i++) {
                value = (value << 8) | (digest[i] & 0xFFL);
            }
            return value;
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("JVM 缺少 SHA-256", impossible);
        }
    }
}
