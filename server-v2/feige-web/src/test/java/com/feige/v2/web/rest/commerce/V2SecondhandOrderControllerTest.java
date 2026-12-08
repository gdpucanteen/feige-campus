package com.feige.v2.web.rest.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;
import java.time.Duration;
import java.time.Instant;

import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.commerce.application.TradeApplicationService.ListOrders;
import com.feige.v2.commerce.application.TradeApplicationService.PlaceSecondhandOrder;
import com.feige.v2.commerce.application.TradeApplicationService.ReleaseEscrow;
import com.feige.v2.commerce.application.TradeApplicationService.RequestRefund;
import com.feige.v2.commerce.application.TradeApplicationService.ShipOrder;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.ArbitrationCase;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.SecondhandOrderRepository.PartyRole;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

import com.feige.v2.web.rest.commerce.V2SecondhandOrderController.ArbitrationRequest;

/**
 * 二手订单交付面行为：每条路由 happy path + 未认证 401 + 一条并发/隔离用例
 * （CAS 冲突 ⇒ 领域 409；他校订单 ⇒ 读用例 404；缺 Idempotency-Key ⇒ 400）。
 *
 * <p>断言一律按<b>契约线格式</b>写：ID 是字符串、金额是数值、被省略的字段必须
 * {@code doesNotExist()}——"领域无事实就不下发"是本竖切的主要正确性，如果台架把 null 也序列化出去，
 * 这类断言会全部变成空断言。
 */
@DisplayName("二手订单交付面（下单/列表/详情/发货/确认/退款/放款/仲裁）")
class V2SecondhandOrderControllerTest {

    private TradeApplicationService trades;
    private SecondhandListingApplicationService listings;
    private com.feige.v2.money.application.PaymentApplicationService payments;
    private com.feige.v2.money.application.WalletApplicationService wallets;
    private com.feige.v2.money.application.LedgerApplicationService ledger;
    private CommercePolicy commercePolicy;
    private MockMvc mvc;
    private V2SecondhandOrderController controller;

