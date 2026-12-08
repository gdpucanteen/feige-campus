package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.SettlementApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.settlement.SettlementLegPlanner;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.support.MoneyWorld;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V95 结算唯一键细化（退款按工单）+ 平台佣金确认收入 + 提现驳回不可复活。
 *
 * <p>三条断言都对应真缺陷：
 * <ol>
 *   <li>旧唯一键 {@code (tenant, aggregate, kind)} 让同一订单第二张部分退款工单被
 *       {@code SETTLEMENT_ALREADY_DONE} 永久卡住（钱锁担保户、无自愈）；</li>
 *   <li>平台佣金（买家服务费 + 卖家佣金）从担保负债转收入，之前全仓无消费方，永久挂账；</li>
 *   <li>"驳回 vs 放款"竞态：已驳回（FAILED）的提现不得被当成"失败可重试"复活放款。</li>
 * </ol>
 */
@DisplayName("结算唯一键工单粒度 + 平台佣金 + 提现终态")
class TicketScopedSettlementTest {

    private static final PublicId OPERATOR = PublicId.random();

    private final MoneyWorld world = new MoneyWorld();

    @Test
    @DisplayName("同一订单两张部分退款工单可依次结算（旧实现第二张必撞唯一键）")
    void sameOrderSecondRefundTicketSettles() {
        PublicId buyer = PublicId.random();
        LedgerAccount buyerWallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, buyerWallet.accountId(), 20_000);
        LedgerAccount sellerWallet = world.userWallet(TENANT, PublicId.random());
        PublicId orderId = PublicId.random();

        SettlementApplicationService.SettlementResult first =
                world.settlements.settle(refund(orderId, buyerWallet, sellerWallet, 1_000, "ticket-1"), OPERATOR);
        SettlementApplicationService.SettlementResult second =
                world.settlements.settle(refund(orderId, buyerWallet, sellerWallet, 500, "ticket-2"), OPERATOR);

