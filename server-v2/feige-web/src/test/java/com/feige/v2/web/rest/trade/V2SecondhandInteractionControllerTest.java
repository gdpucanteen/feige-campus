package com.feige.v2.web.rest.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.SecondhandListingCommentApplicationService;
import com.feige.v2.commerce.application.SecondhandListingWantApplicationService;
import com.feige.v2.commerce.application.SecondhandSellerSummaryApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandListingComment;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 二手互动面（V65 批次）的线上 JSON 形状：want 三态、留言列表/发表/删除、卖家概览、用户橱窗。
 * 业务规则在应用服务内裁决（应用层测试覆盖），这里证明"线上形状与契约一致"：
 * {@code tenantId}/{@code listingId} 是十进制/UUID 字符串、匿名留言作者换成稳定别名、
 * {@code ratingAverage} 无评分时整个键缺席（non_null 序列化）。
 */
@DisplayName("二手互动面的 REST 交付面")
class V2SecondhandInteractionControllerTest {

    private static final String IDEMPOTENT = "interaction-0001";

    private final SecondhandListingWantApplicationService wants =
            mock(SecondhandListingWantApplicationService.class);
    private final SecondhandListingCommentApplicationService comments =
            mock(SecondhandListingCommentApplicationService.class);
    private final SecondhandSellerSummaryApplicationService sellerSummaries =
            mock(SecondhandSellerSummaryApplicationService.class);
    private final SecondhandListingApplicationService listings =
            mock(SecondhandListingApplicationService.class);
    private final com.feige.v2.content.port.AuthorQueryPort authors =
            mock(com.feige.v2.content.port.AuthorQueryPort.class);
    private MockMvc mvc;

    private final PublicId commenter = PublicId.random();
    private final PublicId anonymousCommenter = PublicId.random();

