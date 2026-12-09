package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Campaign;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.ItemKind;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Position;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.DiscountType;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SecondhandCampaignPayload(
        @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{0,31}") String key,
        @NotBlank @Size(max = 64) String title,
        @NotNull Position position,
        @NotNull Boolean enabled,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt,
        @NotNull @Size(max = 20) List<@NotBlank String> categoryCodes,
        @NotNull ItemKind itemKind,
        @NotNull @Size(max = 30) List<@NotBlank String> listingIds,
        SubsidyPayload subsidy,
        String campusId) {

    public SecondhandCampaignPayload(String key, String title, Position position, Boolean enabled,
            Instant startsAt, Instant endsAt, List<String> categoryCodes, ItemKind itemKind,
            List<String> listingIds) {
        this(key, title, position, enabled, startsAt, endsAt, categoryCodes, itemKind, listingIds, null, null);
    }

    Campaign toDomain() {
        var ids = listingIds.stream().map(value -> {
            if (!PublicId.isValid(value)) throw ErrorCode.VALIDATION_FAILED.of("精选商品 ID 必须为合法资源 ID");
            return PublicId.parse(value);
        }).toList();
        if (campusId != null && !PublicId.isValid(campusId)) {
            throw ErrorCode.VALIDATION_FAILED.of("campusId 必须为合法校区 ID");
        }
        return new Campaign(key, title, position, enabled, startsAt, endsAt, categoryCodes, itemKind, ids,
                subsidy == null ? Subsidy.disabled() : subsidy.toDomain(),
                campusId == null ? null : PublicId.parse(campusId));
    }

    static SecondhandCampaignPayload of(Campaign campaign) {
        return new SecondhandCampaignPayload(campaign.key(), campaign.title(), campaign.position(), campaign.enabled(),
                campaign.startsAt(), campaign.endsAt(), campaign.categoryCodes(), campaign.itemKind(),
                campaign.listingIds().stream().map(PublicId::value).toList(), SubsidyPayload.of(campaign.subsidy()),
                campaign.campusId() == null ? null : campaign.campusId().value());
    }

    public record SubsidyPayload(String currency, Boolean enabled, Long totalBudgetMinor, DiscountType discountType,
            Long discountValue, Long perOrderCapMinor, Long perBuyerCapMinor) {
        Subsidy toDomain() {
            if (!com.feige.v2.kernel.money.Money.CNY.equals(currency)
                    || enabled == null || totalBudgetMinor == null || discountType == null || discountValue == null
                    || perOrderCapMinor == null || perBuyerCapMinor == null) {
                throw ErrorCode.VALIDATION_FAILED.of("专题补贴配置不完整");
            }
            return new Subsidy(enabled, totalBudgetMinor, discountType, discountValue,
                    perOrderCapMinor, perBuyerCapMinor);
        }

        static SubsidyPayload of(Subsidy subsidy) {
            return new SubsidyPayload(com.feige.v2.kernel.money.Money.CNY, subsidy.enabled(),
                    subsidy.totalBudgetMinor(), subsidy.discountType(),
                    subsidy.discountValue(), subsidy.perOrderCapMinor(), subsidy.perBuyerCapMinor());
        }
    }
}