        assertThat(first.state()).isEqualTo(SettlementRecord.State.SETTLED);
        assertThat(second.state()).as("第二张退款工单必须能结算，而不是永久 SETTLEMENT_ALREADY_DONE")
                .isEqualTo(SettlementRecord.State.SETTLED);
        assertThat(world.settlementStore.findByOrder(orderId))
                .as("同一订单两条 ESCROW_REFUND 事实共存，按工单粒度区分")
                .hasSize(2)
                .allSatisfy(record -> assertThat(record.uniqueSuffix()).contains(":ESCROW_REFUND:"));
        assertThat(first.settlementId()).isNotEqualTo(second.settlementId());
    }

    @Test
    @DisplayName("同一张退款工单重放幂等：不产生第二笔结算事实/分录")
    void sameTicketReplayIsIdempotent() {
        PublicId buyer = PublicId.random();
        LedgerAccount buyerWallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, buyerWallet.accountId(), 20_000);
        LedgerAccount sellerWallet = world.userWallet(TENANT, PublicId.random());
        PublicId orderId = PublicId.random();
        SettlementCommand command = refund(orderId, buyerWallet, sellerWallet, 1_000, "ticket-1");

        world.settlements.settle(command, OPERATOR);
        var replay = world.settlements.settle(command, OPERATOR);

        assertThat(replay.ledgerReplayed()).as("命中同一业务事实直接回放首次结果").isTrue();
        assertThat(world.settlementStore.findByOrder(orderId)).hasSize(1);
    }

    @Test
    @DisplayName("同一 businessEventId 换金额必须显式冲突，不能静默重放旧结算")
    void sameBusinessEventWithDifferentAmountConflicts() {
        PublicId buyer = PublicId.random();
        LedgerAccount buyerWallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, buyerWallet.accountId(), 20_000);
        LedgerAccount sellerWallet = world.userWallet(TENANT, PublicId.random());
        PublicId orderId = PublicId.random();
        SettlementCommand original = refund(orderId, buyerWallet, sellerWallet, 1_000, "ticket-1");
        world.settlements.settle(original, OPERATOR);

        SettlementCommand changedAmount = new SettlementCommand(original.businessEventId(), original.kind(),
                original.aggregateId(), original.aggregateType(), original.tenantId(), original.payerAccountId(),
                original.payeeAccountId(), cny(999), original.requestedAt(), original.traceId());

        assertThatThrownBy(() -> world.settlements.settle(changedAmount, OPERATOR))
                .isInstanceOfSatisfying(V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.IDEMPOTENT_KEY_REUSED));
        assertThat(world.settlementStore.findByOrder(orderId)).hasSize(1);
    }

    @Test
    @DisplayName("平台佣金：担保户（负债减少）→ 平台收入（收入增加），双式分录平衡")
    void platformFeeBooksEscrowToRevenue() {
        LedgerAccount escrow = world.escrow(TENANT);
        LedgerAccount revenue = world.revenue(TENANT);
        SettlementCommand fee = new SettlementCommand("order:" + PublicId.random() + ":SECONDHAND_PLATFORM_FEE",
                SettlementCommand.SettlementKind.SECONDHAND_PLATFORM_FEE, PublicId.random(), "secondhand_order",
                TENANT, escrow.accountId(), null, cny(1_500), null, "trace-fee");

        var legs = SettlementLegPlanner.INSTANCE.plan(fee, Map.of(escrow.accountId(), escrow), PublicId.random(),
                new SettlementLegPlanner.PlatformAccounts(null, escrow, revenue, null, Map.of()),
                LedgerBalanceSlot.AVAILABLE);

        assertThat(legs).hasSize(2);
        assertThat(legs).extracting(LedgerLeg::accountId)
                .containsExactlyInAnyOrder(escrow.accountId(), revenue.accountId());
        assertThat(legs).extracting(LedgerLeg::direction)
                .as("担保负债减少（DEBIT）与平台收入增加（CREDIT）各一条")
                .containsExactlyInAnyOrder(com.feige.v2.money.domain.ledger.LedgerDirection.DEBIT,
                        com.feige.v2.money.domain.ledger.LedgerDirection.CREDIT);
    }

    @Test
    @DisplayName("提现驳回后不可再放款：settlePendingOnly 拒绝 FAILED 单（事务内终态断言）")
    void rejectedWithdrawalCannotBeResurrected() {
        PublicId owner = PublicId.random();
        LedgerAccount wallet = world.userWallet(TENANT, owner);
        world.paidTopUp(owner, wallet.accountId(), 10_000);
        WalletApplicationService.WithdrawalResult requested = world.wallet.requestWithdrawal(TENANT,
                wallet.accountId(), cny(1_000), world.nextKey("wd"), OPERATOR, "trace-wd");
        SettlementRecord record = world.settlementStore.requireById(requested.withdrawalId());
        world.wallet.rejectWithdrawal(requested.withdrawalId(), "风控拒绝", OPERATOR);

        SettlementCommand payout = new SettlementCommand(record.businessEventId(), record.kind(),
                record.orderId(), record.aggregateType(), record.tenantId(), record.payerAccountId(),
                record.payeeAccountId(), record.amount(), record.requestedAt(), record.traceId());

        assertThatThrownBy(() -> world.settlements.settlePendingOnly(payout, OPERATOR, LedgerBalanceSlot.FROZEN))
                .isInstanceOfSatisfying(V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.SETTLEMENT_NOT_ELIGIBLE));
        assertThat(world.available(wallet.accountId())).as("驳回已解冻，余额不得被二次出款")
                .isEqualTo(cny(10_000));
    }

    private static SettlementCommand refund(PublicId orderId, LedgerAccount payer, LedgerAccount payee, long minor,
                                            String ticket) {
        return new SettlementCommand(orderId.value() + ":ESCROW_REFUND:" + ticket,
                SettlementCommand.SettlementKind.ESCROW_REFUND, orderId, "secondhand_order", TENANT,
                payer.accountId(), payee.accountId(), cny(minor), null, "trace-" + ticket);
    }
}
