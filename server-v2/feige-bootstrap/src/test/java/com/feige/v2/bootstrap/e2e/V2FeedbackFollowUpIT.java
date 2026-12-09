package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import com.feige.v2.testutil.V2TestSchemas;
import com.feige.v2.bootstrap.event.SecondhandFeedbackSlaGauges;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;

class V2FeedbackFollowUpIT extends V2EndToEndFixture {
    @Autowired private SecondhandFeedbackSlaGauges feedbackSlaGauges;
    @Autowired private MeterRegistry metrics;
    private static final String FEEDBACK = "/api/v2/feedback";
    private static final String ADMIN_FEEDBACK = "/api/v2/admin/feedback";
    private static final String SETTINGS = "/api/v2/admin/secondhand/settings";
    private static final String LISTINGS = "/api/v2/secondhand/listings";
    private static final String ORDERS = "/api/v2/secondhand/orders";

    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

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
    void ordinaryTicketsLinkAuthorizedSourcesAndAcceptPrivateTextUntilClosed() {
        seedSchool(SCHOOL_A, "工单测试学校");
        seedSchool(SCHOOL_B, "工单外校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session foreignAdmin = registerAndLoginAdmin(SCHOOL_B);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "工单集成测试", codes);
        Session seller = registerAndLogin(SCHOOL_A);
        Session buyer = registerAndLogin(SCHOOL_A);
        Session peer = registerAndLogin(SCHOOL_A);
        Session outsider = registerAndLogin(SCHOOL_B);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);
        var listing = seller.post(LISTINGS, body().put("title", "工单关联商品")
                .put("description", "仅供集成测试的教材").put("conditionLevel", "GOOD")
                .put("priceAmountMinor", 1300).put("currency", "CNY"));
        assertThat(listing.status()).as("%s", listing.body()).isEqualTo(201);
        String listingId = listing.body().required("id").asText();
        var order = buyer.post(ORDERS, body().put("listingId", listingId)
                .put("amountMinor", 1300).put("currency", "CNY"));
        assertThat(order.status()).as("%s", order.body()).isEqualTo(201);
        String orderId = order.body().required("id").asText();

        var linkedOrder = feedback("SECONDHAND_ORDER", orderId);
        var linkedListing = feedback("SECONDHAND_LISTING", listingId);
        String create = FEEDBACK + "/secondhand";
        assertThat(peer.post(create, linkedOrder).status()).isEqualTo(404);
        assertThat(outsider.post(create, linkedListing).status()).isEqualTo(404);
        assertThat(outsider.post(create, linkedOrder).status()).isEqualTo(404);
        var submitted = buyer.postWith(create, "support-order-create", linkedOrder);
        assertThat(submitted.status()).as("%s", submitted.body()).isEqualTo(201);
        String ticket = submitted.body().required("id").asText();
        Instant deadline = Instant.parse(submitted.body().path("createdAt").asText()).plus(24, ChronoUnit.HOURS);
        assertThat(submitted.body().path("responseDeadline").asText()).isEqualTo(deadline.toString());
        assertThat(submitted.body().path("resolutionDeadline").asText())
                .isEqualTo(deadline.plus(144, ChronoUnit.HOURS).toString());
        var update = secondhandSettingsUpdate(admin, "验证二手客服响应窗口变更");
        ((tools.jackson.databind.node.ObjectNode) update.required("operational")).put("supportResponseHours", 2);
        ((tools.jackson.databind.node.ObjectNode) update.required("operational")).put("supportResolutionHours", 48);
        var saved = admin.putWith(SETTINGS, "support-response-window", update);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        assertThat(buyer.postWith(create, "support-order-create", linkedOrder).body()).isEqualTo(submitted.body());
        assertThat(buyer.postWith(create, "support-order-create", linkedListing).status()).isEqualTo(409);
        var newTicket = peer.post(create, linkedListing);
        assertThat(newTicket.status()).as("%s", newTicket.body()).isEqualTo(201);
        assertThat(Instant.parse(newTicket.body().path("responseDeadline").asText()))
                .isEqualTo(Instant.parse(newTicket.body().path("createdAt").asText()).plus(2, ChronoUnit.HOURS));
        assertThat(Instant.parse(newTicket.body().path("resolutionDeadline").asText()))
                .isEqualTo(Instant.parse(newTicket.body().path("createdAt").asText()).plus(48, ChronoUnit.HOURS));

        String followUp = FEEDBACK + "/" + ticket + "/follow-up";
        String adminFollowUp = ADMIN_FEEDBACK + "/" + ticket + "/follow-up";
        assertThat(peer.get(followUp).status()).isEqualTo(404);
        assertThat(seller.get(followUp).status()).isEqualTo(404);
        assertThat(foreignAdmin.get(adminFollowUp).status()).isEqualTo(404);
        assertThat(peer.get(adminFollowUp).status()).isEqualTo(403);
        String overdue = ADMIN_FEEDBACK + "?responseOverdueOnly=true";
        var initiallyOnTime = admin.get(overdue);
        assertThat(initiallyOnTime.status()).as("%s", initiallyOnTime.body()).isEqualTo(200);
        assertThat(initiallyOnTime.body().path("items").size()).isZero();
        assertThat(jdbc.update("UPDATE feedback_ticket SET response_deadline = ? "
                + "WHERE tenant_id = ? AND id = UUID_TO_BIN(?)",
                java.time.LocalDateTime.ofInstant(Instant.now().minusSeconds(600), java.time.ZoneOffset.UTC),
                SCHOOL_A, ticket)).isEqualTo(1);
        var queue = admin.get(overdue);
        assertThat(queue.status()).as("%s", queue.body()).isEqualTo(200);
        assertThat(queue.body().path("items").size()).isEqualTo(1);
        assertThat(queue.body().path("items").get(0).path("id").asText()).isEqualTo(ticket);
        assertThat(foreignAdmin.get(overdue).body().path("items").size()).isZero();
        String resolutionOverdue = ADMIN_FEEDBACK + "?resolutionOverdueOnly=true";
        assertThat(admin.get(resolutionOverdue).body().path("items").size()).isZero();
        assertThat(jdbc.update("UPDATE feedback_ticket SET resolution_deadline = ? "
                + "WHERE tenant_id = ? AND id = UUID_TO_BIN(?)",
                java.time.LocalDateTime.ofInstant(Instant.now().minusSeconds(600), java.time.ZoneOffset.UTC),
                SCHOOL_A, ticket)).isEqualTo(1);
        assertThat(admin.get(resolutionOverdue).body().path("items").get(0).path("id").asText()).isEqualTo(ticket);
        assertThat(foreignAdmin.get(resolutionOverdue).body().path("items").size()).isZero();
        assertOverdueGauges(1, 1);
        var text = body().put("body", "补充教材商品实物说明");
        assertThat(peer.post(followUp, text).status()).isEqualTo(404);
        var supplement = buyer.postWith(followUp, "support-add-evidence", text);
        assertThat(supplement.status()).as("%s", supplement.body()).isEqualTo(201);
        assertThat(buyer.postWith(followUp, "support-add-evidence", text).body()).isEqualTo(supplement.body());
        assertThat(buyer.postWith(followUp, "support-add-evidence", body().put("body", "不同文字")).status())
                .isEqualTo(409);
        var details = admin.get(adminFollowUp);
        assertThat(details.status()).isEqualTo(200);
        assertThat(details.body().path("source").path("id").asText()).isEqualTo(orderId);
        assertThat(details.body().path("supplements").size()).isEqualTo(1);
        assertThat(details.body().path("supplements").get(0).path("body").asText()).isEqualTo("补充教材商品实物说明");
        assertThat(buyer.get(followUp).body()).isEqualTo(details.body());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feedback_ticket_supplement WHERE tenant_id=?",
                Long.class, SCHOOL_A)).isEqualTo(1L);

        assertThat(admin.post(ADMIN_FEEDBACK, body().put("feedbackId", ticket)
                .put("state", "RESOLVED").put("reply", "收到并完成处理")).status()).isEqualTo(200);
        assertThat(admin.get(overdue).body().path("items").size()).isZero();
        assertThat(admin.get(resolutionOverdue).body().path("items").size()).isZero();
        assertOverdueGauges(0, 0);
        assertThat(buyer.post(followUp, text).status()).isEqualTo(409);
        assertThat(buyer.postWith(followUp, "support-add-evidence", text).status()).isEqualTo(201);
        assertThat(buyer.get(followUp).body().path("canSupplement").asBoolean()).isFalse();
    }

    private void assertOverdueGauges(int response, int resolution) {
        feedbackSlaGauges.refresh();
        assertThat(metrics.get("feige_v2_secondhand_feedback_response_overdue_count").gauge().value())
                .isEqualTo(response);
        assertThat(metrics.get("feige_v2_secondhand_feedback_resolution_overdue_count").gauge().value())
                .isEqualTo(resolution);
    }

    private tools.jackson.databind.node.ObjectNode feedback(String type, String id) {
        var request = body().put("category", "OTHER").put("body", "来自校园二手的普通客服咨询");
        request.putObject("source").put("type", type).put("id", id);
        return request;
    }
}
