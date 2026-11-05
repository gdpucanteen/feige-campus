package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.money.JooqSettlementRepository;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.testutil.V2TestSchemas;

/**
 * P0-04 真库集成：渠道受理事实（channel_ref / channel_accepted_at）与 PAYOUT_ACCEPTED / STUCK
 * 状态必须真的落在 {@code settlement_record} 上，并能被提现队列按新状态读回。
 *
 * <p>为什么必须有真库这一级：领域层把字段置上之后，INSERT/UPDATE 少写一列、map 少读一列，
 * 内存替身都照不出来——重启后"渠道已受理"的证据消失，旧逻辑就会把冻结额解冻成可再提余额。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("P0-04 出款受理事实（真库）：渠道单号/受理时刻/新状态往返")
class SettlementChannelAcceptanceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 9801L;
    private static final byte[] CURSOR_SECRET = "settlement-channel-it-cursor-0123456".getBytes();
    private static final Instant T0 = Instant.parse("2026-10-05T09:00:00Z");

    private static JdbcTemplate jdbc;
    private static JooqSettlementRepository settlements;

    @BeforeAll
    static void wire() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        settlements = new JooqSettlementRepository(DSL.using(dataSource, SQLDialect.MYSQL),
                new CursorCodec(CURSOR_SECRET, Duration.ofMinutes(30)), TimeProvider.fixed(T0));
    }

    private static SettlementRecord requestedWithdrawal(String tag) {
        PublicId withdrawalId = PublicId.random();
        SettlementCommand command = new SettlementCommand("withdrawal:" + withdrawalId + ":payout",
                SettlementCommand.SettlementKind.WITHDRAWAL, withdrawalId, "withdrawal", TENANT,
                PublicId.random(), null, Money.ofMinor(1_000, "CNY"), T0, "trace-" + tag);
        return settlements.insert(SettlementRecord.request(command, withdrawalId, PublicId.random(), T0));
    }

    private static Object column(PublicId id, String column) {
        return jdbc.queryForObject("select " + column + " from settlement_record where id = ?", Object.class,
                UuidBytes.toBytes(id.value()));
    }

    @Test
    @DisplayName("受理：PAYOUT_ACCEPTED + 渠道单号 + 受理时刻落库并可回读；队列按新状态可筛")
    void acceptanceFactsRoundTrip() {
        SettlementRecord pending = requestedWithdrawal("accept");
        PublicId id = pending.settlementId();

        SettlementRecord accepted = settlements.save(pending.acceptedByChannel("batch-CH-1", T0.plusSeconds(30)),
                pending.expectedVersion());

        assertThat(accepted.state()).isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);
        SettlementRecord reloaded = settlements.findById(id).orElseThrow();
        assertThat(reloaded.state()).isEqualTo(SettlementRecord.State.PAYOUT_ACCEPTED);
        assertThat(reloaded.channelRef()).isEqualTo("batch-CH-1");
        assertThat(reloaded.channelAcceptedAt()).isEqualTo(T0.plusSeconds(30));
        assertThat(reloaded.channelAccepted()).isTrue();
        // 物理列：不是映射层自说自话
        assertThat(String.valueOf(column(id, "channel_ref"))).isEqualTo("batch-CH-1");
        assertThat(column(id, "channel_accepted_at")).isNotNull();

        assertThat(settlements.findWithdrawalsByTenant(TENANT, null, 10,
                Set.of(SettlementRecord.State.PAYOUT_ACCEPTED)).items())
                .extracting(SettlementRecord::settlementId).contains(id);
        assertThat(settlements.findWithdrawalsByTenant(TENANT, null, 10,
                Set.of(SettlementRecord.State.PENDING)).items())
                .as("受理后不再出现在 PENDING 队列").isEmpty();
    }

    @Test
    @DisplayName("受理后超时转 STUCK：状态与原因落库，渠道受理事实保持")
    void stuckAfterAcceptanceRoundTrip() {
        SettlementRecord pending = requestedWithdrawal("stuck");
        PublicId id = pending.settlementId();
        SettlementRecord accepted = settlements.save(pending.acceptedByChannel("batch-CH-2", T0.plusSeconds(30)),
                pending.expectedVersion());

        SettlementRecord stuck = settlements.save(
                accepted.stuck("对账超时转人工核实", T0.plusSeconds(7_500)), accepted.expectedVersion());

        SettlementRecord reloaded = settlements.findById(id).orElseThrow();
        assertThat(reloaded.state()).isEqualTo(SettlementRecord.State.STUCK);
        assertThat(reloaded.failureReason()).isEqualTo("对账超时转人工核实");
        assertThat(reloaded.channelRef()).isEqualTo("batch-CH-2");
        assertThat(reloaded.channelAcceptedAt()).isEqualTo(T0.plusSeconds(30));
        assertThat(String.valueOf(column(id, "state"))).isEqualTo("STUCK");
    }
}
