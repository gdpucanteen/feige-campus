package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandProfileAccessAuditRepository;
import com.feige.v2.commerce.port.StudentVerificationSnapshotPort;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手用户 360° 档案用例（V45，执行文档 §4.6）：聚合只读视图 + 查看即审计。
 *
 * <p>口径：
 * <ul>
 *   <li>档案本体<b>不落库</b>：认证快照、商品/订单统计、信用分、最近商品全部实时聚合——
 *       落库就是会过期的抄本；</li>
 *   <li>每次查看写一行 append-only 访问审计（谁、何时、看了谁、为什么）；
 *       理由必填（契约 minLength 4 与 AdminAuditService 口径一致），不存在无理由查看；</li>
 *   <li>不提供整档案导出；IM 正文不在本档案（90 天生命周期归私信域，且本档案不含会话内容）；</li>
 *   <li>跨校主体按"不存在"处理（404），不泄露他校用户的存在性。</li>
 * </ul>
 */
public class SecondhandUserProfileApplicationService {

    /** 最近商品行的有界条数（契约 maxItems 同源）。 */
    static final int RECENT_LIMIT = 5;

    private final SecondhandListingRepository listings;
    private final SecondhandOrderRepository orders;
    private final SecondhandCreditRepository credits;
    private final SecondhandProfileAccessAuditRepository accessAudit;
    private final StudentVerificationSnapshotPort verifications;
    private final TimeProvider time;
    private final com.feige.v2.kernel.observability.V2Metrics metrics;

    public SecondhandUserProfileApplicationService(SecondhandListingRepository listings,
                                                   SecondhandOrderRepository orders,
                                                   SecondhandCreditRepository credits,
                                                   SecondhandProfileAccessAuditRepository accessAudit,
                                                   StudentVerificationSnapshotPort verifications,
                                                   TimeProvider time,
                                                   com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.listings = Objects.requireNonNull(listings, "listings");
        this.orders = Objects.requireNonNull(orders, "orders");
        this.credits = Objects.requireNonNull(credits, "credits");
        this.accessAudit = Objects.requireNonNull(accessAudit, "accessAudit");
        this.verifications = Objects.requireNonNull(verifications, "verifications");
        this.time = Objects.requireNonNull(time, "time");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /**
     * 查看档案：聚合 + 留痕。租户谓词由各端口承担；subject 的认证快照按 (主体, 本校) 取，
     * 商品/订单统计同租户口径——他校主体在统计上表现为空集，与"不可见"一致。
     */
    public Profile profile(ActiveTenant admin, PublicId subjectId, String reason) {
        Objects.requireNonNull(admin, "admin");
        Objects.requireNonNull(subjectId, "subjectId");
        Invariant.check(admin.role().administrative(), ErrorCode.ACCESS_DENIED, "档案查看需要管理员身份");
        Invariant.check(reason != null && reason.strip().length() >= 4, ErrorCode.VALIDATION_FAILED,
                "查看理由必填（至少 4 字）");
        Instant now = time.now();

        StudentVerificationSnapshotPort.Snapshot verification =
                verifications.snapshot(subjectId, admin.tenantId());
        SecondhandListingRepository.ListingStats listingStats = listings.listingStatsFor(admin.tenantId(),
                subjectId);
        SecondhandOrderRepository.OrderStats orderStats = orders.orderStatsFor(admin.tenantId(), subjectId);
        SecondhandCreditRepository.Score credit = credits.find(admin.tenantId(), subjectId)
                .orElseGet(() -> SecondhandCreditRepository.Score.initial(subjectId));
        long creditEvents = credits.countEvents(admin.tenantId(), subjectId);
        List<SecondhandListing> recent = listings
                .findPageBySeller(admin.tenantId(), subjectId, null, RECENT_LIMIT).items();

        // 查看即留痕：审计写失败 = 本次查看失败（不允许"查了但没留痕"）
        accessAudit.insert(new SecondhandProfileAccessAuditRepository.AccessRecord(
                PublicId.random(), admin.tenantId(), admin.actorId(), subjectId, reason.strip(), now));
        metrics.secondhandProfileAccessed();

        return new Profile(subjectId, verification.status(), listingStats, orderStats,
                new CreditView(credit.score(), creditEvents > 0),
                recent.stream().map(listing -> new RecentListing(listing.listingId(), listing.title(),
                        listing.state(), listing.createdAt())).toList(),
                now);
    }

    /** 契约 {@code SecondhandUserProfile} 的领域形状。 */
    public record Profile(PublicId userId, com.feige.v2.contracts.access.VerificationStatus verification,
                          SecondhandListingRepository.ListingStats listingStats,
                          SecondhandOrderRepository.OrderStats orderStats,
                          CreditView credit, List<RecentListing> recentListings, Instant auditedAt) {

        public Profile {
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(verification, "verification");
            Objects.requireNonNull(listingStats, "listingStats");
            Objects.requireNonNull(orderStats, "orderStats");
            Objects.requireNonNull(credit, "credit");
            Objects.requireNonNull(recentListings, "recentListings");
            recentListings = List.copyOf(recentListings);
            Objects.requireNonNull(auditedAt, "auditedAt");
        }
    }

    public record CreditView(int score, boolean sufficientData) {
    }

    public record RecentListing(PublicId id, String title, SecondhandListing.State state, Instant createdAt) {

        public RecentListing {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(createdAt, "createdAt");
        }
    }
}