    @BeforeEach
    void setUp() {
        mvc = V2TradeEndpointHarness.mvc(new V2SecondhandInteractionController(wants, comments, sellerSummaries,
                listings, authors));
        // 批量身份查询与逐条 findAuthor 同语义（与端口 default 方法一致）：列表/橱窗改批量后，
        // 本类所有 stub findAuthor 的用例自动在 findAuthors 路径上生效，不逐处重复打桩。
        when(authors.findAuthors(org.mockito.ArgumentMatchers.anyList())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            List<PublicId> ids = inv.getArgument(0);
            return ids.stream().map(id -> authors.findAuthor(id)).flatMap(Optional::stream).toList();
        });
    }

    /** 指定方法已被调用的次数：400 类失败用例用它断言"交互次数不增长"（Mockito 无按方法计数的现成 API）。 */
    private static int invocationCount(Object mock, String methodName) {
        return (int) org.mockito.Mockito.mockingDetails(mock).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals(methodName))
                .count();
    }

    @Test
    @DisplayName("POST want：200 + SecondhandWantState 形状；缺 Idempotency-Key 400")
    void wantReturnsContractShapeAndRequiresKey() throws Exception {
        when(wants.want(any(), any())).thenReturn(new SecondhandListingWantApplicationService.WantState(
                V2TradeEndpointHarness.LISTING, true, 12L));

        mvc.perform(post("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/want")
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", IDEMPOTENT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.listingId").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.wanted").value(true))
                .andExpect(jsonPath("$.wantCount").value(12));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(wants).want(actor.capture(), org.mockito.ArgumentMatchers.eq(V2TradeEndpointHarness.LISTING));
        assertThat(actor.getValue().tenantId()).as("租户取自签名态").isEqualTo(V2TradeEndpointHarness.TENANT);

        // 缺键探测放在成功用例之后也不影响判定：键缺失时交互次数不增长
        int before = invocationCount(wants, "want");
        mvc.perform(post("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/want")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        org.mockito.Mockito.verify(wants, org.mockito.Mockito.times(before)).want(any(), any());
    }

    @Test
    @DisplayName("GET/DELETE want：同一形状；DELETE 后 wanted=false；非法路径 ID 400 不进领域")
    void wantStateAndUnwantShareShape() throws Exception {
        when(wants.stateOf(any(), any())).thenReturn(new SecondhandListingWantApplicationService.WantState(
                V2TradeEndpointHarness.LISTING, true, 3L));
        when(wants.unwant(any(), any())).thenReturn(new SecondhandListingWantApplicationService.WantState(
                V2TradeEndpointHarness.LISTING, false, 2L));

        mvc.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/want")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wanted").value(true))
                .andExpect(jsonPath("$.wantCount").value(3));

        mvc.perform(delete("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/want")
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", "unwant-key-0001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wanted").value(false))
                .andExpect(jsonPath("$.wantCount").value(2));

        mvc.perform(get("/api/v2/secondhand/listings/zzz-not-a-uuid/want")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("留言列表：认证状态取落库冻结的那一格；匿名作者换稳定别名 + 脱敏展示名")
    void commentListMasksAnonymousAuthor() throws Exception {
        Instant at = V2TradeEndpointHarness.T0;
        PublicId pseudonym = PublicId.random();
        when(comments.list(any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new CursorPage<>(List.of(
                        comment(commenter, "在吗", false, at),
                        // 匿名留言的作者当初没认证：写死 VERIFIED 的旧实现会在这里露馅
                        comment(anonymousCommenter, "蹲一个低价", true, VerificationStatus.UNVERIFIED,
                                at.plusSeconds(60))),
                        V2TradeEndpointHarness.MEDIA.value(), true));
        // 身份侧"当前"快照已掉认证：展示名跟当前走，认证状态跟落库那一刻走
        when(authors.findAuthor(commenter)).thenReturn(Optional.of(new AuthorSnapshot(
                commenter, "张同学", (long) V2TradeEndpointHarness.TENANT, VerificationStatus.UNVERIFIED, false)));
        // P2（2026-11-07）：留言列表展示名走批量端口，桩同口径
        when(authors.findAuthors(any())).thenReturn(java.util.List.of(new AuthorSnapshot(
                commenter, "张同学", (long) V2TradeEndpointHarness.TENANT, VerificationStatus.UNVERIFIED, false)));
        // P2（2026-11-07）：别名口径升级为按商品作用域（pseudonymForScope，G6 防跨商品关联）
        when(authors.pseudonymForScope(anonymousCommenter, V2TradeEndpointHarness.TENANT,
                V2TradeEndpointHarness.LISTING)).thenReturn(pseudonym);

        mvc.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/comments")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").isString())
                .andExpect(jsonPath("$.items[0].listingId").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.items[0].author.authorId").value(commenter.value()))
                .andExpect(jsonPath("$.items[0].author.handle").value("张同学"))
                // 作者事后掉认证不得改写历史留言的展示事实：这一格来自落库时冻结的快照
                .andExpect(jsonPath("$.items[0].author.verification").value("VERIFIED"))
                .andExpect(jsonPath("$.items[0].body").value("在吗"))
                .andExpect(jsonPath("$.items[0].anonymous").value(false))
                .andExpect(jsonPath("$.items[0].createdAt").value(V2TradeEndpointHarness.ISO_T0))
                // 匿名留言：真实作者 ID 不出门，展示名是脱敏常量，认证状态仍是这个人自己的事实
                .andExpect(jsonPath("$.items[1].author.authorId").value(pseudonym.value()))
                .andExpect(jsonPath("$.items[1].author.handle")
                        .value(com.feige.v2.content.application.ContentAccessPolicy.MASKED_AUTHOR_HANDLE))
                .andExpect(jsonPath("$.items[1].author.verification").value("UNVERIFIED"))
                .andExpect(jsonPath("$.items[1].anonymous").value(true))
                .andExpect(jsonPath("$.nextCursor").value(V2TradeEndpointHarness.MEDIA.value()))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("留言读取不消费发表动作准入")
    void commentListDoesNotRequireCommentCreateAction() throws Exception {
        var controller = new V2SecondhandInteractionController(wants, comments, sellerSummaries, listings, authors);
        mvc = V2TradeEndpointHarness.mvc(controller);
        when(comments.list(any(), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new CursorPage<>(List.of(), null, false));

        mvc.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/comments")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    @DisplayName("作者历史匿名留言自助列表只用当前可信身份查询，并返回可供本人处置的原文")
    void ownLegacyAnonymousCommentsAreScopedToAuthenticatedActor() throws Exception {
        var ownLegacy = comment(V2TradeEndpointHarness.STRANGER, "旧匿名留言", true, V2TradeEndpointHarness.T0);
        when(comments.myLegacyAnonymousComments(any(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(20)))
                .thenReturn(new CursorPage<>(List.of(ownLegacy), null, false));
        when(authors.findAuthor(V2TradeEndpointHarness.STRANGER)).thenReturn(Optional.of(new AuthorSnapshot(
                V2TradeEndpointHarness.STRANGER, "本人昵称", (long) V2TradeEndpointHarness.TENANT,
                VerificationStatus.VERIFIED, false)));

        mvc.perform(get("/api/v2/secondhand/me/legacy-anonymous-comments")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(ownLegacy.id().value()))
                .andExpect(jsonPath("$.items[0].listingId").value(ownLegacy.listingId().value()))
                .andExpect(jsonPath("$.items[0].body").value("旧匿名留言"))
                .andExpect(jsonPath("$.items[0].anonymous").value(true))
                .andExpect(jsonPath("$.items[0].author.authorId").value(V2TradeEndpointHarness.STRANGER.value()))
                .andExpect(jsonPath("$.items[0].author.handle").value("本人昵称"));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(comments).myLegacyAnonymousComments(actor.capture(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(20));
        assertThat(actor.getValue().actorId()).isEqualTo(V2TradeEndpointHarness.STRANGER);
        assertThat(actor.getValue().tenantId()).isEqualTo(V2TradeEndpointHarness.TENANT);
    }

    @Test
    @DisplayName("POST 留言：201 + 契约形状；缺 Idempotency-Key 400")
    void createCommentReturns201AndRequiresKey() throws Exception {
        when(comments.post(any(), any(), org.mockito.ArgumentMatchers.eq("还能再便宜吗"),
                org.mockito.ArgumentMatchers.eq(false), any()))
                .thenReturn(comment(commenter, "还能再便宜吗", false, V2TradeEndpointHarness.T0));

        mvc.perform(post("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/comments")
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("{\"body\":\"还能再便宜吗\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.body").value("还能再便宜吗"))
                .andExpect(jsonPath("$.author.authorId").value(commenter.value()))
                .andExpect(jsonPath("$.listingId").value(V2TradeEndpointHarness.LISTING.value()));

        // 键必须真的下传给用例：只验"头在不在"而把键丢掉，同键重试就会落两条公开留言
        ArgumentCaptor<com.feige.v2.contracts.idempotency.IdempotencyKey> forwardedKey =
                ArgumentCaptor.forClass(com.feige.v2.contracts.idempotency.IdempotencyKey.class);
        org.mockito.Mockito.verify(comments)
                .post(any(), any(), org.mockito.ArgumentMatchers.eq("还能再便宜吗"),
                        org.mockito.ArgumentMatchers.eq(false), forwardedKey.capture());
        assertThat(forwardedKey.getValue().value()).isEqualTo(IDEMPOTENT);

        int before = invocationCount(comments, "post");
        mvc.perform(post("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/comments")
                        .header("Authorization", "Bearer stranger-token")
                        .contentType("application/json").content("{\"body\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        org.mockito.Mockito.verify(comments, org.mockito.Mockito.times(before))
                .post(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), any());
    }

    @Test
    @DisplayName("DELETE 留言：204；缺契约声明的 Idempotency-Key 400；应用服务的幂等收口原样可达")
    void deleteCommentReturns204() throws Exception {
        mvc.perform(delete("/api/v2/secondhand/listing-comments/" + PublicId.random().value())
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(delete("/api/v2/secondhand/listing-comments/" + PublicId.random().value())
                        .header("Authorization", "Bearer stranger-token")
                        .header("Idempotency-Key", "delete-comment-key-0001"))
                .andExpect(status().isNoContent());

        org.mockito.Mockito.verify(comments, org.mockito.Mockito.times(1)).delete(any(), any());
    }

    @Test
    @DisplayName("卖家公开概览仅返回账号与完成卖单数")
    void sellerSummaryShape() throws Exception {
        when(sellerSummaries.summaryOf(any(), any())).thenReturn(
                new SecondhandSellerSummaryApplicationService.SellerSummary(V2TradeEndpointHarness.SELLER,
                        7L));

        mvc.perform(get("/api/v2/secondhand/sellers/" + V2TradeEndpointHarness.SELLER.value() + "/summary")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sellerUserId").value(V2TradeEndpointHarness.SELLER.value()))
                .andExpect(jsonPath("$.soldCount").value(7))
                .andExpect(jsonPath("$.ratingAverage").doesNotExist())
                .andExpect(jsonPath("$.ratingCount").doesNotExist());

        when(sellerSummaries.summaryOf(any(), any())).thenReturn(
                new SecondhandSellerSummaryApplicationService.SellerSummary(V2TradeEndpointHarness.SELLER,
                        0L));
        mvc.perform(get("/api/v2/secondhand/sellers/" + V2TradeEndpointHarness.SELLER.value() + "/summary")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratingAverage").doesNotExist())
                .andExpect(jsonPath("$.ratingCount").doesNotExist());
    }

    @Test
    @DisplayName("用户橱窗：ListingPage 形状复用（同契约 SecondhandListing），wantCount 批量携带")
    void userListingsShape() throws Exception {
        when(authors.findAuthor(V2TradeEndpointHarness.SELLER)).thenReturn(Optional.of(new AuthorSnapshot(
                V2TradeEndpointHarness.SELLER, "卖家昵称", (long) V2TradeEndpointHarness.TENANT,
                VerificationStatus.VERIFIED, false)));
        when(listings.showcase(any(), any(), any())).thenReturn(new CursorPage<>(
                List.of(listing()), V2TradeEndpointHarness.MEDIA.value(), true));

        mvc.perform(get("/api/v2/users/" + V2TradeEndpointHarness.SELLER.value() + "/listings")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.items[0].seller.authorId").value(V2TradeEndpointHarness.SELLER.value()))
                .andExpect(jsonPath("$.items[0].seller.handle").value("卖家昵称"))
                .andExpect(jsonPath("$.items[0].wantCount").value(0))
                .andExpect(jsonPath("$.nextCursor").value(V2TradeEndpointHarness.MEDIA.value()))
                .andExpect(jsonPath("$.hasMore").value(true));

        ArgumentCaptor<ActiveTenant> viewer = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(listings).showcase(viewer.capture(), org.mockito.ArgumentMatchers.eq(V2TradeEndpointHarness.SELLER),
                any());
        assertThat(viewer.getValue().tenantId()).as("橱窗只在该租户内取候选").isEqualTo(V2TradeEndpointHarness.TENANT);
    }

    @Test
    @DisplayName("用户橱窗的作者闸：作者不存在 404；归属学校与查看者租户不等 403（两者分开答）")
    void userListingsAuthorGate() throws Exception {
        when(authors.findAuthor(V2TradeEndpointHarness.SELLER)).thenReturn(Optional.empty());
        mvc.perform(get("/api/v2/users/" + V2TradeEndpointHarness.SELLER.value() + "/listings")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        when(authors.findAuthor(V2TradeEndpointHarness.SELLER)).thenReturn(Optional.of(new AuthorSnapshot(
                V2TradeEndpointHarness.SELLER, "外校卖家", 202L, VerificationStatus.VERIFIED, false)));
        mvc.perform(get("/api/v2/users/" + V2TradeEndpointHarness.SELLER.value() + "/listings")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verify(listings, never()).showcase(any(), any(), any());
    }

    // ------------------------------------------------------------------ 夹具

    private SecondhandListingComment comment(PublicId authorId, String body, boolean anonymous, Instant at) {
        return comment(authorId, body, anonymous, VerificationStatus.VERIFIED, at);
    }

    private SecondhandListingComment comment(PublicId authorId, String body, boolean anonymous,
                                             VerificationStatus frozenVerification, Instant at) {
        return new SecondhandListingComment(PublicId.random(), V2TradeEndpointHarness.TENANT,
                V2TradeEndpointHarness.LISTING, authorId, body, anonymous,
                new SecondhandListingComment.AuthorVerification(frozenVerification,
                        (long) V2TradeEndpointHarness.TENANT),
                SecondhandListingComment.State.PUBLISHED, at);
    }

    private static SecondhandListing listing() {
        Instant at = V2TradeEndpointHarness.T0;
        return new SecondhandListing(V2TradeEndpointHarness.LISTING, V2TradeEndpointHarness.TENANT,
                V2TradeEndpointHarness.SELLER, "橱窗里的商品", "描述", SecondhandListing.ConditionLevel.GOOD,
                Money.ofCnyMinor(1500L), null, List.of(), SecondhandListing.ContactPolicy.DM_ONLY, false,
                SecondhandListing.State.ON_SALE, 0L, at, at, 1L, null, null, null);
    }
}
