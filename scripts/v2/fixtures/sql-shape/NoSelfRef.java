package com.feige.v2.fixture;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * 门禁夹具（对照）：有 ON DUPLICATE KEY UPDATE，但更新式里只写绑定值，不引用任何列。
 *
 * <p>它存在的目的是让"分母"有意义：门禁必须一边数到站点、一边给出 0 违规，
 * 否则"全仓 0 违规"可能只是解析器一个都没读到。
 */
final class NoSelfRef {

    private static final Table<?> TOKEN_REVOCATION = table(name("token_revocation"));
    private static final Field<Object> NOT_AFTER = field(name("not_after"), Object.class);
    private static final Field<String> REASON = field(name("reason"), String.class);

    private final DSLContext dsl;

    NoSelfRef(DSLContext dsl) {
        this.dsl = dsl;
    }

    void upsert(Object notAfter, String reason) {
        dsl.insertInto(TOKEN_REVOCATION)
                .set(NOT_AFTER, notAfter)
                .set(REASON, reason)
                .onDuplicateKeyUpdate()
                .set(NOT_AFTER, notAfter)
                .set(REASON, reason)
                .execute();
    }
}
