package com.feige.v2.infrastructure.db.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class LedgerSecondhandCampaignSubsidyAccountingTest {

    private static final long TENANT = 441L;
    private static final String CAMPAIGN = "welcome-week";
    private static final String EVENT_KEY = "settings:19:allocate";
    private static final Money AMOUNT = Money.ofCnyMinor(1250);
    private static final PublicId REVENUE_ID = PublicId.parse("01988880-8888-7000-8000-000000000441");
    private static final PublicId SUBSIDY_ID = PublicId.parse("01988880-8888-7000-8000-000000000442");
    private static final PublicId SELLER_WALLET_ID = PublicId.parse("01988880-8888-7000-8000-000000000443");
    private static final PublicId ORDER_ID = PublicId.parse("01988880-8888-7000-8000-000000000444");

    private final LedgerApplicationService ledger = mock(LedgerApplicationService.class);
    private final LedgerSecondhandCampaignSubsidyAccounting accounting =
            new LedgerSecondhandCampaignSubsidyAccounting(ledger);

    @Test
    @DisplayName("拨款将已确认平台收入借记并将补贴负债贷记，事件键确定且重放保持一致")
    void allocationPostsDeterministicBalancedTransfer() {
        givenPlatformAccounts();

        accounting.allocate(TENANT, CAMPAIGN, EVENT_KEY, AMOUNT);
        accounting.allocate(TENANT, CAMPAIGN, EVENT_KEY, AMOUNT);

        ArgumentCaptor<String> eventIds = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<LedgerLeg>> legs = ArgumentCaptor.forClass(List.class);
        verify(ledger, org.mockito.Mockito.times(2)).post(eventIds.capture(), org.mockito.ArgumentMatchers.eq(TENANT),
                legs.capture(), org.mockito.ArgumentMatchers.isNull());
        assertThat(eventIds.getAllValues()).hasSize(2).allMatch(eventIds.getAllValues().getFirst()::equals);
        assertThat(eventIds.getValue()).hasSizeLessThanOrEqualTo(192);
        assertThat(legs.getAllValues().getFirst()).containsExactly(
                leg(REVENUE_ID, LedgerDirection.DEBIT), leg(SUBSIDY_ID, LedgerDirection.CREDIT));
        assertThat(legs.getAllValues().getLast()).isEqualTo(legs.getAllValues().getFirst());
    }

    @Test
    @DisplayName("未核销预算返还时借记补贴负债并贷记平台收入")
    void returnPostsBalancedTransferInOppositeDirection() {
        givenPlatformAccounts();

        accounting.returnUncommitted(TENANT, CAMPAIGN, EVENT_KEY, AMOUNT);

        ArgumentCaptor<List<LedgerLeg>> legs = ArgumentCaptor.forClass(List.class);
        verify(ledger).post(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(TENANT),
                legs.capture(), org.mockito.ArgumentMatchers.isNull());
        assertThat(legs.getValue()).containsExactly(
                leg(SUBSIDY_ID, LedgerDirection.DEBIT), leg(REVENUE_ID, LedgerDirection.CREDIT));
    }

    @Test
    @DisplayName("平台收入恢复补贴预算仍为复式拨款，且采用独立于初次拨款的幂等事件键")
    void restorationPostsASeparateDeterministicFundingEvent() {
        givenPlatformAccounts();

        accounting.allocate(TENANT, CAMPAIGN, EVENT_KEY, AMOUNT);
        accounting.restoreFromPlatformRevenue(TENANT, CAMPAIGN, EVENT_KEY, AMOUNT);

        ArgumentCaptor<String> eventIds = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<LedgerLeg>> legs = ArgumentCaptor.forClass(List.class);
        verify(ledger, org.mockito.Mockito.times(2)).post(eventIds.capture(), org.mockito.ArgumentMatchers.eq(TENANT),
                legs.capture(), org.mockito.ArgumentMatchers.isNull());
        assertThat(eventIds.getAllValues()).doesNotHaveDuplicates();
        assertThat(legs.getAllValues().getLast()).containsExactly(
                leg(REVENUE_ID, LedgerDirection.DEBIT), leg(SUBSIDY_ID, LedgerDirection.CREDIT));
    }

    @Test
    @DisplayName("核销补贴付款绑定订单并向同校卖家钱包复式过账，重放不改变幂等事件")
    void disbursesCampaignSubsidyToSellerWalletIdempotently() {
        givenPlatformAccounts();
        givenSellerWallet(TENANT);

        accounting.disburseToSeller(TENANT, CAMPAIGN, ORDER_ID, SELLER_WALLET_ID, "order:812:subsidy", AMOUNT);
        accounting.disburseToSeller(TENANT, CAMPAIGN, ORDER_ID, SELLER_WALLET_ID, "order:812:subsidy", AMOUNT);

        ArgumentCaptor<String> eventIds = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<LedgerLeg>> legs = ArgumentCaptor.forClass(List.class);
        verify(ledger, org.mockito.Mockito.times(2)).post(eventIds.capture(), org.mockito.ArgumentMatchers.eq(TENANT),
                legs.capture(), org.mockito.ArgumentMatchers.isNull());
        assertThat(eventIds.getAllValues()).hasSize(2).allMatch(eventIds.getAllValues().getFirst()::equals);
        assertThat(legs.getAllValues().getFirst()).containsExactly(
                leg(SUBSIDY_ID, LedgerDirection.DEBIT, ORDER_ID),
                leg(SELLER_WALLET_ID, LedgerDirection.CREDIT, ORDER_ID));
        accounting.allocate(TENANT, CAMPAIGN, "order:812:subsidy", AMOUNT);
        ArgumentCaptor<String> allEventIds = ArgumentCaptor.forClass(String.class);
        verify(ledger, org.mockito.Mockito.times(3)).post(allEventIds.capture(), org.mockito.ArgumentMatchers.eq(TENANT),
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.isNull());
        assertThat(allEventIds.getAllValues().get(0)).isEqualTo(allEventIds.getAllValues().get(1));
        assertThat(allEventIds.getAllValues().get(2)).isNotEqualTo(allEventIds.getAllValues().get(0));
    }

    @Test
    @DisplayName("拒绝向其他学校的卖家钱包拨款")
    void rejectsCrossTenantSellerWalletBeforePosting() {
        givenPlatformAccounts();
        givenSellerWallet(TENANT + 1);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> accounting.disburseToSeller(TENANT, CAMPAIGN,
                ORDER_ID, SELLER_WALLET_ID, "order:812:subsidy", AMOUNT))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class)
                .extracting(ex -> ((com.feige.v2.kernel.error.V2Exception) ex).errorCode())
                .isEqualTo(com.feige.v2.kernel.error.ErrorCode.TENANT_MISMATCH);
        org.mockito.Mockito.verify(ledger, org.mockito.Mockito.never()).post(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.isNull());
    }

    private void givenPlatformAccounts() {
        when(ledger.findPlatformAccount(TENANT, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE, "CNY"))
                .thenReturn(Optional.of(LedgerAccount.openPlatformAccount(REVENUE_ID, TENANT,
                        LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE, "CNY")));
        when(ledger.findPlatformAccount(TENANT, LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY, "CNY"))
                .thenReturn(Optional.of(LedgerAccount.openPlatformAccount(SUBSIDY_ID, TENANT,
                        LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY, "CNY")));
    }

    private void givenSellerWallet(long tenantId) {
        when(ledger.findAccount(SELLER_WALLET_ID)).thenReturn(Optional.of(LedgerAccount.open(
                SELLER_WALLET_ID, tenantId, LedgerAccountType.USER_WALLET, PublicId.random(), "CNY")));
    }

    private static LedgerLeg leg(PublicId accountId, LedgerDirection direction) {
        return leg(accountId, direction, SUBSIDY_ID);
    }

    private static LedgerLeg leg(PublicId accountId, LedgerDirection direction, PublicId sourceId) {
        return new LedgerLeg(accountId, direction, LedgerBalanceSlot.AVAILABLE, AMOUNT,
                LedgerSourceType.SETTLEMENT, sourceId, null);
    }
}
