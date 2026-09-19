package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.util.Arrays;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

import static org.jooq.impl.DSL.field;

/**
 * {@link JooqOrderNumberAllocator} 的断言：发号是单条原子 upsert（LAST_INSERT_ID 条件占号，
 * 禁 MAX+1），序号在同一会话内取回，格式含渠道前缀 + 租户 + 日期 + 8 位序号。
 */
class JooqOrderNumberAllocatorTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final TimeProvider time = () -> T0;
    private final JooqOrderNumberAllocator allocator = new JooqOrderNumberAllocator(db.dsl(), time);

    @Test
    @DisplayName("发号 = upsert 条件占号 + 会话内取回序号，格式 SH-<tenant>-<yyyyMMdd>-<8 位序号>")
    void allocateUsesConditionalCounterUptake() {
        db.enqueueUpdateCount(1);
        db.enqueueRows(new Field<?>[] {field("last_insert_id()", Long.class)}, new Object[] {1L});

        String orderNo = allocator.nextOrderNo(1001L, OrderNumberGenerator.Channel.SECONDHAND, T0);

        assertThat(db.statementCount()).isEqualTo(2);
        String allocate = db.executed().get(0).normalised();
        assertThat(allocate).startsWith("insert into `commerce_order_counter`");
        assertThat(allocate).contains("on duplicate key update");
        assertThat(allocate).contains("last_insert_id(`next_value` + ?)");
        assertThat(Arrays.asList(db.executed().get(0).bindings())).contains(1001L, "SECONDHAND", 1L);
        assertThat(db.executed().get(1).normalised()).contains("last_insert_id()");

        assertThat(orderNo).isEqualTo("SH-1001-20260919-00000001");
    }

    @Test
    @DisplayName("跑腿渠道走 ER 前缀；序号补零到 8 位")
    void errandChannelGetsErPrefixAndPaddedSequence() {
        db.enqueueUpdateCount(1);
        db.enqueueRows(new Field<?>[] {field("last_insert_id()", Long.class)}, new Object[] {123456789L});

        String orderNo = allocator.nextOrderNo(42L, OrderNumberGenerator.Channel.ERRAND, T0);

        assertThat(orderNo).isEqualTo("ER-42-20260919-123456789");
    }

    @Test
    @DisplayName("发号器没有返回序号（连接/会话异常）：响亮失败，绝不出空号")
    void missingSequenceFailsLoudly() {
        db.enqueueEmptySelect();

        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> allocator.nextOrderNo(1001L, OrderNumberGenerator.Channel.SECONDHAND, T0));
    }

    @Test
    @DisplayName("nextPublicId 交给 PublicId（UUIDv7），契约里永远不出现自增主键")
    void publicIdsStayUuidV7() {
        PublicId id = allocator.nextPublicId();
        assertThat(id.value()).as("UUIDv7 才能进 PublicId").hasSize(36);
        assertThat(id.value()).matches("[0-9a-f-]{36}");
        assertThat(id.value().charAt(14)).isEqualTo('7');
    }
}
