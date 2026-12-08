package com.feige.v2.infrastructure.db.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.payment.RefundState;

/**
 * {@link JooqRefundOrderRepository} 的关键断言：行级幂等键 refund:&lt;id&gt; 承担"同一退款单
 * 只受理一次"，状态迁移走版本 CAS。
 */
class JooqRefundOrderRepositoryTest {

    private static final long TENANT = 3301L;
    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final Field<?>[] COLUMNS = columns("id", "tenant_id", "payment_order_id", "amount_minor",
            "currency", "state", "channel_refund_id", "succeeded_at", "funding_account_id", "channel",
            "merchant_id", "attempts", "compensation_case_id", "trace_id", "created_at", "updated_at", "version");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqRefundOrderRepository repository = new JooqRefundOrderRepository(db.dsl());

    @Test
    @DisplayName("insert：business_event_id 列写 refund:<id>（三段资金幂等键的公共前缀）")
    void insertBindsRefundScopedBusinessEventId() {
        RefundOrder refund = newRefund();

        repository.insert(refund);

        assertThat(db.lastSql()).containsIgnoringCase("insert into `refund_order`");
        assertThat(db.lastBindings()).contains("refund:" + refund.refundId().value());
    }

    @Test
    @DisplayName("insert 撞唯一键：同一退款单重复受理落稳定 CONFLICT")
    void insertDuplicateConflicts() {
        db.enqueueDuplicateKey("uk_refund_business_event");

        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.insert(newRefund()), V2Exception.class);

        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("insert 撞在途唯一索引（D-B15-004）：并发受理输家落 PAYMENT_STATE_TRANSITION_DENIED")
    void insertInflightDuplicateDeniesTransition() {
        db.enqueueDuplicateKey("uk_refund_inflight");

        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.insert(newRefund()), V2Exception.class);

        assertThat(thrown.errorCode())
                .as("与受理层在途闸门同一语义，客户端动作一致（带新幂等键稍后重试）")
                .isEqualTo(ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("最新退款：租户、付款人和支付单条件下推，按创建时间与 ID 倒序且有界")
    void latestRefundIsOwnerScopedAndBounded() {
        PublicId paymentId = PublicId.random();
        PublicId userId = PublicId.random();

        assertThat(repository.findLatestForPaymentOwner(TENANT, userId, paymentId)).isEmpty();

        assertThat(db.lastSql()).containsIgnoringCase("join `payment_order`");
        assertThat(db.wherePart()).contains("`refund_order`.`tenant_id` = ?")
                .contains("`payment_order`.`tenant_id` = ?")
                .contains("`payment_order`.`user_id` = ?")
                .contains("`refund_order`.`payment_order_id` = ?");
        assertThat(db.lastSql()).containsIgnoringCase("order by `refund_order`.`created_at` desc")
                .containsIgnoringCase("`refund_order`.`id` desc")
                .containsIgnoringCase("limit ?");
        assertThat(db.lastBindings()).contains(TENANT, TENANT, UuidBytes.toBytes(userId.uuid()),
                UuidBytes.toBytes(paymentId.uuid()), 1L);
    }

    @Test
    @DisplayName("save：状态迁移（REQUESTED→PROCESSING）带版本 CAS，同时推进 attempts")
    void saveAdvancesStateWithCas() {
        RefundOrder refund = newRefund().processing(T0.plusSeconds(5));

        db.enqueueUpdateCount(1);
        RefundOrder saved = repository.save(refund, 0L);

        assertThat(saved.state()).isEqualTo(RefundState.PROCESSING);
        assertThat(saved.attempts()).isEqualTo(1);
        assertThat(db.wherePart()).contains("`version` = ?");
        assertThat(db.lastBindings()).contains(0L, 1L);

        db.enqueueUpdateCount(0);
        V2Exception thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> repository.save(refund, 0L), V2Exception.class);
        assertThat(thrown.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    private RefundOrder newRefund() {
        return RefundOrder.request(PublicId.random(), TENANT, PublicId.random(), PublicId.random(),
                PaymentChannel.WECHAT, "mch-1", Money.ofCnyMinor(800L), "trace-r", T0);
    }

    private static Field<?>[] columns(String... names) {
        return Arrays.stream(names).map(name -> field(name(name), Object.class)).toArray(Field<?>[]::new);
    }
}
