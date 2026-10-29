package com.feige.v2.commerce.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Objects;

import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;

/**
 * 幂等命令的请求指纹：把"同一个幂等键重放时应当完全相同"的业务字段规范化后取 SHA-256。
 *
 * <p>只由调用方显式传入业务字段（金额、地址、条目、媒体集合等），不传 {@code traceId}/
 * 服务端时间等易变值；这样同一次请求的弱网重试指纹相同，而"同键换请求体"能被识别为
 * {@code IDEMPOTENT_KEY_REUSED}(409)，不会把第二次请求静默当成首次重放。
 *
 * <p>规范化带长度前缀，避免 {@code ["ab","c"]} 与 {@code ["a","bc"]} 这类拼接歧义。
 */
final class RequestFingerprint {

    private RequestFingerprint() {
    }

    static String of(Object... parts) {
        StringBuilder canonical = new StringBuilder();
        for (Object part : parts) {
            append(canonical, part);
        }
        return sha256Hex(canonical.toString());
    }

    /**
     * 重放路径的请求体一致性检查：历史行指纹为 NULL（迁移前的数据）时不做比较，
     * 只对已写入指纹的行强制"同键同体"。
     */
    static void requireSame(IdempotentCommandRepository.Claim claim, String expected) {
        Objects.requireNonNull(claim, "claim");
        String stored = claim.requestFingerprint();
        if (stored != null && !stored.equals(expected)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同请求体复用: " + claim.scopedKey());
        }
    }

    private static void append(StringBuilder out, Object value) {
        if (value == null) {
            out.append("N;");
            return;
        }
        if (value instanceof PublicId id) {
            out.append("I:").append(id.value()).append(';');
            return;
        }
        if (value instanceof Money money) {
            out.append("M:").append(money.minor()).append(':').append(money.currency()).append(';');
            return;
        }
        if (value instanceof Enum<?> enumValue) {
            out.append("E:").append(enumValue.name()).append(';');
            return;
        }
        if (value instanceof Collection<?> collection) {
            out.append("L:").append(collection.size()).append('[');
            for (Object element : collection) {
                append(out, element);
            }
            out.append("];");
            return;
        }
        if (value instanceof Object[] array) {
            out.append("A:").append(array.length).append('[');
            for (Object element : array) {
                append(out, element);
            }
            out.append("];");
            return;
        }
        String text = String.valueOf(value);
        out.append("S:").append(text.length()).append(':').append(text).append(';');
    }

    private static String sha256Hex(String canonical) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }
}
