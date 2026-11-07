package com.feige.v2.infrastructure.db.platform;

import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.port.NotificationPreferenceGateway;
import com.feige.v2.social.domain.Notification.NotificationAction;
import com.feige.v2.social.port.NotificationMuteQueryPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

/**
 * {@link NotificationMuteQueryPort} 的 jOOQ 实现：读 V17 {@code notification_preference.muted_kinds}
 * CSV 判定细粒度退订，并折叠 V108 用户侧五个总开关（comment/like/message/follow/announcement
 * enabled）——总开关关 = 该大类站内行一律静音（V108 声明的语义），与渠道投递侧
 * {@link NotificationPreferenceGateway#withUserSwitches} 同一映射，两处永不分叉。
 */
public final class JooqNotificationMuteQueryAdapter implements NotificationMuteQueryPort {

    private static final org.jooq.Table<?> PREFERENCE = DSL.table(DSL.name("notification_preference"));
    private static final Field<byte[]> P_ACCOUNT_ID = DSL.field(DSL.name("notification_preference", "account_id"), byte[].class);
    private static final Field<String> MUTED_KINDS = DSL.field(DSL.name("notification_preference", "muted_kinds"), String.class);
    private static final Field<Boolean> COMMENT_ENABLED = DSL.field(DSL.name("notification_preference", "comment_enabled"), Boolean.class);
    private static final Field<Boolean> LIKE_ENABLED = DSL.field(DSL.name("notification_preference", "like_enabled"), Boolean.class);
    private static final Field<Boolean> MESSAGE_ENABLED = DSL.field(DSL.name("notification_preference", "message_enabled"), Boolean.class);
    private static final Field<Boolean> FOLLOW_ENABLED = DSL.field(DSL.name("notification_preference", "follow_enabled"), Boolean.class);
    private static final Field<Boolean> ANNOUNCEMENT_ENABLED = DSL.field(DSL.name("notification_preference", "announcement_enabled"), Boolean.class);

    private final DSLContext dsl;

    public JooqNotificationMuteQueryAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean isMuted(long tenantId, PublicId recipientId, NotificationAction action) {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(action, "action");
        Record row = dsl.select(MUTED_KINDS, COMMENT_ENABLED, LIKE_ENABLED, MESSAGE_ENABLED, FOLLOW_ENABLED,
                ANNOUNCEMENT_ENABLED)
                .from(PREFERENCE)
                .where(P_ACCOUNT_ID.eq(UuidBytes.toBytes(recipientId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return false;
        }
        // P1-5：总开关折叠（映射与渠道侧 withUserSwitches 同源，由单测穷举钉死一致性）。
        if (mutedByUserSwitch(action,
                Boolean.TRUE.equals(row.get(COMMENT_ENABLED)),
                Boolean.TRUE.equals(row.get(LIKE_ENABLED)),
                Boolean.TRUE.equals(row.get(MESSAGE_ENABLED)),
                Boolean.TRUE.equals(row.get(FOLLOW_ENABLED)),
                Boolean.TRUE.equals(row.get(ANNOUNCEMENT_ENABLED)))) {
            return true;
        }
        // 细粒度退订（V17 muted_kinds CSV）照旧生效
        String csv = row.get(MUTED_KINDS);
        if (csv == null || csv.isBlank()) {
            return false;
        }
        Set<String> muted = Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(kind -> !kind.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        return muted.contains(action.name());
    }

    /**
     * P1-5 总开关→站内行静音映射。与渠道侧 {@code withUserSwitches} 的映射同源（开关关 =
     * 对应大类一律不投）；COLLECT/REPOST/REPORT/MENTION 不受总开关管辖，仍由细粒度
     * muted_kinds 过滤。package-private static：供与渠道侧映射的一致性穷举单测直接调用。
     */
    static boolean mutedByUserSwitch(NotificationAction action, boolean commentEnabled, boolean likeEnabled,
                                     boolean messageEnabled, boolean followEnabled, boolean announcementEnabled) {
        return switch (action) {
            case COMMENT, REPLY -> !commentEnabled;
            case LIKE -> !likeEnabled;
            case DIRECT_MESSAGE -> !messageEnabled;
            case FOLLOW -> !followEnabled;
            case SYSTEM -> !announcementEnabled;
            default -> false;
        };
    }
}
