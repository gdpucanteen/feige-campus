package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService;
import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService.CreditView;
import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService.Profile;
import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService.RecentListing;
import com.feige.v2.commerce.port.SecondhandListingRepository.ListingStats;
import com.feige.v2.commerce.port.SecondhandOrderRepository.OrderStats;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.rest.V2Wire;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 二手用户 360° 档案的交付面（契约 {@code GET /api/v2/admin/secondhand/users/{id}/profile}，V45）。
 *
 * <p>查看即审计双轨：{@code secondhand_user_profile_access}（subject 维度，应用服务写）+
 * {@code SECONDHAND_PROFILE_VIEW} 操作审计（操作者维度，本类写）。聚合、留痕、fail-closed
 * 全在应用服务；本类只做身份、参数与形状映射。
 */
@RestController
@RequestMapping("/api/v2/admin/secondhand")
public class V2AdminSecondhandProfileController {

    private final SecondhandUserProfileApplicationService profiles;
    private final AdminAuditService adminAudit;

    public V2AdminSecondhandProfileController(SecondhandUserProfileApplicationService profiles,
                                              AdminAuditService adminAudit) {
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
    }

    @GetMapping("/users/{id}/profile")
    public ProfileView profile(@PathVariable String id,
                               @RequestParam(name = "reason") String reason,
                               HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        if (reason == null || reason.strip().length() < 4) {
            throw ErrorCode.VALIDATION_FAILED.of("查看理由必填（至少 4 字，随访问审计落库）");
        }
        PublicId subjectId = requireId(id);
        Profile profile = profiles.profile(admin, subjectId, reason);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.SECONDHAND_PROFILE_VIEW,
                "secondhand_user", subjectId, reason.strip(), null,
                null, "verification=" + profile.verification(),
                V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return ProfileView.of(profile);
    }

    // ------------------------------------------------------------------ 契约形状

    /** 契约 {@code SecondhandUserProfile}。 */
    public record ProfileView(String userId, String verification, ListingStatsView listingStats,
                              OrderStatsView orderStats, CreditScoreView credit,
                              List<RecentListingView> recentListings, Instant auditedAt) {

        static ProfileView of(Profile profile) {
            return new ProfileView(profile.userId().value(),
                    AdminStateVocabulary.requireEmitted("SecondhandUserProfile.verification",
                            profile.verification().name(), profile.userId()),
                    ListingStatsView.of(profile.listingStats()),
                    OrderStatsView.of(profile.orderStats()),
                    CreditScoreView.of(profile.credit()),
                    profile.recentListings().stream().map(RecentListingView::of).toList(),
                    profile.auditedAt());
        }
    }

    /** 契约 {@code SecondhandUserProfile.listingStats}。 */
    public record ListingStatsView(long total, long onSale, long reviewing, long rejected, long sold) {

        static ListingStatsView of(ListingStats stats) {
            return new ListingStatsView(stats.total(), stats.onSale(), stats.reviewing(), stats.rejected(),
                    stats.sold());
        }
    }

    /** 契约 {@code SecondhandUserProfile.orderStats}。 */
    public record OrderStatsView(long buyerTotal, long buyerCompleted, long sellerTotal, long sellerCompleted) {

        static OrderStatsView of(OrderStats stats) {
            return new OrderStatsView(stats.buyerTotal(), stats.buyerCompleted(), stats.sellerTotal(),
                    stats.sellerCompleted());
        }
    }

    /** 契约 {@code SecondhandUserProfile.credit}。 */
    public record CreditScoreView(int score, boolean sufficientData) {

        static CreditScoreView of(CreditView credit) {
            return new CreditScoreView(credit.score(), credit.sufficientData());
        }
    }

    /** 契约 {@code SecondhandUserProfile.recentListings[]}。 */
    public record RecentListingView(String id, String title, String state, Instant createdAt) {

        static RecentListingView of(RecentListing listing) {
            return new RecentListingView(listing.id().value(), listing.title(),
                    AdminStateVocabulary.requireEmitted("SecondhandListing.state",
                            listing.state().name(), listing.id()),
                    listing.createdAt());
        }
    }

    private static PublicId requireId(String raw) {
        if (!PublicId.isValid(raw)) {
            throw ErrorCode.VALIDATION_FAILED.of("id 不是合法的 UUIDv7 标识");
        }
        return PublicId.parse(raw);
    }
}
