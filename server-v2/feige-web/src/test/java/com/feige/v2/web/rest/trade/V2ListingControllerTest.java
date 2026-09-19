package com.feige.v2.web.rest.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 二手商品交付面（契约 {@code createSecondhandListing} / {@code getSecondhandListing}）。
 *
 * <p>这里要证明的是"线上形状与契约一致"，业务规则在 {@code SecondhandListingLifecycleTest} 已覆盖：
 * {@code tenantId} 必须是十进制<b>字符串</b>（数值形态会被 {@code check-contract-sync.mjs} 判红，
 * 也会在浏览器 {@code JSON.parse} 里对 BIGINT 静失真）、{@code mediaIds} 是 UUID 字符串数组、
 * 领域没有事实的字段（{@code seller.handle}、请求侧才有的 {@code contactPolicy}）整个键都不出现。
 */
@DisplayName("二手商品的 REST 交付面")
class V2ListingControllerTest {

    private static final String IDEMPOTENT = "listing-publish-0001";

    private final SecondhandListingApplicationService listings = mock(SecondhandListingApplicationService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2TradeEndpointHarness.mvc(new V2ListingController(listings, authors()));
    }

    @Test
    @DisplayName("POST /secondhand/listings：201 + 契约形状，tenantId 是字符串、mediaIds 是 UUID 串")
    void publishReturnsContractShape() throws Exception {
        when(listings.publish(any(), any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE,
                List.of(V2TradeEndpointHarness.MEDIA)));

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"九成新高数教材","description":"无笔记",
                                 "conditionLevel":"LIKE_NEW","priceAmountMinor":1500,"currency":"CNY",
                                 "category":"教材","mediaIds":["%s"],"contactPolicy":"DM_OR_VERIFY"}
                                """.formatted(V2TradeEndpointHarness.MEDIA.value())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.seller.authorId").value(V2TradeEndpointHarness.SELLER.value()))
                .andExpect(jsonPath("$.title").value("九成新高数教材"))
                .andExpect(jsonPath("$.conditionLevel").value("LIKE_NEW"))
                .andExpect(jsonPath("$.priceAmountMinor").value(1500))
                .andExpect(jsonPath("$.currency").value("CNY"))
                .andExpect(jsonPath("$.category").value("教材"))
                .andExpect(jsonPath("$.mediaIds", org.hamcrest.Matchers.contains(V2TradeEndpointHarness.MEDIA.value())))
                .andExpect(jsonPath("$.state").value("ON_SALE"))
                .andExpect(jsonPath("$.tenantId").value("101"))
                .andExpect(jsonPath("$.viewCount").value(0))
                .andExpect(jsonPath("$.createdAt").value(V2TradeEndpointHarness.ISO_T0))
                .andExpect(jsonPath("$.updatedAt").value(V2TradeEndpointHarness.ISO_T0));
    }

    @Test
    @DisplayName("响应不带领域没有事实的键：seller.handle / seller.verification / contactPolicy 全部缺席")
    void responseOmitsFactsTheDomainDoesNotHold() throws Exception {
        when(listings.publish(any(), any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE, List.of()));

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content(minimalBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seller.handle").doesNotExist())
                .andExpect(jsonPath("$.seller.verification").doesNotExist())
                .andExpect(jsonPath("$.contactPolicy").doesNotExist())
                // 空图片清单不是"零张图"的报文，而是"这一项没有"——non_null 让键整个消失。
                .andExpect(jsonPath("$.mediaIds").doesNotExist());
    }

    @Test
    @DisplayName("命令里的租户与卖家都取自签名态，而不是请求体")
    void publishTakesTenantAndSellerFromSignedContext() throws Exception {
        when(listings.publish(any(), any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE, List.of()));

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token").header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json").content(minimalBody()))
                .andExpect(status().isCreated());

        ArgumentCaptor<SecondhandListingApplicationService.PublishListing> captor =
                ArgumentCaptor.forClass(SecondhandListingApplicationService.PublishListing.class);
        verify(listings).publish(any(), captor.capture(), any());
        assertThat(captor.getValue().tenantId()).isEqualTo(V2TradeEndpointHarness.TENANT);
    }

    @Test
    @DisplayName("缺 Idempotency-Key 直接 400：不给领域的重放判定留歧义")
    void missingIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/secondhand/listings").header("Authorization", "Bearer seller-token")
                        .contentType("application/json").content(minimalBody()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(listings, never()).publish(any(), any(), any());
    }

    @Test
    @DisplayName("契约外的字段被拒成 400（additionalProperties:false 的服务端那一半）")
    void unknownPropertyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/secondhand/listings").header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"title":"带多余字段的标题","description":"x","conditionLevel":"GOOD",
                                 "priceAmountMinor":100,"currency":"CNY","sellerId":"%s"}
                                """.formatted(V2TradeEndpointHarness.STRANGER.value())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(listings, never()).publish(any(), any(), any());
    }

    @Test
    @DisplayName("取值域按契约收紧：未知成色、负金额、非法媒体 ID、短标题都是 400")
    void valueRangesAreEnforced() throws Exception {
        mvc.perform(post("/api/v2/secondhand/listings").header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"title":"未知成色的商品","description":"x","conditionLevel":"LIKE_NEWISH",
                                 "priceAmountMinor":100,"currency":"CNY"}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/secondhand/listings").header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"title":"负价格的商品","description":"x","conditionLevel":"GOOD",
                                 "priceAmountMinor":-1,"currency":"CNY"}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/secondhand/listings").header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"title":"媒体 ID 非法的商品","description":"x","conditionLevel":"GOOD",
                                 "priceAmountMinor":100,"currency":"CNY","mediaIds":["not-a-uuid"]}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v2/secondhand/listings").header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT).contentType("application/json")
                        .content("""
                                {"title":"短","description":"x","conditionLevel":"GOOD",
                                 "priceAmountMinor":100,"currency":"CNY"}"""))
                .andExpect(status().isBadRequest());
        verify(listings, never()).publish(any(), any(), any());
    }

    @Test
    @DisplayName("GET /secondhand/listings/{id}：详情视图与 POST 响应同一形状")
    void detailUsesSameShape() throws Exception {
        when(listings.detail(any(), any())).thenReturn(listing(SecondhandListing.State.SOLD, List.of()));

        mvc.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SOLD"))
                .andExpect(jsonPath("$.tenantId").value("101"));
    }

    @Test
    @DisplayName("跨校与不存在都由应用服务给 404；本层不改写成 403，也不吞掉错误码")
    void detailPropagatesNotFound() throws Exception {
        when(listings.detail(any(), any())).thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("二手商品不存在"));

        mvc.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("路径 ID 必须是合法 UUIDv7：非法值 400 而不是把脏值透传进领域")
    void detailRejectsMalformedId() throws Exception {
        mvc.perform(get("/api/v2/secondhand/listings/zzz-not-a-uuid")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(listings, never()).detail(any(), any());
    }

    @Test
    @DisplayName("两条路由都要求登录：匿名 401，不成为匿名探测面")
    void bothRoutesRequireAuthentication() throws Exception {
        mvc.perform(post("/api/v2/secondhand/listings").contentType("application/json").content(minimalBody()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        mvc.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }

    // ------------------------------------------------------------------ 夹具

    private static String minimalBody() {
        return """
                {"title":"最简可发布的商品","description":"正文","conditionLevel":"GOOD",
                 "priceAmountMinor":100,"currency":"CNY"}""";
    }

    private static SecondhandListing listing(SecondhandListing.State state, List<PublicId> mediaIds) {
        Instant at = V2TradeEndpointHarness.T0;
        return new SecondhandListing(V2TradeEndpointHarness.LISTING, V2TradeEndpointHarness.TENANT,
                V2TradeEndpointHarness.SELLER, "九成新高数教材", "无笔记", SecondhandListing.ConditionLevel.LIKE_NEW,
                Money.ofCnyMinor(1500L), "教材", mediaIds, SecondhandListing.ContactPolicy.DM_ONLY, state, 0L, at, at,
                1L);
    }

    private static com.feige.v2.content.port.AuthorQueryPort authors() {
        return new com.feige.v2.content.port.AuthorQueryPort() {
            @Override public java.util.Optional<com.feige.v2.contracts.identity.AuthorSnapshot> findAuthor(
                    com.feige.v2.kernel.id.PublicId authorId) { return java.util.Optional.empty(); }
            @Override public com.feige.v2.kernel.id.PublicId pseudonymFor(com.feige.v2.kernel.id.PublicId authorId,
                    long schoolId) { return com.feige.v2.kernel.id.PublicId.random(); }
            @Override public boolean connected(com.feige.v2.kernel.id.PublicId left,
                    com.feige.v2.kernel.id.PublicId right) { return false; }
        };
    }
}