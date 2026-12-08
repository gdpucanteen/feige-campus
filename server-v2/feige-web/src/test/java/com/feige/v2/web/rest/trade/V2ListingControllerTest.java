package com.feige.v2.web.rest.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.tx.UnitOfWork;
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
    private final com.feige.v2.commerce.application.SecondhandListingWantApplicationService wants =
            mock(com.feige.v2.commerce.application.SecondhandListingWantApplicationService.class);
    /** 媒体归属核验端口：默认放行（mock 返回 null，交付层不取返回值），逐条核验在媒体上下文里。 */
    private final com.feige.v2.content.port.MediaAccessPort mediaAccess =
            mock(com.feige.v2.content.port.MediaAccessPort.class);
    /** 商品视图端口桩：getIfAvailable 缺省 null = 未装配（与 ChatWebSocketProtocolTest 同款桩）。 */
    @SuppressWarnings("unchecked")
    private final org.springframework.beans.factory.ObjectProvider<com.feige.v2.commerce.port.ListingViewPort>
            listingViews = mock(org.springframework.beans.factory.ObjectProvider.class);
    private final com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository errandBearers =
            new RecordingErrandBearers();
    private final com.feige.v2.commerce.application.SecondhandListingErrandBearerService errandBearerService =
            new com.feige.v2.commerce.application.SecondhandListingErrandBearerService(errandBearers);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = V2TradeEndpointHarness.mvc(controllerWithTransactions(UnitOfWork.passthrough()));
    }

    @Test
    void rejectsMixingHomeRankingAndExplicitPriceSort() throws Exception {
        when(listings.browse(any(), any(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/secondhand/listings").param("home", "true").param("sort", "PRICE_ASC")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void returnsTheRecommendationPlacementOnlyFromHome() throws Exception {
        var featured = listing(SecondhandListing.State.ON_SALE, List.of());
        var page = new CursorPage<>(List.of(featured), null, false);
        when(listings.browseHome(any(), any())).thenReturn(new SecondhandListingApplicationService.HomePage(
                page, java.util.Map.of(featured.listingId(), "FEATURED")));
        when(listings.browse(any(), any(), any())).thenReturn(page);

        mvc.perform(get("/api/v2/secondhand/listings").param("home", "true")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.items[0].homePlacement").value("FEATURED"));
        mvc.perform(get("/api/v2/secondhand/listings").param("sort", "LATEST")
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].homePlacement").doesNotExist());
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
                .andExpect(jsonPath("$.wantCount").value(0))
                .andExpect(jsonPath("$.createdAt").value(V2TradeEndpointHarness.ISO_T0))
                .andExpect(jsonPath("$.updatedAt").value(V2TradeEndpointHarness.ISO_T0));
    }

    @Test
    @DisplayName("商品发布的媒体校验与商品写入共享事务")
    void publishMediaValidationAndWriteShareTransaction() throws Exception {
        TrackingUnitOfWork transactions = new TrackingUnitOfWork();
        AtomicBoolean mediaInside = new AtomicBoolean();
        AtomicBoolean writeInside = new AtomicBoolean();
        when(mediaAccess.requireAttachableImages(anyLong(), any(), any())).thenAnswer(invocation -> {
            mediaInside.set(transactions.inTransaction());
            return List.of();
        });
        when(listings.publish(any(), any(), any())).thenAnswer(invocation -> {
            writeInside.set(transactions.inTransaction());
            return listing(SecondhandListing.State.ON_SALE, List.of(V2TradeEndpointHarness.MEDIA));
        });

        V2TradeEndpointHarness.mvc(controllerWithTransactions(transactions))
                .perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"在售教材","description":"无笔记","conditionLevel":"GOOD",
                                 "priceAmountMinor":100,"currency":"CNY","mediaIds":["%s"]}
                                """.formatted(V2TradeEndpointHarness.MEDIA.value())))
                .andExpect(status().isCreated());

        assertThat(mediaInside.get()).as("媒体行锁必须持续到商品事务提交").isTrue();
        assertThat(writeInside.get()).as("商品写入须加入同一事务").isTrue();
    }

    @Test
    @DisplayName("商品编辑的媒体校验与商品写入共享事务")
    void updateMediaValidationAndWriteShareTransaction() throws Exception {
        TrackingUnitOfWork transactions = new TrackingUnitOfWork();
        AtomicBoolean mediaInside = new AtomicBoolean();
        AtomicBoolean writeInside = new AtomicBoolean();
        when(mediaAccess.requireAttachableImages(anyLong(), any(), any())).thenAnswer(invocation -> {
            mediaInside.set(transactions.inTransaction());
            return List.of();
        });
        when(listings.update(any(), any(), any())).thenAnswer(invocation -> {
            writeInside.set(transactions.inTransaction());
            return listing(SecondhandListing.State.ON_SALE, List.of(V2TradeEndpointHarness.MEDIA));
        });

        V2TradeEndpointHarness.mvc(controllerWithTransactions(transactions))
                .perform(patch("/api/v2/secondhand/listings/{id}", V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-update-media-0001")
                        .contentType("application/json")
                        .content("""
                                {"mediaIds":["%s"]}
                                """.formatted(V2TradeEndpointHarness.MEDIA.value())))
                .andExpect(status().isOk());

        assertThat(mediaInside.get()).as("编辑媒体行锁必须持续到商品事务提交").isTrue();
        assertThat(writeInside.get()).as("商品编辑须加入同一事务").isTrue();
    }

    private V2ListingController controllerWithTransactions(UnitOfWork transactions) {
        return new V2ListingController(listings, authors(), wants, mediaAccess, browseHistory(), listingViews,
                errandBearerService, transactions);
    }

    private static final class TrackingUnitOfWork implements UnitOfWork {
        private final AtomicInteger depth = new AtomicInteger();

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            depth.incrementAndGet();
            try {
                return action.get();
            } finally {
                depth.decrementAndGet();
            }
        }

        @Override
        public boolean inTransaction() {
            return depth.get() > 0;
        }
    }

    @Test
    @DisplayName("历史匿名商品必须显式提交实名同意，控制器路由到新商品重发用例")
    void relistWithIdentityConsentUsesDedicatedRepublishFlow() throws Exception {
        var command = new SecondhandListingApplicationService.RelistListing(V2TradeEndpointHarness.TENANT,
                V2TradeEndpointHarness.LISTING);
        when(listings.republishAnonymous(any(), org.mockito.ArgumentMatchers.eq(command), any()))
                .thenReturn(listing(SecondhandListing.State.ON_SALE, List.of()));

        mvc.perform(post("/api/v2/secondhand/listings/{id}/relist", V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("{\"consentToPublicIdentity\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ON_SALE"));

        verify(listings).republishAnonymous(any(), org.mockito.ArgumentMatchers.eq(command),
                org.mockito.ArgumentMatchers.argThat(key -> IDEMPOTENT.equals(key.value())));
        verify(listings, never()).relist(any(), any(), any());
    }

    @Test
    void publishBindsOnlyTheSubmittedDisclosureFields() throws Exception {
        var listing = listing(SecondhandListing.State.ON_SALE, List.of());
        when(listings.publish(any(), any(), any())).thenAnswer(invocation -> {
            var command = invocation.getArgument(1, SecondhandListingApplicationService.PublishListing.class);
            assertThat(command.disclosure().templateVersion()).isEqualTo(8);
            assertThat(command.disclosure().answers())
                    .containsExactly(new SecondhandListing.DisclosureAnswer("EDITION", "第三版", List.of()));
            return SecondhandListing.publish(new SecondhandListing.NewListing(listing.listingId(), listing.tenantId(),
                    listing.sellerId(), listing.title(), listing.description(), listing.conditionLevel(), listing.price(),
                    "BOOKS", List.of(), listing.contactPolicy(), false, false, listing.createdAt(), null, null, null),
                    new SecondhandListing.CategoryDisclosure("BOOKS", 8, List.of(
                            new SecondhandListing.DisclosureAnswer("EDITION", "第三版", List.of(), "版次", "第三版"))));
        });

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"旧书","description":"无笔记","conditionLevel":"LIKE_NEW",
                                 "priceAmountMinor":1500,"currency":"CNY","category":"BOOKS",
                                 "disclosure":{"templateVersion":8,"answers":[{"code":"EDITION","value":"第三版","photoPositions":[]}]}}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.disclosure.categoryCode").value("BOOKS"))
                .andExpect(jsonPath("$.disclosure.fields[0].label").value("版次"));
    }

    @Test
    @DisplayName("V169 商品重量是商品事实：2500g 原样进发布命令，写进商品；超 1 吨直接 400")
    void publishCarriesWeightGrams() throws Exception {
        when(listings.publish(any(), any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE, List.of()));

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"九成新高数教材","description":"无笔记",
                                 "conditionLevel":"LIKE_NEW","priceAmountMinor":1500,"currency":"CNY",
                                 "weightGrams":2500}
                                """))
                .andExpect(status().isCreated());

        org.mockito.ArgumentCaptor<SecondhandListingApplicationService.PublishListing> captured =
                org.mockito.ArgumentCaptor.forClass(SecondhandListingApplicationService.PublishListing.class);
        org.mockito.Mockito.verify(listings).publish(any(), captured.capture(), any());
        org.assertj.core.api.Assertions.assertThat(captured.getValue().weightGrams()).isEqualTo(2500);

        // 超 1 吨（上限 1_000_000g 同估算端点）：不进领域，直接在交付层 400
        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"九成新高数教材","description":"无笔记",
                                 "conditionLevel":"LIKE_NEW","priceAmountMinor":1500,"currency":"CNY",
                                 "weightGrams":2000000}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("V166 发布时选跑腿承担方：BUYER 落侧表；写错值 → 400（不静默当成卖家承担）")
    void publishRecordsErrandFeeBearer() throws Exception {
        when(listings.publish(any(), any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE, List.of()));

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"九成新高数教材","description":"无笔记",
                                 "conditionLevel":"LIKE_NEW","priceAmountMinor":1500,"currency":"CNY",
                                 "feeBearer":"BUYER"}
                                """))
                .andExpect(status().isCreated());
        org.assertj.core.api.Assertions.assertThat(errandBearers.find(
                        101L, V2TradeEndpointHarness.LISTING))
                .contains(com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer.BUYER);

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"九成新高数教材","description":"无笔记",
                                 "conditionLevel":"LIKE_NEW","priceAmountMinor":1500,"currency":"CNY",
                                 "feeBearer":"RIDER"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("账号行读不到 ⇒ seller.handle/verification 整个键缺席（宁缺毋假）；contactPolicy 恒回显")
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
                // 联系方式口径是卖家自己的商品属性，编辑页要靠它回填表单——不回显会让一次编辑静默降回 DM_ONLY
                .andExpect(jsonPath("$.contactPolicy").value("DM_ONLY"))
                // 空图片清单不是"零张图"的报文，而是"这一项没有"——non_null 让键整个消失。
                .andExpect(jsonPath("$.mediaIds").doesNotExist());
    }

    @Test
    @DisplayName("匿名卖家的对外身份：别名 + 脱敏展示名 + 该账号真实的认证状态（不给没认证的人背书 VERIFIED）")
    void anonymousSellerKeepsRealVerificationInsteadOfFabricatingIt() throws Exception {
        PublicId pseudonym = PublicId.random();
        // 一个从未提交过认证的账号发匿名商品：买家读到的认证状态必须是 UNVERIFIED
        com.feige.v2.content.port.AuthorQueryPort unverifiedAuthor = unverifiedAuthorStub(pseudonym);
        MockMvc asStranger = V2TradeEndpointHarness.mvc(
                new V2ListingController(listings, unverifiedAuthor, wants, mediaAccess, browseHistory(),
                        listingViews, errandBearerService, UnitOfWork.passthrough()));
        when(listings.detail(any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE, List.of(), true));
        when(wants.countFor(any(), any())).thenReturn(0L);

        asStranger.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(true))
                .andExpect(jsonPath("$.seller.authorId").value(pseudonym.value()))
                .andExpect(jsonPath("$.seller.authorId")
                        .value(org.hamcrest.Matchers.not(V2TradeEndpointHarness.SELLER.value())))
                .andExpect(jsonPath("$.seller.handle")
                        .value(com.feige.v2.content.application.ContentAccessPolicy.MASKED_AUTHOR_HANDLE))
                .andExpect(jsonPath("$.seller.verification").value("UNVERIFIED"));

        // 卖家本人读同一条匿名商品仍拿到真实昵称——匿名只对外人改展示口径，不改归属事实
        MockMvc asSeller = V2TradeEndpointHarness.mvc(
                new V2ListingController(listings, unverifiedAuthor, wants, mediaAccess, browseHistory(),
                        listingViews, errandBearerService, UnitOfWork.passthrough()));
        asSeller.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seller.authorId").value(V2TradeEndpointHarness.SELLER.value()))
                .andExpect(jsonPath("$.seller.handle").value("真实昵称"));
    }

    /** 身份侧桩：账号存在但未认证，别名按 (作者, 学校) 稳定给出。 */
    private static com.feige.v2.content.port.AuthorQueryPort unverifiedAuthorStub(PublicId pseudonym) {
        return new com.feige.v2.content.port.AuthorQueryPort() {
            @Override public java.util.Optional<com.feige.v2.contracts.identity.AuthorSnapshot> findAuthor(
                    com.feige.v2.kernel.id.PublicId authorId) {
                return java.util.Optional.of(new com.feige.v2.contracts.identity.AuthorSnapshot(authorId,
                        "真实昵称", V2TradeEndpointHarness.TENANT,
                        com.feige.v2.contracts.access.VerificationStatus.UNVERIFIED, false));
            }

            @Override public com.feige.v2.kernel.id.PublicId pseudonymFor(
                    com.feige.v2.kernel.id.PublicId authorId, long schoolId) {
                return pseudonym;
            }

            @Override public boolean connected(com.feige.v2.kernel.id.PublicId left,
                    com.feige.v2.kernel.id.PublicId right) {
                return false;
            }
        };
    }

    @Test
    @DisplayName("媒体核验不过（他人/他校/被隔离的图）⇒ 400，且不进商品写路径")
    void unattachableMediaIsRejectedBeforePublish() throws Exception {
        when(mediaAccess.requireAttachableImages(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenThrow(ErrorCode.VALIDATION_FAILED.of("媒体不属于当前用户"));

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"最简可发布的商品","description":"正文","conditionLevel":"GOOD",
                                 "priceAmountMinor":100,"currency":"CNY","mediaIds":["%s"]}
                                """.formatted(V2TradeEndpointHarness.MEDIA.value())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(listings, never()).publish(any(), any(), any());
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
    void sellerCanConfirmAnOnSaleListing() throws Exception {
        var confirmedAt = java.time.Instant.parse("2026-12-04T06:00:00Z");
        when(listings.confirmStillOnSale(any(), any(), any())).thenReturn(confirmedAt);
        mvc.perform(post("/api/v2/secondhand/listings/{id}/confirm-on-sale", V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "confirm-on-sale-test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastConfirmedOnSaleAt").value(confirmedAt.toString()));
    }

    @Test
    void markingListingSoldOfflineRequiresAnIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/secondhand/listings/{id}/sold-offline", V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token")
                        .contentType("application/json").content("{\"listingVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(listings, never()).markSoldOffline(any(), any(), anyLong(), any());
    }

    @Test
    void markingListingSoldOfflineReturnsTheServerReceipt() throws Exception {
        var soldAt = Instant.parse("2026-12-04T06:00:00Z");
        when(listings.markSoldOffline(any(), eq(V2TradeEndpointHarness.LISTING), eq(7L), any())).thenReturn(soldAt);
        mvc.perform(post("/api/v2/secondhand/listings/{id}/sold-offline", V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "sold-offline-test")
                        .contentType("application/json").content("{\"listingVersion\":7}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.soldOfflineAt").value(soldAt.toString()));
        verify(listings).markSoldOffline(any(), eq(V2TradeEndpointHarness.LISTING), eq(7L), any());
    }

    @Test
    void anOldOrderReturningStockCannotMakeAnOfflineSaleLookPurchasable() throws Exception {
        var sold = spy(listing(SecondhandListing.State.SOLD, List.of()));
        var soldAt = Instant.parse("2026-12-04T06:00:00Z");
        when(sold.soldOfflineAt()).thenReturn(soldAt);
        when(listings.detail(any(), any())).thenReturn(sold);
        when(listings.stockRemaining(sold.tenantId(), sold.listingId())).thenReturn(1);
        mvc.perform(get("/api/v2/secondhand/listings/{id}", sold.listingId().value())
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SOLD"))
                .andExpect(jsonPath("$.soldOfflineAt").value(soldAt.toString()))
                .andExpect(jsonPath("$.stockRemaining").value(0));
    }

    @Test
    void updateListingAcceptsStockAdjustmentWithAnObservedBaseline() throws Exception {
        var updated = listing(SecondhandListing.State.ON_SALE, List.of());
        when(listings.update(any(), any(), any())).thenReturn(updated);
        when(listings.stockRemaining(updated.tenantId(), updated.listingId())).thenReturn(3);

        mvc.perform(patch("/api/v2/secondhand/listings/{id}", V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-stock-adjustment")
                        .contentType("application/json")
                        .content("""
                                {"stockAdjustment":{"listingVersion":1,"expectedAvailable":2,"available":3}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockRemaining").value(3));
        var command = ArgumentCaptor.forClass(SecondhandListingApplicationService.UpdateListing.class);
        verify(listings).update(any(), command.capture(), any());
        assertThat(command.getValue().stockAdjustment())
                .isEqualTo(new SecondhandListingApplicationService.StockAdjustment(1, 2, 3));
    }

    @Test
    @DisplayName("GET /secondhand/listings/{id}：详情视图与 POST 响应同一形状，wantCount 随详情携带")
    void detailUsesSameShape() throws Exception {
        var sold = listing(SecondhandListing.State.SOLD, List.of());
        when(listings.detail(any(), any())).thenReturn(sold);
        when(wants.countFor(any(), any())).thenReturn(7L);

        mvc.perform(get("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SOLD"))
                .andExpect(jsonPath("$.tenantId").value("101"))
                .andExpect(jsonPath("$.version").value(sold.version()))
                .andExpect(jsonPath("$.wantCount").value(7));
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
    void rejectedListingReasonIsIncludedOnlyForItsSeller() throws Exception {
        var rejected = listing(SecondhandListing.State.REJECTED, List.of());
        when(listings.detail(any(), any())).thenReturn(rejected);
        when(listings.ownerModerationReason(
                org.mockito.ArgumentMatchers.argThat(actor -> actor.actorId().equals(V2TradeEndpointHarness.SELLER)),
                eq(rejected))).thenReturn(java.util.Optional.of("请补充商品实拍并注明缺少的配件"));

        mvc.perform(get("/api/v2/secondhand/listings/" + rejected.listingId().value())
                        .header("Authorization", "Bearer seller-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moderationReason").value("请补充商品实拍并注明缺少的配件"));

        mvc.perform(get("/api/v2/secondhand/listings/" + rejected.listingId().value())
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moderationReason").doesNotExist());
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

    @Test
    @DisplayName("GET /secondhand/listings：CursorPage<Listing> 形状，items 与详情同一视图")
    void listReturnsCursorPageOfListing() throws Exception {
        when(listings.browse(any(), any(), any()))
                .thenReturn(new CursorPage<>(List.of(listing(SecondhandListing.State.ON_SALE, List.of())),
                        V2TradeEndpointHarness.LISTING.value(), true));

        mvc.perform(get("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items[0].id").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.items[0].title").value("九成新高数教材"))
                .andExpect(jsonPath("$.items[0].state").value("ON_SALE"))
                .andExpect(jsonPath("$.items[0].tenantId").value("101"))
                .andExpect(jsonPath("$.nextCursor").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.hasMore").value(true));
    }

    @Test
    @DisplayName("keyword/cursor/limit 原样进服务；租户取自签名态，不接受任何 schoolId 参数")
    void listPassesQueryThroughAndScopesTenantFromToken() throws Exception {
        when(listings.browse(any(), any(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .param("keyword", "高数")
                        .param("cursor", V2TradeEndpointHarness.MEDIA.value())
                        .param("limit", "5")
                        .param("schoolId", "202"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(listings).browse(actor.capture(),
                org.mockito.ArgumentMatchers.argThat(
                        (com.feige.v2.commerce.port.SecondhandListingRepository.ListingFilter filter) ->
                                "高数".equals(filter.keyword())),
                org.mockito.ArgumentMatchers.argThat(
                        (SecondhandListingApplicationService.ListingPage page) ->
                                V2TradeEndpointHarness.MEDIA.value().equals(page.cursor()) && page.limit() == 5));
        assertThat(actor.getValue().tenantId())
                .as("schoolId 参数进不了查询：作用域只来自服务端签发的租户")
                .isEqualTo(V2TradeEndpointHarness.TENANT);
    }

    @Test
    @DisplayName("keyword 超过 64 字符 400；拼错的游标 400（VALIDATION_FAILED 而不是 500）")
    void listValidatesKeywordAndCursor() throws Exception {
        mvc.perform(get("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .param("keyword", "长".repeat(65)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(get("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .param("cursor", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(listings, never()).browse(any(), any(), any());
    }

    @Test
    @DisplayName("列表也要求登录：匿名 401")
    void listRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/secondhand/listings"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }

    @Test
    @DisplayName("浏览列表：卖家身份一把 findAuthors 批量取，不逐条 findAuthor（N+1 回归）")
    void listBatchesAuthorLookupsInsteadOfPerRow() throws Exception {
        com.feige.v2.content.port.AuthorQueryPort spying = spy(authors());
        com.feige.v2.contracts.identity.AuthorSnapshot snap =
                new com.feige.v2.contracts.identity.AuthorSnapshot(V2TradeEndpointHarness.SELLER, "卖家昵称",
                        V2TradeEndpointHarness.TENANT, com.feige.v2.contracts.access.VerificationStatus.VERIFIED,
                        false);
        when(spying.findAuthors(org.mockito.ArgumentMatchers.anyList())).thenReturn(List.of(snap));
        MockMvc spied = V2TradeEndpointHarness.mvc(
                new V2ListingController(listings, spying, wants, mediaAccess, browseHistory(), listingViews,
                        errandBearerService, UnitOfWork.passthrough()));
        when(listings.browse(any(), any(), any())).thenReturn(new CursorPage<>(
                List.of(listing(SecondhandListing.State.ON_SALE, List.of()),
                        listing(SecondhandListing.State.ON_SALE, List.of())),
                null, false));

        spied.perform(get("/api/v2/secondhand/listings").header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].seller.handle").value("卖家昵称"))
                .andExpect(jsonPath("$.items[1].seller.handle").value("卖家昵称"));

        // 一页两行：批量身份查询恰好一次；逐行 findAuthor 在列表路径上零调用。
        verify(spying, times(1)).findAuthors(org.mockito.ArgumentMatchers.anyList());
        verify(spying, never()).findAuthor(any());
    }

    @Test
    @DisplayName("GET /secondhand/listings/mine：我发布的含终态，items 与详情同一视图，卖家/租户取自签名态")
    void myListingsReturnsCursorPageIncludingTerminalStates() throws Exception {
        when(listings.myListings(any(), any()))
                .thenReturn(new CursorPage<>(List.of(listing(SecondhandListing.State.REMOVED, List.of())),
                        null, false));

        mvc.perform(get("/api/v2/secondhand/listings/mine")
                        .header("Authorization", "Bearer seller-token")
                        .param("limit", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.items[0].state").value("REMOVED"))
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(listings).myListings(actor.capture(),
                org.mockito.ArgumentMatchers.argThat((SecondhandListingApplicationService.ListingPage page) ->
                        page.limit() == 50 && page.cursor() == null));
        assertThat(actor.getValue().tenantId()).isEqualTo(V2TradeEndpointHarness.TENANT);
    }

    @Test
    @DisplayName("GET mine：state 透传卖家视图，非法状态 400，带状态游标不在控制器误判")
    void myListingsPassesSellerStateAndRejectsUnknownState() throws Exception {
        when(listings.myListings(any(), any())).thenReturn(CursorPage.empty());
        mvc.perform(get("/api/v2/secondhand/listings/mine")
                        .header("Authorization", "Bearer seller-token")
                        .param("state", "REMOVED")
                        .param("cursor", "REMOVED|01900000-0000-7000-8000-000000000001"))
                .andExpect(status().isOk());
        verify(listings).myListings(any(), org.mockito.ArgumentMatchers.argThat((SecondhandListingApplicationService.ListingPage page) ->
                page.sellerState() == SecondhandListingRepository.SellerState.REMOVED
                        && page.cursor() != null && page.cursor().startsWith("REMOVED|")));

        mvc.perform(get("/api/v2/secondhand/listings/mine")
                        .header("Authorization", "Bearer seller-token")
                        .param("state", "SOLD"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET mine：拼错的游标 400；匿名 401")
    void myListingsValidatesCursorAndAuthenticates() throws Exception {
        mvc.perform(get("/api/v2/secondhand/listings/mine")
                        .header("Authorization", "Bearer seller-token")
                        .param("cursor", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(listings, never()).myListings(any(), any());

        mvc.perform(get("/api/v2/secondhand/listings/mine"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
    }

    @Test
    @DisplayName("POST /secondhand/listings/{id}/remove：200 + state=REMOVED，命令取签名态且不带审批引用")
    void removeReturnsDelistedListing() throws Exception {
        when(listings.remove(any(), any())).thenReturn(listing(SecondhandListing.State.REMOVED, List.of()));

        mvc.perform(post("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/remove")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-remove-0001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.state").value("REMOVED"));

        ArgumentCaptor<SecondhandListingApplicationService.RemoveListing> captor =
                ArgumentCaptor.forClass(SecondhandListingApplicationService.RemoveListing.class);
        verify(listings).remove(any(), captor.capture());
        assertThat(captor.getValue().listingId()).isEqualTo(V2TradeEndpointHarness.LISTING);
        assertThat(captor.getValue().tenantId()).isEqualTo(V2TradeEndpointHarness.TENANT);
        assertThat(captor.getValue().approvalRef())
                .as("学生自助下架不走审批引用：管理员违规下架归交易域管理面")
                .isNull();
    }

    @Test
    @DisplayName("POST remove：缺 Idempotency-Key 400；非法路径 ID 400；领域冲突/越权原样透传")
    void removeGuardsAreUpFront() throws Exception {
        String removePath = "/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value() + "/remove";

        mvc.perform(post(removePath).header("Authorization", "Bearer seller-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        // 非法路径 ID：形状守卫在触碰领域之前 400（合法 ID + 未打桩的仓储替身会落到 NPE 而不是 400）
        mvc.perform(post("/api/v2/secondhand/listings/not-a-uuid/remove")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-remove-0002"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(listings, never()).remove(any(), any());

        // doThrow 形式：异常在 mock 之外构造，规避 when() 求值期把真实方法链拉进栈
        doThrow(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("下架条件更新失败"))
                .when(listings).remove(any(), any());
        mvc.perform(post(removePath).header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-remove-0003"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPTIMISTIC_LOCK_CONFLICT"));

        doThrow(ErrorCode.ACCESS_DENIED.of("只能下架自己的商品"))
                .when(listings).remove(any(), any());
        mvc.perform(post(removePath).header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-remove-0004"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("PATCH /secondhand/listings/{id}：200 + 更新后形状，wantCount 单查携带，命令取签名态")
    void patchUpdatesListingAndCarriesWantCount() throws Exception {
        when(listings.update(any(), any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE, List.of()));
        when(wants.countFor(any(), any())).thenReturn(3L);

        mvc.perform(patch("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-update-0001")
                        .contentType("application/json")
                        .content("""
                                {"title":"降价急出的真题","priceAmountMinor":9900,
                                 "conditionLevel":"GOOD","anonymous":true}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2TradeEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.title").value("九成新高数教材"))
                .andExpect(jsonPath("$.priceAmountMinor").value(1500))
                .andExpect(jsonPath("$.wantCount").value(3));

        ArgumentCaptor<SecondhandListingApplicationService.UpdateListing> captor =
                ArgumentCaptor.forClass(SecondhandListingApplicationService.UpdateListing.class);
        verify(listings).update(any(), captor.capture(), any());
        assertThat(captor.getValue().tenantId()).isEqualTo(V2TradeEndpointHarness.TENANT);
        assertThat(captor.getValue().listingId()).isEqualTo(V2TradeEndpointHarness.LISTING);
        assertThat(captor.getValue().title()).isEqualTo("降价急出的真题");
        assertThat(captor.getValue().priceAmountMinor()).isEqualTo(9900L);
        assertThat(captor.getValue().anonymous()).isTrue();
        // 请求里没带的字段保持 null（null = 不改），契约更新请求不带 currency
        assertThat(captor.getValue().description()).isNull();
        assertThat(captor.getValue().category()).isNull();
        assertThat(captor.getValue().mediaIds()).isNull();
        assertThat(captor.getValue().currency()).isNull();
        assertThat(captor.getValue().tradeLocation()).isNull();
    }

    @Test
    @DisplayName("交易地点（V76）：发布/编辑随命令进用例并在视图回显；未声明缺席")
    void tradeLocationRoundTripsThroughPublishAndPatch() throws Exception {
        when(listings.publish(any(), any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE, List.of()));

        mvc.perform(post("/api/v2/secondhand/listings")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"title":"九成新高数教材","description":"无笔记",
                                 "conditionLevel":"LIKE_NEW","priceAmountMinor":1500,"currency":"CNY",
                                 "tradeLocation":"东区教学楼一层大厅"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tradeLocation").value("东区教学楼一层大厅"));

        ArgumentCaptor<SecondhandListingApplicationService.PublishListing> captor =
                ArgumentCaptor.forClass(SecondhandListingApplicationService.PublishListing.class);
        verify(listings).publish(any(), captor.capture(), any());
        assertThat(captor.getValue().tradeLocation()).isEqualTo("东区教学楼一层大厅");

        // 编辑：null = 不改；显式新值随命令进用例
        when(listings.update(any(), any(), any())).thenReturn(listing(SecondhandListing.State.ON_SALE, List.of()));
        mvc.perform(patch("/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", IDEMPOTENT)
                        .contentType("application/json")
                        .content("""
                                {"tradeLocation":"图书馆门口自提柜"}"""))
                .andExpect(status().isOk());

        ArgumentCaptor<SecondhandListingApplicationService.UpdateListing> updateCaptor =
                ArgumentCaptor.forClass(SecondhandListingApplicationService.UpdateListing.class);
        verify(listings).update(any(), updateCaptor.capture(), any());
        assertThat(updateCaptor.getValue().tradeLocation()).isEqualTo("图书馆门口自提柜");
    }

    @Test
    @DisplayName("PATCH：缺 Idempotency-Key 400；非法路径 ID 400；全 null/越权/状态冲突的错误码原样透传")
    void patchGuardsAreUpFront() throws Exception {
        String updatePath = "/api/v2/secondhand/listings/" + V2TradeEndpointHarness.LISTING.value();

        mvc.perform(patch(updatePath).header("Authorization", "Bearer seller-token")
                        .contentType("application/json").content(minimalUpdateBody()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(listings, never()).update(any(), any(), any());

        mvc.perform(patch("/api/v2/secondhand/listings/not-a-uuid")
                        .header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-update-0002")
                        .contentType("application/json").content(minimalUpdateBody()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(listings, never()).update(any(), any(), any());

        // 全 null 命令的 400 由应用服务裁决（契约 minProperties:1 的服务端一半）：验证错误码透传
        doThrow(ErrorCode.VALIDATION_FAILED.of("编辑商品至少携带一个待修改字段"))
                .when(listings).update(any(), any(), any());
        mvc.perform(patch(updatePath).header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-update-0003")
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        doThrow(ErrorCode.ACCESS_DENIED.of("只能编辑自己的商品")).when(listings).update(any(), any(), any());
        mvc.perform(patch(updatePath).header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-update-0004")
                        .contentType("application/json").content(minimalUpdateBody()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        doThrow(ErrorCode.CONFLICT.of("编辑商品要求商品状态 ON_SALE")).when(listings).update(any(), any(), any());
        mvc.perform(patch(updatePath).header("Authorization", "Bearer seller-token")
                        .header("Idempotency-Key", "listing-update-0005")
                        .contentType("application/json").content(minimalUpdateBody()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    // ------------------------------------------------------------------ 夹具

    private static String minimalUpdateBody() {
        return """
                {"priceAmountMinor":9900}""";
    }

    private static String minimalBody() {
        return """
                {"title":"最简可发布的商品","description":"正文","conditionLevel":"GOOD",
                 "priceAmountMinor":100,"currency":"CNY"}""";
    }

    /** V166 承担方侧表替身：记下谁被写成了什么，让发布用例能断言选了的真的落了库。 */
    static final class RecordingErrandBearers
            implements com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository {

        private final java.util.Map<String, com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer>
                rows = new java.util.HashMap<>();

        @Override
        public java.util.Optional<com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer> find(
                long tenantId, com.feige.v2.kernel.id.PublicId listingId) {
            return java.util.Optional.ofNullable(rows.get(listingId.value()));
        }

        @Override
        public void save(long tenantId, com.feige.v2.kernel.id.PublicId listingId,
                         com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer bearer,
                         java.time.Instant at) {
            rows.put(listingId.value(), bearer);
        }
    }

    private static SecondhandListing listing(SecondhandListing.State state, List<PublicId> mediaIds) {
        return listing(state, mediaIds, false);
    }

    private static SecondhandListing listing(SecondhandListing.State state, List<PublicId> mediaIds,
                                             boolean anonymous) {
        Instant at = V2TradeEndpointHarness.T0;
        return new SecondhandListing(V2TradeEndpointHarness.LISTING, V2TradeEndpointHarness.TENANT,
                V2TradeEndpointHarness.SELLER, "九成新高数教材", "无笔记", SecondhandListing.ConditionLevel.LIKE_NEW,
                Money.ofCnyMinor(1500L), "教材", mediaIds, SecondhandListing.ContactPolicy.DM_ONLY, anonymous, state,
                0L, at, at, 1L, "东区教学楼一层大厅", null, null);
    }

    /** 浏览历史用例属社交运营域并行批次：本测试不断言其行为，给一个空 mock 满足构造器即可。 */
    private static com.feige.v2.commerce.application.BrowseHistoryApplicationService browseHistory() {
        return org.mockito.Mockito.mock(com.feige.v2.commerce.application.BrowseHistoryApplicationService.class);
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
