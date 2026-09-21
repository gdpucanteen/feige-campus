package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.AccountSlot;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerBalance;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerPosting;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 账本不变量测试：双式平衡、余额链连续、幂等重放、红冲不删原分录、冻结不可支出。
 *
 * <p>这些是"资金正确性"的地基规则，必须在纯内存端口上就能被证伪，不依赖数据库。
 */
@DisplayName("账本不变量")
class LedgerInvariantTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId user = PublicId.random();
    private final PublicId operator = PublicId.random();

    @Test
    @DisplayName("只有一边的分录（借贷不平）必须被拒绝")
    void unbalancedPostingIsRejected() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        LedgerLeg creditOnly = new LedgerLeg(wallet.accountId(), LedgerDirection.CREDIT,
                LedgerBalanceSlot.AVAILABLE, cny(100), LedgerSourceType.TOP_UP, PublicId.random(), null);

        assertThatThrownBy(() -> world.ledger.post("unbalanced-event", TENANT, List.of(creditOnly), operator))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.LEDGER_IMBALANCE);

        assertThat(world.ledgerStore.entryCount()).isZero();
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(0));
    }

    @Test
    @DisplayName("平衡分录同时推进余额链与钱包投影")
    void balancedPostingAdvancesChainAndWallet() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        LedgerAccount cash = world.cash(TENANT);
        PublicId sourceId = PublicId.random();

        LedgerApplicationService.PostResult posted = world.ledger.post("topup-event-1", TENANT,
                topUpLegs(wallet, cash, cny(1000), sourceId), operator);

        assertThat(posted.appliedNow()).isTrue();
        assertThat(posted.posting().totalDebit()).isEqualTo(posted.posting().totalCredit());
        assertThat(world.ledgerBalance(cash.accountId(), LedgerBalanceSlot.AVAILABLE)).isEqualTo(cny(1000));
        assertThat(world.ledgerBalance(wallet.accountId(), LedgerBalanceSlot.AVAILABLE)).isEqualTo(cny(1000));
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(1000));
        assertThat(world.derived(wallet.accountId()).available()).isEqualTo(cny(1000));
        assertThat(world.derived(wallet.accountId()).chainBroken()).isFalse();
    }

    @Test
    @DisplayName("全量分录按追加顺序取出：余额链只能顺着走，倒着走会把健康账户报成断链")
    void entryHistoryIsReturnedInAppendOrder() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        LedgerAccount cash = world.cash(TENANT);
        for (int index = 1; index <= 3; index++) {
            world.time.advance(java.time.Duration.ofSeconds(index * 10L));
            world.ledger.post("topup-chain-" + index, TENANT,
                    topUpLegs(wallet, cash, cny(1000), PublicId.random()), operator);
        }

        assertThat(world.ledger.allEntries(wallet.accountId(), LedgerBalanceSlot.AVAILABLE).stream()
                .map(entry -> entry.balanceAfter().minor()).toList())
                .as("第一笔 1000 → 第三笔 3000：这条顺序就是对账侧唯一的推导方向")
                .containsExactly(1000L, 2000L, 3000L);
        LedgerAccount.DerivedBalances derived = world.derived(wallet.accountId());
        assertThat(derived.chainBroken()).as("差异原文=%s", derived.violation()).isFalse();
        assertThat(derived.available()).isEqualTo(cny(3000));
    }

    @Test
    @DisplayName("重复提交同一 businessEventId：返回首次结果，不重复入账")
    void duplicateBusinessEventIdReplaysFirstResult() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        LedgerAccount cash = world.cash(TENANT);
        PublicId sourceId = PublicId.random();
        List<LedgerLeg> legs = topUpLegs(wallet, cash, cny(5000), sourceId);

        LedgerApplicationService.PostResult first = world.ledger.post("topup-replay", TENANT, legs, operator);
        LedgerApplicationService.PostResult second = world.ledger.post("topup-replay", TENANT, legs, operator);

        assertThat(first.appliedNow()).isTrue();
        assertThat(second.replayed()).isTrue();
        assertThat(second.posting().entries()).extracting(LedgerEntry::entryId)
                .containsExactlyElementsOf(first.posting().entryIds());
        // 关键断言：重放不再返回任何增量，因此投影不会被推进第二次。
        assertThat(second.posting().netDeltas()).isEmpty();
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(5000));
        assertThat(world.ledgerStore.entryCount()).isEqualTo(2);
        assertThat(world.walletStore.mutationCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("同一 businessEventId 携带不同内容：判为重复提交并拒绝")
    void sameBusinessEventIdWithDifferentContentIsRejected() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        LedgerAccount cash = world.cash(TENANT);
        PublicId sourceId = PublicId.random();

        world.ledger.post("topup-conflict", TENANT, topUpLegs(wallet, cash, cny(100), sourceId), operator);

        assertThatThrownBy(() -> world.ledger.post("topup-conflict", TENANT,
                topUpLegs(wallet, cash, cny(999), sourceId), operator))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.LEDGER_ENTRY_DUPLICATE);

        assertThat(world.available(wallet.accountId())).isEqualTo(cny(100));
    }

    @Test
    @DisplayName("balanceAfter 链与账本历史不连续时必须失败")
    void brokenBalanceChainIsRejectedByStore() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        LedgerAccount cash = world.cash(TENANT);
        world.paidTopUp(user, wallet.accountId(), 1000);

        AccountSlot walletSlot = AccountSlot.available(wallet.accountId());
        AccountSlot cashSlot = AccountSlot.available(cash.accountId());
        Map<AccountSlot, LedgerBalance> current = world.ledgerStore.balancesOf(List.of(walletSlot, cashSlot));
        Map<AccountSlot, Money> forgedBaselines = new HashMap<>();
        Map<AccountSlot, Long> versions = new HashMap<>();
        current.forEach((key, balance) -> {
            forgedBaselines.put(key, balance.balance());
            versions.put(key, balance.checkpointVersion());
        });
        // 伪造"钱包里已经有 9999.99"，其余照实：分录内部自洽，但与账本历史不连续。
        forgedBaselines.put(walletSlot, cny(999_999));

        List<LedgerLeg> legs = List.of(
                new LedgerLeg(wallet.accountId(), wallet.nature().decreasesOn(), LedgerBalanceSlot.AVAILABLE,
                        cny(100), LedgerSourceType.REFUND, PublicId.random(), null),
                new LedgerLeg(cash.accountId(), cash.nature().decreasesOn(), LedgerBalanceSlot.AVAILABLE,
                        cny(100), LedgerSourceType.REFUND, PublicId.random(), null));
        LedgerPosting forged = LedgerPosting.build("forged-chain", TENANT, legs,
                new LedgerPosting.Context(Map.of(wallet.accountId(), wallet, cash.accountId(), cash),
                        forgedBaselines, operator, world.time.now(), world.ids::next));
        assertThat(forged.entries().get(0).balanceAfter()).isEqualTo(cny(999_899));

        assertThatThrownBy(() -> world.ledgerStore.append(forged, versions))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.LEDGER_IMBALANCE);

        assertThat(world.available(wallet.accountId())).isEqualTo(cny(1000));
        assertThat(world.ledgerStore.checkpointVersion(walletSlot)).isEqualTo(current.get(walletSlot)
                .checkpointVersion());
    }

    @Test
    @DisplayName("红冲只追加分录，原分录与幂等键保持不动")
    void reversalAppendsOppositeEntriesAndKeepsOriginals() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        PaymentOrder order = world.paidTopUp(user, wallet.accountId(), 500);
        List<LedgerEntry> original = world.ledgerStore.findByBusinessEvent(order.captureBusinessEventId());
        assertThat(original).hasSize(2);

        LedgerApplicationService.PostResult reversed = world.ledger.reverse(order.captureBusinessEventId(),
                order.captureBusinessEventId() + ":reversal", operator);

        assertThat(world.ledgerStore.findByBusinessEvent(order.captureBusinessEventId())).hasSize(original.size());
        assertThat(reversed.posting().entries()).hasSize(original.size());
        assertThat(reversed.posting().entries()).allMatch(LedgerEntry::isReversal);
        assertThat(reversed.posting().entries()).extracting(LedgerEntry::sourceType)
                .containsOnly(LedgerSourceType.REVERSAL);
        for (int index = 0; index < original.size(); index++) {
            LedgerEntry source = original.get(index);
            LedgerEntry reversal = reversed.posting().entries().get(index);
            assertThat(reversal.reversalOf()).isEqualTo(source.entryId());
            assertThat(reversal.direction()).isEqualTo(source.direction().opposite());
            assertThat(reversal.slot()).isEqualTo(source.slot());
            assertThat(reversal.amount()).isEqualTo(source.amount());
        }
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(0));
        assertThat(world.derived(wallet.accountId()).chainBroken()).isFalse();
        assertThat(world.derived(wallet.accountId()).entryCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("账户被风控冻结后拒绝任何新记账（含支出与入账）")
    void frozenAccountRejectsNewPostings() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        world.paidTopUp(user, wallet.accountId(), 1000);
        world.wallet.riskFreezeAccount(wallet.accountId(), operator, "风控命中", null);

        assertThatThrownBy(() -> world.settlements.settle(settlement(SettlementCommand.SettlementKind.VIP_PURCHASE,
                wallet, cny(1000)), operator))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.LEDGER_ACCOUNT_FROZEN);

        assertThat(world.available(wallet.accountId())).isEqualTo(cny(1000));
        assertThat(world.derived(wallet.accountId()).total()).isEqualTo(cny(1000));
    }

    @Test
    @DisplayName("已冻结金额不可支出，解冻后才可用")
    void frozenSlotFundsCannotBeSpent() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        world.paidTopUp(user, wallet.accountId(), 1000);
        PublicId hold = PublicId.random();

        world.wallet.freeze(new WalletApplicationService.SlotCommand(TENANT, wallet.accountId(), cny(400),
                "withdraw-freeze", hold, "提现锁定", operator, null));

        assertThat(world.available(wallet.accountId())).isEqualTo(cny(600));
        assertThat(world.frozen(wallet.accountId())).isEqualTo(cny(400));
        assertThat(world.ledgerBalance(wallet.accountId(), LedgerBalanceSlot.FROZEN)).isEqualTo(cny(400));

        assertThatThrownBy(() -> world.settlements.settle(
                settlement(SettlementCommand.SettlementKind.VIP_PURCHASE, wallet, cny(1000)), operator))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.LEDGER_INSUFFICIENT_BALANCE);

        world.wallet.unfreeze(new WalletApplicationService.SlotCommand(TENANT, wallet.accountId(), cny(400),
                "withdraw-unfreeze", hold, "提现取消", operator, null));
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(1000));

        world.settlements.settle(settlement(SettlementCommand.SettlementKind.VIP_PURCHASE, wallet, cny(1000)),
                operator);
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(0));
        assertThat(world.derived(wallet.accountId()).chainBroken()).isFalse();
    }

    @Test
    @DisplayName("透支一分都会被拒绝，余额不会变成负数")
    void overSpendIsRejected() {
        LedgerAccount wallet = world.userWallet(TENANT, user);
        world.paidTopUp(user, wallet.accountId(), 100);

        assertThatThrownBy(() -> world.settlements.settle(
                settlement(SettlementCommand.SettlementKind.WITHDRAWAL, wallet, cny(101)), operator))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.LEDGER_INSUFFICIENT_BALANCE);

        assertThat(world.available(wallet.accountId())).isEqualTo(cny(100));
        assertThat(world.ledgerBalance(world.cash(TENANT).accountId(), LedgerBalanceSlot.AVAILABLE)).isEqualTo(cny(100));
    }

    private SettlementCommand settlement(SettlementCommand.SettlementKind kind, LedgerAccount payer, Money amount) {
        return world.settlement(kind, PublicId.random(), payer.accountId(), null, amount,
                kind.name() + ":" + amount.minor() + ":" + world.ledgerStore.entryCount());
    }

    private static List<LedgerLeg> topUpLegs(LedgerAccount wallet, LedgerAccount cash, Money amount,
                                             PublicId sourceId) {
        List<LedgerLeg> legs = new ArrayList<>(2);
        legs.add(new LedgerLeg(cash.accountId(), cash.nature().increasesOn(), LedgerBalanceSlot.AVAILABLE, amount,
                LedgerSourceType.TOP_UP, sourceId, null));
        legs.add(new LedgerLeg(wallet.accountId(), wallet.nature().increasesOn(), LedgerBalanceSlot.AVAILABLE, amount,
                LedgerSourceType.TOP_UP, sourceId, null));
        return legs;
    }
}
