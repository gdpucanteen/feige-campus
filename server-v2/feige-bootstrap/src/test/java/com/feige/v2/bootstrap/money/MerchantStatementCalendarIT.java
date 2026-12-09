package com.feige.v2.bootstrap.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.feige.v2.bootstrap.event.MoneyJobDispatcher;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.money.JooqChannelStatementStore;
import com.feige.v2.infrastructure.db.money.JooqChannelStatementRepository;
import com.feige.v2.infrastructure.db.money.JooqMerchantStatementCalendar;
import com.feige.v2.infrastructure.db.money.JooqMoneyDurableJobRepository;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.money.application.MerchantStatementCalendar;
import com.feige.v2.money.application.MerchantStatementCalendar.DayState;
import com.feige.v2.money.application.MerchantStatementCalendar.Policy;
import com.feige.v2.money.application.MoneyDurableJobWorker;
import com.feige.v2.money.application.MoneyIdGenerator;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.ReconciliationApplicationService;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.StatementApplicationService;
import com.feige.v2.money.application.StatementApplicationService.StatementJobParams;
import com.feige.v2.money.config.MerchantRouting;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.AuditTrailPort;
import com.feige.v2.money.port.DurableJobPort.Kind;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.port.PaymentGatewayPort.StatementPage;
import com.feige.v2.money.port.PaymentOrderRepository;
import com.feige.v2.money.port.ReconciliationPort.ChannelStatementLine;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Tag("integration")
@Testcontainers
class MerchantStatementCalendarIT {
    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    @Test
    void importsAfterReleaseFromSyntheticGatewayAndKeepsRevisionsWithoutReplacingFacts() {
        var dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).isPositive();
        var dsl = V2TestSchemas.transactionalDsl(dataSource);
        var tx = new JooqUnitOfWork(dsl);
        var now = new AtomicReference<>(Instant.parse("2026-12-09T07:00:00Z"));
        TimeProvider time = now::get;
        var repository = new JooqMerchantStatementCalendar(dsl);
        var jobs = new JooqMoneyDurableJobRepository(dsl, time);
        var channel = PaymentChannel.WECHAT;
        long school = 7329L;
        String merchantId = "1900007329";
        var routing = new MerchantRouting(Map.of(school, Map.of(channel, merchantId)));
        var gateway = mock(PaymentGatewayPort.class);
        when(gateway.canImportStatements(channel)).thenReturn(true);
        var audit = mock(AuditTrailPort.class);
        var calendar = new MerchantStatementCalendar(routing, repository, gateway, true, audit, tx, time);
        var settings = new Policy(0, true, ZoneId.of("UTC"), LocalTime.of(8, 30), 2, 20, 40);
        assertThat(calendar.save(school, channel, settings, PublicId.random(), "调整日历").policy().version())
                .isEqualTo(1);
        assertThatThrownBy(() -> calendar.save(school, channel, settings, PublicId.random(), "旧版本"))
                .isInstanceOf(V2Exception.class);
        assertThat(calendar.routes(school + 1)).isEmpty();
        assertThat(calendar.routes(school).getFirst().merchantLabel()).isEqualTo("****7329");
        var date = LocalDate.parse("2026-12-08");
        assertThat(calendar.days(school, channel, date, date).getFirst().state()).isEqualTo(DayState.WAITING_RELEASE);
        assertThatThrownBy(() -> calendar.days(school + 1, channel, date, date)).isInstanceOf(V2Exception.class);

        var statements = new StatementApplicationService(gateway, new JooqChannelStatementStore(dsl, time),
                mock(PaymentOrderRepository.class), jobs, audit, MoneyPolicy.defaults(), tx, time,
                new MoneyIdGenerator(time, new SecureRandom()));
        statements.setStatementCalendar(calendar, repository);
        var worker = new MoneyDurableJobWorker(jobs, mock(PaymentApplicationService.class),
                mock(RefundApplicationService.class), statements, mock(ReconciliationApplicationService.class),
                MoneyPolicy.defaults(), time);
        var dispatcher = new MoneyJobDispatcher(worker, "calendar-test", 10, Duration.ofMinutes(1),
                routing, gateway, jobs, true, time, calendar);
        var providerLine = new ChannelStatementLine(channel, merchantId, date, null, "synthetic-card",
                Money.ofCnyMinor(900), true, Instant.parse("2026-12-08T16:00:00Z"));
        when(gateway.fetchStatement(channel, merchantId, date.minusDays(1), null))
                .thenReturn(new StatementPage(List.of(), null));
        when(gateway.fetchStatement(channel, merchantId, date, null))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE.of("synthetic outage"))
                .thenReturn(new StatementPage(List.of(providerLine), null));
        dispatcher.drainDueJobs();
        assertThat(calendar.days(school, channel, date.minusDays(1), date.minusDays(1)).getFirst().state())
                .isEqualTo(DayState.IMPORTED);
        var books = new JooqChannelStatementRepository(dsl,
                new CursorCodec("synthetic-statement-calendar-secret".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        Duration.ofMinutes(10)), time);
        assertThat(books.statementImported(school, channel, merchantId, date.minusDays(1))).isTrue();
        assertThat(books.statementImported(school + 1, channel, merchantId, date.minusDays(1))).isFalse();
        now.set(Instant.parse("2026-12-09T08:30:00Z"));
        dispatcher.drainDueJobs();
        var retrying = calendar.days(school, channel, date, date).getFirst();
        assertThat(retrying.state()).isEqualTo(DayState.RETRY);
        assertThat(retrying.job().runAfter()).isEqualTo(Instant.parse("2026-12-09T08:50:00Z"));
        now.set(retrying.job().runAfter());
        dispatcher.drainDueJobs();
        assertThat(calendar.days(school, channel, date, date).getFirst().state())
                .as("last error: %s", dsl.fetchValue("SELECT last_error FROM durable_job WHERE business_key=?",
                        calendar.merchant(school, channel).jobKey(date)))
                .isEqualTo(DayState.IMPORTED);
        verify(gateway).fetchStatement(channel, merchantId, date.minusDays(1), null);
        assertThat(dsl.fetchValue("SELECT COUNT(*) FROM durable_job WHERE job_type=?", Kind.IMPORT_CHANNEL_STATEMENT.name()))
                .isEqualTo(2L);

        var params = StatementJobParams.forImport(channel, merchantId, date, settings.zone(), settings.retryMinutes());
        assertThat(statements.importFromJob(school, params.encode(), null).importedLines()).isEqualTo(1);
        var revised = new ChannelStatementLine(channel, merchantId, date, null, "synthetic-card",
                Money.ofCnyMinor(800), true, providerLine.channelNotifiedAt());
        when(gateway.fetchStatement(channel, merchantId, date, null))
                .thenReturn(new StatementPage(List.of(revised), null));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> statements.importFromJob(school, params.encode(), null))
                    .isInstanceOf(V2Exception.class).hasMessageContaining("修订账单");
        }
        var revisedDay = calendar.days(school, channel, date, date).getFirst();
        assertThat(revisedDay.state()).isEqualTo(DayState.REVISED);
        assertThat(revisedDay.revisions()).isEqualTo(1);
        assertThat(dsl.fetchValue("SELECT amount_minor FROM channel_statement_row WHERE statement_date=?", date))
                .isEqualTo(900L);
        assertThatThrownBy(() -> statements.importFromJob(school + 1, params.encode(), null))
                .isInstanceOf(V2Exception.class);
        verify(audit, org.mockito.Mockito.atLeastOnce()).record(any());
    }
}
