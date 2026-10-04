package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.ProfileAccess;
import com.feige.v2.social.port.UserProfilePrivacyPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 用户主页隐私端口（{@link UserProfilePrivacyPort}）的适配：
 * 结论由 {@code account.status} + {@code user_profile_privacy}（V1）+ {@code follow_fact}
 * 在服务端合成，接口与展示共用同一份 {@link ProfileAccess}，不存在前端自宽的旁路。
 *
 * <p>合成规则：
 * <ul>
 *   <li>目标账号不存在 → {@code RESOURCE_NOT_FOUND} 全隐藏；DISABLED/DELETED →
 *       {@code ACCOUNT_DISABLED} 全隐藏（全隐藏必须带稳定错误码，是 ProfileAccess 的构造契约）。</li>
 *   <li>无偏好行 = 全部默认可见（V1 建表语义 ANYONE / 在线可见 / ANYONE）——
 *       "缺配置即拒绝"会让所有新用户的主页一夜消失。</li>
 *   <li>{@code SAME_SCHOOL}：读者活动租户 = 目标偏好行租户；{@code VERIFIED}：读者已认证；
 *       {@code FOLLOWERS}：存在读者→目标的生效关注事实。</li>
 *   <li>在线/足迹可见性叠在主页可见性之内：主页都不可见的人，看不到更细的状态。</li>
 *   <li>{@code followAllowed}：账号 ACTIVE 即允许被关注（{@code FOLLOWERS} 可见性模式下
 *       依然要能被关注，否则没人能建立第一批关注关系；黑名单表 V2 尚未建模，登记为缺口）。</li>
 * </ul>
 *
 * <p>{@link #recordVisit}：V1/V13 没有"谁看过谁"的足迹事实表（已登记进端口/表不匹配清单），
 * 当前实现只执行与 {@code accessOf} 相同的可见性判定并按 {@code historyVisible} 决定去留，
 * 留存通道待专门的 visit 事实表迁移；宁可显式丢弃也不落一张未经设计的表。
 */
public final class JooqUserProfilePrivacyAdapter implements UserProfilePrivacyPort {

    private static final Table<?> ACCOUNT = table(name("account"));
    private static final Table<?> PRIVACY = table(name("user_profile_privacy"));
    private static final Table<?> FOLLOW = table(name("follow_fact"));

    private static final Field<byte[]> ACCOUNT_ID = field(name("account", "id"), byte[].class);
    private static final Field<String> ACCOUNT_STATUS = field(name("account", "status"), String.class);
    // account 的租户事实列是 home_school_id（注册校）；tenant_id 列不存在——
    // 此前按想象中的列名写字段，查询一执行即 SQLSyntaxErrorException（E2E 实测 2026-10-05）
    private static final Field<Long> ACCOUNT_TENANT_ID = field(name("account", "home_school_id"), Long.class);

    private static final Field<byte[]> PRIVACY_ACCOUNT_ID =
            field(name("user_profile_privacy", "account_id"), byte[].class);
    private static final Field<Long> PRIVACY_TENANT_ID =
            field(name("user_profile_privacy", "tenant_id"), Long.class);
    private static final Field<String> SHOW_HOMEPAGE_TO =
            field(name("user_profile_privacy", "show_homepage_to"), String.class);
    private static final Field<Boolean> SHOW_ONLINE_STATUS =
            field(name("user_profile_privacy", "show_online_status"), Boolean.class);
    private static final Field<String> SHOW_HISTORY_TO =
            field(name("user_profile_privacy", "show_history_to"), String.class);

    private static final Field<byte[]> FOLLOWER_ID = field(name("follower_id"), byte[].class);
    private static final Field<byte[]> FOLLOWEE_ID = field(name("followee_id"), byte[].class);
    private static final Field<LocalDateTime> REVOKED_AT = field(name("revoked_at"), LocalDateTime.class);

    static final String SCOPE_ANYONE = "ANYONE";
    static final String SCOPE_SAME_SCHOOL = "SAME_SCHOOL";
    static final String SCOPE_VERIFIED = "VERIFIED";
    static final String SCOPE_FOLLOWERS = "FOLLOWERS";
    static final String STATUS_ACTIVE = "ACTIVE";

    private final DSLContext dsl;

    public JooqUserProfilePrivacyAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public ProfileAccess accessOf(ViewerAccess viewer, PublicId targetUserId) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(targetUserId, "targetUserId");
        Record account = dsl.select(ACCOUNT_STATUS, ACCOUNT_TENANT_ID).from(ACCOUNT)
                .where(ACCOUNT_ID.eq(bytes(targetUserId)))
                .limit(1)
                .fetchOne();
        if (account == null) {
            return ProfileAccess.hidden(ErrorCode.RESOURCE_NOT_FOUND);
        }
        if (!STATUS_ACTIVE.equals(account.get(ACCOUNT_STATUS))) {
            return ProfileAccess.hidden(ErrorCode.ACCOUNT_DISABLED);
        }
        // 跨校硬校验（B2）：目标账号的真实租户以 account 行为准——无偏好行时此前以"读者的
        // 活动租户"假定同校，外校账号会被当作同校放行（可见/可关注）。fail-closed 全隐藏。
        Long accountTenantId = account.get(ACCOUNT_TENANT_ID);
        if (accountTenantId != null && accountTenantId != viewer.activeTenantId()) {
            return ProfileAccess.hidden(ErrorCode.TENANT_MISMATCH);
        }
        PrivacyPreference preference = loadPreference(targetUserId).orElse(null);
        if (preference != null && preference.tenantId() != viewer.activeTenantId()) {
            // 目标偏好行属于另一所学校：读者正在浏览外校主页，按稳定错误码全隐藏。
            return ProfileAccess.hidden(ErrorCode.TENANT_MISMATCH);
        }
        long targetTenantId = preference == null ? viewer.activeTenantId() : preference.tenantId();
        String homepageScope = preference == null ? SCOPE_ANYONE : preference.homepageScope();
        boolean onlineStatusFlag = preference == null || Boolean.TRUE.equals(preference.onlineStatus());
        String historyScope = preference == null ? SCOPE_ANYONE : preference.historyScope();

        boolean homepage = scopeAllows(homepageScope, viewer, targetUserId, targetTenantId);
        boolean online = homepage && onlineStatusFlag;
        boolean history = homepage && scopeAllows(historyScope, viewer, targetUserId, targetTenantId);
        // 账号已 ACTIVE 且偏好行租户与读者一致（否则上文已全隐藏），允许被关注。
        boolean followAllowed = true;
        ErrorCode denial = homepage ? null : denialOf(homepageScope);
        return new ProfileAccess(homepage, online, history, followAllowed, denial);
    }

    @Override
    public void recordVisit(ViewerAccess viewer, PublicId targetUserId) {
        ProfileAccess access = accessOf(viewer, targetUserId);
        if (!access.historyVisible()) {
            return;
        }
        // 足迹事实表（谁看过谁）尚未建模：显式不落库，见类注释。判定本身不产生任何副作用。
    }

    // ------------------------------------------------------------------ 内部

    private Optional<PrivacyPreference> loadPreference(PublicId targetUserId) {
        Record row = dsl.select(PRIVACY_TENANT_ID, SHOW_HOMEPAGE_TO, SHOW_ONLINE_STATUS, SHOW_HISTORY_TO)
                .from(PRIVACY)
                .where(PRIVACY_ACCOUNT_ID.eq(bytes(targetUserId)))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new PrivacyPreference(
                require(row.get(PRIVACY_TENANT_ID), "tenant_id", targetUserId),
                require(row.get(SHOW_HOMEPAGE_TO), "show_homepage_to", targetUserId),
                row.get(SHOW_ONLINE_STATUS),
                require(row.get(SHOW_HISTORY_TO), "show_history_to", targetUserId)));
    }

    private boolean scopeAllows(String scope, ViewerAccess viewer, PublicId targetUserId, long targetTenantId) {
        return switch (scope) {
            case SCOPE_ANYONE -> true;
            case SCOPE_SAME_SCHOOL -> viewer.activeTenantId() == targetTenantId;
            case SCOPE_VERIFIED -> viewer.verified();
            case SCOPE_FOLLOWERS -> follows(viewer.actorId(), targetUserId);
            default -> throw ErrorCode.INTERNAL_ERROR.of("主页可见性范围出现未知值: " + scope);
        };
    }

    private boolean follows(PublicId followerId, PublicId followeeId) {
        if (followerId == null) {
            return false;
        }
        return dsl.fetchExists(selectOne().from(FOLLOW)
                .where(FOLLOWER_ID.eq(bytes(followerId)))
                .and(FOLLOWEE_ID.eq(bytes(followeeId)))
                .and(REVOKED_AT.isNull()));
    }

    private static ErrorCode denialOf(String scope) {
        return switch (scope) {
            case SCOPE_VERIFIED -> ErrorCode.STUDENT_VERIFICATION_REQUIRED;
            case SCOPE_SAME_SCHOOL, SCOPE_FOLLOWERS -> ErrorCode.ACCESS_DENIED;
            default -> ErrorCode.ACCESS_DENIED;
        };
    }

    private static <T> T require(T value, String column, PublicId accountId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of("账号 " + accountId + " 的主页偏好 " + column + " 列为 NULL");
        }
        return value;
    }

    private record PrivacyPreference(long tenantId, String homepageScope, Boolean onlineStatus, String historyScope) {
    }
}
