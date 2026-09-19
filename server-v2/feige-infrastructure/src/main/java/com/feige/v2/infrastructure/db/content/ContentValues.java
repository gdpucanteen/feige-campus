package com.feige.v2.infrastructure.db.content;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;

import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 内容仓储共用的行值转换。与 {@code db.identity} 的 {@code IdentityValues} 同一套规则——
 * 那个类刻意包私有（防止七个身份适配器各写一份出现语义漂移），本包同理另立一份，
 * 而不是把别人包里的类改成公共 API：跨包复用十行转换，好过为它改动别人负责的边界。
 *
 * <p>关键行为与身份侧逐条一致：时间列一律显式 UTC（库内 DATETIME(6) 全 UTC）；
 * BINARY(16) ↔ PublicId；NULL 撑不起聚合非空不变量时抛带 {@link ErrorCode} 的稳定错误
 * 而不是让 NPE 冒成 500；游标由仓储自签自验（应用层把它当不透明字符串原样回传）。
 */
final class ContentValues {

    private ContentValues() {
    }

    /** {@code Instant} → UTC {@code DATETIME(6)}：禁止依赖会话时区。 */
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

    /** 读取聚合必需的列：补列历史行为 NULL 时必须给出可定位的错误。 */
    static <T> T requireColumn(T value, String column, String aggregate, Object aggregateId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of(aggregate + ' ' + aggregateId + " 的 " + column
                    + " 列为 NULL，无法满足聚合非空不变量（V12 补列没有回填，需要数据修复）");
        }
        return value;
    }

    /** {@code Instant} 列的非空读取。 */
    static Instant requireInstant(LocalDateTime value, String column, String aggregate, Object aggregateId) {
        return requireColumn(value, column, aggregate, aggregateId).toInstant(ZoneOffset.UTC);
    }

    /** 定长/语义列写入前宽度校验：截断即失去语义的值直接拒绝。 */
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

    /** 预览文本这类展示性字段超长时截断而不是抛错：镜像预览本就允许只保留前缀。 */
    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 枚举列的容错读取：库里的脏值必须给出可定位错误，而不是让 valueOf 的 IAE 冒成 500。 */
    static <E extends Enum<E>> E enumOf(Class<E> type, String raw, String column, Object aggregateId) {
        if (raw == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("聚合 " + aggregateId + " 的 " + column
                    + " 列含未知枚举值: " + raw);
        }
    }

    /**
     * limit+1 探测式翻页：多出来的那条只用来判定 {@code hasMore}，
     * 游标是本页最后一条的对外标识，排序已在库里完成，这里不再重排。
     */
    static <T> CursorPage<T> pageOf(List<T> fetched, int limit, Function<T, String> cursorOf) {
        boolean hasMore = fetched.size() > limit;
        List<T> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
        String cursor = hasMore ? cursorOf.apply(items.get(items.size() - 1)) : null;
        return new CursorPage<>(items, cursor, hasMore);
    }

    /**
     * 游标 = 最后一条的 PublicId（UUIDv7 字符串）再 Base64 化：应用层把它当不透明字符串
     * 原样回传（{@code ContentCacheKeyFactory} 只拿它算 hash），仓储自签自验——
     * 伪造或越界游标在解码处直接 {@code VALIDATION_FAILED}，进不了 SQL。
     */
    static String encodeCursor(PublicId id) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(id.value().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    static PublicId decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("游标不得为空");
        }
        String uuid;
        try {
            uuid = new String(Base64.getUrlDecoder().decode(cursor),
                    java.nio.charset.StandardCharsets.US_ASCII);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("游标编码非法");
        }
        if (!PublicId.isValid(uuid)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        return PublicId.parse(uuid);
    }

    /**
     * 唯一键冲突判定与明细提取：实现只有一份，在 {@link DuplicateKeys}——
     * 只认数据库明确判定的 1062/Duplicate entry，绝不用"0 行受影响"猜冲突。
     */
    static boolean isDuplicateKey(Throwable failure) {
        return DuplicateKeys.isDuplicateKey(failure);
    }

    static String duplicateKeyDetail(Throwable failure) {
        return DuplicateKeys.detail(failure);
    }
}
