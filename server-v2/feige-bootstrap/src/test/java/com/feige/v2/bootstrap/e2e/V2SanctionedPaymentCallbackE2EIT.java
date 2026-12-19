package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import com.feige.v2.infrastructure.channel.TianqueCodec;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Exercise the real callback ingress for a persisted legacy/in-flight TIANQUE order during a user sanction. */
@DisplayName("E2E 个人处分期间历史天阙支付回调：HTTP 验签、入账及重放幂等")
class V2SanctionedPaymentCallbackE2EIT extends V2EndToEndFixture {

    private static final String MERCHANT = "TQ-E2E-7301";
    private static final String MERCHANT_KEY = "tianque-e2e-key-only-not-production";

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of(
                "feige.v2.payment.tianque.enabled", "true",
                "feige.v2.payment.tianque.protocol", "legacy-md5",
                "feige.v2.payment.tianque.merchant-id", MERCHANT,
                "feige.v2.payment.tianque.merchant-key", MERCHANT_KEY,
                // legacy-md5 only receives callbacks; inbound merchant ownership is still pinned here.
                "feige.v2.payment.wechat.merchant-tenants[" + MERCHANT + "]", Long.toString(SCHOOL_A),
                "feige.v2.payment.callback-ips", "127.0.0.1",
                // Seeded in-flight order must not be closed by the PAYMENT_TIMEOUT scheduler
                // between seed and the sanctioned-pay assertion (GitHub hosted CI 2026-12-20:
                // 二手超时任务处理完成 kind=PAYMENT_TIMEOUT handled=1 -> order CLOSED -> 409).
                "feige.v2.commerce.timeout.poll-interval", "1h"));
    }

    @Test
    void signedCallbackSettlesPersistedInFlightTopUpDuringErrandPlacementSanctionAndReplayIsIdempotent()
            throws Exception {
        Session payer = registerAndLoginWithWechatPayer(SCHOOL_A);
        PublicId paymentId = seedHistoricalTianqueTopUp(payer.accountId);
        assertThat(jdbc.queryForObject("SELECT state FROM payment_order WHERE id=UUID_TO_BIN(?)",
                String.class, paymentId.value())).isEqualTo("CREATED");

        Session administrator = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes otp = bindTotp(administrator);
        var sanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", payer.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", java.time.Instant.now().minusSeconds(1).toString())
                .put("endsAt", java.time.Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制发起新的跑腿订单")
                .put("internalEvidence", "历史在途支付回调不得因用户处分丢失")
                .put("caseReference", "case-payment-callback-in-flight")
                .put("otpCode", otp.next());
        sanction.putArray("actions").add("errand.order.place");
        Response createdSanction = administrator.postWith(
                "/api/v2/admin/users/" + payer.accountId + "/sanctions",
                newKey("payment-callback-sanction"), sanction);
        assertThat(createdSanction.status()).as("apply personal action sanction: %s", createdSanction.body())
                .isEqualTo(201);

        var overlappingSanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", payer.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", java.time.Instant.now().minusSeconds(1).toString())
                .put("endsAt", java.time.Instant.now().plusSeconds(600).toString())
                .put("publicReason", "同动作的另一条独立处分")
                .put("internalEvidence", "解除单条处分不得意外恢复动作")
                .put("caseReference", "case-payment-callback-overlap")
                .put("otpCode", otp.next());
        overlappingSanction.putArray("actions").add("errand.order.place");
        Response overlappingCreated = administrator.postWith(
                "/api/v2/admin/users/" + payer.accountId + "/sanctions",
                newKey("payment-callback-overlap"), overlappingSanction);
        assertThat(overlappingCreated.status()).as("apply overlapping sanction: %s", overlappingCreated.body())
                .isEqualTo(201);

        String firstSanctionId = createdSanction.body().required("sanctionId").asText();
        String overlappingSanctionId = overlappingCreated.body().required("sanctionId").asText();
        assertThat(effectiveAction(payer, "errand.order.place").path("outcome").asText())
                .isEqualTo("USER_SANCTION_DENIED");

        var revokeFirst = body().put("expectedVersion", 1)
                .put("sourceType", "ADMIN_USER_DIRECTORY").put("sourceId", payer.accountId)
                .put("sourceRole", "SUBJECT").put("publicReason", "复核后解除第一条")
                .put("internalEvidence", "保留另一条仍有效的同动作处分")
                .put("caseReference", "case-payment-callback-revoke-one")
                .put("otpCode", otp.next());
        Response revokedFirst = administrator.postWith(
                "/api/v2/admin/users/" + payer.accountId + "/sanctions/" + firstSanctionId + "/revoke",
                newKey("payment-callback-revoke-one"), revokeFirst);
        assertThat(revokedFirst.status()).as("revoke one sanction: %s", revokedFirst.body()).isEqualTo(200);
        assertThat(revokedFirst.body().required("version").asLong()).isEqualTo(2);
        assertThat(effectiveAction(payer, "errand.order.place").path("outcome").asText())
                .as("the overlapping active sanction must continue to deny the action")
                .isEqualTo("USER_SANCTION_DENIED");
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM school_user_sanction "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", Boolean.class, SCHOOL_A, firstSanctionId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NULL FROM school_user_sanction "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", Boolean.class, SCHOOL_A,
                overlappingSanctionId)).isTrue();

        Response deniedNewErrand = payer.post("/api/v2/errand/orders", body()
                .put("requiredRiderTier", 1).put("distanceMeters", 800)
                .put("serviceWindowStart", java.time.Instant.now().plusSeconds(60).toString())
                .put("serviceWindowEnd", java.time.Instant.now().plusSeconds(3_600).toString())
                .put("pickUpPoint", "宿舍").put("deliverToPoint", "图书馆")
                .put("itemType", "DOCUMENT").put("feeAmountMinor", 1_200).put("currency", "CNY"));
        assertThat(deniedNewErrand.status()).isEqualTo(403);
        assertThat(deniedNewErrand.body().required("details").required("reasonCode").asText())
                .isEqualTo("USER_SANCTION");

        String callbackBody = signedPaidCallback(paymentId.value());
        long topUpLedgerBefore = jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE tenant_id=? "
                + "AND source_type='TOP_UP' AND source_id=UUID_TO_BIN(?)", Long.class, SCHOOL_A, paymentId.value());
        var tampered = (tools.jackson.databind.node.ObjectNode) json.readTree(callbackBody);
        tampered.put("totalFeeMinor", "1201"); // retain the old signature: verification must fail before mutation.
        Response invalidSignature = post("/api/v2/callbacks/tianque/pay", null, null, tampered);
        assertThat(invalidSignature.status()).as("tampered amount must fail signature verification")
                .isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT state FROM payment_order WHERE id=UUID_TO_BIN(?)",
                String.class, paymentId.value())).isEqualTo("CREATED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_callback_inbox WHERE tenant_id=? "
                + "AND channel='TIANQUE' AND payment_order_id=UUID_TO_BIN(?)", Long.class, SCHOOL_A,
                paymentId.value())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE tenant_id=? "
                + "AND source_type='TOP_UP' AND source_id=UUID_TO_BIN(?)", Long.class, SCHOOL_A, paymentId.value()))
                .isEqualTo(topUpLedgerBefore);

        Response first = post("/api/v2/callbacks/tianque/pay", null, null, json.readTree(callbackBody));
        assertThat(first.status()).as("valid callback must be acknowledged: %s", first.body()).isEqualTo(200);
        assertThat(first.body().path("code").asText()).isEqualTo("success");

        Response replay = post("/api/v2/callbacks/tianque/pay", null, null, json.readTree(callbackBody));
        assertThat(replay.status()).as("duplicate valid callback must also be acknowledged").isEqualTo(200);
        assertThat(replay.body().path("code").asText()).isEqualTo("success");
        assertThat(jdbc.queryForObject("SELECT state FROM payment_order WHERE id=UUID_TO_BIN(?)",
                String.class, paymentId.value())).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_callback_inbox WHERE tenant_id=? "
                + "AND channel='TIANQUE' AND payment_order_id=UUID_TO_BIN(?)", Long.class, SCHOOL_A,
                paymentId.value())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE tenant_id=? "
                + "AND source_type='TOP_UP' AND source_id=UUID_TO_BIN(?)", Long.class, SCHOOL_A, paymentId.value()))
                .isEqualTo(topUpLedgerBefore + 1);
        assertThat(jdbc.queryForObject("SELECT balance_minor FROM ledger_account WHERE id=UUID_TO_BIN(?)",
                Long.class, walletAccountId)).isEqualTo(1_200L);

        var revokeOverlap = body().put("expectedVersion", 1)
                .put("sourceType", "ADMIN_USER_DIRECTORY").put("sourceId", payer.accountId)
                .put("sourceRole", "SUBJECT").put("publicReason", "完成第二条处分复核")
                .put("internalEvidence", "全部同动作处分解除后恢复基线动作")
                .put("caseReference", "case-payment-callback-revoke-overlap")
                .put("otpCode", otp.next());
        Response revokedOverlap = administrator.postWith(
                "/api/v2/admin/users/" + payer.accountId + "/sanctions/" + overlappingSanctionId + "/revoke",
                newKey("payment-callback-revoke-overlap"), revokeOverlap);
        assertThat(revokedOverlap.status()).as("revoke final overlapping sanction: %s", revokedOverlap.body())
                .isEqualTo(200);
        assertThat(effectiveAction(payer, "errand.order.place").path("outcome").asText())
                .as("after every overlapping sanction is revoked, the baseline action is restored")
                .isEqualTo("CONTINUE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_user_sanction WHERE tenant_id=? "
                + "AND subject_id=UUID_TO_BIN(?) AND revoked_at IS NULL", Long.class,
                SCHOOL_A, payer.accountId)).isZero();
    }

    @Test
    void signedCallbackSettlesPersistedInFlightSecondhandPaymentDuringTradeSanctionAndReplayIsIdempotent()
            throws Exception {
        Session buyer = registerAndLoginWithWechatPayer(SCHOOL_A);
        PublicId orderId = seedHistoricalSecondhandOrder(buyer.accountId);
        PublicId paymentId = seedHistoricalTianqueTradePayment(buyer.accountId, orderId);
        assertThat(jdbc.queryForObject("SELECT state FROM payment_order WHERE id=UUID_TO_BIN(?)",
                String.class, paymentId.value())).isEqualTo("CREATED");

        Session administrator = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes otp = bindTotp(administrator);
        var sanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", buyer.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", java.time.Instant.now().minusSeconds(1).toString())
                .put("endsAt", java.time.Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制新的二手交易操作")
                .put("internalEvidence", "已发起支付的渠道终态仍须入账")
                .put("caseReference", "case-secondhand-payment-callback-in-flight")
                .put("otpCode", otp.next());
        sanction.putArray("actions").add("secondhand.order.place").add("secondhand.order.pay");
        Response createdSanction = administrator.postWith(
                "/api/v2/admin/users/" + buyer.accountId + "/sanctions",
                newKey("secondhand-payment-callback-sanction"), sanction);
        assertThat(createdSanction.status()).as("apply personal trade sanction: %s", createdSanction.body())
                .isEqualTo(201);
        assertThat(effectiveAction(buyer, "secondhand.order.pay").path("outcome").asText())
                .isEqualTo("USER_SANCTION_DENIED");

        Response deniedRetry = buyer.post("/api/v2/secondhand/orders/" + orderId.value() + "/pay", body());
        assertThat(deniedRetry.status()).isEqualTo(403);
        assertThat(deniedRetry.body().required("details").required("reasonCode").asText())
                .isEqualTo("USER_SANCTION");

        long paymentLedgerBefore = jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry "
                + "WHERE source_type='PAYMENT_CAPTURE' AND source_id=UUID_TO_BIN(?)", Long.class, paymentId.value());
        String callbackBody = signedPaidCallback(paymentId.value());
        var tampered = (tools.jackson.databind.node.ObjectNode) json.readTree(callbackBody);
        tampered.put("totalFeeMinor", "1201");
        Response invalidSignature = post("/api/v2/callbacks/tianque/pay", null, null, tampered);
        assertThat(invalidSignature.status()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT state FROM payment_order WHERE id=UUID_TO_BIN(?)",
                String.class, paymentId.value())).isEqualTo("CREATED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_callback_inbox WHERE tenant_id=? "
                + "AND channel='TIANQUE' AND payment_order_id=UUID_TO_BIN(?)", Long.class, SCHOOL_A,
                paymentId.value())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE source_type='PAYMENT_CAPTURE' "
                + "AND source_id=UUID_TO_BIN(?)", Long.class, paymentId.value())).isEqualTo(paymentLedgerBefore);

        Response first = post("/api/v2/callbacks/tianque/pay", null, null, json.readTree(callbackBody));
        assertThat(first.status()).as("valid secondhand payment callback: %s", first.body()).isEqualTo(200);
        assertThat(first.body().path("code").asText()).isEqualTo("success");
        Response replay = post("/api/v2/callbacks/tianque/pay", null, null, json.readTree(callbackBody));
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.body().path("code").asText()).isEqualTo("success");

        assertThat(jdbc.queryForObject("SELECT state FROM payment_order WHERE id=UUID_TO_BIN(?)",
                String.class, paymentId.value())).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_callback_inbox WHERE tenant_id=? "
                + "AND channel='TIANQUE' AND payment_order_id=UUID_TO_BIN(?)", Long.class, SCHOOL_A,
                paymentId.value())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM money_ledger_entry WHERE source_type='PAYMENT_CAPTURE' "
                + "AND source_id=UUID_TO_BIN(?)", Long.class, paymentId.value()))
                .isEqualTo(paymentLedgerBefore + 2);
        assertThat(jdbc.queryForObject("SELECT balance_minor FROM ledger_account WHERE id=UUID_TO_BIN(?)",
                Long.class, secondhandEscrowAccountId)).isEqualTo(secondhandEscrowBalanceBefore + 1_200L);
    }

    private String walletAccountId;
    private String secondhandEscrowAccountId;
    private long secondhandEscrowBalanceBefore;

    private static tools.jackson.databind.JsonNode effectiveAction(Session actor, String actionKey) {
        Response effective = actor.get("/api/v2/auth/me/effective-actions");
        assertThat(effective.status()).as("effective-actions: %s", effective.body()).isEqualTo(200);
        for (var action : effective.body().path("actions")) {
            if (action.path("action").asText().equals(actionKey)) return action;
        }
        throw new AssertionError("effective-actions omitted " + actionKey + ": " + effective.body());
    }

    /** This explicitly seeds a historical/in-flight row: legacy-MD5 TIANQUE has no outbound create capability. */
    private PublicId seedHistoricalTianqueTopUp(String payerAccountId) {
        PublicId wallet = PublicId.random();
        walletAccountId = wallet.value();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor, "
                        + "frozen_minor, version, frozen, account_nature, opened_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, 'USER_WALLET', UUID_TO_BIN(?), 'CNY', 0, 0, 1, 0, "
                        + "'LIABILITY', UTC_TIMESTAMP(6))",
                wallet.value(), SCHOOL_A, payerAccountId);
        jdbc.update("INSERT INTO wallet_account (account_id, tenant_id, wallet_ledger_id, available_minor, "
                        + "frozen_minor, version, updated_at) VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 0, 0, 1, "
                        + "UTC_TIMESTAMP(6))",
                wallet.value(), SCHOOL_A, wallet.value());

        PublicId payment = PublicId.random();
        jdbc.update("INSERT INTO payment_order (id, tenant_id, payer_id, business_type, business_id, amount_minor, "
                        + "currency, state, channel, merchant_id, out_trade_no, idempotency_key, wallet_account_id, "
                        + "payee_account_id, expires_at, created_at, updated_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 'TOP_UP', UUID_TO_BIN(?), 1200, 'CNY', "
                        + "'CREATED', 'TIANQUE', ?, ?, ?, UUID_TO_BIN(?), UUID_TO_BIN(?), "
                        + "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 15 MINUTE), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                payment.value(), SCHOOL_A, payerAccountId, PublicId.random().value(), MERCHANT, payment.value(),
                "historical-tianque-" + payment.value(), wallet.value(), wallet.value());
        return payment;
    }

    private PublicId seedHistoricalSecondhandOrder(String buyerAccountId) {
        PublicId order = PublicId.random();
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, item_title, listing_id, buyer_id, "
                        + "seller_id, amount_minor, currency, paid_minor, refunded_minor, order_state, payment_state, "
                        + "shipping_state, escrow_state, settlement_state, version, created_at, updated_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, ?, '在途二手商品', UUID_TO_BIN(?), UUID_TO_BIN(?), "
                        + "UUID_TO_BIN(?), 1200, 'CNY', 0, 0, 'RESERVED', 'UNPAID', 'NOT_SHIPPED', 'NONE', "
                        + "'NOT_SETTLED', 1, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                order.value(), SCHOOL_A, "SH-CALLBACK-" + order.value().substring(24), PublicId.random().value(),
                buyerAccountId, PublicId.random().value());
        // Historical in-flight orders still carry the immutable fee fact required by the pay route.
        jdbc.update("INSERT INTO secondhand_fee_snapshot (tenant_id, order_id, item_minor, buyer_fee_minor,"
                        + " seller_fee_minor, buyer_total_minor, seller_net_minor, platform_revenue_minor,"
                        + " currency, created_at) VALUES (?, UUID_TO_BIN(?), 1200, 0, 0, 1200, 1200, 0, 'CNY',"
                        + " UTC_TIMESTAMP(6))",
                SCHOOL_A, order.value());
        return order;
    }

    private PublicId seedHistoricalTianqueTradePayment(String payerAccountId, PublicId orderId) {
        PublicId wallet = PublicId.random();
        secondhandEscrowAccountId = ensurePlatformEscrowAccount();
        secondhandEscrowBalanceBefore = jdbc.queryForObject(
                "SELECT balance_minor FROM ledger_account WHERE id=UUID_TO_BIN(?)", Long.class,
                secondhandEscrowAccountId);
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor, "
                        + "frozen_minor, version, frozen, account_nature, opened_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, 'USER_WALLET', UUID_TO_BIN(?), 'CNY', 0, 0, 1, 0, "
                        + "'LIABILITY', UTC_TIMESTAMP(6))",
                wallet.value(), SCHOOL_A, payerAccountId);
        jdbc.update("INSERT INTO wallet_account (account_id, tenant_id, wallet_ledger_id, available_minor, "
                        + "frozen_minor, version, updated_at) VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 0, 0, 1, "
                        + "UTC_TIMESTAMP(6))",
                wallet.value(), SCHOOL_A, wallet.value());
        PublicId payment = PublicId.random();
        jdbc.update("INSERT INTO payment_order (id, tenant_id, payer_id, business_type, business_id, amount_minor, "
                        + "currency, state, channel, merchant_id, out_trade_no, idempotency_key, wallet_account_id, "
                        + "payee_account_id, expires_at, created_at, updated_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, UUID_TO_BIN(?), 'SECONDHAND', UUID_TO_BIN(?), 1200, 'CNY', "
                        + "'CREATED', 'TIANQUE', ?, ?, ?, UUID_TO_BIN(?), UUID_TO_BIN(?), "
                        + "DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 15 MINUTE), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))",
                payment.value(), SCHOOL_A, payerAccountId, orderId.value(), MERCHANT, payment.value(),
                "historical-tianque-secondhand-" + payment.value(), wallet.value(), secondhandEscrowAccountId);
        return payment;
    }

    private String ensurePlatformEscrowAccount() {
        var existing = jdbc.query("SELECT BIN_TO_UUID(id) FROM ledger_account "
                        + "WHERE tenant_id=? AND kind='PLATFORM_ESCROW' AND owner_id IS NULL "
                        + "AND currency='CNY' AND account_nature='LIABILITY' LIMIT 1",
                (rs, rowNum) -> rs.getString(1), SCHOOL_A);
        if (!existing.isEmpty()) {
            return existing.getFirst();
        }

        PublicId escrow = PublicId.random();
        jdbc.update("INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, balance_minor, "
                        + "frozen_minor, version, frozen, account_nature, opened_at) "
                        + "VALUES (UUID_TO_BIN(?), ?, 'PLATFORM_ESCROW', NULL, 'CNY', 0, 0, 1, 0, 'LIABILITY', "
                        + "UTC_TIMESTAMP(6))", escrow.value(), SCHOOL_A);
        return escrow.value();
    }

    private String signedPaidCallback(String paymentId) throws Exception {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("notifyId", "sanction-callback-" + paymentId);
        fields.put("outTradeNo", paymentId);
        fields.put("totalFeeMinor", "1200");
        fields.put("currency", "CNY");
        fields.put("tradeStatus", "TRADE_SUCCESS");
        fields.put("merchantId", MERCHANT);
        fields.put("sign", TianqueCodec.sign(fields, MERCHANT_KEY));
        var payload = json.createObjectNode();
        fields.forEach(payload::put);
        return json.writeValueAsString(payload);
    }
}
