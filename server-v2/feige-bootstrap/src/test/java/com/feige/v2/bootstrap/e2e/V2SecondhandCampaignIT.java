package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.LedgerApplicationService;
import com.feige.v2.money.domain.ledger.AccountNature;
import com.feige.v2.money.domain.ledger.LedgerAccount;
import com.feige.v2.money.domain.ledger.LedgerAccountType;
import com.feige.v2.money.domain.ledger.LedgerBalanceSlot;
import com.feige.v2.money.domain.ledger.LedgerDirection;
import com.feige.v2.money.domain.ledger.LedgerLeg;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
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
    @Autowired
    private LedgerApplicationService ledger;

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
        campaigns.add(campaign("upcoming-sale", now.plusSeconds(7200), now.plusSeconds(10800), List.of(first)));
        Response saved = admin.putWith(SETTINGS, newKey("campaign-schedule-save"), draft);
        assertThat(saved.status()).as("save: %s", saved.body()).isEqualTo(200);
        assertThat(admin.get(SETTINGS).body().required("campaigns").size()).isEqualTo(3);

        assertThat(values(buyer.get(CAMPAIGNS).body(), "key")).containsExactly("dorm-sale");
        assertThat(buyer.get(CAMPAIGNS + "/previous-sale").status()).isEqualTo(404);
        assertThat(foreignSeller.get(CAMPAIGNS + "/dorm-sale").status()).isEqualTo(404);
        assertThat(foreignSeller.get(CAMPAIGNS).body().size()).isZero();
        String detail = CAMPAIGNS + "/dorm-sale";
        assertThat(values(buyer.get(detail).body().required("items"), "listingId")).containsExactly(soldOut, first);

        String upcoming = CAMPAIGNS + "/upcoming-sale";
        assertThat(values(buyer.get(CAMPAIGNS + "/subscribable").body(), "key"))
                .containsExactly("dorm-sale", "upcoming-sale");
        assertThat(buyer.get(upcoming + "/subscription").body().required("canSubscribe").asBoolean()).isTrue();
        assertThat(buyer.put(upcoming + "/subscription", body()).body().required("subscribed").asBoolean()).isTrue();
        var upcomingDetail = buyer.get(upcoming);
        assertThat(upcomingDetail.status()).isEqualTo(200);
        assertThat(upcomingDetail.body().required("campaign").required("key").asText()).isEqualTo("upcoming-sale");
        assertThat(values(upcomingDetail.body().required("items"), "listingId"))
                .as("students can subscribe before the campaign without seeing its items").isEmpty();

        var preview = body().put("at", now.minusSeconds(9000).toString());
        preview.set("campaigns", campaigns.deepCopy());
        assertThat(buyer.post(PREVIEW, preview).status()).isEqualTo(403);
        var historicalPreview = admin.post(PREVIEW, preview);
        assertThat(historicalPreview.status()).as("preview: %s", historicalPreview.body()).isEqualTo(200);
        assertThat(historicalPreview.body().required(0).required("campaign").required("key").asText())
                .isEqualTo("previous-sale");
        preview.put("at", now.plusSeconds(9000).toString());
        var futurePreview = admin.post(PREVIEW, preview);
        assertThat(futurePreview.status()).as("future preview: %s", futurePreview.body()).isEqualTo(200);
        assertThat(futurePreview.body().required(0).required("campaign").required("key").asText())
                .isEqualTo("upcoming-sale");
        assertThat(values(futurePreview.body().required(0).required("items"), "listingId")).containsExactly(first);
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
        assertThat(settingsUpdate(admin).required("campaigns").size()).isEqualTo(3);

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
    void campusCampaignFiltersItemsAndHidesWhenItsCampusIsDisabled() {
        seedSchool(SCHOOL_A, "实体校区专题学校");
        seedSchool(SCHOOL_B, "其他校区专题学校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session foreignAdmin = registerAndLoginAdmin(SCHOOL_B);
        Session seller = registerAndLogin(SCHOOL_A);
        Session buyer = registerAndLogin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "校区专题验收", codes);
        submitAndApproveVerification(seller, admin, codes);
        submitAndApproveVerification(buyer, admin, codes);
        String adminCampuses = "/api/v2/admin/secondhand/campuses";
        var campusDraft = body().put("expectedVersion", 0).put("reason", "登记两个实体校区");
        var campusRows = campusDraft.putArray("campuses");
        campusRows.addObject().put("name", "北校区").put("enabled", true);
        campusRows.addObject().put("name", "南校区").put("enabled", true);
        var directory = admin.put(adminCampuses, campusDraft);
        assertThat(directory.status()).as("%s", directory.body()).isEqualTo(200);
        String north = directory.body().required("campuses").required(0).required("id").asText();
        String south = directory.body().required("campuses").required(1).required("id").asText();
        String northListing = publish(seller, "北校区教材", "图书", north);
        String southListing = publish(seller, "南校区教材", "图书", south);
        String legacyListing = publish(seller, "未登记校区的教材", "图书");
        var now = Instant.now();
        var draft = settingsUpdate(admin);
        var campaign = campaign("north-sale", now.minusSeconds(3600), now.plusSeconds(3600),
                List.of(northListing, southListing, legacyListing)).put("campusId", north);
        confirmPlatformRevenue(SCHOOL_A, Money.ofCnyMinor(1000));
        campaign.putObject("subsidy").put("currency", "CNY").put("enabled", true)
                .put("totalBudgetMinor", 1000).put("discountType", "FIXED").put("discountValue", 100)
                .put("perOrderCapMinor", 100).put("perBuyerCapMinor", 200);
        draft.putArray("campaigns").add(campaign);
        var preview = body().put("at", now.toString());
        preview.putArray("campaigns").add(campaign);
        assertThat(foreignAdmin.post(PREVIEW, preview).status()).isEqualTo(404);
        var saved = admin.put(SETTINGS, draft);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        assertThat(admin.get(SETTINGS).body().required("campaigns").required(0).required("campusId").asText())
                .isEqualTo(north);
        String path = CAMPAIGNS + "/north-sale";
        var detail = seller.get(path);
        assertThat(detail.status()).as("%s", detail.body()).isEqualTo(200);
        assertThat(detail.body().required("campaign").required("campusId").asText()).isEqualTo(north);
        assertThat(values(detail.body().required("items"), "listingId")).containsExactly(northListing);
        String quotePath = "/api/v2/secondhand/orders/quote?listingId=";
        assertThat(buyer.get(quotePath + northListing).body().required("subsidyDiscountMinor").asLong())
                .isEqualTo(100);
        assertThat(buyer.get(quotePath + southListing).body().required("subsidyDiscountMinor").asLong())
                .isZero();
        assertThat(buyer.get(quotePath + legacyListing).body().required("subsidyDiscountMinor").asLong())
                .isZero();

        var moved = send("PATCH", LISTINGS + "/" + southListing, seller.accessToken, newKey("move-campus"),
                body().put("campusId", north), CLIENT_VERSION);
        assertThat(moved.status()).as("%s", moved.body()).isEqualTo(200);
        assertThat(values(seller.get(path).body().required("items"), "listingId"))
                .containsExactly(northListing, southListing);
        var beforeDisable = buyer.get(quotePath + southListing);
        assertThat(beforeDisable.body().required("subsidyDiscountMinor").asLong()).isEqualTo(100);
        var archive = body().put("expectedVersion", 1).put("reason", "北校区停止运营");
        var archivedCampuses = archive.putArray("campuses");
        archivedCampuses.addObject().put("id", north).put("name", "北校区").put("enabled", false);
        archivedCampuses.addObject().put("id", south).put("name", "南校区").put("enabled", true);
        assertThat(admin.put(adminCampuses, archive).status()).isEqualTo(200);
        assertThat(seller.get(path).status()).isEqualTo(404);
        assertThat(seller.get(CAMPAIGNS).body().size()).isZero();
        assertThat(seller.get(CAMPAIGNS + "/subscribable").body().size()).isZero();
        assertThat(buyer.get(quotePath + southListing).body().required("subsidyDiscountMinor").asLong())
                .isZero();
        assertThat(buyer.post("/api/v2/secondhand/orders", body().put("listingId", southListing)
                .put("amountMinor", 2500).put("currency", "CNY")
                .put("listingVersion", beforeDisable.body().required("listingVersion").asLong())
                .put("quoteFingerprint", beforeDisable.body().required("quoteFingerprint").asText())).status())
                .isEqualTo(409);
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
        return publish(seller, title, category, null);
    }

    private void confirmPlatformRevenue(long school, Money amount) {
        var cash = ledger.openAccount(LedgerAccount.openPlatformAccount(PublicId.random(), school,
                LedgerAccountType.USER_WALLET, AccountNature.ASSET, Money.CNY));
        var revenue = ledger.findPlatformAccount(school, LedgerAccountType.PLATFORM_REVENUE, AccountNature.REVENUE)
                .orElseThrow();
        ledger.post("it:confirmed-campus-campaign-revenue:" + cash.accountId().value(), school, List.of(
                new LedgerLeg(cash.accountId(), LedgerDirection.DEBIT, LedgerBalanceSlot.AVAILABLE, amount,
                        LedgerSourceType.PAYMENT_CAPTURE, cash.accountId(), null),
                new LedgerLeg(revenue.accountId(), LedgerDirection.CREDIT, LedgerBalanceSlot.AVAILABLE, amount,
                        LedgerSourceType.PAYMENT_CAPTURE, cash.accountId(), null)), null);
    }

    private String publish(Session seller, String title, String category, String campusId) {
        var input = body().put("title", title).put("description", "校内面交，物品详情")
                .put("category", category).put("conditionLevel", "GOOD").put("priceAmountMinor", 2500).put("currency", "CNY");
        if (campusId != null) input.put("campusId", campusId);
        var listing = seller.post(LISTINGS, input);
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
