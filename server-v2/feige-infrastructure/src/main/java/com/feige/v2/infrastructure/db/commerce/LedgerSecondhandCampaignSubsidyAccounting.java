package com.feige.v2.infrastructure.db.commerce;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.port.SecondhandCampaignSubsidyAccountingPort;
import com.feige.v2.kernel.error.ErrorCode;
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

/** Posts campaign subsidy funding and release as balanced entries in the platform tenant ledger. */
public final class LedgerSecondhandCampaignSubsidyAccounting implements SecondhandCampaignSubsidyAccountingPort {

    private static final String CURRENCY = Money.CNY;
    private final LedgerApplicationService ledger;

    public LedgerSecondhandCampaignSubsidyAccounting(LedgerApplicationService ledger) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
    }

    @Override
    public Money confirmedPlatformRevenueAvailable(long tenantId) {
        LedgerAccount revenue = requireAccount(tenantId, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE);
        return ledger.balanceOf(revenue.accountId(), LedgerBalanceSlot.AVAILABLE).balance();
    }

    @Override
    public void allocate(long tenantId, String campaignKey, String businessEventKey, Money amount) {
        transferFromRevenue("allocate", tenantId, campaignKey, businessEventKey, amount);
    }

    @Override
    public void restoreFromPlatformRevenue(long tenantId, String campaignKey, String businessEventKey, Money amount) {
        transferFromRevenue("restore", tenantId, campaignKey, businessEventKey, amount);
    }

    @Override
    public void disburseToSeller(long tenantId, String campaignKey, PublicId orderId, PublicId sellerWalletId,
            String businessEventKey, Money amount) {
        requireRequest(tenantId, campaignKey, businessEventKey, amount);
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(sellerWalletId, "sellerWalletId");
        LedgerAccount subsidy = requireAccount(tenantId, LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY);
        LedgerAccount sellerWallet = ledger.findAccount(sellerWalletId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("卖家钱包账户不存在"));
        if (sellerWallet.tenantId() != tenantId || sellerWallet.type() != LedgerAccountType.USER_WALLET
                || sellerWallet.nature() != AccountNature.LIABILITY || !CURRENCY.equals(sellerWallet.currency())
                || sellerWallet.ownerId() == null) {
            throw ErrorCode.TENANT_MISMATCH.of("卖家钱包账户不属于当前学校或账户类型无效");
        }
        String eventId = eventId("seller-disburse", tenantId, campaignKey, businessEventKey, orderId.value());
        List<LedgerLeg> legs = List.of(
                leg(subsidy.accountId(), orderId, LedgerDirection.DEBIT, amount),
                leg(sellerWalletId, orderId, LedgerDirection.CREDIT, amount));
        ledger.post(eventId, tenantId, legs, null);
    }

    private void transferFromRevenue(String action, long tenantId, String campaignKey, String businessEventKey,
            Money amount) {
        requireRequest(tenantId, campaignKey, businessEventKey, amount);
        LedgerAccount revenue = requireAccount(tenantId, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE);
        LedgerAccount subsidy = requireAccount(tenantId, LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY);
        String eventId = eventId(action, tenantId, campaignKey, businessEventKey);
        ledger.post(eventId, tenantId, List.of(
                leg(revenue.accountId(), subsidy.accountId(), LedgerDirection.DEBIT, amount),
                leg(subsidy.accountId(), subsidy.accountId(), LedgerDirection.CREDIT, amount)), null);
    }

    @Override
    public void returnUncommitted(long tenantId, String campaignKey, String businessEventKey, Money amount) {
        requireRequest(tenantId, campaignKey, businessEventKey, amount);
        LedgerAccount revenue = requireAccount(tenantId, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE);
        LedgerAccount subsidy = requireAccount(tenantId, LedgerAccountType.PLATFORM_SUBSIDY, AccountNature.LIABILITY);
        String eventId = eventId("return", tenantId, campaignKey, businessEventKey);
        ledger.post(eventId, tenantId, List.of(
                leg(subsidy.accountId(), subsidy.accountId(), LedgerDirection.DEBIT, amount),
                leg(revenue.accountId(), subsidy.accountId(), LedgerDirection.CREDIT, amount)), null);
    }

    private LedgerAccount requireAccount(long tenantId, LedgerAccountType type, AccountNature nature) {
        return ledger.findPlatformAccount(tenantId, type, nature, CURRENCY)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("租户 " + tenantId + " 缺少 " + type + " 账户"));
    }

    private static LedgerLeg leg(PublicId accountId, PublicId sourceId, LedgerDirection direction, Money amount) {
        return new LedgerLeg(accountId, direction, LedgerBalanceSlot.AVAILABLE, amount,
                LedgerSourceType.SETTLEMENT, sourceId, null);
    }

    private static void requireRequest(long tenantId, String campaignKey, String businessEventKey, Money amount) {
        if (tenantId <= 0 || campaignKey == null || campaignKey.isBlank() || campaignKey.length() > 32
                || businessEventKey == null || businessEventKey.isBlank() || businessEventKey.length() > 192) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴账务范围或事件键无效");
        }
        if (amount == null || !CURRENCY.equals(amount.currency()) || !amount.isPositive()) {
            throw ErrorCode.VALIDATION_FAILED.of("专题补贴账务金额须为正 CNY");
        }
    }

    private static String eventId(String action, long tenantId, String campaignKey, String businessEventKey) {
        return eventId(action, tenantId, campaignKey, businessEventKey, "");
    }

    private static String eventId(String action, long tenantId, String campaignKey, String businessEventKey,
            String discriminator) {
        String canonical = "secondhand-subsidy|" + action + "|" + tenantId + "|" + campaignKey + "|"
                + businessEventKey + "|" + discriminator;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return "secondhand-subsidy:" + action + ":" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JDK must provide SHA-256", ex);
        }
    }
}
