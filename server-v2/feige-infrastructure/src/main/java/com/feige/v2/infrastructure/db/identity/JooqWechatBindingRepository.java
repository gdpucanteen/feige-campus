package com.feige.v2.infrastructure.db.identity;

import java.time.LocalDateTime;
import java.util.Optional;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;

import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@code wechat_binding}（V56）的 jOOQ 仓储：openid ↔ 账号绑定（无感登陆）。
 *
 * <p>双向唯一由表约束保证：uk_wechat_openid（一个微信号绑一个账号）、
 * uk_wechat_account（一个账号绑一个微信号）；重复绑定按幂等空操作处理。
 * phone 列已随 V59 移除（Account.phone 聚合改造）：手机号事实只在账号聚合
 * （phone_ciphertext/phone_hmac_index），本表不再留存明文副本。
 */
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

public final class JooqWechatBindingRepository implements WechatBindingRepository {

    private static final org.jooq.Table<?> WECHAT_BINDING = table(name("wechat_binding"));

    private static final Field<byte[]> ID = field(name("wechat_binding", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("wechat_binding", "tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("wechat_binding", "account_id"), byte[].class);
    private static final Field<String> OPENID = field(name("wechat_binding", "openid"), String.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("wechat_binding", "created_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqWechatBindingRepository(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<WechatBindingView> findByOpenid(String openid) {
        return fetchOne(OPENID.eq(openid));
    }

    @Override
    public Optional<WechatBindingView> findByAccount(long tenantId, PublicId accountId) {
        return fetchOne(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid()))
                .and(TENANT_ID.eq(tenantId)));
    }

    @Override
    public boolean insert(long tenantId, PublicId accountId, String openid) {
        return dsl.insertInto(WECHAT_BINDING)
                .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                .set(TENANT_ID, tenantId)
                .set(ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid()))
                .set(OPENID, openid)
                .set(CREATED_AT, LocalDateTime.now(java.time.ZoneOffset.UTC))
                .execute() > 0;
    }

    private Optional<WechatBindingView> fetchOne(org.jooq.Condition condition) {
        Record row = dsl.select(ID, TENANT_ID, ACCOUNT_ID, OPENID).from(WECHAT_BINDING)
                .where(condition)
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new WechatBindingView(
                PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(
                        row.get(ACCOUNT_ID), "wechat_binding.account_id"))),
                java.util.Objects.requireNonNull(row.get(TENANT_ID), "wechat_binding.tenant_id"),
                java.util.Objects.requireNonNull(row.get(OPENID), "wechat_binding.openid")));
    }
}
