package com.feige.v2.web.rest.admin;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService;
import com.feige.v2.commerce.application.SecondhandUserProfileApplicationService.CreditView;
import com.feige.v2.commerce.port.SecondhandAdminProfileReadPort;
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

    /** Exact phone lookup is tenant-scoped and always requires an audit reason. */
    @GetMapping("/users/lookup")
    public UserLookupView lookupByPhone(@RequestParam(name = "phone") String phone,
                                        @RequestParam(name = "reason") String reason,
                                        HttpServletRequest request) {
        ActiveTenant admin = V2AdminRequests.schoolAdministrator(request);
        if (phone == null || !phone.strip().matches("\\d{11}")) {
            throw ErrorCode.VALIDATION_FAILED.of("手机号必须为 11 位数字");
        }
        if (reason == null || reason.strip().length() < 4) {
            throw ErrorCode.VALIDATION_FAILED.of("查看理由必填（至少 4 字，随访问审计落库）");
        }
        SecondhandUserProfileApplicationService.UserLookup lookup =
                profiles.findByExactPhone(admin, phone, reason);
        adminAudit.record(admin, AdminAuditService.SensitiveAction.SECONDHAND_PROFILE_VIEW,
                "secondhand_user", lookup.userId(), reason.strip(), null,
                null, "phoneLookup=true", V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
        return new UserLookupView(lookup.userId().value(), lookup.displayName(), lookup.phone(), lookup.auditedAt());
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
    /** Admin-only exact phone lookup result; never exposed to student-facing routes. */
    public record UserLookupView(String userId, String displayName, String phone, Instant auditedAt) {
    }
    public record IdentityView(String userId, String displayName, String phone) {
    }

    public record ListingView(String id, String title, String state, Instant createdAt) {
        static ListingView of(SecondhandAdminProfileReadPort.Listing listing) {
            return new ListingView(listing.id().value(), listing.title(),
                    AdminStateVocabulary.requireEmitted("SecondhandListing.state", listing.state(), listing.id()),
                    listing.createdAt());
        }
    }

    /**
     * 契约 {@code orders} 行：V70 自取地点 / V73 交付事实随行透出（处置争议的上下文；历史单省略）。
     *
     * <p>{@code arbitrationCaseId}（最近一件仲裁案 ID）也在这里透出：管理端订单处置的
     * {@code RULE_ARBITRATION} / {@code EXECUTE_ARBITRATION} 必须带案号寻址，而管理端订单**列表**
     * 下不了它（案卷是密文列，列表读网关没法解密）。这一格是它在页面内唯一的可发现来源。
     */
    public record OrderView(String id, String orderNo, String role, String state, long amountMinor, Instant createdAt,
                            String pickupAddress, String carrierCode, String trackingNo, String arbitrationCaseId) {
        static OrderView of(SecondhandAdminProfileReadPort.Order order) {
            return new OrderView(order.id().value(), order.orderNo(), order.role(), order.state(),
                    order.amountMinor(), order.createdAt(), order.pickupAddress(), order.carrierCode(),
                    order.trackingNo(), order.arbitrationCaseId());
        }
    }

    /** 契约 {@code errandOrders} 行：V74 物品与路线事实随行透出（历史单省略）。 */
    public record ErrandView(String id, String role, String state, Instant createdAt,
                             String pickupPoint, String deliverToPoint, String itemType,
                             String itemDescription, Long itemValueMinor) {
        static ErrandView of(SecondhandAdminProfileReadPort.Errand errand) {
            return new ErrandView(errand.id().value(), errand.role(), errand.state(), errand.createdAt(),
                    errand.pickupPoint(), errand.deliverToPoint(), errand.itemType(),
                    errand.itemDescription(), errand.itemValueMinor());
        }
    }

    public record ConversationView(String conversationId, String listingId, List<MessageView> messages) {
        static ConversationView of(SecondhandAdminProfileReadPort.Conversation conversation) {
            return new ConversationView(conversation.id().value(), conversation.listingId().value(),
                    conversation.messages().stream().map(MessageView::of).toList());
        }
    }

    public record MessageView(String id, String body, Instant sentAt, String readStatus, Instant readAt,
                              String contentState, boolean attachmentPresent, Instant destroyedAt) {
        static MessageView of(SecondhandAdminProfileReadPort.Message message) {
            return new MessageView(message.id().value(), message.body(), message.sentAt(), message.readStatus(),
                    message.readAt(), message.contentState(), message.attachmentPresent(), message.destroyedAt());
        }
    }

    public record CreditEventView(int delta, String reasonCode, String sourceRef, Instant occurredAt) {
        static CreditEventView of(SecondhandAdminProfileReadPort.CreditEvent event) {
            return new CreditEventView(event.delta(), event.reasonCode(), event.sourceRef(), event.occurredAt());
        }
    }

    public record RatingView(String id, int score, String role, String comment, Instant createdAt) {
        static RatingView of(SecondhandAdminProfileReadPort.Rating rating) {
            return new RatingView(rating.id().value(), rating.score(), rating.role(), rating.comment(), rating.createdAt());
        }
    }

    public record RatingsView(boolean available, List<RatingView> items) {
        public RatingsView {
            items = List.copyOf(items);
        }

        static RatingsView of(List<SecondhandAdminProfileReadPort.Rating> ratings) {
            return new RatingsView(!ratings.isEmpty(), ratings.stream().map(RatingView::of).toList());
        }
    }
    public record ProfileView(String userId, IdentityView identity, String verification, ListingStatsView listingStats,
                              OrderStatsView orderStats, CreditScoreView credit,
                              List<RecentListingView> recentListings,
                              List<ListingView> listings, List<OrderView> orders, List<ErrandView> errandOrders,
                              List<ConversationView> conversations, List<CreditEventView> creditEvents,
                              RatingsView ratings, Instant auditedAt) {

        static ProfileView of(Profile profile) {
            return new ProfileView(profile.userId().value(),
                    new IdentityView(profile.identity().userId().value(), profile.identity().displayName(), profile.identity().phone()),
                    AdminStateVocabulary.requireEmitted("SecondhandUserProfile.verification",
                            profile.verification().name(), profile.userId()),
                    ListingStatsView.of(profile.listingStats()),
                    OrderStatsView.of(profile.orderStats()),
                    CreditScoreView.of(profile.credit()),
                    profile.recentListings().stream().map(RecentListingView::of).toList(),
                    profile.detail().listings().stream().map(ListingView::of).toList(),
                    profile.detail().orders().stream().map(OrderView::of).toList(),
                    profile.detail().errands().stream().map(ErrandView::of).toList(),
                    profile.detail().conversations().stream().map(ConversationView::of).toList(),
                    profile.detail().creditEvents().stream().map(CreditEventView::of).toList(),
                    RatingsView.of(profile.detail().ratings()), profile.auditedAt());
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
