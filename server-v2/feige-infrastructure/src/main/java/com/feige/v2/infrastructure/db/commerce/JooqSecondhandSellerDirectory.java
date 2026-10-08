package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.Objects;
import com.feige.v2.commerce.port.SecondhandSellerDirectoryPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record1;
import org.jooq.Table;

/**
 * 二手用户归属学校直读（V65 批次）：{@code account.home_school_id} 的只读一行查询。
 *
 * <p>与 {@code JooqAuthorQueryAdapter} 读同一列同一事实：身份事实的写入方是身份上下文，
 * 本类绝不回写。卖家概览的租户闸用它裁决（用户不存在 = 404，跨校 = 403）——
 * 存在性与归属是两个不同的事实，不能合并成一个布尔。
 */
public final class JooqSecondhandSellerDirectory implements SecondhandSellerDirectoryPort {

    private static final Table<?> ACCOUNT = table(name("account"));

    private static final Field<byte[]> ACCOUNT_ID = field(name("account", "id"), byte[].class);
    private static final Field<Long> HOME_SCHOOL_ID = field(name("account", "home_school_id"), Long.class);

    private final DSLContext dsl;

    public JooqSecondhandSellerDirectory(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public HomeSchool findHomeSchool(PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        Record1<Long> row = dsl.select(HOME_SCHOOL_ID)
                .from(ACCOUNT)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(userId.uuid())))
                .limit(1)
                .fetchOne();
        // 行不存在与行存在但归属缺失是两个事实（上层分别收口 404/403），不能压扁成一个 Optional。
        return row == null ? HomeSchool.missing() : new HomeSchool(true, row.value1());
    }
}
