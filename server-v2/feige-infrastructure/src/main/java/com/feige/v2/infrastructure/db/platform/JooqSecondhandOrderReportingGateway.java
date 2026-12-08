package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.port.SecondhandOrderReportingGateway;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

public final class JooqSecondhandOrderReportingGateway implements SecondhandOrderReportingGateway {
    private static final Table<?> ORDERS = table(name("secondhand_order"));
    private static final Field<Long> SCHOOL = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Boolean> TEST_ORDER = field(name("reporting_test_order"), Boolean.class);
    private static final Field<Long> VERSION = field(name("reporting_version"), Long.class);

    private final DSLContext dsl;
    private final IdempotentCommandRepository commands;

    public JooqSecondhandOrderReportingGateway(DSLContext dsl, IdempotentCommandRepository commands) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
        this.commands = java.util.Objects.requireNonNull(commands, "commands");
    }

    @Override
    public Optional<Classification> find(long tenantId, PublicId orderId) {
        return dsl.select(TEST_ORDER, VERSION).from(ORDERS).where(scope(tenantId, orderId))
                .fetchOptional(row -> new Classification(row.value1(), row.value2()));
    }

    @Override
    public boolean compareAndSet(long tenantId, PublicId orderId, Classification expected, boolean testOrder) {
        return dsl.update(ORDERS).set(TEST_ORDER, testOrder).set(VERSION, VERSION.plus(1L))
                .where(scope(tenantId, orderId)).and(VERSION.eq(expected.version())).and(TEST_ORDER.eq(expected.testOrder()))
                .execute() == 1;
    }

    @Override
    public boolean claim(String key, PublicId actor, long school, PublicId order, String fingerprint, Instant now) {
        if (commands.tryClaim(new IdempotentCommandRepository.Claim(key, actor, school, ACTION, order,
                now, null, fingerprint))) {
            return true;
        }
        var previous = commands.lookup(key)
                .orElseThrow(() -> ErrorCode.CONFLICT.of("订单统计分类正在处理"));
        if (!fingerprint.equals(previous.requestFingerprint())) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("同一个幂等键已用于另一项分类请求");
        }
        if (!previous.completed()) {
            throw ErrorCode.CONFLICT.of("订单统计分类正在处理");
        }
        return false;
    }

    @Override
    public void complete(String key, PublicId order, Instant now) {
        commands.complete(key, order, now);
    }

    private static Condition scope(long tenantId, PublicId orderId) {
        return SCHOOL.eq(tenantId).and(ID.eq(UuidBytes.toBytes(orderId.uuid())));
    }
}
