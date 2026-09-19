package com.feige.v2.infrastructure.db.identity;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 身份仓储共用的行值转换：只在 {@code db.identity} 包内可见，避免七个适配器各写一份
 * {@code utc()}/{@code bytes()} 而出现语义漂移（例如某处忘了 UTC、某处把 NULL 变成全零 UUID）。
 *
 * <p>刻意不放进 {@link UuidBytes}：那个类服务于所有上下文且不做错误码转换，而这里的关键行为是
 * "库里的 NULL 撑不起聚合的非空不变量" 必须转成带 {@link ErrorCode} 的稳定错误，
 * 而不是让 {@link NullPointerException} 冒到 500 里。
 */
final class IdentityValues {

    private IdentityValues() {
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

    /** 读取聚合必需的列：V9 新增列都是 NULLable，历史行为 NULL 时必须给出可定位的错误。 */
    static <T> T requireColumn(T value, String column, String aggregate, Object aggregateId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of(aggregate + ' ' + aggregateId + " 的 " + column
                    + " 列为 NULL，无法满足聚合非空不变量（V9 补列没有回填，需要 V10 或数据修复）");
        }
        return value;
    }

    /** {@code Instant} 列的非空读取。 */
    static Instant requireInstant(LocalDateTime value, String column, String aggregate, Object aggregateId) {
        return requireColumn(value, column, aggregate, aggregateId).toInstant(ZoneOffset.UTC);
    }

    /**
     * 定长列写入前的宽度校验：哈希/摘要/索引这类"截断即失去安全语义"的值必须直接拒绝。
     *
     * <p>与之相对，原因文本这类展示性字段走 {@link #truncate}。
     */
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

    static byte[] requireWidth(byte[] value, int max, String column, String aggregate) {
        if (value == null) {
            return null;
        }
        if (value.length > max) {
            throw ErrorCode.VALIDATION_FAILED.of(aggregate + " 的 " + column + " 密文超过列宽 " + max
                    + "（实际 " + value.length + " 字节）");
        }
        return value;
    }

    /** 超长原因文本截断而不是抛错：审计性字段的长度问题不该让业务写入整体失败。 */
    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * CAS 的版本连续性检查：{@code next.version()} 必须正好是 {@code expectedVersion + 1}。
     *
     * <p>库里写入的是 {@code expectedVersion + 1}（不是 {@code next.version()}），所以这里不校验就会
     * 返回一个"版本与行不一致"的对象，调用方下一轮 CAS 必然带着错误的期望版本。
     */
    static void requireNextVersion(long actual, long expectedNext, String aggregate, Object aggregateId) {
        if (actual != expectedNext) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(aggregate + ' ' + aggregateId + " 乐观锁版本不连续：期望 "
                    + expectedNext + "，实际 " + actual);
        }
    }

    /** 新增只允许 version 1：拿一个改过状态的聚合去 insert 会造出一条没有历史的"已有版本"记录。 */
    static void requireFreshVersion(long version, String aggregate, Object aggregateId) {
        if (version != 1L) {
            throw new IllegalStateException("新增 " + aggregate + ' ' + aggregateId + " 的 version 必须为 1，实际 "
                    + version);
        }
    }

    /**
     * limit+1 探测式翻页：调用方取 {@code limit + 1} 条，多出来的那条只用来判定 {@code hasMore}。
     *
     * <p>游标是本页最后一条的对外标识（UUIDv7 字符串），与 {@code ORDER BY id} 的排序键同源；
     * 排序已经在库里完成，这里不再重排。
     */
    static <T> CursorPage<T> pageOf(List<T> fetched, int limit, java.util.function.Function<T, String> cursorOf) {
        boolean hasMore = fetched.size() > limit;
        List<T> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
        String cursor = hasMore ? cursorOf.apply(items.get(items.size() - 1)) : null;
        return new CursorPage<>(items, cursor, hasMore);
    }

    /**
     * 唯一键冲突判定与明细提取的包内别名。判定本身是跨上下文的同一件事，
     * 因此实现只有一份，放在 {@link com.feige.v2.infrastructure.db.DuplicateKeys}——
     * Outbox、MFA 票据、幂等日志走的是同一套语义，各写一份迟早漂移。
     */
    static boolean isDuplicateKey(Throwable failure) {
        return com.feige.v2.infrastructure.db.DuplicateKeys.isDuplicateKey(failure);
    }

    static String duplicateKeyDetail(Throwable failure) {
        return com.feige.v2.infrastructure.db.DuplicateKeys.detail(failure);
    }
}
