package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class S18ErrandReplayHttpIT extends V2EndToEndFixture {
    @Autowired ErrandFulfillmentConfigService configs;

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        registerMiddleware(properties, Map.of("feige.v2.payment.wechat.merchant-tenants[" + MERCHANT_ID + "]", "17919", "feige.v2.payment.wechat.tenant-merchants[17919]", MERCHANT_ID));
    }

    void publish(long school, long minimum, PublicId author, PublicId reviewer) {
        var policy = new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3, 30, 48, 5, 180, 7,
                false, minimum, 100000, 300, 100, 30);
        var draft = configs.draft(school, policy, "S18 fee change", author, "s18");
        configs.publish(school, draft.id(), reviewer, null, "s18");
    }

    @Test void originalKeyRecoversCommittedOrderAfterSchoolRaisesMinimum() {
        long school = 17918;
        var student = registerAndLogin(school);
        var author = PublicId.parse(registerAndLoginAdmin(school).accountId);
        var reviewer = PublicId.parse(registerAndLoginAdmin(school).accountId);
        publish(school, 200, author, reviewer);
        var order = orderBody();
        String route = "/api/v2/errand/orders";
        String key = newKey("s18-order");
        var first = post(route, student.accessToken, key, order);
        assertThat(first.status()).as("first %s", first.body()).isEqualTo(201);
        String stored = jdbc.queryForObject("select lower(bin_to_uuid(id)) from errand_order where tenant_id=?", String.class, school);
        publish(school, 800, author, reviewer);
        var fresh = post(route, student.accessToken, newKey("s18-new"), order);
        assertThat(fresh.code()).as("%s",fresh.body()).isEqualTo("VALIDATION_FAILED");
        assertThat(post(route, student.accessToken, key, order.deepCopy().put("pickUpPoint", "changed")).code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        var replay = post(route, student.accessToken, key, order);
        assertThat(jdbc.queryForObject("select count(*) from errand_order where tenant_id=?", Integer.class, school)).isOne();
        assertThat(replay.status()).as("original key after fee change %s",replay.body()).isEqualTo(201);
        assertThat(replay.body().path("id").asText()).isEqualTo(stored);
    }
    tools.jackson.databind.node.ObjectNode orderBody() {
        var now = Instant.now();
        return body().put("pickUpPoint","library").put("deliverToPoint","dorm")
                .put("itemType","DOCUMENT").put("currency","CNY").put("feeAmountMinor",500)
                .put("serviceWindowStart",now.plusSeconds(3600).toString())
                .put("serviceWindowEnd",now.plusSeconds(7200).toString());
    }
    @Autowired com.feige.v2.commerce.application.ErrandApplicationService errands;
    @Autowired com.feige.v2.money.application.PaymentApplicationService money;
    @org.springframework.test.context.bean.override.mockito.MockitoBean(name = "paymentGatewayPort")
    com.feige.v2.money.port.PaymentGatewayPort gateway;
    void capture(long school, PublicId paymentId) {
        var intent = money.requireOrder(paymentId);
        org.mockito.Mockito.when(gateway.createPayment(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new com.feige.v2.money.port.PaymentGatewayPort.CheckoutTicket(paymentId.value(), intent.expiresAt(), Map.of("prepayId","fixture")));
        org.mockito.Mockito.when(gateway.verifySignature(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        org.mockito.Mockito.when(gateway.supports(intent.channel())).thenReturn(true);
        money.invokeChannelCreate(paymentId);
        var latest = money.requireOrder(paymentId);
        money.handleCallback(new com.feige.v2.money.port.PaymentGatewayPort.ChannelCallback(school,
                paymentId, latest.channel(), latest.channelTransactionId(), MERCHANT_ID, latest.amount(),
                com.feige.v2.money.port.PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(),
                "notify-" + paymentId, "digest-" + paymentId, "raw-" + paymentId, "fixture"));
        assertThat(money.requireOrder(paymentId).state().name()).isEqualTo("PAID");
    }

    @Test void originalPayKeyRecoversAfterTradeConsumesPaymentSuccess() {
        long school = 17919;
        var student = registerAndLoginWithWechatPayer(school);
        publish(school, 200, PublicId.parse(registerAndLoginAdmin(school).accountId),
                PublicId.parse(registerAndLoginAdmin(school).accountId));
        var placed = student.post("/api/v2/errand/orders", orderBody());
        assertThat(placed.status()).as("create %s", placed.body()).isEqualTo(201);
        PublicId orderId = PublicId.parse(placed.body().required("id").asText());
        String path = "/api/v2/errand/orders/" + orderId + "/pay";
        String key = newKey("s18-pay");
        var created = post(path, student.accessToken, key, body());
        assertThat(created.status()).as("first pay %s", created.body()).isEqualTo(201);
        PublicId paymentId = PublicId.parse(created.body().required("id").asText());
        assertThat(post(path, student.accessToken, newKey("live"), body()).code())
                .isEqualTo("PAYMENT_STATE_TRANSITION_DENIED");
        capture(school, paymentId);
        var paid = errands.consumePaymentSucceeded(new com.feige.v2.commerce.application.ErrandApplicationService.PaymentSucceededNotice(
                school, orderId, paymentId, com.feige.v2.kernel.money.Money.ofMinor(500, "CNY"), newKey("s18-event"), "s18"));
        assertThat(paid.paymentState().name()).isEqualTo("PAID");
        assertThat(post(path, student.accessToken, newKey("fresh-paid"), body()).status()).isEqualTo(409);
        assertThat(post(path, registerAndLogin(school).accessToken, key, body()).status()).isIn(403, 404);
        assertThat(post(path, registerAndLogin(school + 10).accessToken, key, body()).status()).isIn(403, 404);
        var otherOrder = student.post("/api/v2/errand/orders", orderBody());
        assertThat(otherOrder.status()).isEqualTo(201);
        String otherPath = "/api/v2/errand/orders/" + otherOrder.body().required("id").asText() + "/pay";
        assertThat(post(otherPath, student.accessToken, key, body()).code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        var replay = post(path, student.accessToken, key, body());
        assertThat(jdbc.queryForObject("select count(*) from payment_order where tenant_id=? and biz_type='ERRAND' and biz_id=uuid_to_bin(?)",
                Integer.class, school, orderId.value())).isOne();
        assertThat(jdbc.queryForObject("select count(*) from durable_job where job_type='CHANNEL_CREATE_PAYMENT' and business_key=?",
                Integer.class, "CHANNEL_CREATE_PAYMENT:" + paymentId)).isOne();
        assertThat(replay.status()).as("original pay key after success %s", replay.body()).isEqualTo(201);
        assertThat(replay.body().required("id").asText()).isEqualTo(paymentId.value());
        assertThat(replay.body().required("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(replay.body().required("amountMinor").asLong()).isEqualTo(500);
        // Seed refund projections only. Refund processing is outside this replay test.
        for (var row : Map.of("REFUNDED_PARTIAL", 200, "REFUNDED_FULL", 500).entrySet().stream()
                .sorted(Map.Entry.comparingByValue()).toList()) {
            jdbc.update("update payment_order set state=?, refunded_amount_minor=? where tenant_id=? and id=uuid_to_bin(?)",
                    row.getKey(), row.getValue(), school, paymentId.value());
            var refunded = post(path, student.accessToken, key, body());
            assertThat(refunded.status()).as("%s", refunded.body()).isEqualTo(201);
            assertThat(refunded.body().required("id").asText()).isEqualTo(paymentId.value());
            assertThat(refunded.body().required("refundedAmountMinor").asInt()).isEqualTo(row.getValue());
            assertThat(refunded.body().required("status").asText()).isEqualTo(
                    row.getValue() == 500 ? "REFUNDED" : "PARTIAL_REFUNDED");
        }
    }

    @Autowired com.feige.v2.commerce.application.TradeApplicationService trades;

    @Test void buyerRecoversCommittedSecondhandPayment() {
        long school = 17919;
        var seller = registerAndLogin(school);
        var buyer = registerAndLoginWithWechatPayer(school);
        var listing = seller.post("/api/v2/secondhand/listings", body().put("title", "S18 book")
                .put("description", "used calculus book").put("conditionLevel", "GOOD")
                .put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(listing.status()).as("%s", listing.body()).isEqualTo(201);
        var placed = buyer.post("/api/v2/secondhand/orders", body().put("listingId", listing.body().required("id").asText())
                .put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(placed.status()).as("%s", placed.body()).isEqualTo(201);
        PublicId orderId = PublicId.parse(placed.body().required("id").asText());
        String path = "/api/v2/secondhand/orders/" + orderId + "/pay";
        String key = newKey("s18-secondhand");
        var created = post(path, buyer.accessToken, key, body());
        assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
        PublicId paymentId = PublicId.parse(created.body().required("id").asText());
        capture(school, paymentId);
        trades.consumePaymentSucceeded(new com.feige.v2.commerce.application.TradeApplicationService.PaymentSucceededNotice(
                school, orderId, paymentId, com.feige.v2.kernel.money.Money.ofMinor(1200, "CNY"), newKey("paid"), "s18"));
        assertThat(post(path, seller.accessToken, key, body()).status()).isEqualTo(403);
        assertThat(post(path, buyer.accessToken, newKey("new-paid"), body()).status()).isEqualTo(409);
        var replay = post(path, buyer.accessToken, key, body());
        assertThat(replay.status()).as("%s", replay.body()).isEqualTo(201);
        assertThat(replay.body().required("id").asText()).isEqualTo(paymentId.value());
        assertThat(replay.body().required("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("select count(*) from payment_order where tenant_id=? and biz_type='SECONDHAND' and biz_id=uuid_to_bin(?)",
                Integer.class, school, orderId.value())).isOne();
    }

    private java.util.List<Response> concurrentPost(String route, Session actor, String firstKey,
            String secondKey, tools.jackson.databind.node.ObjectNode payload) throws Exception {
        var gate = new java.util.concurrent.CyclicBarrier(2);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var calls = new java.util.ArrayList<java.util.concurrent.Future<Response>>();
            for (String key : java.util.List.of(firstKey, secondKey)) {
                calls.add(pool.submit(() -> {
                    gate.await(15, java.util.concurrent.TimeUnit.SECONDS);
                    return post(route, actor.accessToken, key, payload);
                }));
            }
            return java.util.List.of(calls.get(0).get(30, java.util.concurrent.TimeUnit.SECONDS),
                    calls.get(1).get(30, java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    @Test void simultaneousFirstRequestsConvergeOnOneOrderAndPayment() throws Exception {
        long school = 17919;
        var actor = registerAndLoginWithWechatPayer(school);
        if (configs.publishedPolicy(school).isEmpty()) {
            publish(school, 200, PublicId.parse(registerAndLoginAdmin(school).accountId),
                    PublicId.parse(registerAndLoginAdmin(school).accountId));
        }
        var data = orderBody();
        var key = newKey("race-place");
        String route = "/api/v2/errand/orders";
        var pair = concurrentPost(route, actor, key, key, data);
        var order = post(route, actor.accessToken, key, data);
        assertThat(order.status()).as("%s", order.body()).isEqualTo(201);
        String id = order.body().required("id").asText();
        checkSameKeyPair(pair, id);
        assertThat(jdbc.queryForObject("select count(*) from errand_order where tenant_id=? and requester_id=uuid_to_bin(?)",
                Integer.class, school, actor.accountId)).isOne();
        for (boolean sameKey : java.util.List.of(true, false)) {
            if (!sameKey) {
                order = actor.post(route, orderBody());
                assertThat(order.status()).isEqualTo(201);
                id = order.body().required("id").asText();
            }
            String path = route + "/" + id + "/pay";
            String firstKey = newKey("race-pay");
            String secondKey = sameKey ? firstKey : newKey("race-other");
            var results = concurrentPost(path, actor, firstKey, secondKey, body());
            var winner = results.stream().filter(r -> r.status() == 201).findFirst().orElseThrow();
            String payment = winner.body().required("id").asText();
            if (sameKey) checkSameKeyPair(results, payment);
            else assertThat(results.stream().map(Response::status).toList()).containsExactlyInAnyOrder(201, 409);
            for (int index = 0; index < 2; index++) {
                var retry = post(path, actor.accessToken, index == 0 ? firstKey : secondKey, body());
                if (sameKey || results.get(index).status() == 201) {
                    assertThat(retry.status()).isEqualTo(201);
                    assertThat(retry.body().required("id").asText()).isEqualTo(payment);
                } else {
                    assertThat(retry.code()).isEqualTo("PAYMENT_STATE_TRANSITION_DENIED");
                }
            }
            assertThat(jdbc.queryForObject("select count(*) from payment_order where tenant_id=? and biz_id=uuid_to_bin(?)",
                    Integer.class, school, id)).isOne();
            assertThat(jdbc.queryForObject("select count(*) from durable_job where job_type='CHANNEL_CREATE_PAYMENT' and business_key=?",
                    Integer.class, "CHANNEL_CREATE_PAYMENT:" + payment)).isOne();
        }
    }

    private void checkSameKeyPair(java.util.List<Response> responses, String id) {
        assertThat(responses.stream().map(Response::status)).contains(201);
        for (var result : responses) {
            assertThat(result.status()).as("%s", result.body()).isIn(201, 409);
            if (result.status() == 201) assertThat(result.body().required("id").asText()).isEqualTo(id);
        }
    }

    @Autowired com.feige.v2.money.port.IdempotentCommandRepository paymentCommands;
    @Autowired com.feige.v2.money.config.RuntimeChannelRegistry registry;

    @Test void historicalDigestsMustMatchOriginalPaymentFields() {
        long school = 17919;
        var actor = registerAndLoginWithWechatPayer(school);
        if (configs.publishedPolicy(school).isEmpty()) {
            publish(school, 200, PublicId.parse(registerAndLoginAdmin(school).accountId),
                    PublicId.parse(registerAndLoginAdmin(school).accountId));
        }
        var placed = actor.post("/api/v2/errand/orders", orderBody());
        assertThat(placed.status()).isEqualTo(201);
        var orderId = PublicId.parse(placed.body().required("id").asText());
        String path = "/api/v2/errand/orders/" + orderId + "/pay";
        var user = PublicId.parse(actor.accountId);
        String key = newKey("original");
        var accepted = post(path, actor.accessToken, key, body());
        assertThat(accepted.status()).isEqualTo(201);
        String paymentId = accepted.body().required("id").asText();
        var channel = com.feige.v2.money.domain.payment.PaymentChannel.WECHAT;
        var original = registry.channelOf(channel);
        registry.register(channel, gateway, null, false, com.feige.v2.money.config.RuntimeChannelRegistry.Source.ENV);
        try {
            assertThat(post(path, actor.accessToken, newKey("fresh"), body()).code()).isEqualTo("CAPABILITY_NOT_CONFIGURED");
            assertThat(post(path, actor.accessToken, key, body()).body().required("id").asText()).isEqualTo(paymentId);
        } finally {
            if (original.isPresent()) {
                var previous = original.get();
                registry.register(channel, previous.gateway(), previous.verifier(), previous.enabled(), previous.source());
            } else {
                registry.setEnabled(channel, true);
            }
        }
        var softly = new org.assertj.core.api.SoftAssertions();
        for (boolean missing : java.util.List.of(false, true)) {
            var history = com.feige.v2.contracts.idempotency.IdempotencyKey.of(newKey("historical"));
            String scoped = history.scopedTo(user, "create-payment");
            paymentCommands.reserve(scoped, user, "previous-format", Instant.now());
            paymentCommands.complete(scoped, paymentId, Instant.now());
            if (missing) {
                assertThat(jdbc.update("update idempotency_record set request_digest_ciphertext=null where scoped_key=?", scoped)).isOne();
            }
            var error = org.assertj.core.api.Assertions.catchThrowable(() ->
                    money.completedTradePayment(school, user, com.feige.v2.contracts.money.PaymentBizType.ERRAND, orderId, history));
            softly.assertThat(error).as("historical digest missing=%s", missing)
                    .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                            e -> assertThat(e.errorCode().name()).isEqualTo("IDEMPOTENT_KEY_REUSED"));
        }
        softly.assertAll();
    }
}


