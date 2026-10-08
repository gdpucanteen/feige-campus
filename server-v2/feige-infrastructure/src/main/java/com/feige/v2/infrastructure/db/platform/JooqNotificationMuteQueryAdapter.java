package com.feige.v2.infrastructure.db.platform;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Notification.NotificationAction;
import com.feige.v2.social.port.NotificationMuteQueryPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;

import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@link NotificationMuteQueryPort} 的 jOOQ 实现：读 V17 {@code notification_preference.muted_kinds}
 * CSV，判断收件人是否退订了某类通知。与渠道分发（JooqNotificationPreferenceGateway）共用同一张表。
 */
public final class JooqNotificationMuteQueryAdapter implements NotificationMuteQueryPort {

    private static final org.jooq.Table<?> PREFERENCE = DSL.table(DSL.name("notification_preference"));
    private static final Field<byte[]> P_ACCOUNT_ID = DSL.field(DSL.name("notification_preference", "account_id"), byte[].class);
    private static final Field<String> MUTED_KINDS = DSL.field(DSL.name("notification_preference", "muted_kinds"), String.class);

    private final DSLContext dsl;

    public JooqNotificationMuteQueryAdapter(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean isMuted(long tenantId, PublicId recipientId, NotificationAction action) {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(action, "action");
        Record row = dsl.select(MUTED_KINDS)
                .from(PREFERENCE)
                .where(P_ACCOUNT_ID.eq(UuidBytes.toBytes(recipientId.uuid())))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return false;
        }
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
}
