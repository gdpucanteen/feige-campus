package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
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
        Record row = dsl.select(ACCOUNT_ID, STATUS, DISPLAY_NAME, HOME_SCHOOL_ID,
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
                !"ACTIVE".equals(status)));
    }

    @Override
    public PublicId pseudonymFor(PublicId actorId, long schoolId) {
        Objects.requireNonNull(actorId, "actorId");
        return SocialValues.pseudonymOf(actorId, schoolId);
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
