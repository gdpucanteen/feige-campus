package com.feige.v2.infrastructure.db.platform;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 平台端口（event/media/moderation/search 半区）jOOQ 适配器共用的行值转换。
 *
 * <p>与 {@code db.identity.IdentityValues} 同一个存在理由：八个适配器各写一份
 * {@code utc()}/{@code bytes()} 迟早语义漂移（某处忘了 UTC、某处把 NULL 变成全零 UUID）。
 * 关键行为是把"库里的 NULL 撑不起端口契约的非空不变量"转成带 {@link ErrorCode} 的稳定错误，
 * 而不是让 {@link NullPointerException} 冒到 500 里。
 */
final class PlatformValues {

    private PlatformValues() {
    }

    /** {@code Instant} → UTC {@code DATETIME(6)}：库内所有时间列都是 UTC，禁止依赖会话时区。 */
    // 截到微秒：DATETIME(6) 存不下更多位数，而 MySQL 是四舍五入不是丢弃，
    // 不截就会出现"写入响应一个时间戳、回读另一个"，被客户端当成并发冲突。
    static LocalDateTime utc(Instant instant) {
        return instant == null ? null
                : LocalDateTime.ofInstant(instant.truncatedTo(java.time.temporal.ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    static byte[] bytes(PublicId id) {
        return id == null ? null : UuidBytes.toBytes(id.uuid());
    }

    static PublicId id(byte[] raw) {
        return raw == null ? null : PublicId.of(UuidBytes.fromBytes(raw));
    }

    /**
     * 字符串主键 ↔ BINARY(16)：{@code payment_callback_inbox} 的行 id 与 {@code replay_of}/
     * {@code payment_order_id}、{@code durable_job} 的行 id 在领域里都是字符串。
     * 能按 UUID 解析的原样落字节；其它形态（测试/渠道透传 id）确定性降级为
     * {@code nameUUIDFromBytes}，同一字符串永远落同一行，按 id 回查才找得回来。
     */
    static byte[] idBytes(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return UuidBytes.toBytes(UUID.fromString(text));
        } catch (IllegalArgumentException ex) {
            return UuidBytes.toBytes(UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)));
        }
    }

    static String idText(byte[] raw) {
        return raw == null ? null : UuidBytes.toString(raw);
    }

    /** 读取契约必需的列：NULL 时必须给出可定位的错误，而不是让 NPE 冒成 500。 */
    static <T> T requireColumn(T value, String column, String aggregate, Object aggregateId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of(aggregate + ' ' + aggregateId + " 的 " + column
                    + " 列为 NULL，无法满足端口契约的非空不变量");
        }
        return value;
    }

    static Instant requireInstant(LocalDateTime value, String column, String aggregate, Object aggregateId) {
        return requireColumn(value, column, aggregate, aggregateId).toInstant(ZoneOffset.UTC);
    }

    /** CAS 的版本连续性检查：{@code next} 的版本必须正好是 {@code expectedVersion + 1}。 */
    static void requireNextVersion(long actual, long expectedNext, String aggregate, Object aggregateId) {
        if (actual != expectedNext) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(aggregate + ' ' + aggregateId + " 乐观锁版本不连续：期望 "
                    + expectedNext + "，实际 " + actual);
        }
    }

    /** 超长摘要/原因文本截断而不是抛错：审计性字段的长度问题不该让业务写入整体失败。 */
    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * limit+1 探测式翻页：调用方取 {@code limit + 1} 条，多出来的那条只用来判定 {@code hasMore}。
     * 游标是本页最后一行的对外标识，排序已在库里完成，这里不再重排。
     */
    static <T> CursorPage<T> pageOf(List<T> fetched, int limit, java.util.function.Function<T, String> cursorOf) {
        boolean hasMore = fetched.size() > limit;
        List<T> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
        String cursor = hasMore ? cursorOf.apply(items.get(items.size() - 1)) : null;
        return new CursorPage<>(items, cursor, hasMore);
    }

    /** 唯一键冲突判定与明细提取统一走 {@link com.feige.v2.infrastructure.db.DuplicateKeys}（显式 1062）。 */
    static boolean isDuplicateKey(Throwable failure) {
        return com.feige.v2.infrastructure.db.DuplicateKeys.isDuplicateKey(failure);
    }

    static String duplicateKeyDetail(Throwable failure) {
        return com.feige.v2.infrastructure.db.DuplicateKeys.detail(failure);
    }

    /** 唯一键冲突的分类只认数据库点名的裸键名（不许用被截断的文案猜），见 {@code DuplicateKeys#conflictsOn}。 */
    static boolean conflictsOn(Throwable failure, String indexName) {
        return com.feige.v2.infrastructure.db.DuplicateKeys.conflictsOn(failure, indexName);
    }

    /** 给人看的"撞了哪把键"：优先数据库点名的表限定键名，点不到才退回被截断的文案。 */
    static String conflictKey(Throwable failure) {
        return com.feige.v2.infrastructure.db.DuplicateKeys.conflictKey(failure);
    }

    /** LIKE 关键词转义：用户输入里的 {@code % _ \\} 必须按字面匹配，不能变成通配符注入。 */
    static String likeContains(String keyword) {
        String escaped = keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
