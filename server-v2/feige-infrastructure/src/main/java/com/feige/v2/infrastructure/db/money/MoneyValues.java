package com.feige.v2.infrastructure.db.money;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 资金仓储共用的行值转换（与 {@code db.identity.IdentityValues} 同一手法，包内各自维护：
 * 关键行为是"库里的 NULL 撑不起聚合的非空不变量"必须转成带 {@link ErrorCode} 的稳定错误，
 * 以及游标签发/解码只有一处实现——资金侧任何一处自己拼 cursor 字符串都是绕过签名防线）。
 */
final class MoneyValues {

    private MoneyValues() {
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

    /** 读取聚合必需的列：历史行为 NULL 时必须给出可定位的错误，而不是 NPE 冒进 500。 */
    static <T> T requireColumn(T value, String column, String aggregate, Object aggregateId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of(aggregate + ' ' + aggregateId + " 的 " + column
                    + " 列为 NULL，无法满足聚合非空不变量（V15 补列没有回填，需要数据修复）");
        }
        return value;
    }

    static Instant requireInstant(LocalDateTime value, String column, String aggregate, Object aggregateId) {
        return requireColumn(value, column, aggregate, aggregateId).toInstant(ZoneOffset.UTC);
    }

    /** 超长文本截断而不是抛错：仅用于 last_error / note 这类展示性字段。 */
    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 唯一键冲突判定（1062 / Duplicate entry / Spring 包装），全模块只有这一个判定点。 */
    static boolean isDuplicateKey(Throwable failure) {
        return DuplicateKeys.isDuplicateKey(failure);
    }

    static String duplicateKeyDetail(Throwable failure) {
        return DuplicateKeys.detail(failure);
    }

    /** 唯一键冲突的分类只认数据库点名的裸键名（不许用被截断的文案猜），见 {@link DuplicateKeys#conflictsOn}。 */
    static boolean conflictsOn(Throwable failure, String indexName) {
        return DuplicateKeys.conflictsOn(failure, indexName);
    }

    /** 给人看的"撞了哪把键"：优先数据库点名的表限定键名，点不到才退回被截断的文案。 */
    static String conflictKey(Throwable failure) {
        return DuplicateKeys.conflictKey(failure);
    }

    /**
     * 游标负载编码：本页最后一条的排序键（如 {@code entryId} 或 {@code out_trade_no}）。
     * 由 {@link CursorCodec} 签名，客户端只能原样回传。
     */
    static String encodeCursor(CursorCodec codec, String payload, Instant issuedAt) {
        return codec.encode(payload, issuedAt);
    }

    /**
     * 游标解码：签名不匹配/过期一律转成稳定 400，而不是让 {@link IllegalArgumentException}
     * 以 500 的面目出现在流水查询里。
     */
    static String decodeCursor(CursorCodec codec, String cursor, Instant now) {
        try {
            return codec.decode(cursor, now);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("游标非法: " + ex.getMessage());
        } catch (IllegalStateException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("游标已过期，请从第一页重新加载");
        }
    }

    /** limit+1 探测式翻页：多出来的那条只用来判定 hasMore，游标取本页最后一条的排序键。 */
    static <T> CursorPage<T> pageOf(List<T> fetched, int limit, java.util.function.Function<T, String> cursorOf) {
        boolean hasMore = fetched.size() > limit;
        List<T> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
        String cursor = hasMore ? cursorOf.apply(items.get(items.size() - 1)) : null;
        return new CursorPage<>(items, cursor, hasMore);
    }

    /** 新增只允许域初始版本：拿一个改过状态的聚合去 insert 会造出没有历史的"已有版本"记录。 */
    static void requireFreshVersion(long version, String aggregate, Object aggregateId) {
        if (version != 0L && version != 1L) {
            throw new IllegalStateException("新增 " + aggregate + ' ' + aggregateId + " 的 version 必须为域初始值 0/1，实际 "
                    + version);
        }
    }

    /**
     * CAS 后的版本连续性检查：库里写入的是 {@code expectedVersion + 1}，
     * 返回与行不一致的聚合会让调用方下一轮 CAS 带着错误期望版本。
     */
    static void requireNextVersion(long actual, long expectedNext, String aggregate, Object aggregateId) {
        if (actual != expectedNext) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(aggregate + ' ' + aggregateId + " 乐观锁版本不连续：期望 "
                    + expectedNext + "，实际 " + actual);
        }
    }
}
