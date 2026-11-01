package com.feige.v2.infrastructure.db.social;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;

import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 社交仓储共用的行值转换，与 {@code db.identity} 的 {@code IdentityValues} 同一套规则。
 *
 * <p>刻意按包复制而不是提升为公共类：identity 侧的助手是包私有（改动它要动别人负责的文件），
 * 且"库里的 NULL 撑不起聚合的非空不变量必须转成稳定错误"这条规则，复制十行好过跨包耦合。
 * 与 identity 侧的差异只有一处：本包多出 {@link #syntheticId(String, Instant)}——
 * {@code content_reaction}/{@code follow_fact} 两张 V1 事实表没有 id 列，
 * 聚合又要求 PublicId 标识，只能按自然键派生（见方法注释）。
 */
final class SocialValues {

    private SocialValues() {
    }

    /**
     * {@code Instant} → UTC {@code DATETIME(6)}：库内所有时间列都是 UTC，禁止依赖会话时区。
     *
     * <p>顺带截到微秒，因为 DATETIME(6) 存不下更细的位数，而 MySQL 对超出的小数位是<b>四舍五入</b>
     * 不是丢弃：写 {@code ...123456789} 进去，回读是 {@code ...123457}。于是"写响应回一个字符串、
     * GET 回读另一个字符串"，客户端拿时间戳当并发或缓存判据时，一次普通的写入就会被判成
     * "这条记录被别处改过"。在这一层截断等于承认列的精度上限，且覆盖本包所有 DATETIME(6) 写入。
     */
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

    /** 读取聚合必需的列：NULL 撑不起非空不变量时给出可定位的错误，而不是让 NPE 冒到 500。 */
    static <T> T requireColumn(T value, String column, String aggregate, Object aggregateId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of(aggregate + ' ' + aggregateId + " 的 " + column
                    + " 列为 NULL，无法满足聚合非空不变量（需要迁移或数据修复）");
        }
        return value;
    }

    static Instant requireInstant(LocalDateTime value, String column, String aggregate, Object aggregateId) {
        return requireColumn(value, column, aggregate, aggregateId).toInstant(ZoneOffset.UTC);
    }

    /** 超长展示性文本截断而不是抛错（审计/理由类字段）；比较语义的列不得走这里。 */
    static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 定长列写入前的宽度校验：承载比较语义的值截断即失去语义，必须直接拒绝。 */
    static String requireWidth(String value, int max, String column, String aggregate) {
        if (value == null) {
            return null;
        }
        if (value.length() > max) {
            throw ErrorCode.VALIDATION_FAILED.of(aggregate + " 的 " + column + " 超过列宽 " + max
                    + "（实际 " + value.length() + "）");
        }
        return value;
    }

    /** CAS 的版本连续性检查：写库前确认 next 恰好是 expected + 1，防止调用方带着错版本进入下一轮。 */
    static void requireNextVersion(long actual, long expectedNext, String aggregate, Object aggregateId) {
        if (actual != expectedNext) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of(aggregate + ' ' + aggregateId + " 乐观锁版本不连续：期望 "
                    + expectedNext + "，实际 " + actual);
        }
    }

    /** 新增只允许 version 1：拿改过状态的聚合去 insert 会造出没有历史的记录。 */
    static void requireFreshVersion(long version, String aggregate, Object aggregateId) {
        if (version != 1L) {
            throw new IllegalStateException("新增 " + aggregate + ' ' + aggregateId + " 的 version 必须为 1，实际 "
                    + version);
        }
    }

    static boolean isDuplicateKey(Throwable failure) {
        return DuplicateKeys.isDuplicateKey(failure);
    }

    static String duplicateKeyDetail(Throwable failure) {
        return DuplicateKeys.detail(failure);
    }

    /**
     * limit+1 探测式翻页：多取的那条只用于判定 hasMore，游标是本页最后一条的对外标识。
     * 排序已在库里完成，这里不再重排。
     */
    static <T> CursorPage<T> pageOf(List<T> fetched, int limit, Function<T, String> cursorOf) {
        boolean hasMore = fetched.size() > limit;
        List<T> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
        String cursor = hasMore ? cursorOf.apply(items.get(items.size() - 1)) : null;
        return new CursorPage<>(items, cursor, hasMore);
    }

    /**
     * 无 id 列的事实表（content_reaction / follow_fact）的确定性聚合标识。
     *
     * <p>UUIDv7：48 位时间戳取事实的 {@code created_at}（与"按 id 排序即时间序"的库约定一致），
     * 其余位取 SHA-256(自然键) 的前 10 字节。确定性 ⇒ 同一行永远映射同一个 PublicId，
     * 测试与读路径可复现；不落库、不可反查（单向散列）。自然键必须包含全部唯一键列，
     * 否则两条事实会得到同一个合成 ID。
     */
    static PublicId syntheticId(String naturalKey, Instant createdAt) {
        byte[] hash = sha256(naturalKey);
        long randA = ((hash[0] & 0x0FL) << 8) | (hash[1] & 0xFFL);
        long randB = 0;
        for (int index = 2; index < 10; index++) {
            randB = (randB << 8) | (hash[index] & 0xFFL);
        }
        long msb = ((createdAt.toEpochMilli() & 0x0000_FFFF_FFFF_FFFFL) << 16) | 0x7000L | randA;
        long lsb = (randB & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
        return PublicId.of(new java.util.UUID(msb, lsb));
    }

    /** 匿名稳定别名：按 (用户, 学校) 确定性派生，重启与换实例结果一致。 */
    static PublicId pseudonymOf(PublicId actorId, long schoolId) {
        return syntheticId("social-pseudonym:" + actorId.value() + ":" + schoolId,
                Instant.ofEpochMilli(actorId.createdAtMillis()));
    }

    /**
     * 帖内作用域别名（G6 防跨帖关联，V138）：掺入作用域（contentId），同一用户跨帖得到
     * 不同别名，接口层比对 authorId 无法跨帖锁定同一匿名者。与 2 参口径同族同形状，
     * 存量 2 参调用（交易域）不受影响。
     */
    static PublicId pseudonymOf(PublicId actorId, long schoolId, PublicId scopeId) {
        return syntheticId("social-pseudonym:" + actorId.value() + ":" + schoolId + ":" + scopeId.value(),
                Instant.ofEpochMilli(actorId.createdAtMillis()));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
