package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;

class V2SecondhandCampaignIT extends V2EndToEndFixture {
    private static final String SETTINGS = "/api/v2/admin/secondhand/settings";
    private static final String CAMPAIGNS = "/api/v2/secondhand/campaigns";
    private static final String PREVIEW = "/api/v2/admin/secondhand/campaigns/preview";
    private static final String LISTINGS = "/api/v2/secondhand/listings";

    @Autowired
    private com.feige.v2.bootstrap.event.SecondhandCampaignReminderWorker campaignReminderWorker;

    @Test
    void settingsCanBeReadForSchoolSeededByEndToEndFixture() {
        seedSchool(SCHOOL_A, "专题设置学校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_account WHERE tenant_id=? "
                + "AND kind='PLATFORM_REVENUE'", Integer.class, SCHOOL_A)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_account WHERE tenant_id=? "
                + "AND kind='PLATFORM_SUBSIDY'", Integer.class, SCHOOL_A)).isEqualTo(1);

        Response settings = admin.get(SETTINGS);

        assertThat(settings.status()).as("read ordinary settings: %s", settings.body()).isEqualTo(200);
    }

    @Test
    void settingsWithoutCampaignOutboxStillSaveThroughHttp() {
        seedSchool(SCHOOL_A, "专题设置学校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "专题设置验收", codes);
        ObjectNode draft = settingsUpdate(admin);
        draft.putArray("campaigns");

        Response saved = admin.putWith(SETTINGS, newKey("campaign-empty-save"), draft);

        assertThat(saved.status()).as("save ordinary settings: %s", saved.body()).isEqualTo(200);
    }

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
        props.add("feige.v2.commerce.campaign-reminder.interval-ms", () -> "3600000");
        props.add("feige.v2.commerce.campaign-reminder.initial-delay-ms", () -> "3600000");
    }

    @Test
    void scheduledCollectionHonorsSchoolVisibilityAndCurrentStockWithoutChangingListings() {
        seedSchool(SCHOOL_A, "专题学校");
        seedSchool(SCHOOL_B, "另一所学校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session otherAdmin = registerAndLoginAdmin(SCHOOL_B);
        TotpCodes codes = bindTotp(admin);
        TotpCodes otherCodes = bindTotp(otherAdmin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "专题学校访问验收", codes);
        changeAccessPolicy(otherAdmin, SCHOOL_B, "OFF", "专题跨校验收", otherCodes);
        Session seller = registerAndLogin(SCHOOL_A);
        Session buyer = registerAndLogin(SCHOOL_A);
        Session foreignSeller = registerAndLogin(SCHOOL_B);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);
        submitAndApproveVerification(foreignSeller, otherAdmin, otherCodes);

        String first = publish(seller, "专题首件教材", "图书");
        String soldOut = publish(seller, "专题限量教材", "图书");
        String ineligible = publish(seller, "不属于图书的台灯", "其他");
        String foreign = publish(foreignSeller, "异校教材", "图书");
        Instant now = Instant.now();
        ObjectNode draft = settingsUpdate(admin);
        var campaigns = draft.putArray("campaigns");
        campaigns.add(campaign("dorm-sale", now.minusSeconds(3600), now.plusSeconds(3600),
                List.of(soldOut, ineligible, foreign, first)));
        campaigns.add(campaign("previous-sale", now.minusSeconds(10800), now.minusSeconds(7200), List.of(first)));
        Response saved = admin.putWith(SETTINGS, newKey("campaign-schedule-save"), draft);
        assertThat(saved.status()).as("save: %s", saved.body()).isEqualTo(200);
        assertThat(admin.get(SETTINGS).body().required("campaigns").size()).isEqualTo(2);

        assertThat(values(buyer.get(CAMPAIGNS).body(), "key")).containsExactly("dorm-sale");
        assertThat(buyer.get(CAMPAIGNS + "/previous-sale").status()).isEqualTo(404);
        assertThat(foreignSeller.get(CAMPAIGNS + "/dorm-sale").status()).isEqualTo(404);
        assertThat(foreignSeller.get(CAMPAIGNS).body().size()).isZero();
        String detail = CAMPAIGNS + "/dorm-sale";
        assertThat(values(buyer.get(detail).body().required("items"), "listingId")).containsExactly(soldOut, first);

        var preview = body().put("at", now.minusSeconds(9000).toString());
        preview.set("campaigns", campaigns.deepCopy());
        assertThat(buyer.post(PREVIEW, preview).status()).isEqualTo(403);
        var historicalPreview = admin.post(PREVIEW, preview);
        assertThat(historicalPreview.status()).as("preview: %s", historicalPreview.body()).isEqualTo(200);
        assertThat(historicalPreview.body().required(0).required("campaign").required("key").asText())
                .isEqualTo("previous-sale");
        ((tools.jackson.databind.node.ArrayNode) preview.required("campaigns")).add(campaign("conflict",
                now.minusSeconds(1000), now.plusSeconds(1000), List.of(first)));
        assertThat(admin.post(PREVIEW, preview).status()).isEqualTo(400);
        assertThat(admin.get(SETTINGS).body().required("version").asLong())
                .isEqualTo(saved.body().required("version").asLong());

        var quote = buyer.get("/api/v2/secondhand/orders/quote?listingId=" + soldOut);
        assertThat(quote.status()).as("quote: %s", quote.body()).isEqualTo(200);
        var order = buyer.post("/api/v2/secondhand/orders", body().put("listingId", soldOut)
                .put("amountMinor", 2500).put("currency", "CNY")
                .put("listingVersion", quote.body().required("listingVersion").asLong())
                .put("quoteFingerprint", quote.body().required("quoteFingerprint").asText()));
        assertThat(order.status()).as("reserve stock: %s", order.body()).isEqualTo(201);
        assertThat(values(buyer.get(detail).body().required("items"), "listingId")).containsExactly(first);
        assertThat(settingsUpdate(admin).required("campaigns").size()).isEqualTo(2);

        ObjectNode oldClientUpdate = settingsUpdate(admin);
        oldClientUpdate.remove("campaigns");
        assertThat(admin.putWith(SETTINGS, newKey("campaign-old-client"), oldClientUpdate).status()).isEqualTo(200);
        assertThat(buyer.get(detail).status()).isEqualTo(200);
        assertThat(admin.putWith(SETTINGS, newKey("campaign-old-client-stale"), oldClientUpdate).status())
                .isEqualTo(409);

        ObjectNode detach = settingsUpdate(admin);
        detach.putArray("campaigns");
        assertThat(admin.putWith(SETTINGS, newKey("campaign-detach"), detach).status()).isEqualTo(200);
        assertThat(buyer.get(detail).status()).isEqualTo(404);
        assertThat(buyer.get(LISTINGS + "/" + first).body().required("state").asText()).isEqualTo("ON_SALE");
        assertThat(buyer.get("/api/v2/secondhand/orders/" + order.body().required("id").asText()).status())
                .isEqualTo(200);
    }

    @Test
    void campaignReminderSubscriptionIsTenantScopedAndWorkerPersistsPlatformNotificationOnce() throws Exception {
        seedSchool(SCHOOL_A, "专题提醒学校");
        seedSchool(SCHOOL_B, "另一所提醒学校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "专题提醒验收", codes);
        Session student = registerAndLogin(SCHOOL_A);
        Session foreignStudent = registerAndLogin(SCHOOL_B);

        Instant startsAt = Instant.now().plusSeconds(5).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        Instant endsAt = startsAt.plusSeconds(1800);
        ObjectNode draft = settingsUpdate(admin);
        var campaignRows = draft.putArray("campaigns");
        campaignRows.add(campaign("reminder-sale", startsAt, endsAt,
                List.of(com.feige.v2.kernel.id.PublicId.random().value())));
        Response saved = admin.putWith(SETTINGS, newKey("campaign-reminder-schedule"), draft);
        assertThat(saved.status()).as("save schedule: %s", saved.body()).isEqualTo(200);

        String campaign = CAMPAIGNS + "/reminder-sale";
        assertThat(student.get(campaign + "/subscription").body().required("canSubscribe").asBoolean()).isTrue();
        assertThat(student.putWith(campaign + "/subscription", null, body()).status()).isEqualTo(400);
        assertThat(foreignStudent.putWith(campaign + "/subscription", newKey("foreign-subscribe"), body())
                .status()).isEqualTo(404);
        String subscribeKey = newKey("campaign-subscribe");
        assertThat(student.putWith(campaign + "/subscription", subscribeKey, body()).status()).isEqualTo(200);
        assertThat(student.putWith(campaign + "/subscription", subscribeKey, body()).body()
                .required("subscribed").asBoolean()).isTrue();
        assertThat(student.deleteWith(campaign + "/subscription", subscribeKey).status()).isEqualTo(409);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_start_outbox
                WHERE tenant_id=? AND campaign_key=? AND revision=?
                """, Integer.class, SCHOOL_A, "reminder-sale",
                saved.body().required("version").asLong())).isEqualTo(1);

        Thread.sleep(Math.max(0, Duration.between(Instant.now(), startsAt).toMillis()) + 100);
        campaignReminderWorker.dispatch();
        campaignReminderWorker.dispatch();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM notification
                WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND kind=?
                """, Integer.class, SCHOOL_A, student.accountId,
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.CAMPAIGN_START)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_start_delivery
                WHERE tenant_id=? AND campaign_key=? AND recipient_id=UUID_TO_BIN(?) AND state='SENT'
                """, Integer.class, SCHOOL_A, "reminder-sale", student.accountId)).isEqualTo(1);
        String cancelKey = newKey("campaign-cancel");
        assertThat(student.deleteWith(campaign + "/subscription", cancelKey).body()
                .required("subscribed").asBoolean()).isFalse();
        assertThat(student.deleteWith(campaign + "/subscription", cancelKey).body()
                .required("subscribed").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM secondhand_campaign_subscription
                WHERE tenant_id=? AND campaign_key=? AND recipient_id=UUID_TO_BIN(?)
                """, Integer.class, SCHOOL_A, "reminder-sale", student.accountId)).isEqualTo(1);
    }

    private String publish(Session seller, String title, String category) {
        var listing = seller.post(LISTINGS, body().put("title", title).put("description", "校内面交，物品详情")
                .put("category", category).put("conditionLevel", "GOOD").put("priceAmountMinor", 2500).put("currency", "CNY"));
        assertThat(listing.status()).as("publish: %s", listing.body()).isEqualTo(201);
        return listing.body().required("id").asText();
    }

    private ObjectNode settingsUpdate(Session admin) {
        return secondhandSettingsUpdate(admin, "维护学校专题排期");
    }

    private ObjectNode campaign(String key, Instant startsAt, Instant endsAt, List<String> ids) {
        var row = body().put("key", key).put("title", "毕业搬宿舍").put("position", "MARKET_HOME")
                .put("enabled", true).put("startsAt", startsAt.toString()).put("endsAt", endsAt.toString())
                .put("itemKind", "PAID");
        row.putArray("categoryCodes").add("BOOKS");
        var listings = row.putArray("listingIds");
        ids.forEach(listings::add);
        return row;
    }

    private static List<String> values(JsonNode array, String key) {
        var values = new ArrayList<String>();
        array.forEach(row -> values.add(row.required(key).asText()));
        return values;
    }
}
