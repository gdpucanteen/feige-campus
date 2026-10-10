package com.feige.v2.money.application;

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
import com.feige.v2.money.domain.settlement.SettlementRecord;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 管理端提现队列（V77）与放款/驳回状态闸回归：
 * 队列只吐本校 WITHDRAWAL 单（新→旧、先筛状态再翻页）；FAILED 单不可放款、SETTLED 单不可驳回
 * ——两条越态请求都必须在动账之前以 SETTLEMENT_NOT_ELIGIBLE 拒绝（V77 显式前置闸）。
 *
 * <p>装配走 {@link MoneyWorld} 的内存端口（与 {@code RefundAndWithdrawalReplayTest} 同一套台）：
 * 主链路提现/放款/驳回全部走领域入口，只有"干扰数据"（邻校单、非提现单）按既有惯例直插假仓储。
 */
@DisplayName("提现管理队列（V77）：租户收窄 + 状态筛选 + 放款/驳回状态闸")
class WithdrawalAdminQueueTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId owner = PublicId.random();
    private final PublicId operator = PublicId.random();

    @Test
    @DisplayName("队列只含本校 WITHDRAWAL 单：邻校单与非提现结算单不出现，新→旧排序")
    void queueReturnsOnlyOwnTenantWithdrawalsNewestFirst() {
        PublicId wallet = fundedWallet(owner, 9_000);
        List<PublicId> mine = newestFirst(List.of(
                withdraw(wallet, 1_000),
                withdraw(wallet, 2_000),
                withdraw(wallet, 3_000)));
        // 干扰数据：本校一笔非 WITHDRAWAL 结算单 + 邻校一笔 WITHDRAWAL 单
        world.settlementStore.insert(syntheticRecord(TENANT, SettlementCommand.SettlementKind.TOP_UP, wallet));
        world.settlementStore.insert(syntheticRecord(OTHER_TENANT, SettlementCommand.SettlementKind.WITHDRAWAL,
                wallet));

        CursorPage<SettlementRecord> page = world.wallet.withdrawalQueueInTenant(TENANT, null, 10, Set.of());
        assertThat(page.items()).as("租户与 kind 双谓词收窄后按新→旧整表翻页")
                .extracting(SettlementRecord::settlementId)
                .containsExactly(mine.get(0), mine.get(1), mine.get(2));
        assertThat(page.items()).allSatisfy(record -> {
            assertThat(record.tenantId()).isEqualTo(TENANT);
            assertThat(record.kind()).isEqualTo(SettlementCommand.SettlementKind.WITHDRAWAL);
        });
        assertThat(page.hasMore()).isFalse();

        CursorPage<SettlementRecord> otherSchool = world.wallet.withdrawalQueueInTenant(OTHER_TENANT, null, 10,
                Set.of());
        assertThat(otherSchool.items()).as("邻校队列只看得到邻校自己的单").hasSize(1);
        assertThat(otherSchool.items().get(0).tenantId()).isEqualTo(OTHER_TENANT);
    }

    @Test
    @DisplayName("状态筛选：FAILED/PENDING/SETTLED 各自收敛，被驳回的单只出现在 FAILED 桶")
    void queueStateFilterSeparatesStates() {
        PublicId wallet = fundedWallet(owner, 9_000);
        PublicId rejected = withdraw(wallet, 1_000);
        world.wallet.rejectWithdrawal(rejected, "风控拒绝", operator);
        withdraw(wallet, 1_000);

        CursorPage<SettlementRecord> failedOnly = world.wallet.withdrawalQueueInTenant(TENANT, null, 10,
                Set.of(SettlementRecord.State.FAILED));
        assertThat(failedOnly.items()).extracting(SettlementRecord::settlementId).containsExactly(rejected);
        assertThat(failedOnly.items()).allSatisfy(record -> assertThat(record.state())
                .isEqualTo(SettlementRecord.State.FAILED));

        CursorPage<SettlementRecord> pendingOnly = world.wallet.withdrawalQueueInTenant(TENANT, null, 10,
                Set.of(SettlementRecord.State.PENDING));
        assertThat(pendingOnly.items()).hasSize(1);
        assertThat(pendingOnly.items().get(0).state()).isEqualTo(SettlementRecord.State.PENDING);
        assertThat(pendingOnly.items().get(0).settlementId()).isNotEqualTo(rejected);

        assertThat(world.wallet.withdrawalQueueInTenant(TENANT, null, 10,
                Set.of(SettlementRecord.State.SETTLED)).items()).as("从未放款，SETTLED 桶为空").isEmpty();
    }

    @Test
    @DisplayName("V77 状态闸：FAILED 单不可放款（SETTLEMENT_NOT_ELIGIBLE），驳回时冻结已退还")
    void completeWithdrawalOnFailedRecordIsRejected() {
        PublicId wallet = fundedWallet(owner, 5_000);
        PublicId withdrawalId = withdraw(wallet, 1_200);
        world.wallet.rejectWithdrawal(withdrawalId, "未完成出款", operator);
        assertThat(world.frozen(wallet)).as("驳回即解冻").isEqualTo(cny(0));
        assertThat(world.available(wallet)).isEqualTo(cny(5_000));

        assertThatThrownBy(() -> world.wallet.completeWithdrawal(withdrawalId, operator))
                .isInstanceOfSatisfying(V2Exception.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.SETTLEMENT_NOT_ELIGIBLE));
        assertThat(world.settlementStore.findById(withdrawalId).orElseThrow().state())
                .as("越态放款不得改写结算状态").isEqualTo(SettlementRecord.State.FAILED);
        assertThat(world.available(wallet)).isEqualTo(cny(5_000));
    }

    @Test
    @DisplayName("V77 状态闸：SETTLED 单不可驳回（SETTLEMENT_NOT_ELIGIBLE），已出款状态保持")
    void rejectWithdrawalOnSettledRecordIsRejected() {
        PublicId wallet = fundedWallet(owner, 5_000);
        PublicId withdrawalId = withdraw(wallet, 1_200);
        world.wallet.completeWithdrawal(withdrawalId, operator);
        assertThat(world.settlementStore.findById(withdrawalId).orElseThrow().state())
                .isEqualTo(SettlementRecord.State.SETTLED);

        assertThatThrownBy(() -> world.wallet.rejectWithdrawal(withdrawalId, "事后风控", operator))
                .isInstanceOfSatisfying(V2Exception.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.SETTLEMENT_NOT_ELIGIBLE));
        assertThat(world.settlementStore.findById(withdrawalId).orElseThrow().state())
                .as("越态驳回不得改写结算状态").isEqualTo(SettlementRecord.State.SETTLED);
    }

    // ------------------------------------------------------------------ 造数

    /** 开一个属于 {@code TENANT} 的用户钱包并充值到账，返回钱包账户号。 */
    private PublicId fundedWallet(PublicId user, long cents) {
        PublicId wallet = world.userWallet(TENANT, user).accountId();
        world.paidTopUp(user, wallet, cents);
        return wallet;
    }

    private PublicId withdraw(PublicId wallet, long cents) {
        return world.wallet.requestWithdrawal(TENANT, wallet, cny(cents), world.nextKey("withdraw"), operator,
                "trace-queue").withdrawalId();
    }

    /** 只登记结算事实本身（不落账）：用于验证队列谓词按 kind 与租户收窄，不验证领域写路径。 */
    private SettlementRecord syntheticRecord(long tenantId, SettlementCommand.SettlementKind kind,
                                             PublicId walletAccountId) {
        PublicId aggregateId = PublicId.random();
        Money amount = cny(700);
        return SettlementRecord.request(new SettlementCommand("test:" + aggregateId + ':' + kind, kind, aggregateId,
                "test_aggregate", tenantId, kind.requiresPayer() ? walletAccountId : null,
                kind.requiresPayee() ? walletAccountId : null, amount, world.time.now(), "trace-" + kind),
                aggregateId, operator, world.time.now());
    }

    /** 与仓储 {@code ORDER BY id DESC} 同口径的期望顺序（新→旧）。 */
    private static List<PublicId> newestFirst(List<PublicId> ids) {
        List<PublicId> oldestFirst = new ArrayList<>(ids.stream().sorted(PublicId::compare).toList());
        java.util.Collections.reverse(oldestFirst);
        return List.copyOf(oldestFirst);
    }
}
