package com.feige.v2.bootstrap.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.commerce.JooqErrandOrderRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class ErrandRescueRiskQueueIT {
    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    private static final Instant NOW = Instant.parse("2026-10-01T10:09:00.123456Z");

    @Test
    void unresolvedBusinessRiskRemainsVisibleBeforeAndAfterTaskClosure() {
        var source = V2TestSchemas.dataSource(MYSQL);
        V2TestSchemas.migrate(source);
        var dsl = DSL.using(source, SQLDialect.MYSQL);
        var orders = new JooqErrandOrderRepository(dsl);
        var id = seedPaid(dsl, 9231L);
        seedPaid(dsl, 9232L);

        assertThat(orders.findRescueQueue(9231L, null, null, 20, NOW, java.time.Duration.ofMinutes(10)).items())
                .extracting(order -> order.orderId()).containsExactly(id);
        var key = UuidBytes.toBytes(id.uuid());
        var task = UuidBytes.toBytes(PublicId.random().uuid());
        dsl.execute("""
                INSERT INTO errand_sla_task(id,tenant_id,order_id,kind,layer,status,result,
                    created_by,created_at,updated_at)
                VALUES (?,9231,?,'ACCEPT_OVERDUE','WARN','DONE','contacted; awaiting rider',?,?,?)
                """, task, key, key, utc(NOW), utc(NOW));
        assertThat(orders.findRescueQueue(9231L, null, null, 20, NOW, java.time.Duration.ofMinutes(10)).items())
                .extracting(order -> order.orderId()).containsExactly(id);

        // 真实接单解除待接风险，历史 DONE 任务不能让已解除的风险继续占队列。
        dsl.execute("UPDATE errand_order SET order_state='ACCEPTED',rider_id=?,accepted_at=? WHERE id=?",
                key, utc(NOW), key);
        assertThat(orders.findRescueQueue(9231L, null, null, 20, NOW, java.time.Duration.ofMinutes(10)).items()).isEmpty();

        // 领域/人工阻断独立存在，任务或其他风险解除不得把它清空。
        dsl.execute("UPDATE errand_order SET auto_completion_block_reason='MANUAL_HOLD' WHERE id=?", key);
        assertThat(orders.findRescueQueue(9231L, null, null, 20, NOW, java.time.Duration.ofMinutes(10)).items())
                .extracting(order -> order.blockReason().name()).containsExactly("MANUAL_HOLD");

        dsl.execute("UPDATE errand_order SET auto_completion_block_reason='NONE' WHERE id=?", key);
        var foreignTask = UuidBytes.toBytes(PublicId.random().uuid());
        dsl.execute("""
                INSERT INTO errand_sla_task(id,tenant_id,order_id,kind,layer,status,
                    created_by,created_at,updated_at)
                VALUES (?,9232,?,'CUSTOM','WARN','OPEN',?,?,?)
                """, foreignTask, key, key, utc(NOW), utc(NOW));
        assertThat(orders.findRescueQueue(9231L, null, null, 20, NOW, java.time.Duration.ofMinutes(10)).items())
                .as("别校错误关联的 OPEN 任务不得把本校无风险订单加入队列").isEmpty();
        var manualTask = UuidBytes.toBytes(PublicId.random().uuid());
        dsl.execute("""
                INSERT INTO errand_sla_task(id,tenant_id,order_id,kind,layer,status,
                    created_by,created_at,updated_at)
                VALUES (?,9231,?,'CUSTOM','WARN','OPEN',?,?,?)
                """, manualTask, key, key, utc(NOW), utc(NOW));
        assertThat(orders.findRescueQueue(9231L, null, null, 20, NOW, java.time.Duration.ofMinutes(10)).items())
                .extracting(order -> order.orderId()).containsExactly(id);
        dsl.execute("UPDATE errand_sla_task SET status='DONE',result='manual follow-up completed' WHERE id=?", manualTask);
        assertThat(orders.findRescueQueue(9231L, null, null, 20, NOW, java.time.Duration.ofMinutes(10)).items()).isEmpty();
    }

    private static PublicId seedPaid(DSLContext dsl, long tenant) {
        var id = PublicId.random();
        var key = UuidBytes.toBytes(id.uuid());
        var paid = utc(NOW.minusSeconds(540));
        dsl.execute("""
                INSERT INTO errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                    distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,
                    payer_account_id,holding_account_id,currency,pickup_point,deliver_to_point,order_state,
                    payment_state,settlement_state,paid_at,accept_window_minutes,version,created_at,updated_at)
                VALUES (?,?,?,?,?,1,800,?,?,'DELIVERY',100,100,?,?,'CNY','a','b','PAID','PAID',
                    'NOT_SETTLED',?,10,1,?,?)
                """, key, tenant, id.value(), key, key, paid, paid.plusHours(4), key, key, paid, paid, paid);
        return id;
    }

    private static LocalDateTime utc(Instant time) {
        return LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }
}