    @BeforeEach
    void setUp() {
        trades = mock(TradeApplicationService.class);
        when(trades.findForActorForUpdate(any(), any()))
                .thenAnswer(invocation -> trades.findForActor(invocation.getArgument(0), invocation.getArgument(1)));
        listings = mock(SecondhandListingApplicationService.class);
        payments = mock(com.feige.v2.money.application.PaymentApplicationService.class);
        wallets = mock(com.feige.v2.money.application.WalletApplicationService.class);
        ledger = mock(com.feige.v2.money.application.LedgerApplicationService.class);
        commercePolicy = new CommercePolicy(
                Duration.ofMinutes(30), Duration.ofHours(2), Duration.ofHours(4),
                Duration.ofHours(4), Duration.ofDays(10), Duration.ofDays(7),
                Duration.ofHours(2), Duration.ofHours(2),
                600, 600, 0, Duration.ofHours(2), Duration.ofMinutes(5),
                PublicId.random());
        controller = new V2SecondhandOrderController(trades, listings, authors(),
                        payments, wallets, ledger,
                        com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L),
                        commercePolicy);
        controller.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.CONTINUE,
                com.feige.v2.contracts.access.BusinessAction.Baseline.CONDITIONAL, 1L));
        mvc = V2CommerceEndpointHarness.mvc(controller,
                V2CommerceEndpointHarness.tenants());
    }

    // ------------------------------------------------------------------ 下单

    @Test
    void archivedOrderTermsKeepVerifiableBodyAndSendSignedPreviewWithoutCaching() throws Exception {
        String imageId = "018d359e-7825-7000-8000-000000000001";
        String original = "<p><img src=\"/api/v2/agreements/images/" + imageId + "/preview\" alt=\"图\"></p>";
        String preview = "<p><img src=\"https://media.example.test/signed\" alt=\"图\"></p>";
        var renderer = mock(com.feige.v2.web.rest.AgreementArchiveRendering.class);
        controller.setAgreementRendering(renderer);
        when(renderer.render(imageId, original)).thenReturn(preview);
        var term = new com.feige.v2.commerce.port.SecondhandOrderTermsPort.Term(imageId, "TRADING_RULES",
                "v1", "交易规则", "aa".repeat(32), Instant.EPOCH, true);
        var evidence = new com.feige.v2.commerce.port.SecondhandOrderTermsPort.Evidence(term,
                original, Instant.EPOCH, Instant.EPOCH);
        var media = mock(com.feige.v2.platform.media.MediaApplicationService.class);
        controller.setListingSnapshotRendering(new OrderListingSnapshotRendering(media));
        var originalPhoto = PublicId.random();
        var moderatedPhoto = PublicId.random();
        when(media.issueEvidenceReadUrl(anyLong(), eq(originalPhoto))).thenReturn(
                new com.feige.v2.platform.port.BlobStorageGateway.SignedUrl("https://media.example.test/archived",
                        Instant.EPOCH.plusSeconds(300), "1", "signature"));
        when(media.issueEvidenceReadUrl(anyLong(), eq(moderatedPhoto)))
                .thenThrow(com.feige.v2.kernel.error.ErrorCode.CONTENT_REVIEW_REQUIRED.of("已撤展"));
        var snapshot = new com.feige.v2.commerce.port.SecondhandOrderListingSnapshotRepository.Snapshot(
                7, "充电盒缺失", com.feige.v2.commerce.domain.trade.SecondhandListing.ConditionLevel.FAIR,
                null, 2, List.of(originalPhoto, moderatedPhoto));
        when(trades.orderEvidence(any(), eq(V2CommerceEndpointHarness.ORDER))).thenReturn(
                new TradeApplicationService.OrderEvidence(List.of(evidence), java.util.Optional.of(snapshot)));

        mvc.perform(get("/api/v2/secondhand/orders/{id}/terms", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.terms[0].content").value(original))
                .andExpect(jsonPath("$.terms[0].previewContent").value(preview))
                .andExpect(jsonPath("$.listingSnapshot.listingVersion").value(7))
                .andExpect(jsonPath("$.listingSnapshot.description").value("充电盒缺失"))
                .andExpect(jsonPath("$.listingSnapshot.imageCount").value(2))
                .andExpect(jsonPath("$.listingSnapshot.images[0].mediaId").value(originalPhoto.value()))
                .andExpect(jsonPath("$.listingSnapshot.images[0].url").value("https://media.example.test/archived"))
                .andExpect(jsonPath("$.listingSnapshot.images[1].url").doesNotExist());
    }

    @Test
    void completedOrderReplayReturnsBeforeCheckingWhetherTheListingIsStillForSale() throws Exception {
        when(trades.replayPlacedOrder(any(), any(), eq(V2CommerceEndpointHarness.LISTING), any(), any(), any(),
                any(), any(), any(), any()))
                .thenReturn(java.util.Optional.of(V2CommerceEndpointHarness.paidOrder()));

        mvc.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()));
        verify(listings, org.mockito.Mockito.never()).detail(any(), any());
        verify(trades, org.mockito.Mockito.never()).placeOrder(any(), any(), any());
    }

    @Test
    void orderQuoteUsesListingPriceAndRequiresNoOrderWrite() throws Exception {
        var listed = V2CommerceEndpointHarness.onSaleListing(
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.PRICE);
        when(listings.detail(any(), any())).thenReturn(listed);
        Money price = listed.price();
        var route = new com.feige.v2.commerce.domain.policy.SecondhandPaymentRoute("WECHAT", "merchant-checkout");
        when(payments.configuredMerchantId(V2CommerceEndpointHarness.TENANT_A,
                com.feige.v2.money.domain.payment.PaymentChannel.WECHAT)).thenReturn(Optional.of(route.merchantId()));
        Instant expiresAt = Instant.parse("2026-12-06T09:10:00Z");
        when(trades.quoteCheckout(any(), eq(listed), isNull(), eq(Money.ZERO_CNY), isNull(), eq(route)))
                .thenReturn(new TradeApplicationService.CheckoutQuote(listed.version(), price, Money.ofCnyMinor(50),
                        Money.ZERO_CNY, price.add(Money.ofCnyMinor(50)), "a".repeat(64), expiresAt));

        mvc.perform(get("/api/v2/secondhand/orders/quote")
                        .param("listingId", V2CommerceEndpointHarness.LISTING.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.itemAmountMinor").value(price.minor()))
                .andExpect(jsonPath("$.buyerServiceFeeMinor").value(50))
                .andExpect(jsonPath("$.buyerTotalMinor").value(price.minor() + 50))
                .andExpect(jsonPath("$.quoteFingerprint").value("a".repeat(64)))
                .andExpect(jsonPath("$.expiresAt").value(expiresAt.toString()))
                .andExpect(jsonPath("$.paymentChannel").value("WECHAT"))
                .andExpect(jsonPath("$.merchantId").doesNotExist())
                .andExpect(jsonPath("$.sellerCommissionMinor").doesNotExist());
        verify(trades, org.mockito.Mockito.never()).placeOrder(any(), any(), any());
    }

    @Test
    void buyerConfirmedListingVersionMustMatchEvenWhenPriceIsUnchanged() throws Exception {
        var original = V2CommerceEndpointHarness.onSaleListing(
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.PRICE);
        when(listings.detail(any(), any())).thenReturn(original);
        String stale = createJson().stripTrailing().replaceFirst("}$",
                ",\"listingVersion\":" + (original.version() + 1) + "}");

        mvc.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json").content(stale))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPTIMISTIC_LOCK_CONFLICT"));
        verify(trades, org.mockito.Mockito.never()).placeOrder(any(), any(), any());
    }

    @Test
    @DisplayName("POST /secondhand/orders：卖家、商品标题与成交价一律取服务端读到的商品，客户端价只用于核对")
    void createSecondhandOrderFromListingFacts() throws Exception {
        when(listings.detail(any(), any())).thenReturn(V2CommerceEndpointHarness.onSaleListing(
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.PRICE));
        when(trades.placeOrder(any(), any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.listingId").value(V2CommerceEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.state").value("PAID"))
                .andExpect(jsonPath("$.amountMinor").value(12_800));

        ArgumentCaptor<PlaceSecondhandOrder> command = ArgumentCaptor.forClass(PlaceSecondhandOrder.class);
        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        ArgumentCaptor<IdempotencyKey> key = ArgumentCaptor.forClass(IdempotencyKey.class);
        verify(trades).placeOrder(command.capture(), actor.capture(), key.capture());
        assertThat(command.getValue().sellerId()).isEqualTo(V2CommerceEndpointHarness.COUNTERPARTY);
        assertThat(command.getValue().buyerId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
        assertThat(command.getValue().listingId()).isEqualTo(V2CommerceEndpointHarness.LISTING);
        assertThat(command.getValue().itemTitle()).isEqualTo("九成新的机械键盘");
        assertThat(command.getValue().price()).isEqualTo(V2CommerceEndpointHarness.PRICE);
        assertThat(command.getValue().quantity()).isEqualTo(1);
        assertThat(command.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
        assertThat(command.getValue().pickupAddress()).as("自取地点随命令进用例（V70 起落库）")
                .isEqualTo("宿舍区 5 栋快递驿站");
        assertThat(command.getValue().remark()).as("V80 下单留言随命令进用例（随下单冻结，V74 起是'收下即丢'）")
                .isEqualTo("明天能发吗");
        assertThat(actor.getValue().actorId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
        assertThat(key.getValue().value()).isEqualTo(V2CommerceEndpointHarness.IDEMPOTENCY_KEY);
    }

    @Test
    @DisplayName("合票（买家承担）：下单命令带上后台按公斤档位算出的跑腿费，与商品款一起付")
    void errandFeeForMergedTicket() throws Exception {
        SecondhandListing weighted = SecondhandListing.publish(new SecondhandListing.NewListing(
                V2CommerceEndpointHarness.LISTING, V2CommerceEndpointHarness.TENANT_A,
                V2CommerceEndpointHarness.COUNTERPARTY, "九成新的机械键盘", "箱说全，可当面验",
                SecondhandListing.ConditionLevel.LIKE_NEW, V2CommerceEndpointHarness.PRICE, "数码", List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, false, V2CommerceEndpointHarness.T0,
                "宿舍区 5 栋快递驿站", null, null, 2_500));
        when(listings.detail(any(), any())).thenReturn(weighted);
        when(trades.placeOrder(any(), any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        com.feige.v2.commerce.application.SecondhandErrandPricingService pricing =
                mock(com.feige.v2.commerce.application.SecondhandErrandPricingService.class);
        var pricingSnapshot = new com.feige.v2.commerce.application.SecondhandErrandPricingService.PricingSnapshot(
                V2CommerceEndpointHarness.TENANT_A,
                com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.DEFAULTS, 7);
        when(pricing.snapshot(V2CommerceEndpointHarness.TENANT_A)).thenReturn(pricingSnapshot);
        when(pricing.resolveFee(pricingSnapshot, 2_500))
                .thenReturn(java.util.Optional.of(new com.feige.v2.commerce.application.SecondhandErrandPricingService.PricedFee(
                        Money.ofCnyMinor(500),
                        com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.DEFAULTS.tiers().get(1),
                        2_500, false, 7)));

        MockMvc merged = V2CommerceEndpointHarness.mvc(new V2SecondhandOrderController(trades, listings, authors(),
                        payments, wallets, ledger,
                        com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L),
                        commercePolicy, null, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), null, pricing,
                        buyerBearer()),
                V2CommerceEndpointHarness.tenants());

        merged.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isCreated());

        ArgumentCaptor<PlaceSecondhandOrder> command = ArgumentCaptor.forClass(PlaceSecondhandOrder.class);
        verify(trades).placeOrder(command.capture(), any(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().errandFee())
                .as("2.5kg 落在 1–3kg 档 ⇒ ¥5 与商品款一张票收")
                .isEqualTo(Money.ofCnyMinor(500));
        org.assertj.core.api.Assertions.assertThat(command.getValue().errandPricingRevision())
                .as("合票金额与版本必须来自同一份后台价目读取")
                .isEqualTo(7);
    }

    // ------------------------------------------------------------ 跑腿送达发货档

    private MockMvc mvcWithErrand(com.feige.v2.commerce.application.ErrandApplicationService errands) {
        return V2CommerceEndpointHarness.mvc(new V2SecondhandOrderController(trades, listings, authors(),
                        payments, wallets, ledger,
                        com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L),
                        commercePolicy, null, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), errands, null, null),
                V2CommerceEndpointHarness.tenants());
    }

    private static String errandShipJson() {
        return "{\"deliveryMode\":\"ERRAND\"}";
    }

    @Test
    @DisplayName("跑腿送达发货：来源单上已有已付跑腿单 ⇒ 发货落 ERRAND 档，无运单号")
    void errandDeliveryMarksOrderShipped() throws Exception {
        var errands = mock(com.feige.v2.commerce.application.ErrandApplicationService.class);
        when(errands.sourceLink(anyLong(), any(), any())).thenReturn(java.util.Optional.of(
                new com.feige.v2.commerce.application.ErrandApplicationService.ErrandSourceLink(
                        "E-1", "PAID", V2CommerceEndpointHarness.T0, true)));
        when(trades.ship(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvcWithErrand(errands).perform(post("/api/v2/secondhand/orders/" + V2CommerceEndpointHarness.ORDER.value()
                                + "/ship")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(errandShipJson()))
                .andExpect(status().isOk());

        ArgumentCaptor<com.feige.v2.commerce.application.TradeApplicationService.ShipOrder> command =
                ArgumentCaptor.forClass(com.feige.v2.commerce.application.TradeApplicationService.ShipOrder.class);
        verify(trades).ship(command.capture(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().carrierCode()).isEqualTo("ERRAND");
    }

    @Test
    @DisplayName("跑腿送达发货：跑腿单还没收到钱 ⇒ 409，不许空手把订单标成已发")
    void errandDeliveryRequiresPaidErrand() throws Exception {
        var errands = mock(com.feige.v2.commerce.application.ErrandApplicationService.class);
        when(errands.sourceLink(anyLong(), any(), any())).thenReturn(java.util.Optional.of(
                new com.feige.v2.commerce.application.ErrandApplicationService.ErrandSourceLink(
                        "E-2", "UNPAID", V2CommerceEndpointHarness.T0, false)));

        mvcWithErrand(errands).perform(post("/api/v2/secondhand/orders/" + V2CommerceEndpointHarness.ORDER.value()
                                + "/ship")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(errandShipJson()))
                .andExpect(status().isConflict());
        verify(trades, never()).ship(any(), any());
    }

    @Test
    @DisplayName("跑腿送达发货：这笔订单根本没有跑腿任务 ⇒ 409")
    void errandDeliveryWithoutErrandIsRejected() throws Exception {
        var errands = mock(com.feige.v2.commerce.application.ErrandApplicationService.class);
        when(errands.sourceLink(anyLong(), any(), any())).thenReturn(java.util.Optional.empty());

        mvcWithErrand(errands).perform(post("/api/v2/secondhand/orders/" + V2CommerceEndpointHarness.ORDER.value()
                                + "/ship")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(errandShipJson()))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("合票（卖家包邮）：卖家承担时下单不多收一分钱")
    void sellerBearerAddsNoErrandFee() throws Exception {
        SecondhandListing weighted = SecondhandListing.publish(new SecondhandListing.NewListing(
                V2CommerceEndpointHarness.LISTING, V2CommerceEndpointHarness.TENANT_A,
                V2CommerceEndpointHarness.COUNTERPARTY, "九成新的机械键盘", "箱说全，可当面验",
                SecondhandListing.ConditionLevel.LIKE_NEW, V2CommerceEndpointHarness.PRICE, "数码", List.of(),
                SecondhandListing.ContactPolicy.DM_ONLY, false, false, V2CommerceEndpointHarness.T0,
                "宿舍区 5 栋快递驿站", null, null, 2_500));
        when(listings.detail(any(), any())).thenReturn(weighted);
        when(trades.placeOrder(any(), any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        com.feige.v2.commerce.application.SecondhandErrandPricingService pricing =
                mock(com.feige.v2.commerce.application.SecondhandErrandPricingService.class);
        var pricingSnapshot = new com.feige.v2.commerce.application.SecondhandErrandPricingService.PricingSnapshot(
                V2CommerceEndpointHarness.TENANT_A,
                com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.DEFAULTS, 7);
        when(pricing.snapshot(V2CommerceEndpointHarness.TENANT_A)).thenReturn(pricingSnapshot);

        MockMvc sellerPaid = V2CommerceEndpointHarness.mvc(new V2SecondhandOrderController(trades, listings, authors(),
                        payments, wallets, ledger,
                        com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L),
                        commercePolicy, null, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), null, pricing,
                        bearerOf(com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer.SELLER)),
                V2CommerceEndpointHarness.tenants());

        sellerPaid.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isCreated());

        ArgumentCaptor<PlaceSecondhandOrder> command = ArgumentCaptor.forClass(PlaceSecondhandOrder.class);
        verify(trades).placeOrder(command.capture(), any(), any());
        org.assertj.core.api.Assertions.assertThat(command.getValue().errandFee().isZero())
                .as("卖家承担＝包邮，买家实付只有商品款")
                .isTrue();
    }

    private static com.feige.v2.commerce.application.SecondhandListingErrandBearerService buyerBearer() {
        return bearerOf(com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer.BUYER);
    }

    private static com.feige.v2.commerce.application.SecondhandListingErrandBearerService bearerOf(
            com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer bearer) {
        return new com.feige.v2.commerce.application.SecondhandListingErrandBearerService(
                new com.feige.v2.commerce.port.SecondhandListingErrandBearerRepository() {
            @Override
            public java.util.Optional<com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer> find(
                    long tenantId, PublicId listingId) {
                return java.util.Optional.of(bearer);
            }

            @Override
            public void save(long tenantId, PublicId listingId,
                             com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer value,
                             java.time.Instant at) {
            }
        });
    }

    @Test
    @DisplayName("订单视图：有费用快照时下发货款/服务费/佣金/实付/净额明细")
    void returnsFeeBreakdownWhenSnapshotExists() throws Exception {
        when(listings.detail(any(), any())).thenReturn(V2CommerceEndpointHarness.onSaleListing(
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.PRICE));
        when(trades.placeOrder(any(), any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());
        var breakdown = new com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown(
                Money.ofCnyMinor(12_800), Money.ZERO_CNY, Money.ofCnyMinor(640),
                Money.ofCnyMinor(12_800), Money.ofCnyMinor(12_160), Money.ofCnyMinor(640));
        when(trades.feeSnapshot(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(java.util.Optional.of(
                com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot.of(
                        V2CommerceEndpointHarness.TENANT_A, V2CommerceEndpointHarness.ORDER, breakdown,
                        V2CommerceEndpointHarness.T0)));

        mvc.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.feeBreakdown.itemAmountMinor").value(12_800))
                .andExpect(jsonPath("$.feeBreakdown.sellerCommissionMinor").value(640))
                .andExpect(jsonPath("$.feeBreakdown.sellerNetMinor").value(12_160));
    }

    @Test
    @DisplayName("POST /secondhand/orders：客户端价与商品价不符 ⇒ 409，成交金额不跟着客户端改")
    void createRejectsClientPriceDifferentFromListing() throws Exception {
        when(listings.detail(any(), any())).thenReturn(V2CommerceEndpointHarness.onSaleListing(
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.PRICE));

        mvc.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"listingId\":\"" + V2CommerceEndpointHarness.LISTING.value()
                                + "\",\"amountMinor\":1,\"currency\":\"CNY\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OPTIMISTIC_LOCK_CONFLICT"));
        verify(trades, never()).placeOrder(any(), any(), any());
    }

    @Test
    @DisplayName("POST /secondhand/orders：非在架商品 ⇒ 409（状态问题不被报成库存问题）；他校商品 ⇒ 404 且不下单")
    void createGuardsListingStateAndTenant() throws Exception {
        SecondhandListing sold = V2CommerceEndpointHarness.onSaleListing(V2CommerceEndpointHarness.COUNTERPARTY,
                V2CommerceEndpointHarness.PRICE).markSold(SecondhandListing.State.ON_SALE, 1L);
        when(listings.detail(any(), any())).thenReturn(sold);
        mvc.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        when(listings.detail(any(), any())).thenThrow(
                ErrorCode.RESOURCE_NOT_FOUND.of("二手商品不存在: " + V2CommerceEndpointHarness.LISTING));
        mvc.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        verify(trades, never()).placeOrder(any(), any(), any());
    }

    @Test
    @DisplayName("POST /secondhand/orders：缺 Idempotency-Key ⇒ 400、未认证 ⇒ 401，两个都不进用例")
    void createSecondhandOrderGuardsAuthenticationAndKey() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/secondhand/orders")
                        .contentType("application/json")
                        .content(createJson()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(trades);
        verifyNoInteractions(listings);
    }

    // ------------------------------------------------------------------ 列表

    @Test
    @DisplayName("GET /secondhand/orders：租户与当事人取自已验签 token，role 默认 BUYER")
    void listBuyerOrders() throws Exception {
        when(trades.listMine(any(), any())).thenReturn(new CursorPage<>(
                List.of(V2CommerceEndpointHarness.paidOrder()), "next-cursor", true));

        mvc.perform(get("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.items[0].listingId").value(V2CommerceEndpointHarness.LISTING.value()))
                .andExpect(jsonPath("$.items[0].state").value("PAID"))
                .andExpect(jsonPath("$.items[0].amountMinor").value(12_800))
                .andExpect(jsonPath("$.items[0].currency").value("CNY"))
                .andExpect(jsonPath("$.items[0].buyer.authorId").value(V2CommerceEndpointHarness.STUDENT.value()))
                .andExpect(jsonPath("$.items[0].buyer.handle").doesNotExist())
                .andExpect(jsonPath("$.items[0].refundAmountMinor").doesNotExist())
                .andExpect(jsonPath("$.items[0].paymentId").doesNotExist())
                .andExpect(jsonPath("$.items[0].trackingNo").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value("next-cursor"))
                .andExpect(jsonPath("$.hasMore").value(true));

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        ArgumentCaptor<ListOrders> query = ArgumentCaptor.forClass(ListOrders.class);
        verify(trades).listMine(actor.capture(), query.capture());
        assertThat(actor.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
        assertThat(actor.getValue().actorId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
        assertThat(query.getValue().role()).isEqualTo(PartyRole.BUYER);
        assertThat(query.getValue().limit()).isEqualTo(20);
        assertThat(query.getValue().cursor()).isNull();
    }

    @Test
    @DisplayName("GET /secondhand/orders?role=SELLER：卖方视角走同一读用例，当事人仍是本人")
    void listSellerOrdersUsesSellerScope() throws Exception {
        when(trades.listMine(any(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("role", "SELLER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasMore").value(false));

        ArgumentCaptor<ListOrders> query = ArgumentCaptor.forClass(ListOrders.class);
        verify(trades).listMine(any(), query.capture());
        assertThat(query.getValue().role()).isEqualTo(PartyRole.SELLER);
    }

    @Test
    @DisplayName("GET /secondhand/orders?state=PAID：派生状态映射为多轴谓词过滤进用例；非法取值 400")
    void listWithStateFilterMapsToPortPredicate() throws Exception {
        when(trades.listMine(any(), any())).thenReturn(new CursorPage<>(List.of(), null, false));
        mvc.perform(get("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("state", "PAID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        ArgumentCaptor<ListOrders> query = ArgumentCaptor.forClass(ListOrders.class);
        verify(trades).listMine(any(), query.capture());
        assertThat(query.getValue().state()).isEqualTo(com.feige.v2.commerce.port.SecondhandOrderRepository.ListState.PAID);

        mvc.perform(get("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("state", "NOT_A_STATE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("GET /secondhand/orders：非法 role 与非 UUID 游标都判 400，不静默退回首页")
    void listRejectsUnusableQueryParameters() throws Exception {
        mvc.perform(get("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("role", "OBSERVER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("cursor", "opaque-but-not-an-id"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(trades);
    }

    @Test
    @DisplayName("GET /secondhand/orders：他校学生的 token 只翻出自己学校+自己名下的单（谓词由用例给出）")
    void listIsScopedToTokenTenant() throws Exception {
        when(trades.listMine(any(), any())).thenReturn(CursorPage.empty());

        mvc.perform(get("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer other-token"))
                .andExpect(status().isOk());

        ArgumentCaptor<ActiveTenant> actor = ArgumentCaptor.forClass(ActiveTenant.class);
        verify(trades).listMine(actor.capture(), any());
        assertThat(actor.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_B);
        assertThat(actor.getValue().actorId()).isEqualTo(V2CommerceEndpointHarness.OTHER_SCHOOL_STUDENT);
    }

    // ------------------------------------------------------------------ 详情

    @Test
    @DisplayName("GET /secondhand/orders/{id}：已放款单出 COMPLETED，escrowReleased=true")
    void getReleasedOrder() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.releasedOrder());

        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andExpect(jsonPath("$.escrowReleased").value(true))
                .andExpect(jsonPath("$.arbitrationState").value("NONE"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T00:00:00Z"))
                .andExpect(jsonPath("$.confirmedAt").value("2026-03-01T02:00:00Z"));
    }

    @Test
    @DisplayName("GET 赠送订单：返回明确赠送类型及订单冻结领取截止，不返回普通付款倒计时")
    void detailCarriesGiftKindAndClaimDeadlineWithoutPaymentDeadline() throws Exception {
        SecondhandOrder gift = V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.RESERVED,
                PaymentState.UNPAID, TradeEscrowState.NONE, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, Money.ZERO_CNY, List.of());
        Instant giftDeadline = V2CommerceEndpointHarness.T0.plus(Duration.ofHours(48));
        when(gift.freeGift()).thenReturn(true);
        when(gift.giftClaimDeadlineAt()).thenReturn(giftDeadline);
        when(gift.price()).thenReturn(Money.ZERO_CNY);
        when(trades.findForActor(any(), any())).thenReturn(gift);
        when(listings.coverMediaIdsIn(anyLong(), any())).thenReturn(java.util.Map.of());

        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.freeGift").value(true))
                .andExpect(jsonPath("$.giftClaimDeadlineAt").value("2026-03-03T00:00:00Z"))
                .andExpect(jsonPath("$.paymentDeadlineAt").doesNotExist());
    }

    @Test
    @DisplayName("GET /secondhand/orders/{id}：货款还在到账期里 ⇒ 下发 payoutHoldUntil（卖家据此知道几号能提现）")
    void detailCarriesPayoutHoldUntilWhileHeld() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.releasedOrder());
        when(trades.payoutHoldUntilOf(anyLong(), any())).thenReturn(java.util.Map.of(
                V2CommerceEndpointHarness.ORDER, java.time.Instant.parse("2026-03-02T02:00:00Z")));

        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payoutHoldUntil").value("2026-03-02T02:00:00Z"));
    }

    @Test
    @DisplayName("GET /secondhand/orders/{id}：没到账期（未放款/已解冻/未接线）⇒ payoutHoldUntil 整格缺席，不倒推时间")
    void detailOmitsPayoutHoldUntilWithoutHold() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.releasedOrder());

        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payoutHoldUntil").doesNotExist());
    }

    @Test
    @DisplayName("GET /secondhand/orders/{id}：完结单在评价窗口内 ⇒ 下发 ratingDeadlineAt；窗口不设限/未完结时整格缺席")
    void detailCarriesRatingDeadlineOnlyWhenWindowOpen() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.releasedOrder());
        when(trades.ratingDeadline(any())).thenReturn(java.util.Optional.of(
                java.time.Instant.parse("2026-03-16T02:00:00Z")));

        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratingDeadlineAt").value("2026-03-16T02:00:00Z"));

        when(trades.ratingDeadline(any())).thenReturn(java.util.Optional.empty());
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ratingDeadlineAt").doesNotExist());
    }

    @Test
    @DisplayName("GET /secondhand/orders/{id}：这笔交易叫过跑腿 ⇒ 详情带 errand（单号/状态/发起时刻），买家卖家都能看到")
    void detailCarriesErrandLinkWhenTradeHasErrand() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.releasedOrder());
        com.feige.v2.commerce.application.ErrandApplicationService errandService =
                mock(com.feige.v2.commerce.application.ErrandApplicationService.class);
        when(errandService.sourceLink(anyLong(), eq("SECONDHAND_ORDER"), any())).thenReturn(java.util.Optional.of(
                new com.feige.v2.commerce.application.ErrandApplicationService.ErrandSourceLink(
                        "ER-20261107-0007", "ACCEPTED", java.time.Instant.parse("2026-11-07T02:00:00Z"))));

        MockMvc withErrand = V2CommerceEndpointHarness.mvc(new V2SecondhandOrderController(trades, listings, authors(),
                        payments, wallets, ledger,
                        com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L),
                        commercePolicy, null, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), errandService),
                V2CommerceEndpointHarness.tenants());

        withErrand.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errand.orderNo").value("ER-20261107-0007"))
                .andExpect(jsonPath("$.errand.state").value("ACCEPTED"))
                .andExpect(jsonPath("$.errand.createdAt").value("2026-11-07T02:00:00Z"));
    }

    @Test
    @DisplayName("GET /secondhand/orders/{id}：这笔交易没叫过跑腿 ⇒ 整格缺席（不造空对象、不留 null 字段）")
    void detailOmitsErrandLinkWhenNone() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.releasedOrder());
        com.feige.v2.commerce.application.ErrandApplicationService errandService =
                mock(com.feige.v2.commerce.application.ErrandApplicationService.class);
        when(errandService.sourceLink(anyLong(), eq("SECONDHAND_ORDER"), any())).thenReturn(java.util.Optional.empty());

        MockMvc withErrand = V2CommerceEndpointHarness.mvc(new V2SecondhandOrderController(trades, listings, authors(),
                        payments, wallets, ledger,
                        com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L),
                        commercePolicy, null, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), errandService),
                V2CommerceEndpointHarness.tenants());

        withErrand.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errand").doesNotExist());
    }

    @Test
    @DisplayName("GET /secondhand/orders/{id}：他校订单 ⇒ 404（订单号不能成为存在性判据）")
    void foreignOrderIsNotFound() throws Exception {
        when(trades.findForActor(any(), any())).thenThrow(
                ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + V2CommerceEndpointHarness.ORDER));

        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET /secondhand/orders/{id}：同校非当事人 ⇒ 403（读用例自己的判定）")
    void nonPartyIsForbidden() throws Exception {
        when(trades.findForActor(any(), any()))
                .thenThrow(ErrorCode.ACCESS_DENIED.of("只能读取自己参与的订单"));

        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("GET /secondhand/orders/{id}：未认证 401")
    void getOrderRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TENANT_CONTEXT_MISSING"));
        verifyNoInteractions(trades);
    }

    // ------------------------------------------------------------------ 发货

    @Test
    @DisplayName("POST /{id}/ship（EXPRESS）：deliveryMode 落承运商编码、运单号原样进凭证，审批引用留给管理端入口")
    void shipExpressOrder() throws Exception {
        when(trades.ship(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"EXPRESS\",\"trackingNo\":\"SF1234567890\",\"note\":\"周末发\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.state").value("PAID"))
                .andExpect(jsonPath("$.trackingNo").doesNotExist());

        ArgumentCaptor<ShipOrder> command = ArgumentCaptor.forClass(ShipOrder.class);
        verify(trades).ship(command.capture(), any());
        assertThat(command.getValue().carrierCode()).isEqualTo("EXPRESS");
        assertThat(command.getValue().trackingNo()).isEqualTo("SF1234567890");
        assertThat(command.getValue().note()).as("V80 发货留言随凭证进用例（随发货冻结并在订单视图回显）")
                .isEqualTo("周末发");
        assertThat(command.getValue().approvalRef()).isNull();
        assertThat(command.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
        assertThat(command.getValue().orderId()).isEqualTo(V2CommerceEndpointHarness.ORDER);
    }

    @Test
    @DisplayName("POST /{id}/ship：无运单交付（IN_PERSON）⇒ 200，运单号缺省即以 NULL 进凭证（不逼客户端填假单号）")
    void shipInPersonWithoutTrackingNumber() throws Exception {
        when(trades.ship(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"IN_PERSON\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()));

        ArgumentCaptor<ShipOrder> command = ArgumentCaptor.forClass(ShipOrder.class);
        verify(trades).ship(command.capture(), any());
        assertThat(command.getValue().carrierCode()).isEqualTo("IN_PERSON");
        assertThat(command.getValue().trackingNo()).as("无运单交付不得编造单号").isNull();
    }

    @Test
    @DisplayName("POST /{id}/ship：无运单交付却带运单号 ⇒ 400（自取点位走 pickupAddress，不占运单号位）")
    void shipRejectsTrackingNumberForUntrackedDelivery() throws Exception {
        when(trades.ship(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        // 反方向必须一起拦：V70 起自取交接点位有 pickup_address 自己的列，控制器注释也写着
        // "不逼客户端填假单号"。此前只有 EXPRESS 一条单向闸，任何客户端都能把 "A栋-103" 这类
        // 字符串写进 tracking_no，而小程序与管理端档案都按"运单号"显示它——运营会去追一条不存在的快递。
        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"CAMPUS_PICKUP\",\"trackingNo\":\"A栋-103\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"IN_PERSON\",\"trackingNo\":\"SF-9\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 对照（闸不是反向打死自取流程）：空白单号按"没填"处理，仍放行。
        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"CAMPUS_PICKUP\",\"trackingNo\":\"  \"}"))
                .andExpect(status().isOk());
        // 恰好一次 ship() 调用 ⇒ 上面两发假单号都没进用例（不是"报了 400 但仍然发货"）。
        verify(trades).ship(any(), any());
    }

    @Test
    @DisplayName("POST /{id}/ship：EXPRESS 缺运单号 ⇒ 400；缺 Idempotency-Key ⇒ 400")
    void shipRequiresTrackingAndIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"EXPRESS\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"EXPRESS\",\"trackingNo\":\"SF1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(trades);
    }

    // ------------------------------------------------------------------ 确认收货

    @Test
    @DisplayName("POST /{id}/confirm：买家确认收货后担保态进入可放款（视图仍是 CONFIRMED，escrowReleased=false）")
    void confirmReceipt() throws Exception {
        when(trades.confirmReceipt(any(), any())).thenReturn(V2CommerceEndpointHarness.confirmedOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/confirm", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CONFIRMED"))
                .andExpect(jsonPath("$.escrowReleased").value(false))
                .andExpect(jsonPath("$.completedAt").value("2026-03-01T02:00:00Z"));
    }

    @Test
    @DisplayName("POST /{id}/confirm：管理员强确认缺审批引用 ⇒ 409 ADMIN_ACTION_REQUIRES_APPROVAL（不静默省略）")
    void adminConfirmSurfacesApprovalRequirement() throws Exception {
        when(trades.confirmReceipt(any(), any())).thenThrow(
                ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("强制/自动确认收货必须携带超时依据或审批引用"));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/confirm", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer admin-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMIN_ACTION_REQUIRES_APPROVAL"));
    }

    // ------------------------------------------------------------------ 退款

    @Test
    @DisplayName("POST /{id}/refund/approve：卖家同意退款走同一审批出口，工单/金额不由客户端自报")
    void sellerCanApprovePendingRefund() throws Exception {
        when(trades.approveSellerRefund(any(), any(), any(), any())).thenReturn(null);
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.secondhandOrder(
                TradeOrderState.CANCELLED, PaymentState.REFUND_REQUESTED, TradeEscrowState.HELD,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.COUNTERPARTY,
                Money.ZERO_CNY, List.of()));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund/approve", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"同意退款\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("REFUND_REQUESTED"));
        verify(trades).approveSellerRefund(any(), eq(V2CommerceEndpointHarness.ORDER), eq("同意退款"), any());
    }

    @Test
    @DisplayName("POST /{id}/refund/reject：卖家拒绝走拒绝出口，理由去掉首尾空白后交给服务端")
    void sellerCanRejectPendingRefund() throws Exception {
        when(trades.rejectSellerRefund(any(), any(), any(), any())).thenReturn(null);
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund/reject", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"  已按描述发出，不退  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAID"));
        verify(trades).rejectSellerRefund(any(), eq(V2CommerceEndpointHarness.ORDER),
                eq("已按描述发出，不退"), any());
    }

    @Test
    @DisplayName("POST /{id}/refund/reject：理由空白 ⇒ 400，拒绝原因不能缺席")
    void rejectRefundRequiresReason() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund/reject", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(trades);
    }

    @Test
    @DisplayName("POST /{id}/refund/withdraw：买家撤销走撤销出口，返回回到待发货的订单")
    void buyerCanWithdrawPendingRefund() throws Exception {
        when(trades.withdrawRefund(any(), any(), any())).thenReturn(null);
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund/withdraw", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAID"));
        verify(trades).withdrawRefund(any(), eq(V2CommerceEndpointHarness.ORDER), any());
    }

    @Test
    @DisplayName("退款命令已投出：拒绝/撤销都 409，客户端看到服务端原文而不是伪成功")
    void rejectAndWithdrawSurfaceConflictWhenCommandInFlight() throws Exception {
        when(trades.rejectSellerRefund(any(), any(), any(), any())).thenThrow(
                ErrorCode.TRADE_STATE_TRANSITION_DENIED.of("退款命令已投出（工单 x），拒绝或撤销改变不了已发出的资金动作"));
        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund/reject", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"reason\":\"不同意退款\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRADE_STATE_TRANSITION_DENIED"));
    }

    @Test
    @DisplayName("POST /{id}/refund：工单号由服务端现造，客户端无法用换号重放刷出第二条退款命令")
    void requestRefundMintsTicketServerSide() throws Exception {
        when(trades.requestRefund(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":12800,\"currency\":\"CNY\",\"reason\":\"NOT_RECEIVED\","
                                + "\"detail\":\"快递说没收到\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.refundId").doesNotExist());

        ArgumentCaptor<RequestRefund> command = ArgumentCaptor.forClass(RequestRefund.class);
        verify(trades).requestRefund(command.capture(), any());
        assertThat(command.getValue().ticketId()).isNotNull();
        assertThat(command.getValue().amount()).isEqualTo(Money.ofCnyMinor(12_800L));
        assertThat(command.getValue().reason()).isEqualTo("NOT_RECEIVED：快递说没收到");
    }

    @Test
    @DisplayName("POST /{id}/refund：契约不再声明 evidenceMediaIds——老客户端带上它 ⇒ 400，绝不静默收下再丢掉")
    void refundWithEvidenceIsRefused() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":100,\"currency\":\"CNY\",\"reason\":\"DAMAGED\","
                                + "\"evidenceMediaIds\":[\"" + V2CommerceEndpointHarness.LISTING.value() + "\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(trades);

        when(trades.requestRefund(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());
        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":100,\"currency\":\"CNY\",\"reason\":\"DAMAGED\"}"))
                .andExpect(status().isAccepted());
        ArgumentCaptor<RequestRefund> command = ArgumentCaptor.forClass(RequestRefund.class);
        verify(trades).requestRefund(command.capture(), any());
        assertThat(command.getValue().reason()).isEqualTo("DAMAGED");
    }

    // ------------------------------------------------------------------ 完成并放款

    @Test
    @DisplayName("POST /{id}/complete：调 releaseEscrow 投递放款命令，响应是同一条租户内读用例回读的订单")
    void completeCallsReleaseEscrowAndReadsBack() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.confirmedOrder(),
                V2CommerceEndpointHarness.releasedOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/complete", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("COMPLETED"))
                .andExpect(jsonPath("$.escrowReleased").value(true));

        ArgumentCaptor<ReleaseEscrow> command = ArgumentCaptor.forClass(ReleaseEscrow.class);
        verify(trades).releaseEscrow(command.capture(), any());
        assertThat(command.getValue().orderId()).isEqualTo(V2CommerceEndpointHarness.ORDER);
        assertThat(command.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
        // 放款入口在领域内没有当事人判定：先过一次 findForActor 才允许动手，回读响应再走同一条读用例。
        verify(trades, times(2)).findForActor(any(), eq(V2CommerceEndpointHarness.ORDER));
    }

    @Test
    @DisplayName("POST /{id}/complete：非当事人（同校第三人）在放款之前就被读用例拒掉，资金动作不发生")
    void completeRefusesBeforeTouchingForeignEscrow() throws Exception {
        when(trades.findForActor(any(), any())).thenThrow(ErrorCode.ACCESS_DENIED.of("只能读取自己参与的订单"));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/complete", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        verify(trades, never()).releaseEscrow(any(), any());
    }

    @Test
    @DisplayName("POST /{id}/complete：已放款后重复点完成 ⇒ 409 SETTLEMENT_ALREADY_DONE")
    void duplicateReleaseIsConflict() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.releasedOrder());
        when(trades.releaseEscrow(any(), any()))
                .thenThrow(ErrorCode.SETTLEMENT_ALREADY_DONE.of("担保资金已放款成功，重复放款被拒绝"));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/complete", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SETTLEMENT_ALREADY_DONE"));
    }

    // ------------------------------------------------------------------ 仲裁

    @Test
    @DisplayName("POST /{id}/arbitration：被申请人取订单上的对方，客户端无法指名第三人")
    void openArbitrationDerivesRespondentFromOrder() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());
        when(trades.fileArbitration(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/arbitration", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"claimType\":\"REFUND_FOR_ME\",\"description\":\"收到的是坏的，要求全额退款\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()));

        ArgumentCaptor<TradeApplicationService.FileArbitration> command =
                ArgumentCaptor.forClass(TradeApplicationService.FileArbitration.class);
        verify(trades).fileArbitration(command.capture(), any());
        assertThat(command.getValue().respondentId()).isEqualTo(V2CommerceEndpointHarness.COUNTERPARTY);
        assertThat(command.getValue().claim()).startsWith(ArbitrationRequest.ClaimType.REFUND_FOR_ME.name());
    }

    @Test
    @DisplayName("POST /{id}/arbitration：他校订单 ⇒ 404，且立案不发生")
    void arbitrationOnForeignOrderIsNotFound() throws Exception {
        when(trades.findForActor(any(), any())).thenThrow(
                ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + V2CommerceEndpointHarness.ORDER));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/arbitration", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"claimType\":\"SPLIT\",\"description\":\"双方各担一半，请裁决\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        verify(trades, never()).fileArbitration(any(), any());
    }

    @Test
    @DisplayName("POST /{id}/arbitration：契约不再声明 evidenceMediaIds ⇒ 400；描述过短 ⇒ 400")
    void arbitrationShapeGuards() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/arbitration", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"claimType\":\"COMPENSATION\",\"description\":\"请赔偿我的损失\","
                                + "\"evidenceMediaIds\":[\"" + V2CommerceEndpointHarness.LISTING.value() + "\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/secondhand/orders/{id}/arbitration", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"claimType\":\"COMPENSATION\",\"description\":\"太短\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(trades);
    }

    @Test
    @DisplayName("POST /{id}/arbitration/{caseId}/evidence：201，案号与文件引用进命令；空引用 ⇒ 400")
    void submitArbitrationEvidenceSubmitsFileReference() throws Exception {
        PublicId caseId = PublicId.random();
        when(trades.submitArbitrationEvidence(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/arbitration/{caseId}/evidence",
                        V2CommerceEndpointHarness.ORDER.value(), caseId.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"fileReference\":\"blob://evidence/1\",\"description\":\"开箱视频\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()));

        ArgumentCaptor<TradeApplicationService.SubmitArbitrationEvidence> command =
                ArgumentCaptor.forClass(TradeApplicationService.SubmitArbitrationEvidence.class);
        verify(trades).submitArbitrationEvidence(command.capture(), any());
        assertThat(command.getValue().orderId()).isEqualTo(V2CommerceEndpointHarness.ORDER);
        assertThat(command.getValue().caseId()).isEqualTo(caseId);
        assertThat(command.getValue().fileReference()).isEqualTo("blob://evidence/1");
        assertThat(command.getValue().description()).isEqualTo("开箱视频");

        mvc.perform(post("/api/v2/secondhand/orders/{id}/arbitration/{caseId}/evidence",
                        V2CommerceEndpointHarness.ORDER.value(), caseId.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"fileReference\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /{id}/arbitration/{caseId}/evidence：缺 Idempotency-Key ⇒ 400，且不得碰到用例")
    void submitArbitrationEvidenceRequiresIdempotencyKey() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/arbitration/{caseId}/evidence",
                        V2CommerceEndpointHarness.ORDER.value(), PublicId.random().value())
                        .header("Authorization", "Bearer student-token")
                        .contentType("application/json")
                        .content("{\"fileReference\":\"blob://evidence/1\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(trades);
    }

    // ------------------------------------------------------------------ 跨路由共性

    @Test
    @DisplayName("五个动作路由：CAS 冲突一律 409 OPTIMISTIC_LOCK_CONFLICT，交付层不重试也不改判")
    void casConflictsSurfaceAsHttp409() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.confirmedOrder());
        when(trades.ship(any(), any())).thenThrow(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("发货条件更新失败"));
        when(trades.confirmReceipt(any(), any())).thenThrow(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("确认收货条件更新失败"));
        when(trades.requestRefund(any(), any())).thenThrow(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("退款申请条件更新失败"));
        when(trades.releaseEscrow(any(), any())).thenThrow(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("放款条件更新失败"));
        when(trades.fileArbitration(any(), any())).thenThrow(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("立案条件更新失败"));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"EXPRESS\",\"trackingNo\":\"SF1\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v2/secondhand/orders/{id}/confirm", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1,\"currency\":\"CNY\",\"reason\":\"OTHER\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v2/secondhand/orders/{id}/complete", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v2/secondhand/orders/{id}/arbitration", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"claimType\":\"SPLIT\",\"description\":\"各担一半责任\"}"))
                .andExpect(status().isConflict());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ship", "confirm", "refund", "complete", "arbitration", "pay"})
    @DisplayName("五个动作路由：缺 Idempotency-Key 一律 400（幂等键是重放与二次执行的唯一区分）")
    void everyActionRouteRequiresIdempotencyKey(String action) throws Exception {
        String body = switch (action) {
            case "ship" -> "{\"deliveryMode\":\"EXPRESS\",\"trackingNo\":\"SF1\"}";
            case "refund" -> "{\"refundAmountMinor\":1,\"currency\":\"CNY\",\"reason\":\"OTHER\"}";
            case "arbitration" -> "{\"claimType\":\"SPLIT\",\"description\":\"各担一半责任\"}";
            default -> null;
        };
        var request = post("/api/v2/secondhand/orders/{id}/" + action, V2CommerceEndpointHarness.ORDER.value())
                .header("Authorization", "Bearer student-token");
        if (body != null) {
            request = request.contentType("application/json").content(body);
        }
        mvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(trades);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ship", "confirm", "refund", "complete", "arbitration", "pay"})
    @DisplayName("五个动作路由 + 列表 + 详情：未认证一律 401")
    void everyRouteRequiresAuthentication(String action) throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/" + action, V2CommerceEndpointHarness.ORDER.value())
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v2/secondhand/orders"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(trades);
    }

    @Test
    @DisplayName("契约枚举位由类型系统把关：非法 deliveryMode / reason 直接 400，不落进领域")
    void unknownEnumValuesAreRejectedBeforeTheDomain() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"DRONE\",\"trackingNo\":\"SF1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1,\"currency\":\"CNY\",\"reason\":\"I_WANT_OUT\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(trades);
    }

    @Test
    @DisplayName("订单已发货时申请退款：领域给出 409 TRADE_ALREADY_SHIPPED，指向仲裁而不是放行")
    void shippedOrderCannotBeRefundedDirectly() throws Exception {
        when(trades.requestRefund(any(), any())).thenThrow(
                ErrorCode.TRADE_ALREADY_SHIPPED.of("已发货不得绕过担保直接退款"));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/refund", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"refundAmountMinor\":1,\"currency\":\"CNY\",\"reason\":\"CHANGE_MIND\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRADE_ALREADY_SHIPPED"));
    }

    @Test
    @DisplayName("进行中与已驳回的仲裁案在视图里分别是 OPEN/REJECTED，契约缺的 RULED 位并入 OPEN")
    void arbitrationStateProjection() throws Exception {
        SecondhandOrder open = V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.SHIPPED,
                PaymentState.PAID, TradeEscrowState.HELD, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, Money.ZERO_CNY,
                List.of(V2CommerceEndpointHarness.arbitration(false, null)));
        when(trades.findForActor(any(), any())).thenReturn(open);
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arbitrationState").value("OPEN"))
                .andExpect(jsonPath("$.evidenceDeadline")
                        .value("2026-03-03T00:00:00Z"));

        SecondhandOrder dismissed = V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.SHIPPED,
                PaymentState.PAID, TradeEscrowState.HELD, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, Money.ZERO_CNY,
                List.of(V2CommerceEndpointHarness.arbitration(true, ArbitrationCase.Ruling.DISMISS_CLAIM)));
        when(trades.findForActor(any(), any())).thenReturn(dismissed);
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arbitrationState").value("REJECTED"))
                .andExpect(jsonPath("$.evidenceDeadline").doesNotExist());
    }

    @Test
    @DisplayName("付款/发货截止按应用服务给的热值下发；应用服务说不下发时两格一并缺席")
    void paymentAndShipmentDeadlineProjection() throws Exception {
        Instant payBy = V2CommerceEndpointHarness.T0.plusSeconds(1_800);
        Instant shipBy = V2CommerceEndpointHarness.T0.plusSeconds(259_200);
        SecondhandOrder order = V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.RESERVED,
                PaymentState.UNPAID, TradeEscrowState.NONE, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, Money.ZERO_CNY, List.of());
        when(trades.findForActor(any(), any())).thenReturn(order);
        when(trades.paymentDeadline(any())).thenReturn(Optional.of(payBy));
        when(trades.shipmentDeadline(any())).thenReturn(Optional.of(shipBy));
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentDeadlineAt").exists())
                .andExpect(jsonPath("$.shipmentDeadlineAt").exists());

        // 后台设成"不自动关单"：应用服务空 → 视图两格必须缺席，避免客户端播报一个到点也不会发生任何事的倒计时
        when(trades.paymentDeadline(any())).thenReturn(Optional.empty());
        when(trades.shipmentDeadline(any())).thenReturn(Optional.empty());
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentDeadlineAt").doesNotExist())
                .andExpect(jsonPath("$.shipmentDeadlineAt").doesNotExist());
    }

    @Test
    @DisplayName("兜底放款截止按应用服务给的热值下发；钱已放款时该键缺席")
    void autoReleaseDeadlineProjection() throws Exception {
        Instant releaseBy = V2CommerceEndpointHarness.T0.plusSeconds(604_800);
        SecondhandOrder order = V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.COMPLETED,
                PaymentState.PAID, TradeEscrowState.RELEASE_READY, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, Money.ZERO_CNY, List.of());
        when(trades.findForActor(any(), any())).thenReturn(order);
        when(trades.autoReleaseDeadline(any())).thenReturn(Optional.of(releaseBy));
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoReleaseDeadlineAt").exists());

        // 已放款/退款在途：应用服务空 → 视图不下发，不给卖家一个并不存在放款动作的时刻
        when(trades.autoReleaseDeadline(any())).thenReturn(Optional.empty());
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoReleaseDeadlineAt").doesNotExist());
    }

    @Test
    @DisplayName("退款在途与全额退款的视图分别是 REFUND_REQUESTED / REFUNDED（主流程 CANCELLED 在契约里无位）")
    void cancelledOrderFallsBackToPaymentAxis() throws Exception {
        SecondhandOrder refunding = V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.CANCELLED,
                PaymentState.REFUND_REQUESTED, TradeEscrowState.HELD, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, Money.ZERO_CNY, List.of());
        when(trades.findForActor(any(), any())).thenReturn(refunding);
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("REFUND_REQUESTED"));

        SecondhandOrder refunded = V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.CANCELLED,
                PaymentState.REFUNDED_FULL, TradeEscrowState.REFUNDED, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, Money.ofCnyMinor(12_800L), List.of());
        when(trades.findForActor(any(), any())).thenReturn(refunded);
        mvc.perform(get("/api/v2/secondhand/orders/{id}", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("REFUNDED"))
                .andExpect(jsonPath("$.refundAmountMinor").value(12_800));
    }

    @Test
    @DisplayName("未提交的额外字段被 fail-on-unknown-properties 拒成 400，不会静默丢弃")
    void unknownRequestPropertyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/ship", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"deliveryMode\":\"EXPRESS\",\"trackingNo\":\"SF1\",\"carrierName\":\"顺丰\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private static String createJson() {
        return "{\"listingId\":\"" + V2CommerceEndpointHarness.LISTING.value()
                + "\",\"amountMinor\":12800,\"currency\":\"CNY\",\"remark\":\"明天能发吗\","
                + "\"pickupAddress\":\"宿舍区 5 栋快递驿站\"}";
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

    // ------------------------------------------------------------------ 支付意图

    private static final PublicId PAYMENT_ORDER = PublicId.random();
    private static final PublicId ESCROW_ACCOUNT = PublicId.random();
    private static final PublicId WALLET_ACCOUNT = PublicId.random();

    /** 待支付订单替身：RESERVED（契约 AWAITING_PAYMENT）、买家视角。 */
    private static SecondhandOrder awaitingPaymentOrder(PublicId buyerId, PublicId sellerId) {
        return V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.RESERVED, PaymentState.UNPAID,
                TradeEscrowState.NONE, buyerId, sellerId, Money.ZERO_CNY, List.of());
    }

    /** 支付意图替身：CREATED（契约 PAYING），bizType=SECONDHAND、bizId=订单号。 */
    private static com.feige.v2.money.domain.payment.PaymentOrder payingIntent() {
        return com.feige.v2.money.domain.payment.PaymentOrder.restore(PAYMENT_ORDER,
                V2CommerceEndpointHarness.TENANT_A, V2CommerceEndpointHarness.STUDENT, WALLET_ACCOUNT,
                ESCROW_ACCOUNT, "M-2026", com.feige.v2.money.domain.payment.PaymentChannel.WECHAT,
                V2CommerceEndpointHarness.PRICE,
                com.feige.v2.money.domain.payment.PaymentState.CREATED, Money.ZERO_CNY,
                null, null, "trace-1", V2CommerceEndpointHarness.T0,
                V2CommerceEndpointHarness.T0.plusSeconds(1_800), null, V2CommerceEndpointHarness.T0, 1L,
                null, "SECONDHAND", V2CommerceEndpointHarness.ORDER, null);
    }

    @Test
    @DisplayName("POST /{id}/pay：买方为待支付订单建支付意图——金额取服务端订单价，入账是平台担保户，201 回 PaymentOrder")
    void payCreatesEscrowBoundPaymentIntent() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(
                awaitingPaymentOrder(V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.COUNTERPARTY));
        when(payments.merchantIdOf(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn("M-2026");
        when(wallets.findWalletAccount(org.mockito.ArgumentMatchers.anyLong(), any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(java.util.Optional.empty());
        when(wallets.openWalletAccount(org.mockito.ArgumentMatchers.anyLong(), any(), any()))
                .thenReturn(com.feige.v2.money.domain.ledger.LedgerAccount.open(WALLET_ACCOUNT,
                        V2CommerceEndpointHarness.TENANT_A,
                        com.feige.v2.money.domain.ledger.LedgerAccountType.USER_WALLET,
                        V2CommerceEndpointHarness.STUDENT, "CNY"));
        when(ledger.findPlatformAccount(org.mockito.ArgumentMatchers.anyLong(), any(), any(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(java.util.Optional.empty());
        when(ledger.openAccount(any())).thenReturn(
                com.feige.v2.money.domain.ledger.LedgerAccount.openPlatformAccount(ESCROW_ACCOUNT,
                        V2CommerceEndpointHarness.TENANT_A,
                        com.feige.v2.money.domain.ledger.LedgerAccountType.PLATFORM_ESCROW,
                        com.feige.v2.money.domain.ledger.AccountNature.LIABILITY, "CNY"));
        when(payments.createPayment(any())).thenReturn(
                new com.feige.v2.money.application.PaymentApplicationService.CreatePaymentResult(
                        PAYMENT_ORDER, com.feige.v2.money.domain.payment.PaymentState.CREATED, false, null));
        when(payments.findForTenant(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(payingIntent());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(PAYMENT_ORDER.value()))
                .andExpect(jsonPath("$.bizType").value("SECONDHAND"))
                .andExpect(jsonPath("$.bizId").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.amountMinor").value(12_800))
                .andExpect(jsonPath("$.status").value("PAYING"));

        ArgumentCaptor<com.feige.v2.money.application.PaymentApplicationService.CreatePaymentCommand> command =
                ArgumentCaptor.forClass(
                        com.feige.v2.money.application.PaymentApplicationService.CreatePaymentCommand.class);
        verify(payments).createPayment(command.capture());
        verify(trades).findForActorForUpdate(any(), eq(V2CommerceEndpointHarness.ORDER));
        assertThat(command.getValue().tenantId()).isEqualTo(V2CommerceEndpointHarness.TENANT_A);
        assertThat(command.getValue().userId()).isEqualTo(V2CommerceEndpointHarness.STUDENT);
        assertThat(command.getValue().payeeAccountId()).isEqualTo(ESCROW_ACCOUNT);
        assertThat(command.getValue().amount()).isEqualTo(V2CommerceEndpointHarness.PRICE);
        assertThat(command.getValue().bizType()).isEqualTo("SECONDHAND");
        assertThat(command.getValue().bizId()).isEqualTo(V2CommerceEndpointHarness.ORDER);
        assertThat(command.getValue().idempotencyKey().value())
                .isEqualTo(V2CommerceEndpointHarness.IDEMPOTENCY_KEY);
        assertThat(command.getValue().channel())
                .isEqualTo(com.feige.v2.money.domain.payment.PaymentChannel.WECHAT);
    }

    @Test
    @DisplayName("POST /{id}/pay：零元赠送领取单不得创建渠道支付意图")
    void payRejectsZeroAmountGiftBeforeAnyPaymentOrAccountWrite() throws Exception {
        SecondhandOrder gift = SecondhandOrder.open(new SecondhandOrder.NewOrder(
                V2CommerceEndpointHarness.ORDER, V2CommerceEndpointHarness.TENANT_A,
                "SH-FREE-GIFT-1", V2CommerceEndpointHarness.LISTING,
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.STUDENT,
                "免费教材", Money.ZERO_CNY, V2CommerceEndpointHarness.T0, null, null))
                .reserve(TradeOrderState.CREATED, 1L, V2CommerceEndpointHarness.T0);
        when(trades.findForActor(any(), any())).thenReturn(gift);

        mvc.perform(post("/api/v2/secondhand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTENT_STATE_TRANSITION_DENIED"));

        verifyNoInteractions(payments, wallets, ledger);
    }

    @Test
    void payRejectsADifferentMerchantBeforeCreatingAccountsOrIntents() throws Exception {
        var order = SecondhandOrder.open(new SecondhandOrder.NewOrder(
                V2CommerceEndpointHarness.ORDER, V2CommerceEndpointHarness.TENANT_A,
                "SH-ROUTE-1", V2CommerceEndpointHarness.LISTING,
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.STUDENT,
                "渠道快照订单", V2CommerceEndpointHarness.PRICE, V2CommerceEndpointHarness.T0, null, null))
                .reserve(TradeOrderState.CREATED, 1L, V2CommerceEndpointHarness.T0);
        when(trades.findForActor(any(), any())).thenReturn(order);
        var route = new com.feige.v2.commerce.domain.policy.SecondhandPaymentRoute("WECHAT", "merchant-confirmed");
        var zero = Money.ZERO_CNY;
        var fees = new com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown(order.price(), zero, zero,
                order.price(), order.price(), zero);
        var snapshot = com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot.of(
                order.tenantId(), order.orderId(), fees, V2CommerceEndpointHarness.T0, null, route);
        when(trades.feeSnapshot(snapshot.tenantId(), snapshot.orderId())).thenReturn(Optional.of(snapshot));
        when(payments.merchantIdOf(order.tenantId(), com.feige.v2.money.domain.payment.PaymentChannel.WECHAT))
                .thenReturn("merchant-after-change");

        mvc.perform(post("/api/v2/secondhand/orders/{id}/pay", order.orderId().value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        verify(payments, never()).createPayment(any());
        verifyNoInteractions(wallets, ledger);
    }

    @Test
    @DisplayName("POST /{id}/pay：渠道未装配（无商户号）503 fail-closed——钱包与担保户都不许先开")
    void payWithoutMerchantFailsClosedBeforeAnyWrite() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(
                awaitingPaymentOrder(V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.COUNTERPARTY));
        when(payments.merchantIdOf(org.mockito.ArgumentMatchers.anyLong(), any()))
                .thenThrow(ErrorCode.CAPABILITY_NOT_CONFIGURED.of("租户 101 在 WECHAT 渠道上没有登记收单商户号"));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));

        // merchantIdOf 本身就是一次 payments 查询（fail-closed 的探针）；要钉住的是探针失败后
        // 绝不落任何写：不开钱包户、不开担保户、不建支付单。
        verify(payments, never()).createPayment(any());
        verify(payments, never()).findForTenant(org.mockito.ArgumentMatchers.anyLong(), any());
        verifyNoInteractions(wallets, ledger);
    }

    @Test
    @DisplayName("POST /pay：学校动作拒绝在查渠道、开户和建支付单前短路")
    void payDeniedBySchoolActionCreatesNoPaymentIntent() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(
                awaitingPaymentOrder(V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.COUNTERPARTY));
        controller.setActionDecisions(request -> new com.feige.v2.contracts.access.ActionDecision(
                request.action().key, com.feige.v2.contracts.access.ActionDecision.Outcome.DENIED,
                com.feige.v2.contracts.access.BusinessAction.Baseline.CONDITIONAL, 7L));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SCHOOL_ACTION_DENIED"));

        verify(payments).completedTradePayment(org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any());
        org.mockito.Mockito.verifyNoMoreInteractions(payments);
        verifyNoInteractions(wallets, ledger);
    }

    @Test
    @DisplayName("POST /{id}/pay：卖方/管理员读得到订单也不能发起支付——意图只归买方，403")
    void payRejectsNonBuyerParty() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(
                awaitingPaymentOrder(V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.STUDENT));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        verifyNoInteractions(payments, wallets, ledger);
    }

    @Test
    @DisplayName("POST /{id}/pay：非待支付订单 409，不重复下单给渠道")
    void payRejectsOrderNotAwaitingPayment() throws Exception {
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        mvc.perform(post("/api/v2/secondhand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTENT_STATE_TRANSITION_DENIED"));

        verify(payments).completedTradePayment(org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any());
        org.mockito.Mockito.verifyNoMoreInteractions(payments);
        verifyNoInteractions(wallets, ledger);
    }

    @Test
    @DisplayName("POST /{id}/pay：他校订单 404（存在性不泄露），非当事人进不来")
    void payForeignOrderIsNotFound() throws Exception {
        when(trades.findForActor(any(), any())).thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("订单不存在"));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/pay", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verifyNoInteractions(payments, wallets, ledger);
    }

    @Test
    @DisplayName("POST /{id}/cancel：未支付本人订单 → 200 且投影为 CLOSED，命令只带签名态事实")
    void cancelUnpaidOrderReturnsClosedProjection() throws Exception {
        SecondhandOrder unpaid = V2CommerceEndpointHarness.secondhandOrder(TradeOrderState.RESERVED,
                PaymentState.UNPAID, TradeEscrowState.NONE, V2CommerceEndpointHarness.STUDENT,
                V2CommerceEndpointHarness.COUNTERPARTY, Money.ZERO_CNY, List.of());
        when(trades.findForActor(any(), any())).thenReturn(unpaid);
        when(trades.cancel(any(), any())).thenReturn(V2CommerceEndpointHarness.secondhandOrder(
                TradeOrderState.CANCELLED, PaymentState.UNPAID, TradeEscrowState.NONE,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.COUNTERPARTY,
                Money.ZERO_CNY, List.of()));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/cancel", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(V2CommerceEndpointHarness.ORDER.value()))
                .andExpect(jsonPath("$.state").value("CLOSED"));

        ArgumentCaptor<TradeApplicationService.CancelOrder> captor =
                ArgumentCaptor.forClass(TradeApplicationService.CancelOrder.class);
        verify(trades).cancel(captor.capture(), any());
        org.assertj.core.api.Assertions.assertThat(captor.getValue().orderId()).isEqualTo(V2CommerceEndpointHarness.ORDER);
        org.assertj.core.api.Assertions.assertThat(captor.getValue().approvalRef())
                .as("买家自助取消不走审批引用：管理员强制取消归 /admin/orders#FORCE_CANCEL")
                .isNull();
    }

    @Test
    @DisplayName("POST /{id}/cancel：非买家 403；已支付订单 409（退出路径是退款），两路都不产生取消动作")
    void cancelGuardsRejectWrongPartyAndPaidOrders() throws Exception {
        // 非买家：findForActor 对当事人放行（mock 不裁角色），取消只认买家本人
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());
        mvc.perform(post("/api/v2/secondhand/orders/{id}/cancel", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer other-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // 已支付订单：退出路径是退款，取消一律 409
        when(trades.findForActor(any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());
        mvc.perform(post("/api/v2/secondhand/orders/{id}/cancel", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        verify(trades, never()).cancel(any(), any());
    }

    @Test
    @DisplayName("POST /{id}/cancel：缺 Idempotency-Key 400；非法路径 ID 400；领域不接脏调用")
    void cancelGuardsAreUpFront() throws Exception {
        mvc.perform(post("/api/v2/secondhand/orders/{id}/cancel", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v2/secondhand/orders/{id}/cancel", "zzz-not-a-uuid")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(trades, never()).cancel(any(), any());
    }

    @Test
    @DisplayName("GET /{id}/timeline：当事人可见脱敏轨迹；reason/approvalRef/operatorId/traceId 一概不下发")
    void timelineIsPartyVisibleAndRedacted() throws Exception {
        com.feige.v2.commerce.domain.support.StateMove move =
                new com.feige.v2.commerce.domain.support.StateMove("secondhand_order",
                        V2CommerceEndpointHarness.ORDER, V2CommerceEndpointHarness.TENANT_A,
                        "secondhand.ship", "PAID", "SHIPPED", "PAID", "PAID",
                        "NOT_SHIPPED", "SHIPPED", "HELD", "HELD", "NOT_SETTLED", "NOT_SETTLED",
                        V2CommerceEndpointHarness.COUNTERPARTY,
                        com.feige.v2.contracts.tenant.ActorRole.STUDENT, "卖家发货", "APPROVAL-1",
                        java.time.Instant.parse("2026-10-31T02:00:00Z"), 2L, "trace-secret");
        when(trades.orderTimeline(any(), eq(V2CommerceEndpointHarness.ORDER))).thenReturn(List.of(move));

        mvc.perform(get("/api/v2/secondhand/orders/{id}/timeline", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action").value("secondhand.ship"))
                .andExpect(jsonPath("$.items[0].orderStateTo").value("SHIPPED"))
                .andExpect(jsonPath("$.items[0].operatorRole").value("STUDENT"))
                .andExpect(jsonPath("$.items[0].toVersion").value(2))
                .andExpect(jsonPath("$.items[0].reason").doesNotExist())
                .andExpect(jsonPath("$.items[0].approvalRef").doesNotExist())
                .andExpect(jsonPath("$.items[0].operatorId").doesNotExist())
                .andExpect(jsonPath("$.items[0].traceId").doesNotExist());

        when(trades.orderTimeline(any(), eq(V2CommerceEndpointHarness.ORDER)))
                .thenThrow(ErrorCode.RESOURCE_NOT_FOUND.of("订单不存在或不属于当前学校"));
        mvc.perform(get("/api/v2/secondhand/orders/{id}/timeline", V2CommerceEndpointHarness.ORDER.value())
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName("POST /orders 携带已接受还价：成交价取还价金额，并在下单事务内消费报价")
    void createOrderWithAcceptedOffer() throws Exception {
        PublicId offerId = PublicId.random();
        var offerService = mock(com.feige.v2.commerce.application.SecondhandOfferApplicationService.class);
        java.time.Instant t0 = java.time.Instant.parse("2026-10-31T02:00:00Z");
        var accepted = new com.feige.v2.commerce.domain.trade.SecondhandOffer(offerId,
                V2CommerceEndpointHarness.TENANT_A, V2CommerceEndpointHarness.LISTING,
                V2CommerceEndpointHarness.STUDENT, V2CommerceEndpointHarness.COUNTERPARTY,
                Money.ofCnyMinor(10_000), "成交吧",
                com.feige.v2.commerce.domain.trade.SecondhandOffer.State.ACCEPTED, t0, t0,
                t0.plusSeconds(7200), t0, null, 2L);
        when(offerService.find(any(), eq(offerId))).thenReturn(accepted);
        var listed = V2CommerceEndpointHarness.onSaleListing(
                V2CommerceEndpointHarness.COUNTERPARTY, V2CommerceEndpointHarness.PRICE);
        when(listings.detail(any(), any())).thenReturn(listed);
        when(trades.placeOrder(any(), any(), any())).thenReturn(V2CommerceEndpointHarness.paidOrder());

        MockMvc withOffer = V2CommerceEndpointHarness.mvc(new V2SecondhandOrderController(trades, listings, authors(),
                        payments, wallets, ledger,
                        com.feige.v2.web.rest.money.V2ChannelPaymentTestSupport.boundSupport(3301L),
                        commercePolicy, offerService, com.feige.v2.kernel.tx.UnitOfWork.passthrough(), null),
                V2CommerceEndpointHarness.tenants());

        withOffer.perform(post("/api/v2/secondhand/orders")
                        .header("Authorization", "Bearer student-token")
                        .header("Idempotency-Key", V2CommerceEndpointHarness.IDEMPOTENCY_KEY)
                        .contentType("application/json")
                        .content("{\"listingId\":\"" + V2CommerceEndpointHarness.LISTING.value()
                                + "\",\"amountMinor\":10000,\"currency\":\"CNY\",\"offerId\":\""
                                + offerId.value() + "\"}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<PlaceSecondhandOrder> command = ArgumentCaptor.forClass(PlaceSecondhandOrder.class);
        verify(trades).placeOrder(command.capture(), any(), any());
        assertThat(command.getValue().price()).as("成交价必须取已接受还价，而不是商品当前价")
                .isEqualTo(Money.ofCnyMinor(10_000));
        assertThat(command.getValue().observedListingVersion()).isEqualTo(listed.version());
        verify(offerService).consumeForOrder(eq(accepted), eq(V2CommerceEndpointHarness.ORDER));
    }
}

