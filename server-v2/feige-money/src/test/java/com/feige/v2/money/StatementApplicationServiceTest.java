package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.MERCHANT;
import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.config.MoneyPolicy;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.ReconciliationPort.ChannelStatementLine;
import com.feige.v2.money.support.MoneyWorld;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 渠道账单导入的对账对象发现（本地兜底侧）：
 *
 * <ul>
 *   <li><b>不截断</b>：本地当天收款订单按 {@code (paid_at, id)} keyset 分页拉全。旧实现只取
 *       {@code limit} 条，单租户单日收款超过 `statementPageSize` 时，超出部分永远不排对账——
 *       "渠道账单漏一单"这种最危险的差异因此永远发现不了；</li>
 *   <li><b>账单日按渠道口径（北京时间）切日</b>：微信/天阙的 bill_date 是北京时间自然日。
 *       旧实现按 UTC 切日，账单日 D 的窗口落在 [D 08:00, D+1 08:00)（CST），凌晨
 *       00:00–08:00 收款的订单会被漏掉（反向，D+1 凌晨的会被误算进 D 日）。</li>
 * </ul>
 */
@DisplayName("账单导入：本地收款对账对象的完整性（分页 + 渠道时区）")
class StatementApplicationServiceTest {

    private static final PublicId BUYER = PublicId.random();

    @Test
    void otherStatementCannotConsumeTheReconcileJobForThisOrder() {
        MoneyWorld world = new MoneyWorld();
        LocalDate billingDay = LocalDate.of(2026, 10, 18);
        world.time.set(Instant.parse("2026-10-18T03:00:00Z"));
        PublicId wallet = world.userWallet(TENANT, BUYER).accountId();
        PaymentOrder order = world.paidTopUp(BUYER, wallet, 700);

        world.gateway.statementContains(List.of(new ChannelStatementLine(PaymentChannel.TIANQUE, "other-merchant",
                billingDay, order.orderId(), "unmatched-line", order.amount(), true, world.time.now())));
        assertThat(world.statements.importStatement(TENANT, PaymentChannel.TIANQUE, "other-merchant", billingDay,
                "different-channel").reconcilesQueued()).isZero();

        world.gateway.statementContains(List.of());
        assertThat(world.statements.importStatement(TENANT, PaymentChannel.WECHAT, "old-merchant", billingDay,
                "different-merchant").reconcilesQueued()).isZero();
        assertThat(world.statements.importStatement(TENANT, PaymentChannel.WECHAT, MERCHANT, billingDay,
                "matching-book").reconcilesQueued()).isEqualTo(1);
        assertThat(world.jobs.countOf(DurableJobPort.Kind.RECONCILE_PAYMENT_ORDER)).isEqualTo(1);
    }

    @Test
    @DisplayName("本地收款超过单页上限也全部排产对账（旧实现只排前 limit 条）")
    void pagesThroughAllLocallyPaidOrdersInsteadOfTruncating() {
        // statementPageSize=2：3 笔本地收款，旧实现只看到前 2 笔。
        MoneyPolicy smallPages = new MoneyPolicy(Duration.ofMinutes(30), Duration.ofMinutes(2), 3,
                Duration.ofSeconds(30), 100, 2, 200);
        MoneyWorld world = new MoneyWorld(smallPages);
        world.time.set(Instant.parse("2026-10-18T03:00:00Z")); // 北京时间 11:00
        PublicId wallet = world.userWallet(TENANT, BUYER).accountId();
        for (int i = 0; i < 3; i++) {
            world.paidTopUp(BUYER, wallet, 500L + i);
        }

        var result = world.statements.importStatement(TENANT, PaymentChannel.WECHAT, MERCHANT,
                LocalDate.of(2026, 10, 18), "trace-pagination");

        assertThat(result.reconcilesQueued()).as("3 笔本地收款必须全部进入对账").isEqualTo(3);
        assertThat(world.jobs.countOf(DurableJobPort.Kind.RECONCILE_PAYMENT_ORDER)).isEqualTo(3);
    }

    @Test
    @DisplayName("账单日按北京时间切日：CST 凌晨 01:00 的收款必须归入当天账单，而不是被 UTC 切日漏掉")
    void usesChannelBillingZoneForStatementDayWindow() {
        MoneyWorld world = new MoneyWorld();
        // 2026-10-18 01:00 CST == 2026-10-17T17:00:00Z：旧实现按 UTC 切日（10-18T00:00Z 起）
        // 会把这笔收款排除在 10-18 账单之外。
        world.time.set(Instant.parse("2026-10-17T17:00:00Z"));
        PublicId wallet = world.userWallet(TENANT, BUYER).accountId();
        PaymentOrder order = world.paidTopUp(BUYER, wallet, 700);

        var result = world.statements.importStatement(TENANT, PaymentChannel.WECHAT, MERCHANT,
                LocalDate.of(2026, 10, 18), "trace-zone");

        assertThat(world.payments.requireOrder(order.orderId()).state().name()).isEqualTo("PAID");
        assertThat(result.reconcilesQueued()).as("北京时间 10-18 凌晨的收款必须进 10-18 的对账对象")
                .isEqualTo(1);
        assertThat(world.jobs.pending()).anySatisfy(job -> {
            assertThat(job.kind()).isEqualTo(DurableJobPort.Kind.RECONCILE_PAYMENT_ORDER);
            assertThat(job.subjectId()).isEqualTo(order.orderId());
        });
    }

    @Test
    @DisplayName("北京时间前一日 23:00 的收款不进当日账单（边界不越界）")
    void excludesOrdersFromPreviousBillingDay() {
        MoneyWorld world = new MoneyWorld();
        // 2026-10-17 23:00 CST == 2026-10-17T15:00:00Z：属于 10-17 账单。
        world.time.set(Instant.parse("2026-10-17T15:00:00Z"));
        PublicId wallet = world.userWallet(TENANT, BUYER).accountId();
        world.paidTopUp(BUYER, wallet, 900);

        var result = world.statements.importStatement(TENANT, PaymentChannel.WECHAT, MERCHANT,
                LocalDate.of(2026, 10, 18), "trace-zone-boundary");

        assertThat(result.reconcilesQueued()).isZero();
    }
}
