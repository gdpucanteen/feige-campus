package com.feige.v2.commerce.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandListingApplicationService.PublishListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel;
import com.feige.v2.commerce.domain.trade.SecondhandListing.ContactPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.commerce.fakes.CommerceFakes;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商品留言用例（V65 批次）：可见性复用商品详情、只有 ON_SALE 可发言（卖家可自答）、
 * 正文 500 码点上限、作者快照随发言冻结、删除只认作者且幂等。
 */
class SecondhandListingCommentApplicationServiceTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-19T08:00:00Z");
    private static final Money PRICE = Money.ofCnyMinor(19_900L);

    private final TimeProvider.MutableTimeProvider time = TimeProvider.mutable(T0);
    private final CommerceFakes.SecondhandListings listings = new CommerceFakes.SecondhandListings();
    private final CommerceFakes.Reservations reservations = new CommerceFakes.Reservations();
    private final CommerceFakes.Idempotency idempotency = new CommerceFakes.Idempotency();
    private final CommerceFakes.Identifiers identifiers = new CommerceFakes.Identifiers();
    private final CommerceFakes.SecondhandSettings settings = new CommerceFakes.SecondhandSettings();
    private final CommerceFakes.MembershipEntitlements entitlements = new CommerceFakes.MembershipEntitlements();
    private final CommerceFakes.Verifications verifications = new CommerceFakes.Verifications(true);
    private final CommerceFakes.SecondhandOrders orders = new CommerceFakes.SecondhandOrders();
    private final CommerceFakes.SecondhandListingComments comments = new CommerceFakes.SecondhandListingComments();
    private final SecondhandPolicyApplicationService policy = new SecondhandPolicyApplicationService(listings,
            settings, entitlements, verifications, time);
    private final SecondhandListingApplicationService listingService = new SecondhandListingApplicationService(
            listings, orders, reservations, idempotency, identifiers, time, policy,
            com.feige.v2.kernel.observability.V2Metrics.noop());
    private final SecondhandListingCommentApplicationService service =
            new SecondhandListingCommentApplicationService(listingService, comments, verifications, time);

    private final PublicId seller = PublicId.random();
    private final PublicId buyer = PublicId.random();
    private final PublicId stranger = PublicId.random();

    private SecondhandListing published;
    private int keySequence;

    @BeforeEach
    void setUp() {
        published = listingService.publish(tenantOf(seller), publishCommand(), IdempotencyKey.of("comment-key-seed"));
    }

    @Test
    @DisplayName("发表留言：作者认证快照随发言冻结（VERIFIED + 本校），卖家可留言自己的商品")
    void postFreezesVerificationSnapshotAndAllowsSellerSelfReply() {
        var byBuyer = service.post(tenantOf(buyer), published.listingId(), "还在吗？可以刀一点吗", false);
        var bySeller = service.post(tenantOf(seller), published.listingId(), "在的，小刀可以", false);

        assertThat(byBuyer.body()).isEqualTo("还在吗？可以刀一点吗");
        assertThat(byBuyer.verification().verification()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(byBuyer.verification().verificationSchoolId()).isEqualTo(TENANT);
        assertThat(byBuyer.state()).isEqualTo(SecondhandListingComment.State.PUBLISHED);
        // 卖家答疑是留言区常态：没有卖家拦截也没有卖家豁免，只看商品状态
        assertThat(bySeller.authorId()).isEqualTo(seller);
        assertThat(comments.all()).hasSize(2);
    }

    @Test
    @DisplayName("正文上限是 500 码点：501 个 BMP 字符被拒；250 个增补字符（500 UTF-16 单元）合法")
    void bodyLimitIsFiveHundredCodePoints() {
        var thrown = catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(),
                "x".repeat(501), false));
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);

        var astral = service.post(tenantOf(buyer), published.listingId(), "🎓".repeat(250), false);
        assertThat(astral.body().codePointCount(0, astral.body().length())).isEqualTo(250);

        var blank = catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(), "   ", false));
        assertThat(blank).isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("非 ON_SALE 商品留言 409（本人可见的已下架商品）；跨校/不存在 404（与详情同口径）")
    void postRequiresVisibleOnSaleListing() {
        listingService.remove(tenantOf(seller),
                new SecondhandListingApplicationService.RemoveListing(TENANT, published.listingId(), null));

        // 卖家可见自己的已下架商品（详情 403 口径放行 owner），409 由"必须 ON_SALE"把守
        var removed = catchThrowable(() -> service.post(tenantOf(seller), published.listingId(), "重新挂前答疑", false));
        assertThat(removed).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) removed).errorCode()).isEqualTo(ErrorCode.CONFLICT);

        // 同校他人读已下架商品：详情口径 403 先行
        var hidden = catchThrowable(() -> service.post(tenantOf(buyer), published.listingId(), "还能买吗", false));
        assertThat(hidden).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) hidden).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);

        var unknown = catchThrowable(() -> service.post(tenantOf(buyer), PublicId.random(), "随便问问", false));
        assertThat(unknown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) unknown).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("留言列表：旧→新、只含未删除；作者软删后从列表消失")
    void listReturnsPublishedOnlyInIdOrder() {
        service.post(tenantOf(buyer), published.listingId(), "第一条", false);
        var second = service.post(tenantOf(stranger), published.listingId(), "第二条", true);
        service.delete(tenantOf(stranger), second.id());

        var page = service.list(tenantOf(buyer), published.listingId(), null, 20);

        assertThat(page.items()).extracting(SecondhandListingComment::body).containsExactly("第一条");
        assertThat(page.items()).allSatisfy(comment ->
                assertThat(comment.state()).isEqualTo(SecondhandListingComment.State.PUBLISHED));
    }

    @Test
    @DisplayName("删除：作者本人可删（软删事实保留），他人 403，未知/跨校 404，重复删幂等")
    void deleteIsAuthorOnlyAndIdempotent() {
        var comment = service.post(tenantOf(buyer), published.listingId(), "来删着玩的", false);

        var strangerDelete = catchThrowable(() -> service.delete(tenantOf(stranger), comment.id()));
        assertThat(strangerDelete).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) strangerDelete).errorCode()).isEqualTo(ErrorCode.ACCESS_DENIED);

        service.delete(tenantOf(buyer), comment.id());
        // findById 不限状态（删除幂等判定需要看到 DELETED 行）；读者侧的不可见由 list 用例证明
        assertThat(comments.findById(comment.id()).orElseThrow().state())
                .isEqualTo(SecondhandListingComment.State.DELETED);

        // 重复删：对已删留言再删静默幂等（不区分"本次删的"与"早已删的"）
        service.delete(tenantOf(buyer), comment.id());
        assertThat(comments.all()).hasSize(1);

        var unknown = catchThrowable(() -> service.delete(tenantOf(buyer), PublicId.random()));
        assertThat(unknown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) unknown).errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    // ------------------------------------------------------------------ 夹具

    private PublishListing publishCommand() {
        return new PublishListing(TENANT, "九成新考研英语真题", "无笔记", ConditionLevel.LIKE_NEW, PRICE, null,
                List.of(), ContactPolicy.DM_ONLY, false);
    }

    private ActiveTenant tenantOf(PublicId actor) {
        return new ActiveTenant(actor, TENANT, TENANT, ActorRole.STUDENT, 1L, null);
    }
}
