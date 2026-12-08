package com.feige.v2.infrastructure.db.content;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import com.feige.v2.content.domain.ContentListQuery;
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

    /** 游标排序语义代次：排序规则/游标形状变更时升版，旧游标全部自然失效（见 {@link #encodeCursor}）。
     *  v4：公共列表引入折叠沉底（collapsed 参与排序），(pinned,id) 二键游标升级为
     *  (pinned, collapsed, id) 三键；热榜同步加折叠沉底，(score,id) 升级为 (score, collapsed, id)。
     *  v3 及更早的游标在解码处即拒（游标是会话内短生命周期，按设计不需兼容分支）。 */
    private static final String CURSOR_VERSION = "v4";
    private static final String CURSOR_FIELD_SEPARATOR = ":";

    /**
     * 陈旧策略版本巡检（内部维护流）的流键：不是客户端可见的列表，没有对应作用域，
     * 但仍绑租户——巡检游标只在本租户的巡检循环里自产自消。
     */
    static String stalePolicyStreamKey(long tenantId) {
        return tenantId + CURSOR_FIELD_SEPARATOR + "STALE_POLICY_SWEEP";
    }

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
     * 内容列表游标：绑定租户、作用域与排序版本（论坛 F1 §3.2「拒绝跨流复用」）。
     *
     * <p>格式 {@code v1:{tenantId}:{scope}:{base64url(uuid)}}。维度不符（拿关注流的游标翻推荐流、
     * 拿 A 租户的游标翻 B 租户）在解码处直接 {@code VALIDATION_FAILED}，进不了 SQL——不构成越权
     * （每页仍重过访问策略），但跨流窗口是"语法合法、语义任意"的错数据，比报错更难排查。
     *
     * <p>版本号是排序语义的代次：当前全部作用域统一 UUIDv7 时间序（THREAD 为 created_at 升序 +
     * id 决胜，游标只携带 id 决胜键——created_at 由库内行决定，客户端不可构造）；排序规则变更时
     * 升 {@link #CURSOR_VERSION} 即让旧游标全部自然失效，不需要兼容分支（游标是会话内短生命周期，
     * 不存在跨版本长存游标）。
     *
     * <p>注意此处是<b>自校验</b>而非加密签名：防的是客户端错配与竞态串流，不是防伪造——
     * 伪造一枚"维度全对"的游标只会翻到该流里更早/更晚的真实行，访问策略在应用层逐条重判。
     */
    static String encodeCursor(long tenantId, ContentListQuery.Scope scope, PublicId lastId) {
        return encodeStreamed(streamKeyOf(tenantId, scope), lastId);
    }

    /**
     * @param expectedScope 当前查询的作用域；游标作用域与之不符即拒（跨流复用）
     * @param expectedTenantId 当前查询的租户；游标租户与之不符即拒（跨租户复用）
     */
    static PublicId decodeCursor(String cursor, long expectedTenantId, ContentListQuery.Scope expectedScope) {
        return decodeStreamed(cursor, streamKeyOf(expectedTenantId, expectedScope));
    }

    /** 内容列表的流键：租户 + 作用域（推荐流/关注流/作者页/板块/话题/串文/审核队列互不通用）。 */
    private static String streamKeyOf(long tenantId, ContentListQuery.Scope scope) {
        return tenantId + CURSOR_FIELD_SEPARATOR + scope.name();
    }

    /**
     * 带流键的游标编码：流键由调用方给定（内容列表=租户+作用域；内部巡检={@link #STALE_POLICY_LABEL}，
     * 它不是客户端可见的列表故无对应作用域；评论楼中楼见 {@code JooqCommentThreadQueryAdapter}）。
     */
    static String encodeStreamed(String streamKey, PublicId lastId) {
        Objects.requireNonNull(streamKey, "streamKey");
        Objects.requireNonNull(lastId, "lastId");
        String encodedId = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(lastId.value().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return CURSOR_VERSION + CURSOR_FIELD_SEPARATOR + streamKey + CURSOR_FIELD_SEPARATOR + encodedId;
    }

    static PublicId decodeStreamed(String cursor, String expectedStreamKey) {
        Objects.requireNonNull(expectedStreamKey, "expectedStreamKey");
        if (cursor == null || cursor.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("游标不得为空");
        }
        // 流键自身可含分隔符（租户:作用域 / COMMENT_TOP:<uuid>），故只按前两段与最后一段切分
        int first = cursor.indexOf(CURSOR_FIELD_SEPARATOR);
        int last = cursor.lastIndexOf(CURSOR_FIELD_SEPARATOR);
        boolean wellFormed = first > 0 && last > first + 1
                && cursor.substring(0, first).equals(CURSOR_VERSION)
                && cursor.substring(first + 1, last).equals(expectedStreamKey)
                && last < cursor.length() - 1;
        if (!wellFormed) {
            // 不区分"格式错"与"维度不符"：两者对客户端是同一动作——从第一页重新加载
            throw ErrorCode.VALIDATION_FAILED.of("游标与当前查询不匹配，请从第一页重新加载");
        }
        String encodedId = cursor.substring(last + 1);
        String uuid;
        try {
            uuid = new String(Base64.getUrlDecoder().decode(encodedId),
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
     * 公共列表的复合 keyset 游标负载：{@code (pinned, collapsed, id)}。
     *
     * <p>公共信息流按 {@code pinned DESC, collapsed ASC, id DESC} 排序（折叠沉底，A7a），
     * keyset 必须同时携带本页末行的两个布尔值——只带 (pinned, id) 会在折叠边界处重复或漏读。
     * payload = {@code base64url("{0|1}{0|1}:{uuid}")}（首位 pinned、次位 collapsed），
     * 与单键游标同一套版本/流键自签自验。
     */
    record PinnedCursor(boolean pinned, boolean collapsed, PublicId id) {
    }

    /**
     * 串文复合 keyset 游标负载：{@code (createdAt 微秒, id)}。
     *
     * <p>串文按 {@code created_at ASC, id ASC} 排序，而 UUIDv7 的时间戳只有毫秒精度、
     * 同毫秒内低位随机——只带 id 的游标会在同毫秒跨页时丢掉"createdAt 更晚但 id 更小"的续帖。
     */
    record ThreadCursor(Instant createdAt, PublicId id) {
    }

    /** 编码复合游标（createdAt 微秒 + 行 id），格式与单键游标同构。 */
    static String encodeThreadCursor(long tenantId, ContentListQuery.Scope scope, Instant createdAt,
                                     PublicId lastId) {
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(lastId, "lastId");
        long micros = Math.addExact(Math.multiplyExact(createdAt.getEpochSecond(), 1_000_000L),
                createdAt.getNano() / 1_000L);
        String payload = micros + CURSOR_FIELD_SEPARATOR + lastId.value();
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return CURSOR_VERSION + CURSOR_FIELD_SEPARATOR
                + streamKeyOf(tenantId, scope) + CURSOR_FIELD_SEPARATOR + encoded;
    }

    /** 解码串文复合游标；维度不符或负载畸形一律按"从第一页重新加载"拒绝。 */
    static ThreadCursor decodeThreadCursor(String cursor, long expectedTenantId,
                                           ContentListQuery.Scope expectedScope) {
        Objects.requireNonNull(cursor, "cursor");
        String expectedStreamKey = streamKeyOf(expectedTenantId, expectedScope);
        int first = cursor.indexOf(CURSOR_FIELD_SEPARATOR);
        int last = cursor.lastIndexOf(CURSOR_FIELD_SEPARATOR);
        boolean wellFormed = first > 0 && last > first + 1
                && cursor.substring(0, first).equals(CURSOR_VERSION)
                && cursor.substring(first + 1, last).equals(expectedStreamKey)
                && last < cursor.length() - 1;
        if (!wellFormed) {
            throw ErrorCode.VALIDATION_FAILED.of("游标与当前查询不匹配，请从第一页重新加载");
        }
        String payload;
        try {
            payload = new String(Base64.getUrlDecoder().decode(cursor.substring(last + 1)),
                    java.nio.charset.StandardCharsets.US_ASCII);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("游标编码非法");
        }
        int sep = payload.indexOf(CURSOR_FIELD_SEPARATOR);
        if (sep <= 0) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        long micros;
        try {
            micros = Long.parseLong(payload.substring(0, sep));
        } catch (NumberFormatException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        String uuid = payload.substring(sep + 1);
        if (!PublicId.isValid(uuid)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        Instant createdAt = Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L),
                Math.floorMod(micros, 1_000_000L) * 1_000L);
        return new ThreadCursor(createdAt, PublicId.parse(uuid));
    }

    /**
     * 热门流的复合 keyset 游标负载：{@code (score, id)}。
     *
     * <p>热门流按 {@code hot_score DESC, id DESC} 排序，keyset 必须同时携带本页末行的分数——
     * 只带 id 会在同分邻接页之间重复或漏读。score 是 SQL 实时计算的非负整数分，payload =
     * {@code base64url("{score}:{uuid}")}，与 pinned 游标同构。
     */
    /** 热门流的复合 keyset 游标负载：{@code (score, collapsed, id)}。折叠沉底（A7a）后
     *  排序为 {@code HOT_SCORE DESC, COLLAPSED ASC, ID DESC}，游标随行携带折叠位。 */
    record HotCursor(long score, boolean collapsed, PublicId id) {
    }

    /** 编码复合游标（pinned/collapsed 双布尔 + 行 id），格式与单键游标同构。 */
    static String encodePinnedCursor(long tenantId, ContentListQuery.Scope scope, boolean pinned,
                                     boolean collapsed, PublicId lastId) {
        Objects.requireNonNull(lastId, "lastId");
        String payload = (pinned ? "1" : "0") + (collapsed ? "1" : "0")
                + CURSOR_FIELD_SEPARATOR + lastId.value();
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return CURSOR_VERSION + CURSOR_FIELD_SEPARATOR
                + streamKeyOf(tenantId, scope) + CURSOR_FIELD_SEPARATOR + encoded;
    }

    /** 解码复合游标；维度不符或负载畸形一律按"从第一页重新加载"拒绝。 */
    static PinnedCursor decodePinnedCursor(String cursor, long expectedTenantId,
                                           ContentListQuery.Scope expectedScope) {
        Objects.requireNonNull(cursor, "cursor");
        String expectedStreamKey = streamKeyOf(expectedTenantId, expectedScope);
        int first = cursor.indexOf(CURSOR_FIELD_SEPARATOR);
        int last = cursor.lastIndexOf(CURSOR_FIELD_SEPARATOR);
        boolean wellFormed = first > 0 && last > first + 1
                && cursor.substring(0, first).equals(CURSOR_VERSION)
                && cursor.substring(first + 1, last).equals(expectedStreamKey)
                && last < cursor.length() - 1;
        if (!wellFormed) {
            throw ErrorCode.VALIDATION_FAILED.of("游标与当前查询不匹配，请从第一页重新加载");
        }
        String payload;
        try {
            payload = new String(Base64.getUrlDecoder().decode(cursor.substring(last + 1)),
                    java.nio.charset.StandardCharsets.US_ASCII);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        int sep = payload.indexOf(CURSOR_FIELD_SEPARATOR);
        if (sep != 2) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        String flags = payload.substring(0, 2);
        if (!"0".equals(flags.substring(0, 1)) && !"1".equals(flags.substring(0, 1))) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        if (!"0".equals(flags.substring(1)) && !"1".equals(flags.substring(1))) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        String uuid = payload.substring(sep + 1);
        if (!PublicId.isValid(uuid)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        return new PinnedCursor("1".equals(flags.substring(0, 1)), "1".equals(flags.substring(1)),
                PublicId.parse(uuid));
    }

    /** 编码热门流复合游标（热度分 + 折叠位 + 行 id），格式与 pinned 游标同构。 */
    static String encodeHotCursor(long tenantId, ContentListQuery.Scope scope, long score,
                                  boolean collapsed, PublicId lastId) {
        Objects.requireNonNull(lastId, "lastId");
        String payload = score + CURSOR_FIELD_SEPARATOR + (collapsed ? "1" : "0")
                + CURSOR_FIELD_SEPARATOR + lastId.value();
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return CURSOR_VERSION + CURSOR_FIELD_SEPARATOR
                + streamKeyOf(tenantId, scope) + CURSOR_FIELD_SEPARATOR + encoded;
    }

    /** 解码热门流复合游标；维度不符或负载畸形一律按"从第一页重新加载"拒绝。 */
    static HotCursor decodeHotCursor(String cursor, long expectedTenantId,
                                     ContentListQuery.Scope expectedScope) {
        Objects.requireNonNull(cursor, "cursor");
        String expectedStreamKey = streamKeyOf(expectedTenantId, expectedScope);
        int first = cursor.indexOf(CURSOR_FIELD_SEPARATOR);
        int last = cursor.lastIndexOf(CURSOR_FIELD_SEPARATOR);
        boolean wellFormed = first > 0 && last > first + 1
                && cursor.substring(0, first).equals(CURSOR_VERSION)
                && cursor.substring(first + 1, last).equals(expectedStreamKey)
                && last < cursor.length() - 1;
        if (!wellFormed) {
            throw ErrorCode.VALIDATION_FAILED.of("游标与当前查询不匹配，请从第一页重新加载");
        }
        String payload;
        try {
            payload = new String(Base64.getUrlDecoder().decode(cursor.substring(last + 1)),
                    java.nio.charset.StandardCharsets.US_ASCII);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        int sep1 = payload.indexOf(CURSOR_FIELD_SEPARATOR);
        int sep2 = payload.indexOf(CURSOR_FIELD_SEPARATOR, sep1 + 1);
        if (sep1 <= 0 || sep2 <= sep1 + 1 || sep2 >= payload.length() - 1) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        long score;
        try {
            score = Long.parseLong(payload.substring(0, sep1));
        } catch (NumberFormatException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        String collapsedFlag = payload.substring(sep1 + 1, sep2);
        if (!"0".equals(collapsedFlag) && !"1".equals(collapsedFlag)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        String uuid = payload.substring(sep2 + 1);
        if (!PublicId.isValid(uuid)) {
            throw ErrorCode.VALIDATION_FAILED.of("游标负载非法");
        }
        return new HotCursor(score, "1".equals(collapsedFlag), PublicId.parse(uuid));
    }

    /**
     * 唯一键冲突判定与明细提取：实现只有一份，在 {@link DuplicateKeys}——
     * 只认数据库明确判定的 1062/Duplicate entry，绝不用"0 行受影响"猜冲突。
     */
    static boolean isDuplicateKey(Throwable failure) {
        return DuplicateKeys.isDuplicateKey(failure);
    }

    /** 给人看的"撞了哪把键"：优先数据库点名的表限定键名，点不到才退回被截断的文案。 */
    static String conflictKey(Throwable failure) {
        return DuplicateKeys.conflictKey(failure);
    }
}
