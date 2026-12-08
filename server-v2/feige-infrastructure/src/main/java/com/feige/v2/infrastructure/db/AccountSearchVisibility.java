package com.feige.v2.infrastructure.db;

import static org.jooq.impl.DSL.*;

import java.util.UUID;
import org.jooq.Condition;
import org.jooq.Field;

/** 用户搜索在分页前应用同校隐私设置与读者的双向拉黑关系。 */
public final class AccountSearchVisibility {
    private AccountSearchVisibility() {}

    public static Condition searchable(long tenantId, UUID readerId, Field<byte[]> candidate) {
        Condition indexed = notExists(selectOne().from(table(name("profile_privacy_setting")))
                .where(field(name("profile_privacy_setting", "account_id"), byte[].class).eq(candidate))
                .and(field(name("profile_privacy_setting", "tenant_id"), Long.class).eq(tenantId))
                .and(field(name("profile_privacy_setting", "allow_search_indexing"), Boolean.class).isFalse()));
        if (readerId == null) return indexed;
        byte[] reader = UuidBytes.toBytes(readerId);
        var blocker = field(name("user_block", "blocker_id"), byte[].class);
        var blocked = field(name("user_block", "blocked_id"), byte[].class);
        return indexed.and(notExists(selectOne().from(table(name("user_block")))
                .where(field(name("user_block", "tenant_id"), Long.class).eq(tenantId))
                .and(blocker.eq(reader).and(blocked.eq(candidate))
                        .or(blocked.eq(reader).and(blocker.eq(candidate))))));
    }
}
