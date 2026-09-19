package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.instant;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.ProfilePrivacySettings;
import com.feige.v2.social.domain.ProfilePrivacySettings.DirectMessagePolicy;
import com.feige.v2.social.port.ProfilePrivacySettingsPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 本人隐私设置端口（{@link ProfilePrivacySettingsPort}）在 {@code profile_privacy_setting}
 * （V19）上的适配。
 *
 * <p>三个决定都在"这张表怎么被并发写"上：
 * <ul>
 *   <li><b>主键是 {@code account_id + tenant_id}</b>：读写都必须带上租户，缺一个条件不是"查到更多行"，
 *       而是把另一所学校的设置当成自己的——A 校关掉收藏公开、B 校就跟着不公开，且两边都看不出来。
 *       {@link #find} 因此按 {@code limit 1} 读单行，没有"跨校合并"这种语义；</li>
 *   <li><b>写是全量 upsert + 版本 CAS</b>：应用层的"读现值 → 合并子集 → 一次全量写"三步不是原子的，
 *       所以 CAS 的期望版本必须跟着读到的那份设置走（{@link ProfilePrivacySettings#version()}）。
 *       插入撞主键与更新零行受影响都判 {@code OPTIMISTIC_LOCK_CONFLICT}，两者的正确反应是同一个：
 *       重跑整条读—合并—写。绝不"再读一次版本然后覆盖"，那等于把合并丢掉的那一步静默补成丢人；</li>
 *   <li><b>{@code updated_at} 由这里盖章</b>：端口契约写明不信任调用方时钟，否则"设置最后修改时间"
 *       成了客户端可自选的展示值，而纠纷里正是拿这一列判断"改设置发生在被骚扰之前还是之后"。</li>
 * </ul>
 *
 * <p>六列全 NOT NULL，因此读侧不需要处理"设过一半"的中间态；{@code direct_message_policy} 出现
 * 枚举外的值判 {@code INTERNAL_ERROR} 而不是默默当 {@code EVERYONE}：那是把一个损坏行放大成
 * "对任何人开放私信"。
 */
public final class JooqProfilePrivacySettingsAdapter implements ProfilePrivacySettingsPort {

    private static final Table<?> SETTING = table(name("profile_privacy_setting"));
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> DM_POLICY = field(name("direct_message_policy"), String.class);
    private static final Field<Boolean> FOLLOWING = field(name("show_following_list"), Boolean.class);
    private static final Field<Boolean> FAVORITES = field(name("show_favorites_list"), Boolean.class);
    private static final Field<Boolean> WALLET = field(name("show_wallet_entry"), Boolean.class);
    private static final Field<Boolean> SEARCH = field(name("allow_search_indexing"), Boolean.class);
    private static final Field<Boolean> BADGE = field(name("show_campus_badge"), Boolean.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);

    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqProfilePrivacySettingsAdapter(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public Optional<ProfilePrivacySettings> find(long tenantId, PublicId accountId) {
        Objects.requireNonNull(accountId, "accountId");
        Record row = dsl.select(DM_POLICY, FOLLOWING, FAVORITES, WALLET, SEARCH, BADGE, UPDATED_AT, VERSION)
                .from(SETTING)
                .where(ACCOUNT_ID.eq(bytes(accountId)))
                .and(TENANT_ID.eq(tenantId))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new ProfilePrivacySettings(
                policyOf(requireColumn(row.get(DM_POLICY), "direct_message_policy",
                        "ProfilePrivacySettings", accountId)),
                flag(row, FOLLOWING, accountId), flag(row, FAVORITES, accountId), flag(row, WALLET, accountId),
                flag(row, SEARCH, accountId), flag(row, BADGE, accountId),
                row.get(UPDATED_AT) == null ? null : instant(requireColumn(row.get(UPDATED_AT), "updated_at",
                        "ProfilePrivacySettings", accountId)),
                row.get(VERSION)));
    }

    @Override
    public ProfilePrivacySettings save(long tenantId, PublicId accountId, ProfilePrivacySettings settings) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(settings, "settings");
        LocalDateTime stamped = utc(time.now());
        Long expected = settings.version();
        if (expected == null) {
            return insert(tenantId, accountId, settings, stamped);
        }
        return casUpdate(tenantId, accountId, settings, expected, stamped);
    }

    // ------------------------------------------------------------------ 内部

    /** 首建：无行才允许建。撞主键说明有人在同一刻并发首建，此时两边的合并基准不同，判冲突让调用方重跑。 */
    private ProfilePrivacySettings insert(long tenantId, PublicId accountId, ProfilePrivacySettings settings,
                                          LocalDateTime stamped) {
        try {
            dsl.insertInto(SETTING)
                    .set(ACCOUNT_ID, bytes(accountId))
                    .set(TENANT_ID, tenantId)
                    .set(DM_POLICY, settings.directMessagePolicy().name())
                    .set(FOLLOWING, settings.showFollowingList())
                    .set(FAVORITES, settings.showFavoritesList())
                    .set(WALLET, settings.showWalletEntry())
                    .set(SEARCH, settings.allowSearchIndexing())
                    .set(BADGE, settings.showCampusBadge())
                    .set(UPDATED_AT, stamped)
                    .set(VERSION, 1L)
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("隐私设置首建撞已有行（并发首建或跨校同键），"
                    + "请重读后再合并提交: " + accountId);
        }
        return new ProfilePrivacySettings(settings.directMessagePolicy(), settings.showFollowingList(),
                settings.showFavoritesList(), settings.showWalletEntry(), settings.allowSearchIndexing(),
                settings.showCampusBadge(), instant(stamped), 1L);
    }

    /** 全量覆盖 + 版本 CAS：零行受影响即"我读的那一版已经不是库里那一版"（或行已被删），一律让调用方重跑。 */
    private ProfilePrivacySettings casUpdate(long tenantId, PublicId accountId, ProfilePrivacySettings settings,
                                             long expected, LocalDateTime stamped) {
        int affected = dsl.update(SETTING)
                .set(DM_POLICY, settings.directMessagePolicy().name())
                .set(FOLLOWING, settings.showFollowingList())
                .set(FAVORITES, settings.showFavoritesList())
                .set(WALLET, settings.showWalletEntry())
                .set(SEARCH, settings.allowSearchIndexing())
                .set(BADGE, settings.showCampusBadge())
                .set(UPDATED_AT, stamped)
                .set(VERSION, expected + 1)
                .where(ACCOUNT_ID.eq(bytes(accountId)))
                .and(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expected))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("隐私设置版本号已前进（并发修改），请重读后再合并提交: "
                    + accountId);
        }
        return new ProfilePrivacySettings(settings.directMessagePolicy(), settings.showFollowingList(),
                settings.showFavoritesList(), settings.showWalletEntry(), settings.allowSearchIndexing(),
                settings.showCampusBadge(), instant(stamped), expected + 1);
    }

    private static boolean flag(Record row, Field<Boolean> column, PublicId accountId) {
        return Boolean.TRUE.equals(requireColumn(row.get(column), column.getName(),
                "ProfilePrivacySettings", accountId));
    }

    private static DirectMessagePolicy policyOf(String raw) {
        try {
            return DirectMessagePolicy.valueOf(raw);
        } catch (IllegalArgumentException unknownValue) {
            throw ErrorCode.INTERNAL_ERROR.of("私信准入策略出现未知值: " + raw);
        }
    }
}
