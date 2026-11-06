package com.feige.v2.infrastructure.db.commerce;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * commerce 仓储共用的行值转换。与 {@code db.identity.IdentityValues} 同一套规则、各自包内一份：
 * 库里的 NULL 撑不起聚合非空不变量时必须给出带 {@link ErrorCode} 的可定位错误，
 * 而不是让 {@link NullPointerException} 冒进 500。
 */
final class CommerceValues {

    private CommerceValues() {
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

    /** 读取聚合必需的列：历史行为 NULL 时必须给出可定位的错误。 */
    static <T> T requireColumn(T value, String column, String aggregate, Object aggregateId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of(aggregate + ' ' + aggregateId + " 的 " + column
                    + " 列为 NULL，无法满足聚合非空不变量（需要数据修复或补列回填）");
        }
        return value;
    }

    /** {@code Instant} 列的非空读取。 */
    static Instant requireInstant(LocalDateTime value, String column, String aggregate, Object aggregateId) {
        return requireColumn(value, column, aggregate, aggregateId).toInstant(ZoneOffset.UTC);
    }

    /** 定长列写入前的宽度校验：订单号这类承载检索语义的值截断即失去唯一性，必须直接拒绝。 */
    static String requireWidth(String value, int max, String column, String aggregate) {
        if (value == null) {
            return null;
        }
        if (value.length() > max) {
            throw ErrorCode.VALIDATION_FAILED.of(aggregate + " 的 " + column + " 超过列宽 " + max
                    + "（实际 " + value.length() + "）：该列承载比较语义，不得截断");
        }
        return value;
    }

    /** 超长原因/凭证文本截断而不是抛错：审计性字段的长度问题不该让业务写入整体失败。 */
    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * 定长 CSV 列的写侧（商品图片 ID、骑手服务区域）。
     *
     * <p>空集合写成 NULL 而不是空串：空串在 {@link #splitCsv} 里也是空集合，但 NULL 才能让
     * "这一列从未设置"与"设置成了零项"在数据上可区分，也才让 {@code IS NULL} 谓词有意义。
     * 元素本身不得含逗号——那一约束在领域记录的构造期把守，不在这里静默转义。
     */
    static String writeCsv(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return String.join(",", values);
    }

    /** 定长 CSV 列的读侧：NULL 与空串都读成空集合，元素两侧的空白被剥掉。 */
    static List<String> splitCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> values = new java.util.ArrayList<>();
        for (String token : raw.split(",")) {
            String trimmed = token.strip();
            if (!trimmed.isEmpty()) {
                values.add(trimmed);
            }
        }
        return List.copyOf(values);
    }

    /** 新增只允许 version 1：拿一个改过状态的聚合去 insert 会造出没有历史的"已有版本"记录。 */
    static void requireFreshVersion(long version, String aggregate, Object aggregateId) {
        if (version != 1L) {
            throw new IllegalStateException("新增 " + aggregate + ' ' + aggregateId + " 的 version 必须为 1，实际 "
                    + version);
        }
    }

    /** CAS 版本连续性：写入侧的 version 必须正好是 expectedVersion + 1。 */
    static void requireNextVersion(long actual, long expectedNext, String aggregate, Object aggregateId) {
        if (actual != expectedNext) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(aggregate + ' ' + aggregateId + " 乐观锁版本不连续：期望 "
                    + expectedNext + "，实际 " + actual);
        }
    }

    /**
     * limit+1 探测式翻页：游标是本页最后一条的聚合 ID（UUIDv7 字符串），与 {@code ORDER BY id} 同源；
     * 排序在库里完成，这里只负责截断与判定 hasMore。
     */
    static <T> CursorPage<T> pageOf(List<T> fetched, int limit, java.util.function.Function<T, String> cursorOf) {
        boolean hasMore = fetched.size() > limit;
        List<T> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
        String cursor = hasMore ? cursorOf.apply(items.get(items.size() - 1)) : null;
        return new CursorPage<>(items, cursor, hasMore);
    }

    /** 唯一键冲突判定与明细提取的唯一实现点在 {@code db.DuplicateKeys}，这里只是包内别名。 */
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
}
