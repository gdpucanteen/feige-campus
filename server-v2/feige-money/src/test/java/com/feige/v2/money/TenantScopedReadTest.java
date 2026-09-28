package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.OTHER_TENANT;
import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.application.WalletApplicationService;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerEntry;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 资金侧只读用例的归属与翻页断言。
 *
 * <p>这一面是 REST 批次的读入口，最容易被"顺手复用内部读取"写坏：内部 {@code requireXxx} 不做租户
 * 判定，控制器一旦直接调用它，别人的支付单就会以 200 返回。本类的核心断言因此不是"读得到"，
 * 而是<b>读别人的必须 404</b>（不是 403——403 会把"这条记录在别的学校存在"泄漏出去），
 * 以及翻页只按服务端给出的游标推进、读用例一分录都不落。
 */
@DisplayName("资金只读用例：租户归属 + 游标翻页 + 不落账")
class TenantScopedReadTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId owner = PublicId.random();
    private final PublicId otherUser = PublicId.random();

    @Test
    @DisplayName("支付详情：本租户读得到，跨租户与不存在同答 404 而不是 403")
    void paymentDetailIsTenantScoped() {
        PublicId wallet = fundedWallet(owner, 5_000);
        PaymentOrder order = world.paidTopUp(owner, wallet, 5_000);

        assertThat(world.payments.findForTenant(TENANT, order.orderId()).orderId()).isEqualTo(order.orderId());
        assertCode(ErrorCode.RESOURCE_NOT_FOUND, () -> world.payments.findForTenant(OTHER_TENANT, order.orderId()));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND, () -> world.payments.findForTenant(TENANT, PublicId.random()));
    }

    @Test
    @DisplayName("公开支付详情：同校其他用户与不存在同答 404")
    void paymentDetailRequiresOwner() {
        PublicId wallet = fundedWallet(owner, 5_000);
        PaymentOrder order = world.paidTopUp(owner, wallet, 5_000);

        assertThat(world.payments.findForOwner(TENANT, owner, order.orderId()).orderId())
                .isEqualTo(order.orderId());
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.payments.findForOwner(TENANT, otherUser, order.orderId()));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.payments.findForOwner(OTHER_TENANT, owner, order.orderId()));
    }

    @Test
    @DisplayName("支付列表：只看得到自己在本校的订单，新→旧翻页不漏不重")
    void paymentListPagesWithinOneUserAndTenant() {
        PublicId wallet = world.userWallet(TENANT, owner).accountId();
        PublicId otherWallet = world.userWallet(OTHER_TENANT, otherUser).accountId();
        List<PublicId> mine = newestFirst(List.of(
                world.topUpOrder(owner, wallet, 100).orderId(),
                world.topUpOrder(owner, wallet, 200).orderId(),
                world.topUpOrder(owner, wallet, 300).orderId()));
        // 干扰数据：别人在本校的一单 + 另一所学校同名用户的一单（走带租户的入口造，
        // 领域会核对钱包归属，直接串租户写是写不进去的）。
        world.createOrder(otherUser, wallet, wallet, 400);
        world.createOrder(OTHER_TENANT, otherUser, otherWallet, otherWallet, 500);

        CursorPage<PaymentOrder> firstPage = world.payments.listForUser(TENANT, owner, null, 2);
        assertThat(firstPage.items()).extracting(PaymentOrder::orderId).containsExactly(mine.get(0), mine.get(1));
        assertThat(firstPage.hasMore()).isTrue();

        CursorPage<PaymentOrder> secondPage = world.payments.listForUser(TENANT, owner, firstPage.nextCursor(), 2);
        assertThat(secondPage.items()).extracting(PaymentOrder::orderId).containsExactly(mine.get(2));
        assertThat(secondPage.hasMore()).isFalse();
        assertThat(secondPage.nextCursor()).isNull();
    }

    @Test
    @DisplayName("分页尺寸越界一律 400：静默截断会让客户端以为翻页已经到头")
    void pageSizeBoundsAreRejected() {
        fundedWallet(owner, 1_000);

        assertCode(ErrorCode.VALIDATION_FAILED, () -> world.payments.listForUser(TENANT, owner, null, 0));
        assertCode(ErrorCode.VALIDATION_FAILED, () -> world.payments.listForUser(TENANT, owner, null, 101));
        assertCode(ErrorCode.VALIDATION_FAILED, () -> world.wallet.listWithdrawals(TENANT, owner, null, 101));
        assertCode(ErrorCode.VALIDATION_FAILED, () -> world.wallet.statementOf(TENANT, owner,
                LedgerBalanceSlot.AVAILABLE, Set.of(), null, 101));
        assertThat(world.payments.listForUser(TENANT, owner, null, 100).items()).hasSize(1);
    }

    @Test
    @DisplayName("退款详情：跨租户与不存在同答 404")
    void refundDetailIsTenantScoped() {
        PublicId wallet = fundedWallet(owner, 6_000);
        PaymentOrder paid = world.paidTopUp(owner, wallet, 6_000);
        PublicId refundId = world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(TENANT,
                paid.orderId(), owner, null, cny(1_000), "无理由", world.nextKey("refund"), null)).refundId();

        assertThat(world.refunds.findForTenant(TENANT, refundId).refundId()).isEqualTo(refundId);
        assertCode(ErrorCode.RESOURCE_NOT_FOUND, () -> world.refunds.findForTenant(OTHER_TENANT, refundId));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND, () -> world.refunds.findForTenant(TENANT, PublicId.random()));
    }

    @Test
    @DisplayName("公开退款详情：归属来自原支付订单，同校其他用户也只能得到 404")
    void refundDetailRequiresPaymentOwner() {
        PublicId wallet = fundedWallet(owner, 6_000);
        PaymentOrder paid = world.paidTopUp(owner, wallet, 6_000);
        PublicId refundId = world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(TENANT,
                paid.orderId(), owner, null, cny(1_000), "无理由", world.nextKey("refund-owner"), null)).refundId();

        assertThat(world.refunds.findForOwner(TENANT, owner, refundId).refundId()).isEqualTo(refundId);
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.refunds.findForOwner(TENANT, otherUser, refundId));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.refunds.findForOwner(OTHER_TENANT, owner, refundId));
    }

    @Test
    @DisplayName("公开退款申请：同校他人订单不能扣款，也不能占用幂等键")
    void refundAdmissionRequiresPaymentOwner() {
        PublicId wallet = fundedWallet(owner, 6_000);
        PaymentOrder paid = world.paidTopUp(owner, wallet, 6_000);
        var key = world.nextKey("refund-other-user");

        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.refunds.initiateRefundForOwner(new RefundApplicationService.InitiateRefundCommand(TENANT,
                        paid.orderId(), otherUser, null, cny(1_000), "无理由", key, null)));
        assertThat(world.refundStore.findByPaymentOrder(paid.orderId())).isEmpty();
        assertThat(world.refunds.initiateRefundForOwner(new RefundApplicationService.InitiateRefundCommand(TENANT,
                paid.orderId(), owner, null, cny(1_000), "无理由", key, null)).refundId()).isNotNull();
    }

    @Test
    @DisplayName("提现详情：跨租户 404，拿别的结算类型来查提现同样 404")
    void withdrawalDetailChecksTenantAndKind() {
        PublicId wallet = fundedWallet(owner, 4_000);
        PublicId withdrawalId = withdraw(wallet, 1_500);
        SettlementRecord notAWithdrawal = record(SettlementCommand.SettlementKind.ESCROW_RELEASE, wallet);
        world.settlementStore.insert(notAWithdrawal);

        assertThat(world.wallet.findWithdrawalForTenant(TENANT, withdrawalId).settlementId()).isEqualTo(withdrawalId);
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.wallet.findWithdrawalForTenant(OTHER_TENANT, withdrawalId));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.wallet.findWithdrawalForTenant(TENANT, notAWithdrawal.settlementId()));
        // 通用结算读取同样按租户收窄：跨租户连"这条结算记录存在"都不确认。
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.settlements.findForTenant(OTHER_TENANT, notAWithdrawal.settlementId()));
        assertThat(world.settlements.findForTenant(TENANT, notAWithdrawal.settlementId()).kind())
                .isEqualTo(SettlementCommand.SettlementKind.ESCROW_RELEASE);
    }

    @Test
    @DisplayName("提现详情：同校其他用户也必须得到 404，包括对方尚未开钱包时")
    void withdrawalDetailChecksOwnerWithinTenant() {
        PublicId wallet = fundedWallet(owner, 4_000);
        PublicId withdrawalId = withdraw(wallet, 1_500);
        world.userWallet(TENANT, otherUser);

        assertThat(world.wallet.findWithdrawalForOwner(TENANT, owner, withdrawalId).settlementId())
                .isEqualTo(withdrawalId);
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.wallet.findWithdrawalForOwner(TENANT, otherUser, withdrawalId));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.wallet.findWithdrawalForOwner(TENANT, PublicId.random(), withdrawalId));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND,
                () -> world.wallet.findWithdrawalForOwner(OTHER_TENANT, owner, withdrawalId));
    }

    @Test
    @DisplayName("提现列表：只含本人钱包的 WITHDRAWAL，别人的与别的类型都翻不出来")
    void withdrawalListIsOwnedAndPaged() {
        PublicId mine = fundedWallet(owner, 9_000);
        PublicId theirs = world.userWallet(TENANT, otherUser).accountId();
        world.settlementStore.insert(record(SettlementCommand.SettlementKind.WITHDRAWAL, theirs));
        List<PublicId> mineWithdrawals = newestFirst(List.of(withdraw(mine, 1_000), withdraw(mine, 2_000)));
        world.settlementStore.insert(record(SettlementCommand.SettlementKind.TOP_UP, mine));

        CursorPage<SettlementRecord> firstPage = world.wallet.listWithdrawals(TENANT, owner, null, 1);
        assertThat(firstPage.items()).extracting(SettlementRecord::settlementId).containsExactly(
                mineWithdrawals.get(0));
        assertThat(firstPage.hasMore()).isTrue();

        CursorPage<SettlementRecord> secondPage = world.wallet.listWithdrawals(TENANT, owner,
                firstPage.nextCursor(), 1);
        assertThat(secondPage.items()).extracting(SettlementRecord::settlementId).containsExactly(
                mineWithdrawals.get(1));
        assertThat(secondPage.hasMore()).as("混进来的非提现记录不会被翻页带出").isFalse();
        assertThat(secondPage.items()).allSatisfy(record -> assertThat(record.kind())
                .isEqualTo(SettlementCommand.SettlementKind.WITHDRAWAL));
        // 未开钱包的用户没有提现可查，也不该被误指向别人的账户。
        assertThat(world.wallet.listWithdrawals(TENANT, PublicId.random(), null, 10).items()).isEmpty();
    }

    @Test
    @DisplayName("提现状态先筛后分页：最新待出款不挤掉更早的失败单，翻页仍按本人钱包收敛")
    void withdrawalStatusFilterPaginatesMatchingRecords() {
        PublicId wallet = fundedWallet(owner, 9_000);
        PublicId failedOlder = withdraw(wallet, 1_000);
        world.wallet.rejectWithdrawal(failedOlder, "未完成出款", owner);
        withdraw(wallet, 1_000);
        PublicId failedNewer = withdraw(wallet, 1_000);
        world.wallet.rejectWithdrawal(failedNewer, "未完成出款", owner);
        withdraw(wallet, 1_000);
        List<PublicId> failedByIdDescending = newestFirst(List.of(failedOlder, failedNewer));

        CursorPage<SettlementRecord> first = world.wallet.listWithdrawals(TENANT, owner, null, 1,
                Set.of(SettlementRecord.State.FAILED, SettlementRecord.State.REVERSED));
        assertThat(first.items()).extracting(SettlementRecord::settlementId)
                .containsExactly(failedByIdDescending.get(0));
        assertThat(first.hasMore()).isTrue();

        CursorPage<SettlementRecord> second = world.wallet.listWithdrawals(TENANT, owner, first.nextCursor(), 1,
                Set.of(SettlementRecord.State.FAILED, SettlementRecord.State.REVERSED));
        assertThat(second.items()).extracting(SettlementRecord::settlementId)
                .containsExactly(failedByIdDescending.get(1));
        assertThat(second.hasMore()).isFalse();
        assertThat(world.wallet.listWithdrawals(TENANT, otherUser, null, 10,
                Set.of(SettlementRecord.State.FAILED)).items()).isEmpty();
    }

    @Test
    @DisplayName("钱包快照：按 (租户, 用户) 定位；跨租户读账户与读人都算不存在")
    void walletSnapshotIsOwnedByTenantAndUser() {
        PublicId wallet = fundedWallet(owner, 3_300);

        assertThat(world.wallet.walletOf(TENANT, owner).accountId()).isEqualTo(wallet);
        assertCode(ErrorCode.RESOURCE_NOT_FOUND, () -> world.wallet.walletOf(OTHER_TENANT, owner));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND, () -> world.wallet.walletOf(TENANT, PublicId.random()));
        assertCode(ErrorCode.RESOURCE_NOT_FOUND, () -> world.wallet.walletInTenant(OTHER_TENANT, wallet));
        assertThat(world.wallet.walletInTenant(TENANT, wallet).accountId()).isEqualTo(wallet);
    }

    @Test
    @DisplayName("流水读取：按来源筛是自己的子集，且一分录不落、钱包版本不动")
    void ledgerReadFiltersButNeverBooks() {
        PublicId wallet = fundedWallet(owner, 8_000);
        world.paidTopUp(owner, wallet, 2_000);
        withdraw(wallet, 500);

        int entriesBefore = world.ledgerStore.entryCount();
        long walletVersionBefore = world.wallet.walletOf(TENANT, owner).version();

        CursorPage<LedgerEntry> all = world.wallet.statementOf(TENANT, owner, LedgerBalanceSlot.AVAILABLE,
                Set.of(), null, 100);
        assertThat(all.items()).isNotEmpty();
        assertThat(all.items()).allSatisfy(entry -> assertThat(entry.accountId()).isEqualTo(wallet));

        CursorPage<LedgerEntry> topUps = world.wallet.statementOf(TENANT, owner, LedgerBalanceSlot.AVAILABLE,
                Set.of(LedgerSourceType.TOP_UP), null, 100);
        assertThat(topUps.items()).hasSize(2);
        assertThat(topUps.items()).allSatisfy(entry -> {
            assertThat(entry.sourceType()).isEqualTo(LedgerSourceType.TOP_UP);
            assertThat(entry.accountId()).isEqualTo(wallet);
        });
        assertThat(topUps.items().size()).isLessThan(all.items().size());

        assertThat(world.ledgerStore.entryCount()).as("只读用例不得落任何分录").isEqualTo(entriesBefore);
        assertThat(world.wallet.walletOf(TENANT, owner).version()).isEqualTo(walletVersionBefore);
    }

    @Test
    @DisplayName("提现出款落在自己的冻结槽位；来源筛选按分录事实说话，WITHDRAWAL 来源今天根本不产生")
    void withdrawalPayoutLandsOnOwnFrozenSlot() {
        PublicId wallet = fundedWallet(owner, 5_000);
        PublicId withdrawalId = withdraw(wallet, 1_200);
        WalletApplicationService.WithdrawalResult paidOut = world.wallet.completeWithdrawal(withdrawalId, owner);

        assertThat(paidOut.state()).isEqualTo(SettlementRecord.State.SETTLED);
        CursorPage<LedgerEntry> payout = world.wallet.statementOf(TENANT, owner, LedgerBalanceSlot.FROZEN,
                Set.of(LedgerSourceType.SETTLEMENT), null, 100);
        assertThat(payout.items()).as("出款消费的是冻结槽位，不会再扣一次可用余额").isNotEmpty();
        assertThat(payout.items()).allSatisfy(entry -> assertThat(entry.accountId()).isEqualTo(wallet));
        // 契约的 LedgerCategory.WITHDRAWAL 无法映射到来源类型：出款腿今天记的是 SETTLEMENT。
        // 交付层因此不得把 category=WITHDRAWAL 悄悄翻成"来源 = WITHDRAWAL"来筛，那永远筛不出东西。
        assertThat(world.wallet.statementOf(TENANT, owner, LedgerBalanceSlot.FROZEN,
                Set.of(LedgerSourceType.WITHDRAWAL), null, 100).items()).isEmpty();
        assertThat(world.wallet.statementOf(OTHER_TENANT, owner, LedgerBalanceSlot.FROZEN, Set.of(), null, 100)
                .items()).as("另一所学校的同名用户读不到这份流水").isEmpty();
    }

    // ------------------------------------------------------------------ 造数

    /** 开一个属于 {@code TENANT} 的用户钱包并充值到账，返回钱包账户号。 */
    private PublicId fundedWallet(PublicId user, long cents) {
        PublicId wallet = world.userWallet(TENANT, user).accountId();
        world.paidTopUp(user, wallet, cents);
        return wallet;
    }

    private PublicId withdraw(PublicId wallet, long cents) {
        return world.wallet.requestWithdrawal(TENANT, wallet, cny(cents), world.nextKey("withdraw"), owner,
                "trace-w").withdrawalId();
    }

    /** 只登记结算事实本身（不落账）：用于验证读取按 kind 与租户收窄。 */
    private SettlementRecord record(SettlementCommand.SettlementKind kind, PublicId walletAccountId) {
        PublicId aggregateId = PublicId.random();
        Money amount = cny(700);
        return SettlementRecord.request(new SettlementCommand("test:" + aggregateId + ':' + kind, kind, aggregateId,
                "test_aggregate", TENANT, kind.requiresPayer() ? walletAccountId : null,
                kind.requiresPayee() ? walletAccountId : null, amount, world.time.now(), "trace-" + kind),
                aggregateId, owner, world.time.now());
    }

    /** 与仓储 {@code ORDER BY id DESC} 同口径的期望顺序（新→旧）。 */
    private static List<PublicId> newestFirst(List<PublicId> ids) {
        List<PublicId> oldestFirst = new ArrayList<>(ids.stream().sorted(PublicId::compare).toList());
        java.util.Collections.reverse(oldestFirst);
        return List.copyOf(oldestFirst);
    }

    /** 断言"抛的是哪个错误码"——参数必须是 AssertJ 的 ThrowingCallable，JUnit 的 Executable 没有重载。 */
    private static void assertCode(ErrorCode expected, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(V2Exception.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(expected));
    }
}
