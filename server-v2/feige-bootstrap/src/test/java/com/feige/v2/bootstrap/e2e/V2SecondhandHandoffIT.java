package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.feige.v2.commerce.application.SecondhandHandoffService;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.node.ObjectNode;

class V2SecondhandHandoffIT extends V2EndToEndFixture {
    private static final String ORDERS = "/api/v2/secondhand/orders";
    private static final String SETTINGS = "/api/v2/admin/secondhand/settings";

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Test
    void liveHandoffIsPrivateAndConcurrentVerificationOnlyLeavesOneTimelineFact() throws Exception {
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "面交核验验收", codes);
        Session seller = registerAndLogin(SCHOOL_A);
        Session buyer = registerAndLogin(SCHOOL_A);
        Session otherSchool = registerAndLogin(SCHOOL_B);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);

        Response listing = seller.post("/api/v2/secondhand/listings", body().put("title", "免费面交测试教材")
                .put("description", "现场验货后再交接").put("conditionLevel", "GOOD").put("tradeMode", "F2F")
                .put("category", "图书").put("priceAmountMinor", 0).put("currency", "CNY"));
        assertThat(listing.status()).as("publish gift: %s", listing.body()).isEqualTo(201);
        Response placed = buyer.post(ORDERS, body().put("listingId", listing.body().required("id").asText())
                .put("amountMinor", 0).put("currency", "CNY"));
        assertThat(placed.status()).as("place gift order: %s", placed.body()).isEqualTo(201);
        String orderId = placed.body().required("id").asText();
        String order = ORDERS + "/" + orderId;
        String handoff = order + "/handoff";
        assertThat(buyer.post(handoff + "/issue", body().put("expectedVersion", 0).put("inspectionAccepted", true))
                .status()).isEqualTo(409);
        Response express = seller.post(order + "/ship", body().put("deliveryMode", "EXPRESS")
                .put("trackingNo", "GIFT-EXPRESS-001"));
        assertThat(express.status()).as("gift rejects express: %s", express.body()).isEqualTo(400);
        Response errand = seller.post(order + "/ship", body().put("deliveryMode", "ERRAND"));
        assertThat(errand.status()).as("gift without a paid errand rejects delivery: %s", errand.body())
                .isEqualTo(409);
        assertThat(buyer.get(order).body().required("state")).isEqualTo(placed.body().required("state"));
        Response shipped = seller.post(order + "/ship", body().put("deliveryMode", "IN_PERSON"));
        assertThat(shipped.status()).as("ship gift: %s", shipped.body()).isEqualTo(200);
        assertThat(buyer.get(handoff).body().required("status").asText()).isEqualTo("UNAVAILABLE");
        updatePolicy(admin, true, "DIGITAL");
        assertThat(buyer.get(handoff).body().required("status").asText()).isEqualTo("UNAVAILABLE");
        updatePolicy(admin, true, "BOOKS");
        assertThat(buyer.get(handoff).body().required("status").asText()).isEqualTo("NOT_ISSUED");
        assertThat(get(handoff, null).status()).isEqualTo(401);
        assertThat(otherSchool.get(handoff).status()).isEqualTo(404);
        assertThat(admin.get(handoff).status()).isEqualTo(403);
        assertThat(seller.post(handoff + "/issue", body().put("expectedVersion", 0).put("inspectionAccepted", true))
                .status()).isEqualTo(403);
        assertThat(buyer.post(handoff + "/issue", body().put("expectedVersion", 0).put("inspectionAccepted", false))
                .status()).isEqualTo(400);

        var issue = body().put("expectedVersion", 0).put("inspectionAccepted", true);
        assertThat(post(handoff + "/issue", buyer.accessToken, null, issue).status()).isEqualTo(400);
        String issueKey = newKey("handoff-issue");
        Response issued = buyer.postWith(handoff + "/issue", issueKey, issue);
        assertThat(issued.status()).isEqualTo(200);
        assertThat(issued.raw().headers().firstValue("Cache-Control")).contains("private, no-store");
        assertThat(issued.body().required("status").asText()).isEqualTo("ACTIVE");
        String code = issued.body().required("code").asText();
        assertThat(code).matches("[0-9]{8}");
        assertThat(buyer.postWith(handoff + "/issue", issueKey, issue).body()).isEqualTo(issued.body());
        assertThat(seller.get(handoff).body().has("code")).isFalse();
        updatePolicy(admin, true, "BOOKS");
        assertThat(buyer.get(handoff).body().required("code").asText()).isEqualTo(code);
        byte[] ciphertext = jdbc.queryForObject("SELECT code_ciphertext FROM secondhand_handoff "
                + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", byte[].class, SCHOOL_A, orderId);
        assertThat(new String(ciphertext, StandardCharsets.ISO_8859_1)).doesNotContain(code);

        var wrong = body().put("expectedVersion", issued.body().required("version").asLong()).put("code", "00000000");
        String attemptKey = newKey("handoff-attempt");
        Response denied = seller.postWith(handoff + "/verify", attemptKey, wrong);
        assertThat(denied.status()).isEqualTo(200);
        assertThat(denied.body().required("remainingAttempts").asInt()).isEqualTo(4);
        assertThat(seller.postWith(handoff + "/verify", attemptKey, wrong).body()).isEqualTo(denied.body());
        assertThat(seller.post(handoff + "/verify", wrong).status()).isEqualTo(409);
        var correct = body().put("expectedVersion", denied.body().required("version").asLong()).put("code", code);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch ready = new CountDownLatch(1);
            var first = pool.submit(() -> { ready.await(); return seller.post(handoff + "/verify", correct); });
            var second = pool.submit(() -> { ready.await(); return seller.post(handoff + "/verify", correct); });
            ready.countDown();
            Response resultA = first.get(15, TimeUnit.SECONDS);
            Response resultB = second.get(15, TimeUnit.SECONDS);
            assertThat(new int[]{resultA.status(), resultB.status()}).containsExactlyInAnyOrder(200, 409);
            assertThat((resultA.status() == 200 ? resultA : resultB).body().required("status").asText())
                    .isEqualTo("VERIFIED");
        }
        var ticket = buyer.get(handoff).body();
        assertThat(ticket.required("status").asText()).isEqualTo("VERIFIED");
        assertThat(ticket.required("verifiedAt").asText()).isNotBlank();
        assertThat(ticket.has("code")).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM secondhand_handoff WHERE tenant_id=? "
                        + "AND order_id=UUID_TO_BIN(?) AND verified_at IS NOT NULL AND code_ciphertext IS NULL",
                Integer.class, SCHOOL_A, orderId)).isEqualTo(1);
        assertThat(buyer.get(order).body().required("state").asText()).isEqualTo("SHIPPED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_order_move WHERE tenant_id=? "
                        + "AND aggregate_id=UUID_TO_BIN(?) AND action=?", Integer.class, SCHOOL_A, orderId,
                SecondhandHandoffService.VERIFIED_ACTION)).isEqualTo(1);
        var moves = buyer.get(order + "/timeline").body().required("items");
        assertThat(moves.valueStream().filter(move -> SecondhandHandoffService.VERIFIED_ACTION.equals(
                move.required("action").asText())).count()).isEqualTo(1);
        assertThat(buyer.post(order + "/confirm", body()).status()).isEqualTo(200);
        updatePolicy(admin, false, "BOOKS");
        assertThat(buyer.get(handoff).body().required("status").asText()).isEqualTo("VERIFIED");
    }

    private void updatePolicy(Session admin, boolean enabled, String category) {
        ObjectNode update = secondhandSettingsUpdate(admin, "更新面交核验设置");
        update.putObject("handoffPolicy").put("enabled", enabled).putArray("categoryCodes").add(category);
        var saved = admin.putWith(SETTINGS, newKey("secondhand-handoff-policy"), update);
        assertThat(saved.status()).as("save handoff policy: %s", saved.body()).isEqualTo(200);
        assertThat(saved.body().required("handoffPolicy").required("enabled").asBoolean()).isEqualTo(enabled);
    }
}
