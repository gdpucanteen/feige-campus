package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.StateAxes;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link JooqStateMoveAudit} 的断言：五轴前后值整行落库、跑腿缺轴落 NULL、
 * 审计文本截断而结构化事实（to_version）永不丢。
 *
 * <p>绑定值顺序即 trade_order_move 列顺序：id, tenant_id, aggregate_type, aggregate_id, action,
 * order/payment/shipping/escrow/settlement 的 from/to, operator_id, operator_role, reason,
 * approval_ref, moved_at, to_version, trace_id。
 */
class JooqStateMoveAuditTest {

    private static final int ACTION = 4;
    private static final int ORDER_FROM = 5;
    private static final int ORDER_TO = 6;
    private static final int SHIPPING_FROM = 9;
    private static final int SHIPPING_TO = 10;
    private static final int ESCROW_FROM = 11;
    private static final int ESCROW_TO = 12;
    private static final int SETTLEMENT_FROM = 13;
    private static final int SETTLEMENT_TO = 14;
    private static final int OPERATOR_ROLE = 16;
    private static final int REASON = 17;
    private static final int APPROVAL_REF = 18;
    private static final int TO_VERSION = 20;
    private static final int TRACE_ID = 21;

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqStateMoveAudit audit = new JooqStateMoveAudit(db.dsl());

