package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.WebSocket;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Real HTTP/MySQL matrix for secondhand consultation actions. */
class V2SecondhandDmActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7659L;
    private static final String SETTINGS = "/api/v2/admin/secondhand/settings";
    private final ConcurrentLinkedQueue<String> receivedFrames = new ConcurrentLinkedQueue<>();
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;
    private Integer previousFirstContactLimit;

    @Autowired
    ApplicationContext application;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11i-secondhand-dm-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11i-secondhand-dm-action-matrix");

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", () -> MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8");
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @BeforeEach
    void capturePolicyBaseline() {
        policyAdmin = registerAndLoginAdmin(SCHOOL);
        policyCodes = bindTotp(policyAdmin);
        Response workspace = policyAdmin.get(workspacePath());
        assertThat(workspace.status()).as("read current policy: %s", workspace.body()).isEqualTo(200);
        policyBaseline = workspace.body().path("current").path("proposal").deepCopy();
    }

    @AfterEach
    void restorePolicyBaseline() {
        if (previousFirstContactLimit != null) saveFirstContactLimit(previousFirstContactLimit);
        if (policyBaseline == null) return;
        Response current = policyAdmin.get(workspacePath());
        if (current.status() != 200 || current.body().path("current").path("proposal").equals(policyBaseline)) return;
        publishProposal(policyBaseline.deepCopy(), "Task11i restore previous access policy");
    }

    @Test
    void explicitPriceDropSubscriptionIsIndependentOfWantAndCanBeWithdrawn() {
        OpenActors actors = openActors();
        var allow = new Columns("ALLOW", "ALLOW");
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, allow, BusinessAction.SECONDHAND_LISTING_EDIT, allow,
                BusinessAction.SECONDHAND_LISTING_DETAIL, allow, BusinessAction.SECONDHAND_LISTING_WANT, allow));
        String listing = createListing(actors.verifiedSeller, "price-notice-listing");
        String listingPath = "/api/v2/secondhand/listings/" + listing;
        String subscription = listingPath + "/price-drop-subscription";
        assertThat(actors.verifiedBuyer.get(subscription).status()).isEqualTo(200);
        assertThat(actors.verifiedBuyer.put(subscription, body().put("subscribed", true)).status()).isEqualTo(200);
        assertThat(actors.unverifiedBuyer.put(subscription, body().put("subscribed", true)).status()).isEqualTo(200);
        assertThat(actors.unverifiedBuyer.put(subscription, body().put("subscribed", false)).status()).isEqualTo(200);
        assertThat(actors.unverifiedBuyer.post(listingPath + "/want", body()).status()).isIn(200, 201);

        Response updated = send("PATCH", listingPath, actors.verifiedSeller.accessToken, newKey("price-notice-edit"),
                body().put("priceAmountMinor", 900), CLIENT_VERSION);
        assertThat(updated.status()).as("lower listing price: %s", updated.body()).isEqualTo(200);
        setPriceDropNoticesEnabled(false);
        assertThat(actors.verifiedBuyer.get(subscription).body().required("subscribed").asBoolean()).isTrue();
        var worker = application.getBean(com.feige.v2.bootstrap.event.SecondhandPriceDropNoticeWorker.class);
        worker.dispatch();
        assertThat(priceNotifications(actors.verifiedBuyer, listing,
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED)).isZero();
        assertThat(priceNotifications(actors.verifiedBuyer, listing,
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.WANT_PRICE_DROPPED)).isZero();
        assertThat(actors.verifiedBuyer.get(subscription).body().required("subscribed").asBoolean()).isTrue();
        setPriceDropNoticesEnabled(true);
        var cutoff = application.getBean(com.feige.v2.kernel.time.TimeProvider.class).now().minusSeconds(60);
        jdbc.update("UPDATE secondhand_price_drop_subscription SET next_check_at=?"
                + " WHERE tenant_id=? AND listing_id=UUID_TO_BIN(?)",
                java.sql.Timestamp.from(cutoff), SCHOOL, listing);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_price_drop_subscription WHERE tenant_id=?"
                + " AND listing_id=UUID_TO_BIN(?) AND subscribed_price_minor>?", Integer.class,
                SCHOOL, listing, updated.body().required("priceAmountMinor").asLong())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_price_drop_subscription WHERE tenant_id=?"
                + " AND listing_id=UUID_TO_BIN(?) AND next_check_at<=UTC_TIMESTAMP(6)", Integer.class,
                SCHOOL, listing)).isEqualTo(1);
        var priceSubscriptions = application.getBean(
                com.feige.v2.commerce.application.SecondhandPriceDropSubscriptionService.class);
        var due = priceSubscriptions.due(100);
        var now = application.getBean(com.feige.v2.kernel.time.TimeProvider.class).now();
        var dbCandidate = jdbc.queryForMap("SELECT BIN_TO_UUID(id) AS id, BIN_TO_UUID(subscriber_id) AS subscriber_id,"
                + " subscribed_price_minor, expires_at, next_check_at"
                + " FROM secondhand_price_drop_subscription WHERE tenant_id=? AND listing_id=UUID_TO_BIN(?)",
                SCHOOL, listing);
        int databaseDue = jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_price_drop_subscription"
                + " WHERE tenant_id=? AND listing_id=UUID_TO_BIN(?) AND next_check_at<=UTC_TIMESTAMP(6)",
                Integer.class, SCHOOL, listing);
        assertThat(due).as("Java now %s, MySQL UTC now %s, SQL due rows %s, row %s", now,
                jdbc.queryForObject("SELECT UTC_TIMESTAMP(6)", java.time.LocalDateTime.class), databaseDue, dbCandidate)
                .hasSize(1);
        var candidate = due.getFirst();
        assertThat(candidate.listingId().value()).isEqualTo(listing);
        assertThat(candidate.subscriberId().value()).isEqualTo(actors.verifiedBuyer.accountId);
        assertThat(candidate.id().value()).isEqualTo(dbCandidate.get("id"));
        assertThat(candidate.nextCheckAt()).isBeforeOrEqualTo(now);
        assertThat(dbCandidate.get("subscriber_id")).isEqualTo(actors.verifiedBuyer.accountId);
        priceSubscriptions.dispatch(candidate, (accountId, schoolId) ->
                application.getBean(com.feige.v2.identity.application.TenantApplicationService.class)
                        .currentMemberForWrite(accountId, schoolId));
        worker.dispatch();
        assertThat(priceNotifications(actors.verifiedBuyer, listing,
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED)).isEqualTo(1);
        assertThat(priceNotifications(actors.verifiedBuyer, listing,
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.WANT_PRICE_DROPPED)).isZero();
        assertThat(priceNotifications(actors.unverifiedBuyer, listing,
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.PRICE_DROP_SUBSCRIBED)).isZero();
        assertThat(priceNotifications(actors.unverifiedBuyer, listing,
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.WANT_PRICE_DROPPED)).isZero();
        assertThat(actors.verifiedBuyer.get(subscription).body().required("subscribed").asBoolean()).isFalse();
    }

    private void setPriceDropNoticesEnabled(boolean enabled) {
        Response current = policyAdmin.get("/api/v2/admin/secondhand/settings");
        ObjectNode update = secondhandSettingsUpdate(current, "验收商品降价提醒总开关");
        ((ObjectNode) update.required("operational")).put("priceDropNoticeEnabled", enabled);
        Response saved = policyAdmin.putWith("/api/v2/admin/secondhand/settings",
                newKey("dm-price-drop-notices"), update);
        assertThat(saved.status()).as("change school price-drop notifications: %s", saved.body()).isEqualTo(200);
        assertThat(saved.body().path("operational").path("priceDropNoticeEnabled").asBoolean()).isEqualTo(enabled);
    }

    private int priceNotifications(Session recipient, String listing, String kind) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? AND kind=?"
                        + " AND target_id=UUID_TO_BIN(?) AND recipient_id=UUID_TO_BIN(?)", Integer.class,
                SCHOOL, kind, listing, recipient.accountId);
    }

    @Test
    void schoolConsultationFollowUpCooldownSerializesNewSendsAndKeepsRetriesIdempotent() throws Exception {
        OpenActors actors = openActors();
        var allow = new Columns("ALLOW", "ALLOW");
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, allow,
                BusinessAction.SECONDHAND_DM_OPEN, allow, BusinessAction.SECONDHAND_DM_SEND, allow,
                BusinessAction.SECONDHAND_DM_RECEIVE, allow, BusinessAction.SECONDHAND_DM_HISTORY, allow));
        String product = createListing(actors.verifiedSeller, "consultation-cooldown-product");
        String conversation = conversationId(inquire(actors.verifiedBuyer, product));
        String otherProduct = createListing(actors.verifiedSeller, "consultation-cooldown-other-product");
        String otherConversation = conversationId(inquire(actors.verifiedBuyer, otherProduct));

        saveConsultationCooldown(600);
        saveConsultationCooldown(null);
        String messages = "/api/v2/dm/conversations/" + conversation + "/messages";
        var first = textMessage("consultation-first");
        var second = textMessage("consultation-second");
        var competition = List.of(first, second).stream().map(message ->
                java.util.concurrent.CompletableFuture.supplyAsync(() -> actors.verifiedBuyer.postWith(messages,
                        message.required("clientMessageId").asText(), message))).toList();
        var results = competition.stream().map(java.util.concurrent.CompletableFuture::join).toList();
        assertThat(results).extracting(Response::status).containsExactlyInAnyOrder(201, 429);
        int winner = results.getFirst().status() == 201 ? 0 : 1;
        Response denied = results.get(1 - winner);
        assertThat(denied.code()).isEqualTo("RATE_LIMITED");
        assertThat(denied.body().path("details").path("retryAfterSeconds").asInt()).isBetween(1, 600);
        assertThat(denied.raw().headers().firstValue("Retry-After")).contains(
                denied.body().path("details").path("retryAfterSeconds").asText());

        var accepted = List.of(first, second).get(winner);
        Response replay = actors.verifiedBuyer.postWith(messages, accepted.required("clientMessageId").asText(), accepted);
        assertSent(replay, conversation);
        assertThat(replay.body().required("id")).isEqualTo(results.get(winner).body().required("id"));
        assertThat(actors.verifiedBuyer.get(messages).body().required("items").size()).isEqualTo(1);
        WebSocket ws = socket(actors.verifiedBuyer);
        try {
            String wsId = com.feige.v2.kernel.id.PublicId.random().value();
            ws.sendText(chatSend(conversation, wsId, "consultation follow-up over WebSocket").toString(), true)
                    .get(5, TimeUnit.SECONDS);
            JsonNode wsDenied = nextFrame("chat.error", 10);
            assertThat(wsDenied.path("clientMessageId").asText()).isEqualTo(wsId);
            assertThat(wsDenied.path("code").asText()).isEqualTo("RATE_LIMITED");
            assertThat(wsDenied.path("details").path("scope").asText()).isEqualTo("secondhand.consultation.follow_up");
            assertThat(wsDenied.path("details").path("retryAfterSeconds").asInt()).isBetween(1, 600);
        } finally {
            ws.abort();
        }
        assertThat(actors.verifiedBuyer.get(messages).body().required("items").size()).isEqualTo(1);
        assertSent(send(actors.verifiedBuyer, otherConversation, "other listing conversation", ""), otherConversation);
        assertSent(send(actors.verifiedSeller, conversation, "seller reply", ""), conversation);

        var blocked = List.of(first, second).get(1 - winner);
        assertSent(actors.verifiedBuyer.postWith(messages, blocked.required("clientMessageId").asText(), blocked),
                conversation);
        assertThat(send(actors.verifiedBuyer, conversation, "another follow-up", "").status()).isEqualTo(429);

        saveConsultationCooldown(0);
        assertSent(send(actors.verifiedBuyer, conversation, "after disabling", ""), conversation);
    }

    @Test
    void schoolFirstContactLimitCountsOnlyTheFirstSuccessfulSendAcrossListings() {
        OpenActors actors = openActors();
        var allow = new Columns("ALLOW", "ALLOW");
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, allow,
                BusinessAction.SECONDHAND_DM_OPEN, allow, BusinessAction.SECONDHAND_DM_SEND, allow,
                BusinessAction.SECONDHAND_DM_RECEIVE, allow, BusinessAction.SECONDHAND_DM_HISTORY, allow));
        String first = createListing(actors.verifiedSeller, "first-contact-first-listing");
        String second = createListing(actors.verifiedSeller, "first-contact-second-listing");
        String ordered = createListing(actors.verifiedSeller, "first-contact-ordered-listing");

        previousFirstContactLimit = saveFirstContactLimit(1);

        String firstThread = conversationId(inquire(actors.verifiedBuyer, first));
        String secondThread = conversationId(inquire(actors.verifiedBuyer, second));
        ObjectNode missingReply = textMessage("invalid reply with no quota consumption")
                .put("replyToMessageId", com.feige.v2.kernel.id.PublicId.random().value());
        Response failedSend = actors.verifiedBuyer.post("/api/v2/dm/conversations/" + firstThread + "/messages", missingReply);
        assertThat(failedSend.status()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_dm_first_contact_rate"
                + " WHERE tenant_id=? AND buyer_id=UUID_TO_BIN(?)", Integer.class, SCHOOL, actors.verifiedBuyer.accountId))
                .isZero();
        var attempts = List.of(firstThread, secondThread).stream().map(thread ->
                java.util.concurrent.CompletableFuture.supplyAsync(() -> send(actors.verifiedBuyer, thread,
                        "first message to listing seller", ""))).toList();
        var outcomes = attempts.stream().map(java.util.concurrent.CompletableFuture::join).toList();
        assertThat(outcomes).extracting(Response::status).containsExactlyInAnyOrder(201, 429);
        int allowed = outcomes.getFirst().status() == 201 ? 0 : 1;
        assertThat(outcomes.get(1 - allowed).body().path("details").path("scope").asText())
                .isEqualTo("secondhand.consultation.first_contact");
        String allowedThread = List.of(firstThread, secondThread).get(allowed);
        String untouchedThread = List.of(firstThread, secondThread).get(1 - allowed);
        assertSent(send(actors.verifiedBuyer, allowedThread, "existing consultation", ""), allowedThread);
        assertThat(actors.verifiedBuyer.get("/api/v2/dm/conversations/" + untouchedThread + "/messages")
                .body().required("items").size()).isZero();

        String orderedThread = conversationId(inquire(actors.verifiedBuyer, ordered));
        Response order = actors.verifiedBuyer.post("/api/v2/secondhand/orders", body().put("listingId", ordered)
                .put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(order.status()).as("place order after exhausting consultation quota: %s", order.body()).isEqualTo(201);
        assertSent(actors.verifiedBuyer.post("/api/v2/dm/conversations/" + orderedThread + "/messages",
                textMessage("order-specific communication").put("orderId", order.body().required("id").asText())), orderedThread);

        String anotherBuyerThread = conversationId(inquire(actors.unverifiedBuyer, first));
        assertSent(send(actors.unverifiedBuyer, anotherBuyerThread, "different buyer", ""), anotherBuyerThread);
        int changed = jdbc.update("UPDATE secondhand_dm_first_contact_rate SET bucket_day=DATE_SUB(bucket_day, INTERVAL 1 DAY)"
                + " WHERE tenant_id=? AND buyer_id=UUID_TO_BIN(?)", SCHOOL, actors.verifiedBuyer.accountId);
        assertThat(changed).isEqualTo(1);
        assertSent(send(actors.verifiedBuyer, untouchedThread, "new day first contact", ""), untouchedThread);
    }

    private int saveFirstContactLimit(int limit) {
        Response baseline = policyAdmin.get(SETTINGS);
        ObjectNode update = secondhandSettingsUpdate(baseline, "设置商品初次咨询日上限");
        ((ObjectNode) update.required("imRetention")).put("consultationFirstContactDailyLimit", limit);
        Response saved = policyAdmin.putWith(SETTINGS, newKey("dm-first-contact-limit"), update);
        assertThat(saved.status()).as("save school first contact limit: %s", saved.body()).isEqualTo(200);
        assertThat(saved.body().required("imRetention").required("consultationFirstContactDailyLimit").asInt())
                .isEqualTo(limit);
        return baseline.body().required("imRetention").required("consultationFirstContactDailyLimit").asInt();
    }

    private void saveConsultationCooldown(Integer seconds) {
        Response baseline = policyAdmin.get(SETTINGS);
        ObjectNode update = secondhandSettingsUpdate(baseline, "配置商品咨询催问间隔");
        ObjectNode im = (ObjectNode) update.required("imRetention");
        if (seconds == null) {
            im.remove("consultationFollowUpCooldownSeconds");
        } else {
            im.put("consultationFollowUpCooldownSeconds", seconds);
        }
        Response saved = policyAdmin.putWith(SETTINGS, newKey("dm-consultation-cooldown"), update);
        assertThat(saved.status()).as("save school consultation cooldown: %s", saved.body()).isEqualTo(200);
        assertThat(saved.body().required("imRetention").required("consultationFollowUpCooldownSeconds").asInt())
                .isEqualTo(seconds == null ? baseline.body().required("imRetention")
                        .required("consultationFollowUpCooldownSeconds").asInt() : seconds);
    }

    private ObjectNode textMessage(String text) {
        return body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                .put("kind", "TEXT").put("body", text);
    }

    @Test
    void secondhandDmOpenAllowsAndDeniesTheCertifiedColumnWithoutSideEffects() {
        OpenActors actors = openActors();
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "ALLOW")));
        String firstListing = createListing(actors.verifiedSeller, "verified-open-allow-listing");
        String deniedListing = createListing(actors.verifiedSeller, "verified-open-deny-listing");

        setActions(Map.of(BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "DENY")));
        long conversationsBefore = conversationCount();
        long linksBefore = listingLinkCount();
        assertDenied(() -> inquire(actors.verifiedBuyer, firstListing), "secondhand.dm.open");
        assertThat(conversationCount()).isEqualTo(conversationsBefore);
        assertThat(listingLinkCount()).isEqualTo(linksBefore);
        setActions(Map.of(BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW")));
        Response allowed = inquire(actors.verifiedBuyer, firstListing);
        assertCreatedConsultation(allowed, firstListing);
        long afterAllowed = conversationCount();
        long afterLinks = listingLinkCount();
        setActions(Map.of(BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "DENY")));
        assertDenied(() -> inquire(actors.verifiedBuyer, deniedListing), "secondhand.dm.open");
        assertThat(conversationCount()).isEqualTo(afterAllowed);
        assertThat(listingLinkCount()).isEqualTo(afterLinks);
    }

    @Test
    void secondhandConsultationOpenUsesPublishedIdentityActionPolicy() {
        OpenActors actors = openActors();
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "ALLOW")));
        String unverifiedSellerListing = createListing(actors.unverifiedSeller, "unverified-hard-gate-listing");
        String verifiedSellerListing = createListing(actors.verifiedSeller, "verified-hard-gate-listing");

        setActions(Map.of(BusinessAction.SECONDHAND_DM_OPEN, new Columns("DENY", "ALLOW")));
        DmSnapshot beforeUnverifiedBuyer = snapshot();
        Response deniedUnverifiedBuyer = inquire(actors.unverifiedBuyer, verifiedSellerListing);
        assertDenied(() -> deniedUnverifiedBuyer, "secondhand.dm.open");
        assertThat(snapshot()).isEqualTo(beforeUnverifiedBuyer);

        setActions(Map.of(BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW")));
        beforeUnverifiedBuyer = snapshot();
        Response unverifiedBuyer = inquire(actors.unverifiedBuyer, verifiedSellerListing);
        assertCreatedConsultation(unverifiedBuyer, verifiedSellerListing);
        assertThat(snapshot()).isNotEqualTo(beforeUnverifiedBuyer);

        DmSnapshot beforeUnverifiedBuyerListingId = snapshot();
        Response unverifiedSellerOrder = actors.verifiedBuyer.post("/api/v2/secondhand/orders", body()
                .put("listingId", unverifiedSellerListing).put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(unverifiedSellerOrder.status()).as("seed order party for listingId branch: %s",
                unverifiedSellerOrder.body()).isEqualTo(201);
        beforeUnverifiedBuyerListingId = snapshot();
        Response unverifiedSellerListingId = openListingConversation(actors.unverifiedSeller,
                actors.verifiedBuyer.accountId, unverifiedSellerListing, "hard-gate-listing-id-seller");
        assertThat(unverifiedSellerListingId.status()).as("listingId branch follows published action policy: %s",
                unverifiedSellerListingId.body()).isEqualTo(201);
        assertThat(unverifiedSellerListingId.body().required("listingId").asText()).isEqualTo(unverifiedSellerListing);
        assertThat(snapshot()).isNotEqualTo(beforeUnverifiedBuyerListingId);
        DmSnapshot beforeUnverifiedSeller = snapshot();
        Response unverifiedSeller = inquire(actors.verifiedBuyer, unverifiedSellerListing);
        assertCreatedConsultation(unverifiedSeller, unverifiedSellerListing);
        assertThat(snapshot()).isEqualTo(beforeUnverifiedSeller);
    }

    @Test
    void secondhandDmOpenListingIdBranchIsBoundAndIdempotent() {
        OpenActors actors = openActors();
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "ALLOW")));
        String listingId = createListing(actors.verifiedSeller, "listing-id-open-idempotency");
        Response order = actors.verifiedBuyer.post("/api/v2/secondhand/orders", body()
                .put("listingId", listingId).put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(order.status()).as("seed order party for listingId branch: %s", order.body()).isEqualTo(201);

        long beforeConversations = conversationCount();
        long beforeLinks = listingLinkCount();
        String idempotencyKey = "task11i-listing-open-" + randomHex(8);
        Response first = openListingConversation(actors.verifiedBuyer, actors.verifiedSeller.accountId,
                listingId, idempotencyKey);
        assertThat(first.status()).as("open listingId conversation: %s", first.body()).isEqualTo(201);
        String conversationId = first.body().required("id").asText();
        assertThat(first.body().path("listingId").asText()).isEqualTo(listingId);
        Response replay = openListingConversation(actors.verifiedBuyer, actors.verifiedSeller.accountId,
                listingId, idempotencyKey);
        assertThat(replay.status()).as("same listing open idempotency key: %s", replay.body()).isEqualTo(201);
        assertThat(replay.body().required("id").asText()).isEqualTo(conversationId);
        assertThat(replay.body().path("listingId").asText()).isEqualTo(listingId);
        assertThat(conversationCount()).isEqualTo(beforeConversations + 1);
        assertThat(listingLinkCount()).isEqualTo(beforeLinks + 1);
        assertThat(conversationListing(conversationId)).isEqualTo(listingId);

        String deniedListing = createListing(actors.verifiedSeller, "listing-id-open-deny");
        Response deniedOrder = actors.verifiedBuyer.post("/api/v2/secondhand/orders", body()
                .put("listingId", deniedListing).put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(deniedOrder.status()).as("seed order party for denied listingId branch: %s",
                deniedOrder.body()).isEqualTo(201);
        setActions(Map.of(BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "DENY")));
        assertDenied(() -> openListingConversation(actors.verifiedSeller, actors.verifiedBuyer.accountId,
                deniedListing, "task11i-listing-denied-" + randomHex(8)), "secondhand.dm.open");
    }

    @Test
    void secondhandDmSendUsesConsultationActionForCertifiedParticipants() {
        OpenActors actors = openActors();
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "ALLOW")));
        String verifiedListing = createListing(actors.verifiedSeller, "verified-send-listing");
        String verifiedConversation = conversationId(inquire(actors.verifiedBuyer, verifiedListing));

        setActions(Map.of(BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "DENY")));
        assertDenied(() -> send(actors.verifiedBuyer, verifiedConversation, "denied consultation", ""),
                "secondhand.dm.send");
        setActions(Map.of(BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW")));
        assertSent(send(actors.verifiedBuyer, verifiedConversation, "verified consultation allowed", ""), verifiedConversation);
    }

    @Test
    void secondhandDmSendWebSocketUsesTheConsultationAction() throws Exception {
        OpenActors actors = openActors();
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "ALLOW")));
        String listing = createListing(actors.verifiedSeller, "verified-ws-send-listing");
        String conversation = conversationId(inquire(actors.verifiedBuyer, listing));
        WebSocket ws = socket(actors.verifiedBuyer);
        try {
            setActions(Map.of(BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "DENY")));
            DmSnapshot beforeDenied = snapshot();
            String deniedClientId = com.feige.v2.kernel.id.PublicId.random().value();
            ws.sendText(chatSend(conversation, deniedClientId, "consultation WS denied").toString(), true)
                    .get(5, TimeUnit.SECONDS);
            JsonNode denied = nextFrame("chat.error", 10);
            assertThat(denied.path("clientMessageId").asText()).isEqualTo(deniedClientId);
            assertThat(denied.path("code").asText()).isEqualTo("SCHOOL_ACTION_DENIED");
            assertThat(denied.path("details").path("action").asText()).isEqualTo("secondhand.dm.send");
            assertThat(snapshot()).isEqualTo(beforeDenied);

            setActions(Map.of(BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW")));
            String allowedClientId = com.feige.v2.kernel.id.PublicId.random().value();
            ws.sendText(chatSend(conversation, allowedClientId, "consultation WS allowed").toString(), true)
                    .get(5, TimeUnit.SECONDS);
            JsonNode allowed = nextFrame("chat.ack", 10);
            assertThat(allowed.path("clientMessageId").asText()).isEqualTo(allowedClientId);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND id=UUID_TO_BIN(?) "
                            + "AND conversation_id=UUID_TO_BIN(?)", Integer.class, SCHOOL,
                    allowed.path("messageId").asText(), conversation)).isOne();
        } finally {
            ws.abort();
        }
    }

    @Test
    void secondhandDmReceiveIsEvaluatedForRecipientBeforeMessageAndNoticeWrites() throws Exception {
        OpenActors actors = openActors();
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "ALLOW")));
        String verifiedListing = createListing(actors.verifiedSeller, "verified-receive-listing");
        String verifiedConversation = conversationId(inquire(actors.verifiedBuyer, verifiedListing));
        String backlog = "verified offline consultation " + randomHex(5);
        Response pending = send(actors.verifiedSeller, verifiedConversation, backlog, "");
        assertSent(pending, verifiedConversation);
        String pendingId = pending.body().required("id").asText();
        assertMessagePendingDelivery(pendingId);

        setActions(Map.of(BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "DENY")));
        WebSocket verifiedSocket = socket(actors.verifiedBuyer);
        try {
            DmSnapshot pendingFacts = snapshot();
            long unreadBeforeReconnect = unreadMessages(actors.verifiedBuyer, verifiedConversation);
            assertNoChatMessage(verifiedConversation, 1800);
            assertThat(snapshot()).isEqualTo(pendingFacts);
            assertThat(unreadMessages(actors.verifiedBuyer, verifiedConversation)).isEqualTo(unreadBeforeReconnect);
            assertMessagePendingDelivery(pendingId);
        } finally {
            verifiedSocket.abort();
        }
        assertRecipientDenied(() -> send(actors.verifiedBuyer, verifiedConversation,
                "must not persist for denied verified recipient", ""), "secondhand.dm.receive");
        setActions(Map.of(BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "ALLOW")));
        assertSent(send(actors.verifiedBuyer, verifiedConversation, "allowed for verified recipient", ""),
                verifiedConversation);
    }

    @Test
    void secondhandDmHistoryDenialRedactsThreadInboxAndUnreadSummary() {
        OpenActors actors = openActors();
        setActions(Map.of(
                BusinessAction.SECONDHAND_LISTING_PUBLISH, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_OPEN, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_SEND, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_RECEIVE, new Columns("ALLOW", "ALLOW"),
                BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "ALLOW")));
        String verifiedListing = createListing(actors.verifiedSeller, "verified-history-listing");
        String verifiedConversation = conversationId(inquire(actors.verifiedBuyer, verifiedListing));
        String verifiedSecret = "verified-history-secret-" + randomHex(5);
        assertSent(send(actors.verifiedSeller, verifiedConversation, verifiedSecret, ""), verifiedConversation);

        setActions(Map.of(BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "DENY")));
        assertThreadDenied(actors.verifiedBuyer, verifiedConversation, verifiedSecret);

        setActions(Map.of(BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "ALLOW")));
        Response verifiedPage = actors.verifiedBuyer.get("/api/v2/dm/conversations/" + verifiedConversation + "/messages");
        assertThat(verifiedPage.status()).as("verified consultation history ALLOW: %s", verifiedPage.body()).isEqualTo(200);
        assertThat(verifiedPage.body().toString()).contains(verifiedSecret);
    }

    @Test
    void expiredListingHistoryFollowsTheOrderAndExactConversationReadBoundaries() {
        OpenActors actors = openActors();
        var allow = new Columns("ALLOW", "ALLOW");
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_PUBLISH, allow,
                BusinessAction.SECONDHAND_LISTING_DETAIL, allow, BusinessAction.SECONDHAND_ORDER_PLACE, allow,
                BusinessAction.SECONDHAND_DM_OPEN, allow, BusinessAction.SECONDHAND_DM_HISTORY, allow,
                BusinessAction.SECONDHAND_DM_RECEIVE, allow, BusinessAction.DM_OPEN, allow,
                BusinessAction.DM_REQUEST_RECEIVE, allow));
        String title = "expired-consultation-" + randomHex(8);
        String listing = createListing(actors.verifiedSeller, title);
        String conversation = conversationId(inquire(actors.verifiedBuyer, listing));
        Response forum = actors.verifiedBuyer.post("/api/v2/dm/conversations", body()
                .put("peerUserId", actors.verifiedSeller.accountId).put("source", "PROFILE"));
        assertThat(forum.status()).as("open generic DM: %s", forum.body()).isEqualTo(201);
        Response order = actors.verifiedBuyer.post("/api/v2/secondhand/orders", body().put("listingId", listing)
                .put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(order.status()).as("place order: %s", order.body()).isEqualTo(201);
        String orderPath = "/api/v2/secondhand/orders/" + order.body().required("id").asText();
        assertThat(actors.verifiedBuyer.post(orderPath + "/cancel", body()).status()).isEqualTo(200);

        String conversationPath = "/api/v2/dm/conversations/" + conversation;
        Response current = actors.verifiedBuyer.get(conversationPath);
        assertThat(current.body().path("listingId").asText()).as("current consultation binding: %s", current.body())
                .isEqualTo(listing);
        assertThat(current.body().has("listingHistory")).isFalse();
        assertThat(current.body().has("historyRestriction")).isFalse();
        assertThat(jdbc.update("UPDATE secondhand_listing SET state='REMOVED', sale_expired_at=UTC_TIMESTAMP(6) "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, listing)).isEqualTo(1);
        setActions(Map.of(BusinessAction.SECONDHAND_LISTING_DETAIL, new Columns("DENY", "DENY")));

        assertDenied(() -> actors.verifiedBuyer.get("/api/v2/secondhand/listings/" + listing),
                "secondhand.listing.detail");
        Response history = actors.verifiedBuyer.get(conversationPath);
        assertThat(history.status()).isEqualTo(200);
        assertThat(history.body().path("listingHistory")).as("authorized conversation detail: %s", history.body())
                .isEqualTo(body().put("title", title)
                .put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(actors.verifiedSeller.get(conversationPath).body().path("listingHistory"))
                .isEqualTo(history.body().path("listingHistory"));
        assertThat(actors.verifiedBuyer.get(orderPath).body().path("listingTitle").asText()).isEqualTo(title);
        assertThat(actors.unverifiedBuyer.get(orderPath).status()).isEqualTo(403);
        assertThat(actors.unverifiedBuyer.get(conversationPath).status()).isEqualTo(403);
        Session otherCampus = registerAndLogin(SCHOOL + 1);
        assertThat(otherCampus.get(conversationPath).status()).isIn(403, 404);
        assertThat(otherCampus.get(orderPath).status()).isEqualTo(404);
        assertThat(actors.verifiedBuyer.get("/api/v2/dm/conversations/" + forum.body().required("id").asText())
                .body().has("listingHistory")).isFalse();

        setActions(Map.of(BusinessAction.SECONDHAND_DM_HISTORY, new Columns("ALLOW", "DENY")));
        Response restricted = actors.verifiedBuyer.get(conversationPath);
        assertThat(restricted.status()).isEqualTo(200);
        assertThat(restricted.body().path("historyRestriction").path("action").asText())
                .isEqualTo("secondhand.dm.history");
        assertThat(restricted.body().has("listingHistory")).isFalse();
        assertThat(actors.verifiedBuyer.get(orderPath).body().path("listingTitle").asText()).isEqualTo(title);

        setActions(Map.of(BusinessAction.SECONDHAND_DM_HISTORY, allow,
                BusinessAction.SECONDHAND_LISTING_DETAIL, allow));
        String listingPath = "/api/v2/secondhand/listings/" + listing;
        Response expired = actors.verifiedBuyer.get(listingPath);
        assertThat(expired.status()).isEqualTo(200);
        String adminPath = "/api/v2/admin/secondhand/listings/" + listing + "/takedown";
        String reason = "核实为平台禁售物品";
        long version = expired.body().required("version").asLong();
        ObjectNode decision = body().put("reason", reason).put("expectedVersion", version);
        assertThat(actors.verifiedBuyer.post(adminPath, decision).status()).isEqualTo(403);
        Response stale = policyAdmin.post(adminPath, decision.deepCopy().put("expectedVersion", version + 1));
        assertThat(stale.status()).as("stale takedown: %s", stale.body()).isEqualTo(409);
        String key = "expired-takedown-" + randomHex(8);
        Response takenDown = policyAdmin.postWith(adminPath, key, decision);
        assertThat(takenDown.status()).as("admin takedown: %s", takenDown.body()).isEqualTo(200);
        assertThat(takenDown.body().required("saleExpiredAt")).isEqualTo(expired.body().required("saleExpiredAt"));
        assertThat(takenDown.body().required("takedownAt").asText()).isNotBlank();
        Response replay = policyAdmin.postWith(adminPath, key, decision);
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(takenDown.body());
        assertThat(actors.verifiedBuyer.get(listingPath).status()).isEqualTo(403);
        Response sellerView = actors.verifiedSeller.get(listingPath);
        assertThat(sellerView.status()).isEqualTo(200);
        assertThat(sellerView.body().required("takedownAt").asText()).isNotBlank();
        assertThat(sellerView.body().required("stockRemaining").asInt()).isZero();
        assertThat(actors.verifiedSeller.post(listingPath + "/relist", body()).status()).isEqualTo(409);
        assertThat(actors.verifiedBuyer.get(conversationPath).body().has("listingHistory")).isFalse();
        assertThat(actors.verifiedBuyer.get(orderPath).body().path("listingTitle").asText()).isEqualTo(title);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM secondhand_listing_review"
                + " WHERE listing_id=UUID_TO_BIN(?) AND decision='TAKEDOWN'", Integer.class, listing)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_audit"
                + " WHERE tenant_id=? AND target_type='secondhand_listing' AND target_id=?"
                + " AND action='SECONDHAND_LISTING_REVIEW' AND reason=?", Integer.class, SCHOOL, listing, reason))
                .isEqualTo(2);
    }

    private OpenActors openActors() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11i enable action matrix", policyCodes);
        Session unverifiedBuyer = registerAndLogin(SCHOOL);
        Session unverifiedSeller = registerAndLogin(SCHOOL);
        Session verifiedBuyer = registerAndLogin(SCHOOL);
        Session verifiedSeller = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedBuyer, policyAdmin, policyCodes);
        submitAndApproveVerification(verifiedSeller, policyAdmin, policyCodes);
        return new OpenActors(unverifiedBuyer, unverifiedSeller, verifiedBuyer, verifiedSeller);
    }

    private String createListing(Session seller, String marker) {
        Response response = seller.post("/api/v2/secondhand/listings", body().put("title", marker)
                .put("description", "商品咨询动作矩阵测试商品")
                .put("conditionLevel", "GOOD").put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(response.status()).as("publish listing %s: %s", marker, response.body()).isEqualTo(201);
        return response.body().required("id").asText();
    }

    private Response inquire(Session buyer, String listingId) {
        return buyer.post("/api/v2/secondhand/listings/" + listingId + "/inquire", body());
    }

    private Response openListingConversation(Session buyer, String sellerId, String listingId, String key) {
        return buyer.postWith("/api/v2/dm/conversations", key, body().put("peerUserId", sellerId)
                .put("source", "LISTING").put("listingId", listingId));
    }

    private void assertCreatedConsultation(Response response, String listingId) {
        assertThat(response.status()).as("inquire listing %s: %s", listingId, response.body()).isEqualTo(201);
        String conversationId = response.body().required("conversationId").asText();
        assertThat(conversationListing(conversationId)).isEqualTo(listingId);
    }

    private String conversationId(Response response) {
        assertThat(response.status()).as("open consultation: %s", response.body()).isEqualTo(201);
        return response.body().required("conversationId").asText();
    }

    private Response send(Session sender, String conversationId, String text, String unused) {
        ObjectNode request = body().put("clientMessageId", com.feige.v2.kernel.id.PublicId.random().value())
                .put("kind", "TEXT").put("body", text);
        return sender.post("/api/v2/dm/conversations/" + conversationId + "/messages", request);
    }

    private void assertSent(Response response, String conversationId) {
        assertThat(response.status()).as("send consultation message: %s", response.body()).isEqualTo(201);
        assertThat(response.body().path("conversationId").asText()).isEqualTo(conversationId);
    }

    private WebSocket socket(Session session) throws Exception {
        return client.newWebSocketBuilder().subprotocols(session.accessToken)
                .buildAsync(URI.create("ws://localhost:" + serverPort + "/api/v2/ws/chat"), new WebSocket.Listener() {
                    private final StringBuilder fragments = new StringBuilder();

                    @Override
                    public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket, CharSequence data,
                                                                          boolean last) {
                        fragments.append(data);
                        if (last) {
                            receivedFrames.add(fragments.toString());
                            fragments.setLength(0);
                        }
                        webSocket.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);
    }

    private void assertNoChatMessage(String conversationId, long timeoutMillis) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() < deadline) {
            String frame = receivedFrames.poll();
            if (frame == null) {
                Thread.sleep(25);
                continue;
            }
            JsonNode node = json.readTree(frame);
            assertThat("chat.message".equals(node.path("type").asText())
                    && conversationId.equals(node.path("message").path("conversationId").asText()))
                    .as("DENY must not replay a pending consultation frame: %s", node).isFalse();
        }
    }

    private JsonNode nextFrame(String type, int timeoutSeconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadline) {
            String frame = receivedFrames.poll();
            if (frame == null) {
                Thread.sleep(25);
                continue;
            }
            JsonNode node = json.readTree(frame);
            if (type.equals(node.path("type").asText())) return node;
        }
        throw new AssertionError("timed out waiting for " + type + " WebSocket frame");
    }

    private ObjectNode chatSend(String conversationId, String clientMessageId, String text) {
        return body().put("type", "chat.send").put("conversationId", conversationId)
                .put("clientMessageId", clientMessageId).put("body", text);
    }

    private void assertMessagePendingDelivery(String messageId) {
        assertThat(jdbc.queryForObject("SELECT delivered_at IS NULL FROM direct_message WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                Boolean.class, SCHOOL, messageId)).isTrue();
    }

    private long unreadMessages(Session recipient, String conversationId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND conversation_id=UUID_TO_BIN(?) "
                        + "AND sender_id<>UUID_TO_BIN(?) AND read_at IS NULL AND recalled_at IS NULL",
                Long.class, SCHOOL, conversationId, recipient.accountId);
    }

    private void assertThreadDenied(Session viewer, String conversationId, String secret) {
        assertDenied(() -> viewer.get("/api/v2/dm/conversations/" + conversationId + "/messages"),
                "secondhand.dm.history");
        assertDenied(() -> viewer.get("/api/v2/dm/conversations/" + conversationId + "/search?keyword=secret"),
                "secondhand.dm.history");
        Response detail = viewer.get("/api/v2/dm/conversations/" + conversationId);
        assertThat(detail.status()).as("history-restricted conversation metadata: %s", detail.body()).isEqualTo(200);
        assertThat(detail.body().path("historyRestriction").path("action").asText()).isEqualTo("secondhand.dm.history");
        assertThat(detail.body().toString()).doesNotContain(secret);
        Response inbox = viewer.get("/api/v2/dm/conversations");
        assertThat(inbox.status()).isEqualTo(200);
        assertThat(inbox.body().toString()).doesNotContain(secret);
        for (JsonNode row : inbox.body().path("items")) {
            if (!conversationId.equals(row.path("id").asText())) continue;
            assertThat(row.path("lastMessagePreview").isMissingNode() || row.path("lastMessagePreview").isNull()
                    || row.path("lastMessagePreview").asText().isBlank()).isTrue();
            assertThat(row.path("unreadCount").asLong()).isZero();
        }
        Response unread = viewer.get("/api/v2/dm/unread-summary");
        assertThat(unread.status()).isEqualTo(200);
        assertThat(unread.body().toString()).doesNotContain(secret);
        assertThat(unread.body().path("totalUnread").asLong()).isZero();
        assertThat(unread.body().path("unreadConversations").asLong()).isZero();
    }

    private void setActions(Map<BusinessAction, Columns> changes) {
        Response loaded = policyAdmin.get(workspacePath());
        assertThat(loaded.status()).isEqualTo(200);
        long version = loaded.body().required("policyVersion").asLong();
        long draftVersion = loaded.body().path("draft").path("version").asLong(0);
        JsonNode priorActions = loaded.body().path("current").path("proposal").path("actions");
        ObjectNode actions = priorActions.isObject() ? (ObjectNode) priorActions.deepCopy() : body();
        changes.forEach((action, columns) -> {
            ObjectNode row = actions.path(action.key).isObject() ? (ObjectNode) actions.path(action.key).deepCopy() : body();
            row.put("unverified", columns.unverified()).put("verified", columns.verified());
            actions.set(action.key, row);
        });
        ObjectNode proposal = (ObjectNode) loaded.body().path("current").path("proposal").deepCopy();
        proposal.put("mode", "OFF").put("studentVerificationEnabled", true);
        proposal.set("actions", actions);
        publishProposal(proposal, "Task11i consultation action update", version, draftVersion, loaded.body());
    }

    private void publishProposal(JsonNode proposal, String reason) {
        Response loaded = policyAdmin.get(workspacePath());
        assertThat(loaded.status()).isEqualTo(200);
        publishProposal(proposal, reason, loaded.body().required("policyVersion").asLong(),
                loaded.body().path("draft").path("version").asLong(0), loaded.body());
    }

    private void publishProposal(JsonNode proposal, String reason, long version, long draftVersion, JsonNode previous) {
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draftVersion).put("reason", reason)
                .put("mode", proposal.path("mode").asText("OFF"))
                .put("studentVerificationEnabled", proposal.path("studentVerificationEnabled").asBoolean(true));
        save.set("actions", proposal.path("actions").deepCopy());
        Response saved = policyAdmin.post(workspacePath(), save);
        assertThat(saved.status()).as("save action policy: %s", saved.body()).isEqualTo(200);
        Response published = policyAdmin.post(workspacePath(), body().put("operation", "PUBLISH")
                .put("expectedVersion", version).put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", reason).put("otpCode", policyCodes.next()));
        assertThat(published.status()).as("publish action policy: %s", published.body()).isEqualTo(200);
        Response effective = policyAdmin.get(workspacePath());
        assertThat(effective.status()).isEqualTo(200);
        assertThat(effective.body().path("policyVersion").asLong()).isEqualTo(published.body().path("policyVersion").asLong());
        assertThat(effective.body().path("current").path("proposal").path("actions")).isEqualTo(proposal.path("actions"));
        var expected = Arrays.stream(BusinessAction.values()).map(action -> action.key).collect(java.util.stream.Collectors.toSet());
        var actual = new HashSet<String>();
        for (JsonNode row : effective.body().path("actions")) actual.add(row.path("key").asText());
        assertThat(effective.body().path("actions")).hasSize(BusinessAction.values().length);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        for (BusinessAction action : changesFromProposal(previous, proposal)) {
            JsonNode row = findAction(effective.body().path("actions"), action.key);
            assertThat(row.path("unverified").path("outcome").asText()).isEqualTo(
                    "DENY".equals(proposal.path("actions").path(action.key).path("unverified").asText()) ? "DENIED" : "CONTINUE");
            assertThat(row.path("verified").path("outcome").asText()).isEqualTo(
                    "DENY".equals(proposal.path("actions").path(action.key).path("verified").asText()) ? "DENIED" : "CONTINUE");
        }
    }

    private List<BusinessAction> changesFromProposal(JsonNode previous, JsonNode proposal) {
        return Arrays.stream(BusinessAction.values()).filter(action ->
                !previous.path("current").path("proposal").path("actions").path(action.key)
                        .equals(proposal.path("actions").path(action.key))).toList();
    }

    private String workspacePath() { return "/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace"; }

    private void assertDenied(Supplier<Response> request, String action) {
        DmSnapshot before = snapshot();
        Response response = request.get();
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
        assertThat(snapshot()).as("%s denial must not create/alter consultation, messages, unread, notices, or outbox", action)
                .isEqualTo(before);
    }

    private void assertRecipientDenied(Supplier<Response> request, String action) {
        DmSnapshot before = snapshot();
        Response response = request.get();
        assertThat(response.status()).as("recipient %s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("CONTACT_UNAVAILABLE");
        assertThat(response.body().toString()).doesNotContain(action);
        assertThat(snapshot()).as("recipient %s denial must not persist or deliver", action).isEqualTo(before);
    }

    private record DmSnapshot(List<String> conversations, List<String> links, List<String> messages, long unread,
                              List<String> notifications, List<String> outbox) { }

    private DmSnapshot snapshot() {
        List<String> conversations = jdbc.query("SELECT CONCAT_WS('|',HEX(id),tenant_id,HEX(participant_a),HEX(participant_b),"
                        + "COALESCE(HEX(last_message_id),''),COALESCE(DATE_FORMAT(last_message_at,'%Y-%m-%dT%H:%i:%s.%f'),''),"
                        + "pending_request,request_hidden,COALESCE(HEX(opener_id),''),version) FROM conversation WHERE tenant_id=? ORDER BY id",
                (rs, row) -> rs.getString(1), SCHOOL);
        List<String> links = jdbc.query("SELECT CONCAT_WS('|',tenant_id,HEX(conversation_id),HEX(listing_id),created_at) "
                        + "FROM conversation_listing_link WHERE tenant_id=? ORDER BY conversation_id,listing_id",
                (rs, row) -> rs.getString(1), SCHOOL);
        List<String> messages = jdbc.query("SELECT CONCAT_WS('|',HEX(id),HEX(conversation_id),HEX(sender_id),client_message_id,"
                        + "COALESCE(DATE_FORMAT(delivered_at,'%Y-%m-%dT%H:%i:%s.%f'),''),COALESCE(DATE_FORMAT(read_at,'%Y-%m-%dT%H:%i:%s.%f'),''),"
                        + "COALESCE(DATE_FORMAT(recalled_at,'%Y-%m-%dT%H:%i:%s.%f'),''),COALESCE(SHA2(body_ciphertext,256),'')) "
                        + "FROM direct_message WHERE tenant_id=? ORDER BY id", (rs, row) -> rs.getString(1), SCHOOL);
        long unread = jdbc.queryForObject("SELECT COUNT(*) FROM direct_message WHERE tenant_id=? AND read_at IS NULL AND recalled_at IS NULL",
                Long.class, SCHOOL);
        List<String> notifications = jdbc.query("SELECT CONCAT_WS('|',HEX(id),HEX(recipient_id),dedupe_key,kind,masked,"
                        + "COALESCE(target_type,''),COALESCE(HEX(target_id),''),COALESCE(DATE_FORMAT(read_at,'%Y-%m-%dT%H:%i:%s.%f'),''),"
                        + "COALESCE(SHA2(title_ciphertext,256),''),COALESCE(SHA2(body_ciphertext,256),'')) FROM notification WHERE tenant_id=? ORDER BY id",
                (rs, row) -> rs.getString(1), SCHOOL);
        List<String> outbox = jdbc.query("SELECT CONCAT_WS('|',HEX(id),event_id,event_type,event_version,aggregate_type,aggregate_id,"
                        + "COALESCE(tenant_id,''),producer,queue_name,priority,payload_hash,status,attempts,COALESCE(lease_owner,''),version) "
                        + "FROM outbox_event WHERE tenant_id=? ORDER BY id", (rs, row) -> rs.getString(1), SCHOOL);
        return new DmSnapshot(conversations, links, messages, unread, notifications, outbox);
    }

    private long conversationCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM conversation WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private long listingLinkCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM conversation_listing_link WHERE tenant_id=?", Long.class, SCHOOL);
    }

    private String conversationListing(String conversationId) {
        return jdbc.queryForObject("SELECT BIN_TO_UUID(listing_id) FROM conversation_listing_link WHERE tenant_id=? AND conversation_id=UUID_TO_BIN(?)",
                String.class, SCHOOL, conversationId);
    }

    private JsonNode findAction(JsonNode rows, String key) {
        for (JsonNode row : rows) if (key.equals(row.path("key").asText())) return row;
        throw new AssertionError("missing action " + key);
    }

    private record Columns(String unverified, String verified) { }
    private record OpenActors(Session unverifiedBuyer, Session unverifiedSeller, Session verifiedBuyer, Session verifiedSeller) { }
}
