package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import com.feige.v2.commerce.application.TradeApplicationService;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.testutil.V2TestSchemas;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.port.PaymentGatewayPort;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;

class V2SecondhandMeetingIT extends V2EndToEndFixture {
    private static final String ADMIN = "/api/v2/admin/secondhand/meeting-places";
    private static final String DIRECTORY = "/api/v2/secondhand/meeting-places";
    private static final String ORDERS = "/api/v2/secondhand/orders";

    @Autowired TradeApplicationService trades;
    @Autowired PaymentApplicationService payments;
    @org.springframework.test.context.bean.override.mockito.MockitoBean(name = "paymentGatewayPort")
    PaymentGatewayPort paymentGateway;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of(
                "feige.v2.payment.wechat.merchant-tenants[" + MERCHANT_ID + "]", Long.toString(SCHOOL_A),
                "feige.v2.payment.wechat.tenant-merchants[" + SCHOOL_A + "]", MERCHANT_ID));
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
        props.add("feige.v2.commerce.meeting-availability.interval-ms", () -> "250");
    }

    @Test
    void onlyCurrentSchoolSlotCanBeAttachedAndConfirmedOrdersKeepTheirOriginalLocation() {
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "校园面交点验收", codes);
        Session seller = registerAndLogin(SCHOOL_A);
        Session buyer = registerAndLogin(SCHOOL_A);
        Session outsider = registerAndLogin(SCHOOL_B);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);

        assertThat(buyer.get(ADMIN).status()).isEqualTo(403);
        long currentVersion = admin.get(ADMIN).body().required("version").asLong();
        var policy = body().put("expectedVersion", currentVersion).put("enabled", true).put("timeZone", "Asia/Shanghai")
                .put("reason", "开放公共图书馆面交点");
        var place = policy.putArray("places").addObject().put("code", "LIBRARY").put("campus", "主校区")
                .put("name", "图书馆").put("location", "南门公共服务台").put("enabled", true);
        var windows = place.putArray("windows");
        for (int day = 1; day <= 7; day++) {
            windows.addObject().put("dayOfWeek", day).put("openMinute", 480).put("closeMinute", 1320);
        }
        Response configured = admin.put(ADMIN, policy);
        assertThat(configured.status()).as("save public meetup places: %s", configured.body()).isEqualTo(200);
        long configuredVersion = configured.body().required("version").asLong();
        assertThat(admin.put(ADMIN, policy).status()).isEqualTo(409);
        assertThat(buyer.get(DIRECTORY).body().required("places").required(0).required("name").asText()).isEqualTo("图书馆");
        assertThat(outsider.get(DIRECTORY).body().required("places").size()).isZero();
        assertThat(outsider.get(DIRECTORY + "/LIBRARY/slots").status()).isEqualTo(404);
        var slots = buyer.get(DIRECTORY + "/LIBRARY/slots").body();
        assertThat(slots.required("slots").size()).isBetween(1, 48);
        String at = slots.required("slots").required(0).required("at").asText();

        Response listing = seller.post("/api/v2/secondhand/listings", body().put("title", "预约面交教材")
                .put("description", "图书馆公开地点见面").put("conditionLevel", "GOOD").put("tradeMode", "F2F")
                .put("priceAmountMinor", 1500).put("currency", "CNY"));
        assertThat(listing.status()).as("publish: %s", listing.body()).isEqualTo(201);
        String listingId = listing.body().required("id").asText();
        var order = body().put("listingId", listingId).put("amountMinor", 1500).put("currency", "CNY");
        var selection = order.putObject("meeting").put("placeCode", "LIBRARY").put("policyVersion", configuredVersion).put("at", at);
        var offSlot = order.deepCopy();
        offSlot.putObject("meeting").put("placeCode", "LIBRARY").put("policyVersion", configuredVersion)
                .put("at", java.time.Instant.parse(at).plusSeconds(1).toString());
        int existingMeetups = jdbc.queryForObject("SELECT count(*) FROM secondhand_order_meetup WHERE tenant_id=?",
                Integer.class, SCHOOL_A);
        assertThat(buyer.post(ORDERS, offSlot).status()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM secondhand_order_meetup WHERE tenant_id=?",
                Integer.class, SCHOOL_A)).isEqualTo(existingMeetups);

        String createKey = newKey("select-meeting");
        Response created = buyer.postWith(ORDERS, createKey, order);
        assertThat(created.status()).as("place order with meeting: %s", created.body()).isEqualTo(201);
        String orderId = created.body().required("id").asText();
        String meeting = ORDERS + "/" + orderId + "/meeting";
        Response original = seller.get(meeting);
        assertThat(original.status()).isEqualTo(200);
        assertThat(original.body().required("available").asBoolean()).isTrue();
        assertThat(original.body().required("meeting").required("location").asText()).isEqualTo("南门公共服务台");
        assertThat(outsider.get(meeting).status()).isEqualTo(404);
        assertThat(admin.get(meeting).status()).isEqualTo(403);

        policy.put("expectedVersion", configuredVersion);
        place.put("enabled", false);
        assertThat(admin.put(ADMIN, policy).status()).isEqualTo(200);
        assertThat(buyer.get(DIRECTORY).body().required("places").size()).isZero();
        assertThat(buyer.get(meeting).body().required("available").asBoolean()).isFalse();
        assertThat(buyer.get(meeting).body().required("meeting")).isEqualTo(original.body().required("meeting"));
        await().atMost(Duration.ofSeconds(12)).untilAsserted(() ->
                assertThat(unavailableNotices(orderId)).containsExactlyInAnyOrder(buyer.accountId, seller.accountId));
        policy.put("expectedVersion", configuredVersion + 1);
        policy.put("reason", "更新仍在临停的公共地点");
        assertThat(admin.put(ADMIN, policy).status()).isEqualTo(200);
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(unavailableNotices(orderId)).containsExactlyInAnyOrder(buyer.accountId, seller.accountId));
        assertThat(buyer.postWith(ORDERS, createKey, order).body().required("id").asText()).isEqualTo(orderId);
        selection.put("policyVersion", configuredVersion + 1);
        assertThat(buyer.postWith(ORDERS, createKey, order).status()).isEqualTo(409);
    }

    private java.util.List<String> unavailableNotices(String orderId) {
        return jdbc.queryForList("""
                SELECT LOWER(BIN_TO_UUID(recipient_id)) FROM notification
                WHERE tenant_id=? AND target_type='SECONDHAND_ORDER' AND target_id=UUID_TO_BIN(?)
                    AND dedupe_key LIKE 'system:secondhand.meeting.unavailable:%'
                """, String.class, SCHOOL_A, orderId);
    }

    @Test
    void bothPartiesSeePrivateProposalButOnlyTheCounterpartyCanAcceptAndChangeTheCurrentSnapshot()
            throws InterruptedException {
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "双方改约协商验收", codes);
        Session seller = registerAndLogin(SCHOOL_A);
        Session buyer = registerAndLoginWithWechatPayer(SCHOOL_A);
        Session outsider = registerAndLogin(SCHOOL_B);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);

        long currentPolicyVersion = admin.get(ADMIN).body().required("version").asLong();
        var place = body().put("expectedVersion", currentPolicyVersion).put("enabled", true).put("timeZone", "Asia/Shanghai")
                .put("privateReschedulingAllowed", true).put("reason", "开放图书馆面交点和私人改约");
        place.putArray("places").addObject().put("code", "LIBRARY").put("campus", "主校区")
                .put("name", "图书馆").put("location", "南门服务台").put("enabled", true)
                .putArray("windows").addObject().put("dayOfWeek", 1).put("openMinute", 480).put("closeMinute", 1320);
        Response configured = admin.put(ADMIN, place);
        assertThat(configured.status()).as("configure library: %s", configured.body()).isEqualTo(200);
        long policyVersion = configured.body().required("version").asLong();
        assertThat(configured.body().required("privateReschedulingAllowed").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT JSON_TYPE(places_json) FROM secondhand_meetup_policy WHERE tenant_id = ?",
                String.class, SCHOOL_A)).isEqualTo("ARRAY");
        var available = buyer.get(DIRECTORY + "/LIBRARY/slots").body().required("slots");
        assertThat(available.size()).isPositive();
        String initialAt = available.required(0).required("at").asText();

        Response listing = seller.post("/api/v2/secondhand/listings", body().put("title", "公共面交后改约商品")
                .put("description", "需要和双方核对地点").put("conditionLevel", "GOOD").put("tradeMode", "F2F")
                .put("priceAmountMinor", 1500).put("currency", "CNY"));
        assertThat(listing.status()).isEqualTo(201);
        String listingId = listing.body().required("id").asText();
        var orderRequest = body().put("listingId", listingId).put("amountMinor", 1500).put("currency", "CNY");
        orderRequest.putObject("meeting").put("placeCode", "LIBRARY").put("policyVersion", policyVersion)
                .put("at", initialAt);
        var created = buyer.post(ORDERS, orderRequest);
        assertThat(created.status()).as("place order: %s", created.body()).isEqualTo(201);
        String orderId = created.body().required("id").asText();
        String order = ORDERS + "/" + orderId;
        markPaid(buyer, orderId, 1500);
        assertThat(seller.post(order + "/ship", body().put("deliveryMode", "IN_PERSON")).status()).isEqualTo(200);
        String negotiations = order + "/meeting/negotiations";
        assertThat(outsider.get(negotiations).status()).isEqualTo(404);
        assertThat(admin.get(negotiations).status()).isEqualTo(404);
        assertThat(get(negotiations, null).status()).isEqualTo(401);

        String privatePlace = "宿舍区 8 号楼门口公共长椅";
        String proposedAt = java.time.Instant.parse(initialAt).plusSeconds(86_400).toString();
        var proposal = body().put("expectedRevision", 1).put("privateCampus", "北校区")
                .put("privateName", "宿舍区公共会面点").put("privateLocation", privatePlace)
                .put("privateTimeZone", "Asia/Shanghai").put("at", proposedAt);
        String proposalKey = newKey("meet-private");
        var submitted = seller.postWith(order + "/meeting/proposals", proposalKey, proposal);
        assertThat(submitted.status()).as("propose private change: %s", submitted.body()).isEqualTo(200);
        assertThat(submitted.body().required("current").required("location").asText()).isEqualTo("南门服务台");
        assertThat(submitted.body().required("events").size()).isEqualTo(2);
        assertThat(submitted.body().required("events").required(1).required("status").asText()).isEqualTo("PENDING");
        assertThat(new String(jdbc.queryForObject("SELECT intent_ciphertext FROM secondhand_order_meetup_negotiation "
                        + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?) AND action='PROPOSE'",
                byte[].class, SCHOOL_A, orderId), java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(privatePlace);
        assertThat(seller.postWith(order + "/meeting/proposals", proposalKey, proposal).body()).isEqualTo(submitted.body());
        assertThat(outsider.get(negotiations).status()).isEqualTo(404);
        assertThat(buyer.get(negotiations).body().required("events").required(1)
                .required("intent").required("location").asText()).isEqualTo(privatePlace);

        var deniedDecision = body().put("expectedRevision", 2).put("decision", "ACCEPT");
        assertThat(seller.postWith(order + "/meeting/decision", newKey("meet-unauthorized"), deniedDecision)
                .status()).isEqualTo(403);
        var accepted = buyer.postWith(order + "/meeting/decision", newKey("meet-accept"), deniedDecision);
        assertThat(accepted.status()).as("accept proposal: %s", accepted.body()).isEqualTo(200);
        assertThat(accepted.body().required("current").required("location").asText()).isEqualTo(privatePlace);
        assertThat(accepted.body().required("revision").asLong()).isEqualTo(3);
        assertThat(buyer.get(order + "/meeting").body().required("meeting").required("at").asText())
                .isEqualTo(proposedAt);
        assertThat(buyer.get(order + "/meeting").body().required("available").asBoolean()).isTrue();
        assertThat(outsider.get(order + "/meeting").status()).isEqualTo(404);
        assertThat(buyer.get(negotiations).body().required("events").size()).isEqualTo(3);

        var rejectedProposal = body().put("expectedRevision", 3).put("privateCampus", "主校区")
                .put("privateName", "新的公共建筑入口").put("privateLocation", "工程楼正门外")
                .put("privateTimeZone", "Asia/Shanghai").put("at", java.time.Instant.parse(proposedAt)
                        .plusSeconds(86_400).toString());
        var rejected = buyer.postWith(order + "/meeting/proposals", newKey("meet-reject"), rejectedProposal);
        assertThat(rejected.status()).isEqualTo(200);
        var finalHistory = seller.postWith(order + "/meeting/decision", newKey("meet-no"),
                body().put("expectedRevision", 4).put("decision", "REJECT"));
        assertThat(finalHistory.status()).isEqualTo(200);
        assertThat(finalHistory.body().required("current").required("location").asText()).isEqualTo(privatePlace);
        assertThat(finalHistory.body().required("current")).isEqualTo(accepted.body().required("current"));
        assertThat(finalHistory.body().required("events").size()).isEqualTo(5);

        var withdrawProposal = body().put("expectedRevision", 5).put("privateCampus", "主校区")
                .put("privateName", "体育馆外公共长椅").put("privateLocation", "体育馆东门公共长椅")
                .put("privateTimeZone", "Asia/Shanghai").put("at", java.time.Instant.parse(proposedAt)
                        .plusSeconds(86_400).toString());
        assertThat(seller.postWith(order + "/meeting/proposals", newKey("meet-withdraw-propose"), withdrawProposal)
                .status()).isEqualTo(200);
        var unauthorizedWithdrawal = body().put("expectedRevision", 6).put("decision", "WITHDRAW");
        assertThat(buyer.postWith(order + "/meeting/decision", newKey("meet-withdraw-denied"),
                unauthorizedWithdrawal).status()).isEqualTo(403);
        var withdrawn = seller.postWith(order + "/meeting/decision", newKey("meet-withdraw"),
                unauthorizedWithdrawal);
        assertThat(withdrawn.status()).as("withdraw proposal: %s", withdrawn.body()).isEqualTo(200);
        assertThat(withdrawn.body().required("events").required(6).required("status").asText())
                .isEqualTo("WITHDRAWN");
        assertThat(withdrawn.body().required("current")).isEqualTo(accepted.body().required("current"));

        String expiringAt = java.time.Instant.now().plusSeconds(3).toString();
        var expiringProposal = body().put("expectedRevision", 7).put("privateCampus", "主校区")
                .put("privateName", "过期测试地点").put("privateLocation", "图书馆北侧公共长椅")
                .put("privateTimeZone", "Asia/Shanghai").put("at", expiringAt);
        var pendingExpiry = buyer.postWith(order + "/meeting/proposals", newKey("meet-expire-propose"),
                expiringProposal);
        assertThat(pendingExpiry.status()).as("propose expiring change: %s", pendingExpiry.body()).isEqualTo(200);
        Thread.sleep(3_500);
        var staleAcceptance = seller.postWith(order + "/meeting/decision", newKey("meet-expire-accept"),
                body().put("expectedRevision", 8).put("decision", "ACCEPT"));
        assertThat(staleAcceptance.status()).isEqualTo(409);
        var expiredHistory = buyer.get(negotiations).body();
        assertThat(expiredHistory.required("revision").asLong()).isEqualTo(9);
        assertThat(expiredHistory.required("events").required(8).required("status").asText()).isEqualTo("EXPIRED");
        assertThat(expiredHistory.required("current")).isEqualTo(accepted.body().required("current"));
        var expiryNotifications = jdbc.queryForList("SELECT kind, target_type, recipient_id, dedupe_key, event_id "
                        + "FROM notification WHERE tenant_id=? AND target_id=UUID_TO_BIN(?)",
                SCHOOL_A, orderId);
        String expiryDedupeKey = "system:secondhand.meeting.expired:SECONDHAND_ORDER:" + orderId;
        assertThat(expiryNotifications).filteredOn(row -> expiryDedupeKey.equals(row.get("dedupe_key")))
                .as("one durable expired-meeting fact per order party")
                .hasSize(2);
        var afterExpiryProposal = body().put("expectedRevision", 9).put("privateCampus", "主校区")
                .put("privateName", "改约继续协商地点").put("privateLocation", "图书馆西侧公共长椅")
                .put("privateTimeZone", "Asia/Shanghai").put("at", java.time.Instant.now().plusSeconds(86_400)
                        .toString());
        assertThat(seller.postWith(order + "/meeting/proposals", newKey("meet-after-expiry"), afterExpiryProposal)
                .status()).isEqualTo(200);
    }

    @Test
    void privateProposalIsEncryptedAndCannotChangeTheCurrentMeetingWithoutCounterpartyAcceptance() {
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "私人面交建议验收", codes);
        Session seller = registerAndLogin(SCHOOL_A);
        Session buyer = registerAndLoginWithWechatPayer(SCHOOL_A);
        Session outsider = registerAndLogin(SCHOOL_B);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);

        long currentPolicyVersion = admin.get(ADMIN).body().required("version").asLong();
        var policy = body().put("expectedVersion", currentPolicyVersion).put("enabled", true).put("timeZone", "Asia/Shanghai")
                .put("reason", "启用图书馆地点");
        policy.putArray("places").addObject().put("code", "LIBRARY").put("campus", "主校区")
                .put("name", "图书馆").put("location", "南门服务台").put("enabled", true)
                .putArray("windows").addObject().put("dayOfWeek", 1).put("openMinute", 480).put("closeMinute", 1320);
        Response configured = admin.put(ADMIN, policy);
        assertThat(configured.status()).as("configure library: %s", configured.body()).isEqualTo(200);
        long policyVersion = configured.body().required("version").asLong();
        jdbc.update("UPDATE secondhand_meetup_policy SET private_rescheduling_allowed = NULL WHERE tenant_id = ?", SCHOOL_A);
        assertThat(admin.get(ADMIN).body().required("privateReschedulingAllowed").asBoolean()).isTrue();
        String slotAt = buyer.get(DIRECTORY + "/LIBRARY/slots").body().required("slots").required(0)
                .required("at").asText();
        Response listing = seller.post("/api/v2/secondhand/listings", body().put("title", "双人改约流程用教材")
                .put("description", "可选择图书馆公共面交点").put("conditionLevel", "GOOD").put("tradeMode", "F2F")
                .put("priceAmountMinor", 1600).put("currency", "CNY"));
        assertThat(listing.status()).isEqualTo(201);
        var orderBody = body().put("listingId", listing.body().required("id").asText()).put("amountMinor", 1600)
                .put("currency", "CNY");
        orderBody.putObject("meeting").put("placeCode", "LIBRARY").put("policyVersion", policyVersion).put("at", slotAt);
        Response created = buyer.post(ORDERS, orderBody);
        assertThat(created.status()).as("create order: %s", created.body()).isEqualTo(201);
        String orderId = created.body().required("id").asText();
        String order = ORDERS + "/" + orderId;
        markPaid(buyer, orderId, 1600);
        assertThat(seller.post(order + "/ship", body().put("deliveryMode", "IN_PERSON")).status()).isEqualTo(200);
        String negotiations = order + "/meeting/negotiations";
        policy.put("expectedVersion", policyVersion).put("enabled", false).put("reason", "临停原预约地点并重新协商");
        assertThat(admin.put(ADMIN, policy).status()).isEqualTo(200);
        var unavailable = buyer.get(negotiations).body();
        assertThat(unavailable.required("available").asBoolean()).isFalse();
        assertThat(unavailable.required("canReschedule").asBoolean()).isTrue();

        String secretMeetingPlace = "宿舍区 7 号楼西侧公共长椅";
        String secretMeetingAt = java.time.Instant.parse(slotAt).plusSeconds(86_400).toString();
        var proposal = body().put("expectedRevision", 1).put("privateCampus", "北校区")
                .put("privateName", "宿舍区公共碰面点").put("privateLocation", secretMeetingPlace)
                .put("privateTimeZone", "Asia/Shanghai").put("at", secretMeetingAt);
        String proposeKey = newKey("meet-private-1");
        Response pending = seller.postWith(order + "/meeting/proposals", proposeKey, proposal);
        assertThat(pending.status()).as("propose private location: %s", pending.body()).isEqualTo(200);
        assertThat(pending.body().required("current").required("location").asText()).isEqualTo("南门服务台");
        assertThat(seller.postWith(order + "/meeting/proposals", proposeKey, proposal).body()).isEqualTo(pending.body());
        assertThat(seller.postWith(order + "/meeting/decision", newKey("meet-private-own-accept"),
                body().put("expectedRevision", 2).put("decision", "ACCEPT")).status()).isEqualTo(403);
        assertThat(outsider.get(negotiations).status()).isEqualTo(404);
        var pendingSecret = buyer.get(negotiations).body().required("events").required(1).required("intent");
        assertThat(pendingSecret.required("location").asText()).isEqualTo(secretMeetingPlace);
        assertThat(pendingSecret.required("privateLocation").asBoolean()).isTrue();
        byte[] ciphertext = jdbc.queryForObject("SELECT intent_ciphertext FROM secondhand_order_meetup_negotiation "
                        + "WHERE tenant_id=? AND order_id=UUID_TO_BIN(?) AND action='PROPOSE'",
                byte[].class, SCHOOL_A, orderId);
        assertThat(new String(ciphertext, java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(secretMeetingPlace);

        var acceptedCommand = body().put("expectedRevision", 2).put("decision", "ACCEPT");
        String acceptKey = newKey("meet-private-accept");
        Response accepted = buyer.postWith(order + "/meeting/decision", acceptKey, acceptedCommand);
        assertThat(accepted.status()).as("accept private proposal: %s", accepted.body()).isEqualTo(200);
        assertThat(buyer.postWith(order + "/meeting/decision", acceptKey, acceptedCommand).body()).isEqualTo(accepted.body());
        assertThat(seller.get(order + "/meeting").body().required("meeting").required("location").asText())
                .isEqualTo(secretMeetingPlace);
        assertThat(seller.get(order + "/meeting").body().required("available").asBoolean()).isTrue();
        assertThat(buyer.get(negotiations).body().required("events").size()).isEqualTo(3);

        var secondProposal = body().put("expectedRevision", 3).put("privateCampus", "主校区")
                .put("privateName", "另一座公共教学楼").put("privateLocation", "教学楼大厅服务台")
                .put("privateTimeZone", "Asia/Shanghai").put("at", java.time.Instant.parse(secretMeetingAt)
                        .plusSeconds(86_400).toString());
        Response secondPending = buyer.postWith(order + "/meeting/proposals", newKey("meet-private-2"), secondProposal);
        assertThat(secondPending.status()).isEqualTo(200);
        long currentVersion = admin.get(ADMIN).body().required("version").asLong();
        policy.put("expectedVersion", currentVersion).put("enabled", true).put("privateReschedulingAllowed", false)
                .put("reason", "关闭私人改约并开放公共地点");
        Response changed = admin.put(ADMIN, policy);
        assertThat(changed.status()).as("disable private rescheduling: %s", changed.body()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT JSON_TYPE(places_json) FROM secondhand_meetup_policy WHERE tenant_id = ?",
                String.class, SCHOOL_A)).isEqualTo("ARRAY");
        assertThat(buyer.get(negotiations).body().required("privateReschedulingAllowed").asBoolean()).isFalse();
        assertThat(seller.postWith(order + "/meeting/decision", newKey("meet-private-disabled-accept"),
                body().put("expectedRevision", 4).put("decision", "ACCEPT")).status()).isEqualTo(409);
        assertThat(buyer.get(negotiations).body().required("revision").asLong()).isEqualTo(4);
        assertThat(seller.get(order + "/meeting").body().required("meeting").required("location").asText())
                .isEqualTo(secretMeetingPlace);
        assertThat(seller.get(order + "/meeting").body().required("available").asBoolean()).isTrue();

        // Old PC clients resave the remaining fields without enabling private rescheduling again.
        policy.remove("privateReschedulingAllowed");
        assertThat(admin.put(ADMIN, policy).status()).isEqualTo(409);
        policy.put("expectedVersion", changed.body().required("version").asLong());
        Response legacySave = admin.put(ADMIN, policy);
        assertThat(legacySave.status()).as("legacy save: %s", legacySave.body()).isEqualTo(200);
        assertThat(legacySave.body().required("privateReschedulingAllowed").asBoolean()).isFalse();
        Response rejected = seller.postWith(order + "/meeting/decision", newKey("meet-private-reject"),
                body().put("expectedRevision", 4).put("decision", "REJECT"));
        assertThat(rejected.status()).as("reject private proposal: %s", rejected.body()).isEqualTo(200);
        assertThat(rejected.body().required("current").required("location").asText()).isEqualTo(secretMeetingPlace);
        assertThat(rejected.body().required("current")).isEqualTo(accepted.body().required("current"));
        assertThat(rejected.body().required("events").size()).isEqualTo(5);

        secondProposal.put("expectedRevision", 5);
        assertThat(seller.postWith(order + "/meeting/proposals", newKey("meet-private-disabled-propose"),
                secondProposal).status()).isEqualTo(409);
        String publicSlot = buyer.get(DIRECTORY + "/LIBRARY/slots").body().required("slots").required(0)
                .required("at").asText();
        var publicProposal = body().put("expectedRevision", 5).put("placeCode", "LIBRARY")
                .put("policyVersion", legacySave.body().required("version").asLong()).put("at", publicSlot);
        assertThat(seller.postWith(order + "/meeting/proposals", newKey("meet-public-still-open"),
                publicProposal).status()).isEqualTo(200);
        var publicAcceptance = buyer.postWith(order + "/meeting/decision", newKey("meet-public-accept"),
                body().put("expectedRevision", 6).put("decision", "ACCEPT"));
        assertThat(publicAcceptance.status()).as("accept public proposal: %s", publicAcceptance.body()).isEqualTo(200);
        assertThat(publicAcceptance.body().required("current").required("placeCode").asText()).isEqualTo("LIBRARY");

        policy.put("expectedVersion", legacySave.body().required("version").asLong())
                .put("privateReschedulingAllowed", true);
        Response reinstated = admin.put(ADMIN, policy);
        assertThat(reinstated.status()).isEqualTo(200);
        secondProposal.put("expectedRevision", 7);
        assertThat(seller.postWith(order + "/meeting/proposals", newKey("meet-private-reinstated"),
                secondProposal).status()).isEqualTo(200);
        policy.put("expectedVersion", reinstated.body().required("version").asLong())
                .put("privateReschedulingAllowed", false);
        assertThat(admin.put(ADMIN, policy).status()).isEqualTo(200);
        var withdrew = seller.postWith(order + "/meeting/decision", newKey("meet-private-disabled-withdraw"),
                body().put("expectedRevision", 8).put("decision", "WITHDRAW"));
        assertThat(withdrew.status()).isEqualTo(200);
        assertThat(withdrew.body().required("current")).isEqualTo(publicAcceptance.body().required("current"));
    }

    private void markPaid(Session buyer, String orderId, long amountMinor) {
        String payPath = ORDERS + "/" + orderId + "/pay";
        Response checkout = buyer.post(payPath, body());
        assertThat(checkout.status()).as("create payment intent: %s", checkout.body()).isEqualTo(201);
        PublicId paymentId = PublicId.parse(checkout.body().required("id").asText());
        var intent = payments.requireOrder(paymentId);
        org.mockito.Mockito.when(paymentGateway.createPayment(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new PaymentGatewayPort.CheckoutTicket(paymentId.value(), intent.expiresAt(),
                        Map.of("prepayId", "meeting-fixture")));
        org.mockito.Mockito.when(paymentGateway.verifySignature(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        org.mockito.Mockito.when(paymentGateway.supports(intent.channel())).thenReturn(true);
        payments.invokeChannelCreate(paymentId);
        var created = payments.requireOrder(paymentId);
        payments.handleCallback(new PaymentGatewayPort.ChannelCallback(SCHOOL_A, paymentId, created.channel(),
                created.channelTransactionId(), MERCHANT_ID, Money.ofCnyMinor(amountMinor),
                PaymentGatewayPort.ChannelPayOutcome.PAID, Instant.now(), "meeting-notify-" + paymentId,
                "meeting-digest-" + paymentId, "meeting-fixture-payload", "meeting-fixture-signature"));
        trades.consumePaymentSucceeded(new TradeApplicationService.PaymentSucceededNotice(SCHOOL_A,
                PublicId.parse(orderId), paymentId, Money.ofCnyMinor(amountMinor), "meeting-paid-" + paymentId,
                "meeting-it"));
    }
}
