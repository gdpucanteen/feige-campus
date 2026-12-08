package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.pageOf;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.port.DisputeQueueReadPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * 仲裁队列读实现：JOIN 出有仲裁行的订单，委托给 {@link JooqSecondhandOrderRepository} 的
 * 行映射器解出聚合。为避免重复实现解密，这里只拼 SQL 谓词，行映射复用订单仓储的私有静态方法
 * 通过包内可见方法暴露——直接在本类重复映射会让列顺序漂移时两处漏改。
 */
public final class JooqDisputeQueueReadPort implements DisputeQueueReadPort {

    private static final Table<?> ORDERS = table(name("secondhand_order"));
    private static final Table<?> ARBITRATIONS = table(name("secondhand_order_arbitration"));
    private static final Field<byte[]> ORDER_ID = field(name("secondhand_order", "id"), byte[].class);
    private static final Field<byte[]> DOC_ORDER_ID =
            field(name("secondhand_order_arbitration", "order_id"), byte[].class);
    private static final Field<byte[]> DOC_CIPHERTEXT =
            field(name("secondhand_order_arbitration", "arbitrations_ciphertext"), byte[].class);

    private final DSLContext dsl;
    private final JooqSecondhandOrderRepository orderRepository;

    public JooqDisputeQueueReadPort(DSLContext dsl, JooqSecondhandOrderRepository orderRepository) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.orderRepository = Objects.requireNonNull(orderRepository, "orderRepository");
    }

    @Override
    public CursorPage<SecondhandOrder> pageWithArbitrations(long tenantId, String cursor, int limit) {
        // 队列由校级管理员/财务运营读取：不带租户谓词会把邻校的订单号、买卖双方与仲裁主张一起下发。
        Condition predicate = DOC_CIPHERTEXT.isNotNull()
                .and(field(name("secondhand_order", "tenant_id"), Long.class).eq(tenantId));
        Condition condition = cursor == null || cursor.isBlank()
                ? predicate
                : predicate.and(ORDER_ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        List<SecondhandOrder> fetched = dsl.select(JooqSecondhandOrderRepository.orderColumns())
                .from(ORDERS)
                .leftJoin(ARBITRATIONS).on(DOC_ORDER_ID.eq(ORDER_ID))
                .where(condition)
                .orderBy(ORDER_ID.desc())
                .limit(limit + 1)
                .fetch(this::mapOrder);
        return pageOf(fetched, limit, order -> order.orderId().value());
    }

    @Override
    public Optional<SecondhandOrder> findOrder(PublicId orderId) {
        return orderRepository.findById(orderId);
    }

    private SecondhandOrder mapOrder(Record row) {
        return orderRepository.mapRow(row);
    }
}
