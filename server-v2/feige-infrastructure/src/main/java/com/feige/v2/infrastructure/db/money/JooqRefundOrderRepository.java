package com.feige.v2.infrastructure.db.money;

import static com.feige.v2.infrastructure.db.money.MoneyValues.bytes;
import static com.feige.v2.infrastructure.db.money.MoneyValues.id;
import static com.feige.v2.infrastructure.db.money.MoneyValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireColumn;
import static com.feige.v2.infrastructure.db.money.MoneyValues.requireInstant;
import static com.feige.v2.infrastructure.db.money.MoneyValues.utc;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.payment.RefundState;
import com.feige.v2.money.port.RefundOrderRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code refund_order} 的 jOOQ 仓储。
 *
 * <p>幂等防线是 {@code uk_refund_business_event}。聚合本身携带三个派生幂等键
 * （{@code refund:<id>:reserve/payout/restore}），行级幂等键取其公共前缀
 * {@code refund:<refundId>}：同一退款单只可能被受理一次，重复 insert 在这里被唯一键挡下并
 * 落到稳定 409；三段资金事实的幂等由账本的 {@code business_event_id} 唯一键承担。
 *
 * <p>超付防线不在这里：{@code (paymentOrderId, clientRequestId)} 的唯一性经由命令幂等与
 * {@code PaymentOrder#recordRefundSettled} 的版本 CAS 保证（端口契约注释），本仓储只负责
 * 退款单自身状态机的条件迁移。
 */
public final class JooqRefundOrderRepository implements RefundOrderRepository {

    /** 在途退款唯一索引（V53 生成列）：1062 点名它才是"并发受理被闸门拒绝"，不是任意重复键。 */
    private static final String UK_REFUND_INFLIGHT = "uk_refund_inflight";

    private static final Table<?> REFUND = table(name("refund_order"));
    private static final Table<?> PAYMENT = table(name("payment_order"));

    private static final Field<Long> PAYMENT_TENANT = field(name("payment_order", "tenant_id"), Long.class);
    private static final Field<byte[]> PAYMENT_ID = field(name("payment_order", "id"), byte[].class);
    private static final Field<byte[]> PAYMENT_USER_ID = field(name("payment_order", "user_id"), byte[].class);
    private static final Field<byte[]> ID = field(name("refund_order", "id"), byte[].class);
    private static final Field<Long> TENANT = field(name("refund_order", "tenant_id"), Long.class);
    private static final Field<byte[]> PAYMENT_ORDER_ID =
            field(name("refund_order", "payment_order_id"), byte[].class);
    private static final Field<Long> AMOUNT_MINOR = field(name("refund_order", "amount_minor"), Long.class);
    private static final Field<String> CURRENCY = field(name("refund_order", "currency"), String.class);
    private static final Field<String> STATE = field(name("refund_order", "state"), String.class);
    private static final Field<String> REASON = field(name("refund_order", "reason"), String.class);
    private static final Field<String> BUSINESS_EVENT_ID =
            field(name("refund_order", "business_event_id"), String.class);
    private static final Field<String> CHANNEL_REFUND_ID =
            field(name("refund_order", "channel_refund_id"), String.class);
    private static final Field<java.time.LocalDateTime> SUCCEEDED_AT =
            field(name("refund_order", "succeeded_at"), java.time.LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("refund_order", "version"), Long.class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("refund_order", "created_at"), java.time.LocalDateTime.class);
    private static final Field<byte[]> FUNDING_ACCOUNT_ID =
            field(name("refund_order", "funding_account_id"), byte[].class);
    private static final Field<String> CHANNEL = field(name("refund_order", "channel"), String.class);
    private static final Field<String> MERCHANT = field(name("refund_order", "merchant_id"), String.class);
    private static final Field<Integer> ATTEMPTS = field(name("refund_order", "attempts"), Integer.class);
    private static final Field<byte[]> COMPENSATION_CASE_ID =
            field(name("refund_order", "compensation_case_id"), byte[].class);
    private static final Field<String> TRACE_ID = field(name("refund_order", "trace_id"), String.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("refund_order", "updated_at"), java.time.LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT, PAYMENT_ORDER_ID, AMOUNT_MINOR, CURRENCY, STATE,
            CHANNEL_REFUND_ID, SUCCEEDED_AT, FUNDING_ACCOUNT_ID, CHANNEL, MERCHANT, ATTEMPTS, COMPENSATION_CASE_ID,
            TRACE_ID, CREATED_AT, UPDATED_AT, VERSION};

    private final DSLContext dsl;

    public JooqRefundOrderRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<RefundOrder> findById(PublicId refundId) {
        Objects.requireNonNull(refundId, "refundId");
        return fetchOne(ID.eq(UuidBytes.toBytes(refundId.uuid())));
    }

    @Override
    public Optional<RefundOrder> findByChannelRefundId(String channelRefundId) {
        if (channelRefundId == null || channelRefundId.isBlank()) {
            return Optional.empty();
        }
        return fetchOne(CHANNEL_REFUND_ID.eq(channelRefundId));
    }

    @Override
    public List<RefundOrder> findByPaymentOrder(PublicId paymentOrderId) {
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        return dsl.select(COLUMNS).from(REFUND)
                .where(PAYMENT_ORDER_ID.eq(UuidBytes.toBytes(paymentOrderId.uuid())))
                .orderBy(CREATED_AT, ID)
                .fetch(this::map);
    }

    @Override
    public Optional<RefundOrder> findLatestForPaymentOwner(long tenantId, PublicId userId,
                                                            PublicId paymentOrderId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        return dsl.select(COLUMNS).from(REFUND)
                .join(PAYMENT).on(PAYMENT_ID.eq(PAYMENT_ORDER_ID))
                .where(TENANT.eq(tenantId))
                .and(PAYMENT_TENANT.eq(tenantId))
                .and(PAYMENT_USER_ID.eq(UuidBytes.toBytes(userId.uuid())))
                .and(PAYMENT_ORDER_ID.eq(UuidBytes.toBytes(paymentOrderId.uuid())))
                .orderBy(CREATED_AT.desc(), ID.desc())
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public List<RefundOrder> findProcessingUpdatedBefore(java.time.Instant before, int limit) {
        Objects.requireNonNull(before, "before");
        if (limit < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("退款收敛扫描批次必须为正");
        }
        return dsl.select(COLUMNS).from(REFUND)
                .where(STATE.eq("PROCESSING"))
                .and(UPDATED_AT.le(utc(before)))
                .orderBy(UPDATED_AT, ID)
                .limit(limit)
                .fetch(this::map);
    }

    @Override
    public RefundOrder insert(RefundOrder refund) {
        Objects.requireNonNull(refund, "refund");
        try {
            dsl.insertInto(REFUND)
                    .set(ID, UuidBytes.toBytes(refund.refundId().uuid()))
                    .set(TENANT, refund.tenantId())
                    .set(PAYMENT_ORDER_ID, UuidBytes.toBytes(refund.paymentOrderId().uuid()))
                    .set(AMOUNT_MINOR, refund.amount().minor())
                    .set(CURRENCY, refund.amount().currency())
                    .set(STATE, refund.state().name())
                    .set(REASON, refundReason(refund))
                    .set(BUSINESS_EVENT_ID, "refund:" + refund.refundId().value())
                    .set(CHANNEL_REFUND_ID, refund.channelRefundId())
                    .set(SUCCEEDED_AT, utc(succeededAtOf(refund)))
                    .set(FUNDING_ACCOUNT_ID, UuidBytes.toBytes(refund.fundingAccountId().uuid()))
                    .set(CHANNEL, refund.channel().name())
                    .set(MERCHANT, refund.merchantId())
                    .set(ATTEMPTS, refund.attempts())
                    .set(COMPENSATION_CASE_ID, bytes(refund.compensationCaseId()))
                    .set(TRACE_ID, refund.traceId())
                    .set(VERSION, refund.version())
                    .set(CREATED_AT, utc(refund.createdAt()))
                    .set(UPDATED_AT, utc(refund.updatedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 只认数据库点名的裸键名：这张表 20 列，jOOQ 消息里 SQL 前缀就把 detail() 的
            // 300 字符窗口吃光，contains 文案匹配在这张表上恒为假（夹具改成同形后现红，§97）。
            if (MoneyValues.conflictsOn(ex, UK_REFUND_INFLIGHT)) {
                // 在途唯一（D-B15-004）：并发受理的输家在 DB 层被生成列唯一索引拒绝——
                // 与受理层在途闸门同一语义、同一错误码，客户端动作一致（带新幂等键稍后重试）。
                throw ErrorCode.PAYMENT_STATE_TRANSITION_DENIED.of("订单已有在途退款（并发受理被在途唯一约束拒绝）");
            }
            throw ErrorCode.CONFLICT.of("退款单 " + refund.refundId() + " 已存在："
                    + MoneyValues.conflictKey(ex));
        }
        return refund;
    }

    @Override
    public RefundOrder save(RefundOrder refund, long expectedVersion) {
        Objects.requireNonNull(refund, "refund");
        MoneyValues.requireNextVersion(refund.version(), expectedVersion + 1, "退款单", refund.refundId());
        int affected = dsl.update(REFUND)
                .set(STATE, refund.state().name())
                .set(CHANNEL_REFUND_ID, refund.channelRefundId())
                .set(SUCCEEDED_AT, utc(succeededAtOf(refund)))
                .set(ATTEMPTS, refund.attempts())
                .set(COMPENSATION_CASE_ID, bytes(refund.compensationCaseId()))
                .set(VERSION, expectedVersion + 1)
                .set(UPDATED_AT, utc(refund.updatedAt()))
                .where(ID.eq(UuidBytes.toBytes(refund.refundId().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("退款单 " + refund.refundId()
                    + " 乐观锁冲突：期望 version=" + expectedVersion + "（并发确认/失败只有一个赢家）");
        }
        return refund;
    }

    private Optional<RefundOrder> fetchOne(org.jooq.Condition condition) {
        return dsl.select(COLUMNS).from(REFUND)
                .where(condition)
                .limit(1)
                .fetch(this::map).stream().findFirst();
    }

    private RefundOrder map(Record row) {
        PublicId refundId = requireColumn(id(row.get(ID)), "id", "退款单", null);
        String currency = requireColumn(row.get(CURRENCY), "currency", "退款单", refundId);
        return RefundOrder.restore(refundId,
                requireColumn(row.get(TENANT), "tenant_id", "退款单", refundId),
                requireColumn(id(row.get(PAYMENT_ORDER_ID)), "payment_order_id", "退款单", refundId),
                requireColumn(id(row.get(FUNDING_ACCOUNT_ID)), "funding_account_id", "退款单", refundId),
                PaymentChannel.valueOf(requireColumn(row.get(CHANNEL), "channel", "退款单", refundId)),
                requireColumn(row.get(MERCHANT), "merchant_id", "退款单", refundId),
                Money.ofMinor(requireColumn(row.get(AMOUNT_MINOR), "amount_minor", "退款单", refundId), currency),
                RefundState.valueOf(requireColumn(row.get(STATE), "state", "退款单", refundId)),
                row.get(CHANNEL_REFUND_ID),
                row.get(REASON),
                requireColumn(row.get(ATTEMPTS), "attempts", "退款单", refundId),
                id(row.get(COMPENSATION_CASE_ID)),
                row.get(TRACE_ID),
                requireInstant(row.get(CREATED_AT), "created_at", "退款单", refundId),
                instant(row.get(UPDATED_AT)),
                requireColumn(row.get(VERSION), "version", "退款单", refundId));
    }

    private static Instant succeededAtOf(RefundOrder refund) {
        return refund.state() == RefundState.SUCCEEDED ? refund.updatedAt() : null;
    }

    private static Instant instant(java.time.LocalDateTime value) {
        return MoneyValues.instant(value);
    }

    private static String refundReason(RefundOrder refund) {
        // reason 列 NOT NULL：受理阶段聚合未携带原因文本时以状态占位，保持列约束不被空值击穿。
        return refund.failureReason() == null ? refund.state().name() : refund.failureReason();
    }
}
