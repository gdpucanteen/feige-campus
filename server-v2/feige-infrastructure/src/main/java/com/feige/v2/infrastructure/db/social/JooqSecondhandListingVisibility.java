package com.feige.v2.infrastructure.db.social;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.table;

import java.util.Objects;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.SecondhandListingVisibilityPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * 二手商品可见性闸（V65 批次）：收藏夹 LISTING 条目的读路径直读 {@code secondhand_listing}。
 *
 * <p>跨上下文只读直连（与 {@code JooqPaymentQuery} 读资金事实表同一纪律）：交易事实的写入方
 * 是交易域，本类绝不回写。可见口径与商品浏览完全一致——同租户 + {@code ON_SALE} + 未软删，
 * 走 {@code idx_listing_tenant (tenant_id, state, id)} 前缀，单行 EXISTS，不取聚合列。
 */
public final class JooqSecondhandListingVisibility implements SecondhandListingVisibilityPort {

    private static final Table<?> LISTINGS = table(name("secondhand_listing"));

    private static final Field<byte[]> ID = field(name("secondhand_listing", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("secondhand_listing", "tenant_id"), Long.class);
    private static final Field<String> STATE = field(name("secondhand_listing", "state"), String.class);
    private static final Field<java.time.LocalDateTime> DELETED_AT =
            field(name("secondhand_listing", "deleted_at"), java.time.LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandListingVisibility(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public boolean visibleInTenant(long tenantId, PublicId listingId) {
        Objects.requireNonNull(listingId, "listingId");
        return dsl.fetchExists(selectOne().from(LISTINGS)
                .where(ID.eq(UuidBytes.toBytes(listingId.uuid())))
                .and(TENANT_ID.eq(tenantId))
                .and(STATE.eq("ON_SALE"))
                .and(DELETED_AT.isNull()));
    }
}