    @Test
    @DisplayName("二手迁移审计：五根轴的前后值、操作者、toVersion、traceId 全部落库，只追加不改写")
    void secondhandMoveRecordsAllFiveAxes() {
        PublicId orderId = PublicId.random();
        PublicId operator = PublicId.random();
        StateMove move = new StateMove("secondhand_order", orderId, 1001L, "secondhand.ship",
                "PAID", "SHIPPED", "PAID", "PAID", "NOT_SHIPPED", "SHIPPED", "HELD", "HELD",
                "NOT_SETTLED", "NOT_SETTLED", operator, ActorRole.STUDENT, "卖家发货", null,
                T0, 3L, "trace-1");

        audit.record(move);

        String sql = db.lastSql().toLowerCase(java.util.Locale.ROOT);
        assertThat(sql).startsWith("insert into `trade_order_move`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings).hasSize(22);
        assertThat((byte[]) bindings[3]).isEqualTo(UuidBytes.toBytes(orderId.uuid()));
        assertThat(bindings[ACTION]).isEqualTo("secondhand.ship");
        assertThat(bindings[ORDER_FROM]).isEqualTo("PAID");
        assertThat(bindings[ORDER_TO]).isEqualTo("SHIPPED");
        assertThat(bindings[SHIPPING_FROM]).isEqualTo("NOT_SHIPPED");
        assertThat(bindings[SHIPPING_TO]).isEqualTo("SHIPPED");
        assertThat(bindings[ESCROW_FROM]).isEqualTo("HELD");
        assertThat(bindings[SETTLEMENT_FROM]).isEqualTo("NOT_SETTLED");
        assertThat(bindings[SETTLEMENT_TO]).isEqualTo("NOT_SETTLED");
        assertThat((byte[]) bindings[15]).isEqualTo(UuidBytes.toBytes(operator.uuid()));
        assertThat(bindings[OPERATOR_ROLE]).isEqualTo("STUDENT");
        assertThat(bindings[REASON]).isEqualTo("卖家发货");
        assertThat(bindings[19]).isEqualTo(LocalDateTime.ofInstant(T0, ZoneOffset.UTC));
        assertThat(bindings[TO_VERSION]).isEqualTo(3L);
        assertThat(bindings[TRACE_ID]).isEqualTo("trace-1");
    }

    @Test
    @DisplayName("跑腿迁移审计：物流/担保两轴如实落 NULL（StateMove 允许缺轴），order/payment/settlement 三轴必填")
    void errandMoveLeavesUnmodeledAxesNull() {
        StateMove move = new StateMove("errand_order", PublicId.random(), 1001L, "errand.complete",
                "DELIVERED", "COMPLETED", "PAID", "PAID", null, null, null, null,
                "NOT_SETTLED", "SETTLEMENT_REQUESTED", PublicId.random(), ActorRole.FINANCE_OPERATOR,
                "用户确认完成", "timeout:AUTO_COMPLETE", T0, 5L, null);

        audit.record(move);

        Object[] bindings = db.lastBindings();
        assertThat(bindings[SHIPPING_FROM]).isNull();
        assertThat(bindings[SHIPPING_TO]).isNull();
        assertThat(bindings[ESCROW_FROM]).isNull();
        assertThat(bindings[ESCROW_TO]).isNull();
        assertThat(bindings[SETTLEMENT_FROM]).isEqualTo("NOT_SETTLED");
        assertThat(bindings[SETTLEMENT_TO]).isEqualTo("SETTLEMENT_REQUESTED");
        assertThat(bindings[OPERATOR_ROLE]).isEqualTo("FINANCE_OPERATOR");
        assertThat(bindings[APPROVAL_REF]).isEqualTo("timeout:AUTO_COMPLETE");
        assertThat(bindings[TO_VERSION]).isEqualTo(5L);
        assertThat(bindings[TRACE_ID]).isNull();
    }

    @Test
    @DisplayName("审计文本超宽截断而不是失败：动作/原因/审批引用/traceId；to_version 永不丢")
    void oversizedTextsAreTruncated() {
        StateMove move = new StateMove("secondhand_order", PublicId.random(), 1001L, "a".repeat(80),
                "PAID", "CANCELLED", "PAID", "PAID", "NOT_SHIPPED", "NOT_SHIPPED", "HELD", "HELD",
                "NOT_SETTLED", "NOT_SETTLED", PublicId.random(), ActorRole.SCHOOL_ADMIN, "r".repeat(600),
                "p".repeat(200), T0, 9L, "t".repeat(90));

        audit.record(move);

        Object[] bindings = db.lastBindings();
        assertThat((String) bindings[ACTION]).hasSize(64);
        assertThat((String) bindings[REASON]).hasSize(512);
        assertThat((String) bindings[APPROVAL_REF]).hasSize(128);
        assertThat((String) bindings[TRACE_ID]).hasSize(64);
        assertThat(bindings[TO_VERSION]).isEqualTo(9L);
    }

    @Test
    @DisplayName("StateMove.of 的工厂路径与适配器衔接：审计值直接取自状态轴快照而不是调用方口述")
    void factoryProducedMoveIsRecorded() {
        PublicId orderId = PublicId.random();
        AxesSnapshot before = new AxesSnapshot(orderId, 1001L, 2L, "PAID", "PAID", "NOT_SHIPPED");
        AxesSnapshot after = new AxesSnapshot(orderId, 1001L, 3L, "SHIPPED", "PAID", "SHIPPED");
        StateMove move = StateMove.of("secondhand.ship", before, after,
                new Supervision(PublicId.random(), ActorRole.STUDENT, "卖家发货", null, T0), "trace-2");

        audit.record(move);

        Object[] bindings = db.lastBindings();
        assertThat(bindings[1]).isEqualTo(1001L);
        assertThat(bindings[2]).isEqualTo("secondhand_order");
        assertThat(bindings[ORDER_FROM]).isEqualTo("PAID");
        assertThat(bindings[ORDER_TO]).isEqualTo("SHIPPED");
        assertThat(bindings[SHIPPING_FROM]).isEqualTo("NOT_SHIPPED");
        assertThat(bindings[SHIPPING_TO]).isEqualTo("SHIPPED");
        assertThat(bindings[TO_VERSION]).isEqualTo(3L);
        assertThat(bindings[TRACE_ID]).isEqualTo("trace-2");
    }

    @Test
    @DisplayName("history：按租户+订单读时间线，moved_at/id 升序，整行映射回 StateMove（含缺轴 NULL）")
    void historyReadsMovesInOrder() {
        PublicId orderId = PublicId.random();
        PublicId operator = PublicId.random();
        Field<?>[] columns = {
                field(name("aggregate_type"), String.class), field(name("aggregate_id"), byte[].class),
                field(name("action"), String.class), field(name("order_state_from"), String.class),
                field(name("order_state_to"), String.class), field(name("payment_state_from"), String.class),
                field(name("payment_state_to"), String.class), field(name("shipping_state_from"), String.class),
                field(name("shipping_state_to"), String.class), field(name("escrow_state_from"), String.class),
                field(name("escrow_state_to"), String.class), field(name("settlement_state_from"), String.class),
                field(name("settlement_state_to"), String.class), field(name("operator_id"), byte[].class),
                field(name("operator_role"), String.class), field(name("reason"), String.class),
                field(name("approval_ref"), String.class), field(name("moved_at"), LocalDateTime.class),
                field(name("to_version"), Long.class), field(name("trace_id"), String.class)};
        Object[] row = {"secondhand_order", UuidBytes.toBytes(orderId.uuid()), "secondhand.ship",
                "PAID", "SHIPPED", "PAID", "PAID", "NOT_SHIPPED", "SHIPPED", "HELD", "HELD",
                "NOT_SETTLED", "NOT_SETTLED", UuidBytes.toBytes(operator.uuid()), "STUDENT", "卖家发货",
                null, LocalDateTime.ofInstant(T0, ZoneOffset.UTC), 3L, "trace-1"};
        db.enqueueRows(columns, row);

        List<StateMove> moves = audit.history(1001L, orderId);

        assertThat(moves).hasSize(1);
        StateMove move = moves.get(0);
        assertThat(move.action()).isEqualTo("secondhand.ship");
        assertThat(move.orderStateFrom()).isEqualTo("PAID");
        assertThat(move.orderStateTo()).isEqualTo("SHIPPED");
        assertThat(move.operatorId()).isEqualTo(operator);
        assertThat(move.operatorRole()).isEqualTo(ActorRole.STUDENT);
        assertThat(move.reason()).isEqualTo("卖家发货");
        assertThat(move.toVersion()).isEqualTo(3L);
        assertThat(move.traceId()).isEqualTo("trace-1");
        String sql = db.last().normalised();
        assertThat(sql).contains("`tenant_id` = ?").contains("`aggregate_id` = ?")
                .contains("`moved_at`").contains("limit ?");
    }

    /** StateAxes 的最小测试实现（生产侧由 SecondhandOrder/ErrandOrder 实现）。 */
    private record AxesSnapshot(PublicId aggregateId, long tenantId, long version, String order, String payment,
                                String shipping) implements StateAxes {

        @Override
        public String aggregateType() {
            return "secondhand_order";
        }

        @Override
        public java.util.Map<String, String> axes() {
            return java.util.Map.of(StateAxes.AXIS_ORDER, order, StateAxes.AXIS_PAYMENT, payment,
                    StateAxes.AXIS_SHIPPING, shipping, StateAxes.AXIS_ESCROW, "HELD",
                    StateAxes.AXIS_SETTLEMENT, "NOT_SETTLED");
        }
    }
}
