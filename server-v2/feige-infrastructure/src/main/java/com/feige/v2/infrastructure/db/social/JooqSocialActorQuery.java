package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.infrastructure.db.AccountSearchVisibility;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.port.SocialActorQueryPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 社交侧账号事实查询（端口 {@link SocialActorQueryPort}）：对 identity 已登记的表<b>只读</b>。
 *
 * <p>{@code account} 给出 handle / 归属学校 / 启停状态；认证状态取
 * {@code student_verification} 每账号最新一行（按 applied_at 降序），并在 VERIFIED 已过
 * {@code expires_at} 时降级为 EXPIRED——读取路径不得把过期认证继续当有效快照固化。
 *
 * <p>{@code pseudonymFor} 按 (用户, 学校) 确定性派生（见
 * {@link SocialValues#pseudonymOf}）：无表可落、服务端可复现、客户端不可自选。
 * 已知弱点：未密钥化，掌握 actorId 的一方可以自行推算别名，注册为待办
 * （升级为独立 HMAC 密钥时只需改 SocialValues 一处 + 整体重签历史别名）。
 */
public final class JooqSocialActorQuery implements SocialActorQueryPort {

    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Table<?> VERIFICATION = table(name("student_verification"));

    private static final Field<byte[]> ACCOUNT_ID = field(name("account", "id"), byte[].class);
    private static final Field<String> STATUS = field(name("account", "status"), String.class);
    private static final Field<String> DISPLAY_NAME = field(name("account", "display_name"), String.class);
    private static final Field<Long> HOME_SCHOOL_ID = field(name("account", "home_school_id"), Long.class);
    private static final Field<java.time.LocalDateTime> MUTED_UNTIL =
            field(name("account", "muted_until"), java.time.LocalDateTime.class);
    private static final Field<String> MUTE_REASON =
            field(name("account", "mute_reason"), String.class);

    /** 每账号最新认证行的两个相关子查询（同一排序口径，语句内一致快照）。 */
    private static final Field<String> LATEST_VERIFICATION_STATUS = field(
            "(select sv.status from student_verification sv where sv.account_id = {0} "
                    + "order by sv.applied_at desc, sv.id desc limit 1)", String.class, ACCOUNT_ID)
            .as("latest_verification_status");
    private static final Field<java.time.LocalDateTime> LATEST_VERIFICATION_EXPIRES_AT = field(
            "(select sv.expires_at from student_verification sv where sv.account_id = {0} "
                    + "order by sv.applied_at desc, sv.id desc limit 1)", java.time.LocalDateTime.class, ACCOUNT_ID)
            .as("latest_verification_expires_at");

    private static final Field<byte[]> SV_ID = field(name("student_verification", "id"), byte[].class);

    private final DSLContext dsl;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public JooqSocialActorQuery(DSLContext dsl, com.feige.v2.kernel.time.TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public Optional<AuthorSnapshot> findActor(PublicId actorId) {
        Objects.requireNonNull(actorId, "actorId");
        Record row = dsl.select(ACCOUNT_ID, STATUS, DISPLAY_NAME, HOME_SCHOOL_ID, MUTED_UNTIL, MUTE_REASON,
                        LATEST_VERIFICATION_STATUS, LATEST_VERIFICATION_EXPIRES_AT)
                .from(ACCOUNT)
                .where(ACCOUNT_ID.eq(com.feige.v2.infrastructure.db.UuidBytes.toBytes(actorId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        String status = requireColumn(row.get(STATUS), "status", "账号", actorId);
        VerificationStatus verification = effectiveVerification(row.get(LATEST_VERIFICATION_STATUS),
                SocialValues.instant(row.get(LATEST_VERIFICATION_EXPIRES_AT)));
        return Optional.of(new AuthorSnapshot(actorId,
                requireColumn(row.get(DISPLAY_NAME), "display_name", "账号", actorId),
                row.get(HOME_SCHOOL_ID),
                verification,
                !"ACTIVE".equals(status),
                SocialValues.instant(row.get(MUTED_UNTIL)),
                row.get(MUTE_REASON)));
    }

    /**
     * 批量展示名（R-56 评论面同型）：一次 IN 查询取整页作者的 display_name。
     * 不按状态过滤——与详情评论线程适配器（{@code JooqCommentThreadQueryAdapter}）的
     * account join 口径一致：被禁言/停用账号的历史评论照常带原昵称展示，
     * "注销即无名"的口径由调用方按缺席兜底（本实现只漏"读不到行"的账号）。
     */
    @Override
    public java.util.Map<PublicId, String> handlesOf(java.util.Collection<PublicId> actorIds) {
        Objects.requireNonNull(actorIds, "actorIds");
        List<byte[]> keys = actorIds.stream().filter(Objects::nonNull)
                .map(value -> com.feige.v2.infrastructure.db.UuidBytes.toBytes(value.uuid()))
                .distinct().toList();
        if (keys.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<PublicId, String> handles = new java.util.LinkedHashMap<>();
        for (Record row : dsl.select(ACCOUNT_ID, DISPLAY_NAME).from(ACCOUNT)
                .where(ACCOUNT_ID.in(keys))
                .fetch()) {
            PublicId actorId = id(row.get(ACCOUNT_ID));
            String displayName = row.get(DISPLAY_NAME);
            if (actorId == null || displayName == null) {
                continue;
            }
            handles.put(actorId, displayName);
        }
        return java.util.Map.copyOf(handles);
    }

    @Override
    public PublicId pseudonymFor(PublicId actorId, long schoolId) {
        Objects.requireNonNull(actorId, "actorId");
        return SocialValues.pseudonymOf(actorId, schoolId);
    }

    /** 帖内作用域别名（G6）：生产实现真正掺入 scopeId，跨帖不可关联。 */
    @Override
    public PublicId pseudonymForScope(PublicId actorId, long schoolId, PublicId scopeId) {
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(scopeId, "scopeId");
        return SocialValues.pseudonymOf(actorId, schoolId, scopeId);
    }

    private static final java.util.Set<String> ACTIVE_STATUSES = java.util.Set.of("ACTIVE");

    @Override
    public CursorPage<AuthorSnapshot> searchByDisplayName(long tenantId, String prefix, PublicId excludeId,
                                                          String cursor, int limit) {
        Objects.requireNonNull(prefix, "prefix");
        String trimmed = prefix.strip();
        if (trimmed.isEmpty() || trimmed.length() > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("搜索前缀长度必须在 1~64 之间");
        }
        int bounded = Math.max(1, limit);
        // LIKE 转义（' 为 jOOQ 默认转义符）：用户输入里的通配符按字面匹配。
        String escaped = trimmed.replace("'", "''").replace("%", "\\%").replace("_", "\\_");
        org.jooq.Condition condition = HOME_SCHOOL_ID.eq(tenantId)
                .and(STATUS.in(ACTIVE_STATUSES))
                .and(DISPLAY_NAME.like(escaped + "%", '\\'))
                // 设置页“允许被搜索”的执行点：存在该账号在该校的关闭行才排除；无行按默认 true。
                .and(AccountSearchVisibility.searchable(tenantId, excludeId == null ? null : excludeId.uuid(), ACCOUNT_ID));
        if (excludeId != null) {
            byte[] reader = com.feige.v2.infrastructure.db.UuidBytes.toBytes(excludeId.uuid());
            condition = condition.and(ACCOUNT_ID.ne(reader));
        }
        String handleKey = null;
        PublicId idKey = null;
        if (cursor != null && !cursor.isBlank()) {
            int sep = cursor.lastIndexOf('');
            if (sep <= 0 || sep == cursor.length() - 1 || !PublicId.isValid(cursor.substring(sep + 1))) {
                throw ErrorCode.VALIDATION_FAILED.of("游标不合法");
            }
            handleKey = cursor.substring(0, sep);
            idKey = PublicId.parse(cursor.substring(sep + 1));
            org.jooq.Row2<String, byte[]> read = org.jooq.impl.DSL.row(DISPLAY_NAME, ACCOUNT_ID);
            org.jooq.Row2<String, byte[]> written = org.jooq.impl.DSL.row(
                    org.jooq.impl.DSL.val(handleKey),
                    org.jooq.impl.DSL.val(com.feige.v2.infrastructure.db.UuidBytes.toBytes(idKey.uuid())));
            condition = condition.and(read.gt(written));
        }
        var fetched = dsl.select(ACCOUNT_ID, STATUS, DISPLAY_NAME, HOME_SCHOOL_ID, MUTED_UNTIL, MUTE_REASON,
                        LATEST_VERIFICATION_STATUS, LATEST_VERIFICATION_EXPIRES_AT)
                .from(ACCOUNT)
                .where(condition)
                .orderBy(DISPLAY_NAME.asc(), ACCOUNT_ID.asc())
                .limit(bounded + 1)
                .fetch();
        List<AuthorSnapshot> page = new java.util.ArrayList<>(Math.min(bounded, fetched.size()));
        for (Record row : fetched) {
            PublicId actorId = requireColumn(id(row.get(ACCOUNT_ID)), "id", "账号", null);
            String status = requireColumn(row.get(STATUS), "status", "账号", actorId);
            VerificationStatus verification = effectiveVerification(row.get(LATEST_VERIFICATION_STATUS),
                    SocialValues.instant(row.get(LATEST_VERIFICATION_EXPIRES_AT)));
            page.add(new AuthorSnapshot(actorId,
                    requireColumn(row.get(DISPLAY_NAME), "display_name", "账号", actorId),
                    row.get(HOME_SCHOOL_ID), verification, !"ACTIVE".equals(status),
                    SocialValues.instant(row.get(MUTED_UNTIL)), row.get(MUTE_REASON)));
        }
        return SocialValues.pageOf(page, bounded,
                snapshot -> snapshot.handle() + '' + snapshot.authorId().value());
    }

    private VerificationStatus effectiveVerification(String latestStatus, Object expiresAt) {
        if (latestStatus == null || latestStatus.isBlank()) {
            return VerificationStatus.UNVERIFIED;
        }
        VerificationStatus status = VerificationStatus.fromStorage(latestStatus);
        if (status == VerificationStatus.VERIFIED && expiresAt != null) {
            Instant expires = toInstant(expiresAt);
            if (expires != null && !time.now().isBefore(expires)) {
                return VerificationStatus.EXPIRED;
            }
        }
        return status;
    }

    /**
     * 相关子查询列以 {@code Field<Instant>} 声明时，驱动返回的 DATETIME(6) 在 Mock/真库
     * 两种执行路径下分别是 LocalDateTime/Timestamp——这里统一收敛成 Instant。
     */
    private static Instant toInstant(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Instant instant) {
            return instant;
        }
        if (raw instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (raw instanceof java.time.LocalDateTime localDateTime) {
            return localDateTime.toInstant(java.time.ZoneOffset.UTC);
        }
        throw ErrorCode.INTERNAL_ERROR.of("认证到期时刻的类型不可识别: " + raw.getClass());
    }
}
