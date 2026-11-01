package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.Objects;

import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

/**
 * {@link AuditTrailPort} 的落地：{@link StateMove} 追加写 {@code trade_order_move}（append-only）。
 *
 * <p>五根状态轴的前后值全部保留，使"发货后为什么被退款""这笔放款谁批的"直接由表回答。
 * 跑腿订单不建模物流/担保两轴（{@code StateMove.axes()} 只给三轴），对应列落 NULL——
 * {@code StateMove} 构造器已强制 order/payment/settlement 三轴非空，适配器只负责如实转写。
 *
 * <p>超长审计文本按"截断而不是失败"处理（审计行缺失的代价远大于文本被截），
 * 但 {@code to_version}、聚合 ID、操作者这类结构化事实永不截断。
 * 本写入必须与聚合的 CAS 更新同事务（应用层编排），否则出现状态已变、审计缺失的窗口。
 */
public final class JooqStateMoveAudit implements AuditTrailPort {

    private static final Table<?> MOVES = table(name("trade_order_move"));

    private static final Field<byte[]> ID = field(name("trade_order_move", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("trade_order_move", "tenant_id"), Long.class);
    private static final Field<String> AGGREGATE_TYPE =
            field(name("trade_order_move", "aggregate_type"), String.class);
    private static final Field<byte[]> AGGREGATE_ID =
            field(name("trade_order_move", "aggregate_id"), byte[].class);
    private static final Field<String> ACTION = field(name("trade_order_move", "action"), String.class);
    private static final Field<String> ORDER_STATE_FROM =
            field(name("trade_order_move", "order_state_from"), String.class);
    private static final Field<String> ORDER_STATE_TO =
            field(name("trade_order_move", "order_state_to"), String.class);
    private static final Field<String> PAYMENT_STATE_FROM =
            field(name("trade_order_move", "payment_state_from"), String.class);
    private static final Field<String> PAYMENT_STATE_TO =
            field(name("trade_order_move", "payment_state_to"), String.class);
    private static final Field<String> SHIPPING_STATE_FROM =
            field(name("trade_order_move", "shipping_state_from"), String.class);
    private static final Field<String> SHIPPING_STATE_TO =
            field(name("trade_order_move", "shipping_state_to"), String.class);
    private static final Field<String> ESCROW_STATE_FROM =
            field(name("trade_order_move", "escrow_state_from"), String.class);
    private static final Field<String> ESCROW_STATE_TO =
            field(name("trade_order_move", "escrow_state_to"), String.class);
    private static final Field<String> SETTLEMENT_STATE_FROM =
            field(name("trade_order_move", "settlement_state_from"), String.class);
    private static final Field<String> SETTLEMENT_STATE_TO =
            field(name("trade_order_move", "settlement_state_to"), String.class);
    private static final Field<byte[]> OPERATOR_ID = field(name("trade_order_move", "operator_id"), byte[].class);
    private static final Field<String> OPERATOR_ROLE =
            field(name("trade_order_move", "operator_role"), String.class);
    private static final Field<String> REASON = field(name("trade_order_move", "reason"), String.class);
    private static final Field<String> APPROVAL_REF =
            field(name("trade_order_move", "approval_ref"), String.class);
    private static final Field<java.time.LocalDateTime> MOVED_AT =
            field(name("trade_order_move", "moved_at"), java.time.LocalDateTime.class);
    private static final Field<Long> TO_VERSION = field(name("trade_order_move", "to_version"), Long.class);
    private static final Field<String> TRACE_ID = field(name("trade_order_move", "trace_id"), String.class);

    private static final int AGGREGATE_TYPE_WIDTH = 32;
    private static final int ACTION_WIDTH = 64;
    private static final int REASON_WIDTH = 512;
    private static final int APPROVAL_WIDTH = 128;
    private static final int TRACE_WIDTH = 64;
    /** 管理端订单时间线一次最多回放 200 步：状态机本身的状态迁移远低于这个量级。 */
    private static final int HISTORY_LIMIT = 200;

    private static final Field<?>[] COLUMNS = {AGGREGATE_TYPE, AGGREGATE_ID, ACTION,
            ORDER_STATE_FROM, ORDER_STATE_TO, PAYMENT_STATE_FROM, PAYMENT_STATE_TO,
            SHIPPING_STATE_FROM, SHIPPING_STATE_TO, ESCROW_STATE_FROM, ESCROW_STATE_TO,
            SETTLEMENT_STATE_FROM, SETTLEMENT_STATE_TO, OPERATOR_ID, OPERATOR_ROLE, REASON, APPROVAL_REF,
            MOVED_AT, TO_VERSION, TRACE_ID};

    private final DSLContext dsl;

    public JooqStateMoveAudit(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void record(StateMove move) {
        Objects.requireNonNull(move, "move");
        dsl.insertInto(MOVES)
                .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                .set(TENANT_ID, move.tenantId())
                .set(AGGREGATE_TYPE, CommerceValues.truncate(move.aggregateType(), AGGREGATE_TYPE_WIDTH))
                .set(AGGREGATE_ID, UuidBytes.toBytes(move.aggregateId().uuid()))
                .set(ACTION, CommerceValues.truncate(move.action(), ACTION_WIDTH))
                .set(ORDER_STATE_FROM, move.orderStateFrom())
                .set(ORDER_STATE_TO, move.orderStateTo())
                .set(PAYMENT_STATE_FROM, move.paymentStateFrom())
                .set(PAYMENT_STATE_TO, move.paymentStateTo())
                .set(SHIPPING_STATE_FROM, move.shippingStateFrom())
                .set(SHIPPING_STATE_TO, move.shippingStateTo())
                .set(ESCROW_STATE_FROM, move.escrowStateFrom())
                .set(ESCROW_STATE_TO, move.escrowStateTo())
                .set(SETTLEMENT_STATE_FROM, move.settlementStateFrom())
                .set(SETTLEMENT_STATE_TO, move.settlementStateTo())
                .set(OPERATOR_ID, UuidBytes.toBytes(move.operatorId().uuid()))
                .set(OPERATOR_ROLE, move.operatorRole().name())
                .set(REASON, CommerceValues.truncate(move.reason(), REASON_WIDTH))
                .set(APPROVAL_REF, CommerceValues.truncate(move.approvalRef(), APPROVAL_WIDTH))
                .set(MOVED_AT, CommerceValues.utc(move.at()))
                .set(TO_VERSION, move.toVersion())
                .set(TRACE_ID, CommerceValues.truncate(move.traceId(), TRACE_WIDTH))
                .execute();
    }

    @Override
    public java.util.List<StateMove> history(long tenantId, PublicId aggregateId) {
        Objects.requireNonNull(aggregateId, "aggregateId");
        return dsl.select(COLUMNS).from(MOVES)
                .where(TENANT_ID.eq(tenantId))
                .and(AGGREGATE_ID.eq(UuidBytes.toBytes(aggregateId.uuid())))
                .orderBy(MOVED_AT.asc(), ID.asc())
                .limit(HISTORY_LIMIT)
                .fetch(row -> new StateMove(
                        row.get(AGGREGATE_TYPE),
                        CommerceValues.id(row.get(AGGREGATE_ID)),
                        tenantId,
                        row.get(ACTION),
                        row.get(ORDER_STATE_FROM),
                        row.get(ORDER_STATE_TO),
                        row.get(PAYMENT_STATE_FROM),
                        row.get(PAYMENT_STATE_TO),
                        row.get(SHIPPING_STATE_FROM),
                        row.get(SHIPPING_STATE_TO),
                        row.get(ESCROW_STATE_FROM),
                        row.get(ESCROW_STATE_TO),
                        row.get(SETTLEMENT_STATE_FROM),
                        row.get(SETTLEMENT_STATE_TO),
                        CommerceValues.id(row.get(OPERATOR_ID)),
                        com.feige.v2.contracts.tenant.ActorRole.valueOf(row.get(OPERATOR_ROLE)),
                        row.get(REASON),
                        row.get(APPROVAL_REF),
                        CommerceValues.instant(row.get(MOVED_AT)),
                        row.get(TO_VERSION),
                        row.get(TRACE_ID)));
    }
}
