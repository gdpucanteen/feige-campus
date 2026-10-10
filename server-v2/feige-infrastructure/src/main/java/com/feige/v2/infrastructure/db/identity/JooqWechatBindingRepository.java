package com.feige.v2.infrastructure.db.identity;

import java.time.LocalDateTime;
import java.util.Optional;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;

import com.feige.v2.identity.port.WechatBindingRepository;
import com.feige.v2.infrastructure.db.DuplicateKeys;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@code wechat_binding}（V56）的 jOOQ 仓储：openid ↔ 账号绑定（无感登陆）。
 *
 * <p>双向唯一由表约束保证：uk_wechat_openid（一个微信号绑一个账号）、
 * uk_wechat_account（一个账号绑一个微信号）。写入是普通 INSERT，冲突只按数据库明确判定的唯一键分类：
 * 库里已是同一条绑定的并发重放回 {@code false}，归属别处的绑定抛 CONFLICT——都不是 500，
 * 也不是 {@code INSERT IGNORE}（那会把列宽溢出这类真 bug 一起降级成"已存在"）。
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
        try {
            return dsl.insertInto(WECHAT_BINDING)
                    .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(TENANT_ID, tenantId)
                    .set(ACCOUNT_ID, UuidBytes.toBytes(accountId.uuid()))
                    .set(OPENID, openid)
                    .set(CREATED_AT, LocalDateTime.now(java.time.ZoneOffset.UTC))
                    .execute() > 0;
        } catch (RuntimeException ex) {
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;   // 列宽/非空这类真 bug 不得伪装成"已存在"
            }
            // 撞的是哪条唯一键交给数据库判定，这里只回读那行事实来分「同一条绑定的并发重放」与
            // 「绑定已归属别处」：前者按端口承诺回 false 让调用方继续签发，后者必须 CONFLICT。
            // 抛穿成 500 在这一条链上格外贵——weapp 只剩微信这一个登录入口，弱网双击就撞这里。
            Optional<WechatBindingView> winner = findByOpenid(openid);
            if (winner.isPresent() && accountId.equals(winner.get().accountId())
                    && tenantId == winner.get().tenantId()) {
                return false;
            }
            // 文案不带 openid、账号与手机号：认领链路的对端身份不从错误信息里读出来。
            throw ErrorCode.CONFLICT.of("微信绑定冲突：该微信号或账号已存在另一条绑定");
        }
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
