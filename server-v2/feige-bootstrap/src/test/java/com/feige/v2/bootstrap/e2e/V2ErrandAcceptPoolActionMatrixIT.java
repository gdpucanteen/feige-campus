package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Real HTTP/MySQL identity matrix for public errand-pool acceptance. */
class V2ErrandAcceptPoolActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7673L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11z-errand-accept-pool-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11z-errand-accept-pool-action-matrix");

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
        props.add("feige.v2.commerce.timeout.poll-interval", () -> "1h");
        props.add("feige.v2.commerce.settlement.poll-interval", () -> "1h");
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
        if (policyBaseline == null) return;
        Response current = policyAdmin.get(workspacePath());
        if (current.status() != 200 || current.body().path("current").path("proposal").equals(policyBaseline)) return;
        publishProposal(policyBaseline.deepCopy(), "Task11z restore previous access policy");
    }

    @Test
    void poolAcceptanceUsesIndependentIdentityColumnsAndPersistsOnlyAllowedAssignments() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11z enable errand accept pool action matrix", policyCodes);
        Session unverifiedRider = registerAndLogin(SCHOOL);
        Session verifiedRider = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedRider, policyAdmin, policyCodes);
        seedRiderProfile(unverifiedRider);
        seedRiderProfile(verifiedRider);
        Session publisher = registerAndLogin(SCHOOL);

        setActions(Map.of(BusinessAction.ERRAND_ACCEPT_POOL, new Columns("DENY", "ALLOW")));
        String unverifiedDeniedOrder = seedPaidOpenOrder(publisher);
        String verifiedAllowedOrder = seedPaidOpenOrder(publisher);
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> accept(unverifiedRider, unverifiedDeniedOrder), "errand.accept.pool");
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        assertOrderOpen(unverifiedDeniedOrder);
        assertAccepted(accept(verifiedRider, verifiedAllowedOrder), verifiedAllowedOrder, verifiedRider);

        setActions(Map.of(BusinessAction.ERRAND_ACCEPT_POOL, new Columns("ALLOW", "DENY")));
        String unverifiedAllowedOrder = seedPaidOpenOrder(publisher);
        String verifiedDeniedOrder = seedPaidOpenOrder(publisher);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> accept(verifiedRider, verifiedDeniedOrder), "errand.accept.pool");
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        assertOrderOpen(verifiedDeniedOrder);
        assertAccepted(accept(unverifiedRider, unverifiedAllowedOrder), unverifiedAllowedOrder, unverifiedRider);
    }

    @Test
    void openPoolReadUsesIndependentIdentityColumnsAndReturnsOnlySafeCards() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11ag enable errand pool read action matrix", policyCodes);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, policyAdmin, policyCodes);
        Session publisher = registerAndLogin(SCHOOL);

        setActions(Map.of(BusinessAction.ERRAND_POOL_READ, new Columns("DENY", "ALLOW")));
        String unverifiedHiddenOrder = seedPaidOpenOrder(publisher);
        String verifiedVisibleOrder = seedPaidOpenOrder(publisher);
        Facts beforeDeniedRead = facts();
        Response unverifiedDenied = unverified.get("/api/v2/errand/orders/open");
        assertActionDenied(() -> unverifiedDenied, "errand.pool.read");
        assertThat(unverifiedDenied.body().has("items")).isFalse();
        assertThat(facts()).as("denied pool read must not alter commerce facts").isEqualTo(beforeDeniedRead);
        Response verifiedPool = verified.get("/api/v2/errand/orders/open");
        assertPoolContains(verifiedPool, verifiedVisibleOrder);
        assertPoolContains(verifiedPool, unverifiedHiddenOrder);

        setActions(Map.of(BusinessAction.ERRAND_POOL_READ, new Columns("ALLOW", "DENY")));
        String unverifiedVisibleOrder = seedPaidOpenOrder(publisher);
        String verifiedHiddenOrder = seedPaidOpenOrder(publisher);
        Facts beforeSecondDeniedRead = facts();
        Response verifiedDenied = verified.get("/api/v2/errand/orders/open");
        assertActionDenied(() -> verifiedDenied, "errand.pool.read");
        assertThat(verifiedDenied.body().has("items")).isFalse();
        assertThat(facts()).as("denied pool read must not alter commerce facts").isEqualTo(beforeSecondDeniedRead);
        Response unverifiedPool = unverified.get("/api/v2/errand/orders/open");
        assertPoolContains(unverifiedPool, unverifiedVisibleOrder);
        assertPoolContains(unverifiedPool, verifiedHiddenOrder);
    }

    @Test
    void taskSearchUsesIndependentIdentityColumnsAndReturnsOnlySafeCards() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11ah enable errand search action matrix", policyCodes);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, policyAdmin, policyCodes);
        Session publisher = registerAndLogin(SCHOOL);

        setActions(Map.of(BusinessAction.ERRAND_SEARCH, new Columns("DENY", "ALLOW")));
        String searchToken = "matrix-search-" + randomHex(8);
        String unverifiedHiddenOrder = seedPaidOpenOrder(publisher, searchToken);
        String verifiedVisibleOrder = seedPaidOpenOrder(publisher, searchToken);
        Facts beforeDeniedSearch = facts();
        Response unverifiedDenied = unverified.get("/api/v2/errand/orders/search?q=" + searchToken);
        assertActionDenied(() -> unverifiedDenied, "errand.search");
        assertThat(unverifiedDenied.body().has("items")).isFalse();
        assertThat(facts()).as("denied search must not alter commerce facts").isEqualTo(beforeDeniedSearch);
        Response verifiedResults = verified.get("/api/v2/errand/orders/search?q=" + searchToken);
        assertPoolContains(verifiedResults, verifiedVisibleOrder);
        assertPoolContains(verifiedResults, unverifiedHiddenOrder);

        setActions(Map.of(BusinessAction.ERRAND_SEARCH, new Columns("ALLOW", "DENY")));
        String secondSearchToken = "matrix-search-" + randomHex(8);
        String unverifiedVisibleOrder = seedPaidOpenOrder(publisher, secondSearchToken);
        String verifiedHiddenOrder = seedPaidOpenOrder(publisher, secondSearchToken);
        Facts beforeVerifiedDeniedSearch = facts();
        Response verifiedDenied = verified.get("/api/v2/errand/orders/search?q=" + secondSearchToken);
        assertActionDenied(() -> verifiedDenied, "errand.search");
        assertThat(verifiedDenied.body().has("items")).isFalse();
        assertThat(facts()).as("denied search must not alter commerce facts").isEqualTo(beforeVerifiedDeniedSearch);
        Response unverifiedResults = unverified.get("/api/v2/errand/orders/search?q=" + secondSearchToken);
        assertPoolContains(unverifiedResults, unverifiedVisibleOrder);
        assertPoolContains(unverifiedResults, verifiedHiddenOrder);
    }

    private void assertPoolContains(Response response, String orderId) {
        assertThat(response.status()).as("read permitted errand pool: %s", response.body()).isEqualTo(200);
        JsonNode row = null;
        for (JsonNode item : response.body().path("items")) {
            if (orderId.equals(item.path("id").asText())) row = item;
        }
        assertThat(row).as("pool contains same-school open paid order %s", orderId).isNotNull();
        assertThat(row.has("dropoffLocation")).as("public pool card does not disclose receiver address").isFalse();
        assertThat(row.path("state").asText()).isEqualTo("PAID");
    }

    @Test
    void invitedAcceptanceUsesItsOwnIdentityColumnsAndRejectsWithoutChangingInviteOrOrderFacts() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11aa enable errand accept invite action matrix", policyCodes);
        Session unverifiedRider = registerAndLogin(SCHOOL);
        Session verifiedRider = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedRider, policyAdmin, policyCodes);
        seedRiderProfile(unverifiedRider);
        seedRiderProfile(verifiedRider);
        Session publisher = registerAndLogin(SCHOOL);

        setActions(Map.of(BusinessAction.ERRAND_ACCEPT_INVITE, new Columns("DENY", "ALLOW")));
        String unverifiedDeniedOrder = seedPaidOpenOrder(publisher);
        String verifiedAllowedOrder = seedPaidOpenOrder(publisher);
        invite(unverifiedDeniedOrder, unverifiedRider);
        invite(verifiedAllowedOrder, verifiedRider);
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> accept(unverifiedRider, unverifiedDeniedOrder), "errand.accept.invite");
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        assertOrderOpen(unverifiedDeniedOrder);
        assertInvitePending(unverifiedDeniedOrder, unverifiedRider);
        assertAccepted(accept(verifiedRider, verifiedAllowedOrder), verifiedAllowedOrder, verifiedRider);

        setActions(Map.of(BusinessAction.ERRAND_ACCEPT_INVITE, new Columns("ALLOW", "DENY")));
        String unverifiedAllowedOrder = seedPaidOpenOrder(publisher);
        String verifiedDeniedOrder = seedPaidOpenOrder(publisher);
        invite(unverifiedAllowedOrder, unverifiedRider);
        invite(verifiedDeniedOrder, verifiedRider);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> accept(verifiedRider, verifiedDeniedOrder), "errand.accept.invite");
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        assertOrderOpen(verifiedDeniedOrder);
        assertInvitePending(verifiedDeniedOrder, verifiedRider);
        assertAccepted(accept(unverifiedRider, unverifiedAllowedOrder), unverifiedAllowedOrder, unverifiedRider);
    }

    @Test
    void handoffOfferUsesItsOwnIdentityColumnsAndDoesNotCreateHandoffWhenDenied() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11ad enable errand handoff offer action matrix", policyCodes);
        Session unverifiedRider = registerAndLogin(SCHOOL);
        Session verifiedRider = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedRider, policyAdmin, policyCodes);
        Session unverifiedTarget = registerAndLogin(SCHOOL);
        Session verifiedTarget = registerAndLogin(SCHOOL);
        Session publisher = registerAndLogin(SCHOOL);

        setActions(Map.of(BusinessAction.ERRAND_HANDOFF_OFFER, new Columns("DENY", "ALLOW")));
        String unverifiedDeniedOrder = seedAcceptedOrder(publisher, unverifiedRider);
        String verifiedAllowedOrder = seedAcceptedOrder(publisher, verifiedRider);
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> offerHandoff(unverifiedRider, unverifiedDeniedOrder, unverifiedTarget),
                "errand.handoff.offer");
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        assertHandoffAbsent(unverifiedDeniedOrder);
        assertHandoffOffered(offerHandoff(verifiedRider, verifiedAllowedOrder, verifiedTarget),
                verifiedAllowedOrder, verifiedRider, verifiedTarget);

        setActions(Map.of(BusinessAction.ERRAND_HANDOFF_OFFER, new Columns("ALLOW", "DENY")));
        String unverifiedAllowedOrder = seedAcceptedOrder(publisher, unverifiedRider);
        String verifiedDeniedOrder = seedAcceptedOrder(publisher, verifiedRider);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> offerHandoff(verifiedRider, verifiedDeniedOrder, verifiedTarget),
                "errand.handoff.offer");
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        assertHandoffAbsent(verifiedDeniedOrder);
        assertHandoffOffered(offerHandoff(unverifiedRider, unverifiedAllowedOrder, unverifiedTarget),
                unverifiedAllowedOrder, unverifiedRider, unverifiedTarget);
    }

    @Test
    void handoffConfirmationUsesItsOwnIdentityColumnsAndTransfersOnlyWhenAllowed() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11ae enable errand handoff accept action matrix", policyCodes);
        Session unverifiedRider = registerAndLogin(SCHOOL);
        Session verifiedRider = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedRider, policyAdmin, policyCodes);
        seedRiderProfile(unverifiedRider);
        seedRiderProfile(verifiedRider);
        Session oldRider = registerAndLogin(SCHOOL);
        seedRiderProfile(oldRider);
        Session publisher = registerAndLogin(SCHOOL);

        setActions(Map.of(BusinessAction.ERRAND_HANDOFF_ACCEPT, new Columns("DENY", "ALLOW")));
        String unverifiedDeniedOrder = seedAcceptedOrder(publisher, oldRider);
        String verifiedAllowedOrder = seedAcceptedOrder(publisher, oldRider);
        seedOpenHandoff(unverifiedDeniedOrder, oldRider, unverifiedRider);
        seedOpenHandoff(verifiedAllowedOrder, oldRider, verifiedRider);
        Facts beforeUnverifiedDeny = facts();
        assertActionDenied(() -> confirmHandoff(unverifiedRider, unverifiedDeniedOrder), "errand.handoff.accept");
        assertThat(facts()).isEqualTo(beforeUnverifiedDeny);
        assertHandoffRemainsOffered(unverifiedDeniedOrder, oldRider, unverifiedRider);
        assertOrderStillAssigned(unverifiedDeniedOrder, oldRider);
        assertNoLocationTrack(unverifiedDeniedOrder);
        assertHandoffConfirmed(confirmHandoff(verifiedRider, verifiedAllowedOrder),
                verifiedAllowedOrder, oldRider, verifiedRider);

        setActions(Map.of(BusinessAction.ERRAND_HANDOFF_ACCEPT, new Columns("ALLOW", "DENY")));
        String unverifiedAllowedOrder = seedAcceptedOrder(publisher, oldRider);
        String verifiedDeniedOrder = seedAcceptedOrder(publisher, oldRider);
        seedOpenHandoff(unverifiedAllowedOrder, oldRider, unverifiedRider);
        seedOpenHandoff(verifiedDeniedOrder, oldRider, verifiedRider);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> confirmHandoff(verifiedRider, verifiedDeniedOrder), "errand.handoff.accept");
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        assertHandoffRemainsOffered(verifiedDeniedOrder, oldRider, verifiedRider);
        assertOrderStillAssigned(verifiedDeniedOrder, oldRider);
        assertNoLocationTrack(verifiedDeniedOrder);
        assertHandoffConfirmed(confirmHandoff(unverifiedRider, unverifiedAllowedOrder),
                unverifiedAllowedOrder, oldRider, unverifiedRider);
    }

    @Test
    void handoffOfferSanctionBlocksNewOffersButLetsExistingTransferFinish() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11aj enable in-flight handoff sanction test", policyCodes);
        setActions(Map.of(BusinessAction.ERRAND_HANDOFF_OFFER, new Columns("ALLOW", "ALLOW"),
                BusinessAction.ERRAND_HANDOFF_ACCEPT, new Columns("ALLOW", "ALLOW")));
        Session currentRider = registerAndLogin(SCHOOL);
        Session targetRider = registerAndLogin(SCHOOL);
        Session publisher = registerAndLogin(SCHOOL);
        seedRiderProfile(currentRider);
        seedRiderProfile(targetRider);
        String existingTransferOrder = seedAcceptedOrder(publisher, currentRider);
        String newTransferOrder = seedAcceptedOrder(publisher, currentRider);

        Response existingOffer = offerHandoff(currentRider, existingTransferOrder, targetRider);
        assertHandoffOffered(existingOffer, existingTransferOrder, currentRider, targetRider);

        ObjectNode sanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", currentRider.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时禁止发起新的跑腿交接")
                .put("internalEvidence", "已发起交接不得被新处分错误中断")
                .put("caseReference", "case-errand-handoff-inflight")
                .put("otpCode", policyCodes.next());
        sanction.putArray("actions").add(BusinessAction.ERRAND_HANDOFF_OFFER.key);
        Response createdSanction = policyAdmin.postWith("/api/v2/admin/users/" + currentRider.accountId + "/sanctions",
                newKey("task11aj-handoff-sanction"), sanction);
        assertThat(createdSanction.status()).as("create handoff-specific sanction: %s", createdSanction.body())
                .isEqualTo(201);
        Response effectiveActions = currentRider.get("/api/v2/auth/me/effective-actions");
        assertThat(effectiveActions.status()).isEqualTo(200);
        assertThat(effectiveActions.body().toString()).contains(BusinessAction.ERRAND_HANDOFF_OFFER.key,
                "USER_SANCTION_DENIED");

        Response completedExistingTransfer = confirmHandoff(targetRider, existingTransferOrder);
        assertHandoffConfirmed(completedExistingTransfer, existingTransferOrder, currentRider, targetRider);

        Facts beforeDeniedNewOffer = facts();
        Response deniedNewOffer = offerHandoff(currentRider, newTransferOrder, targetRider);
        assertThat(deniedNewOffer.status()).as("new offer during sanction: %s", deniedNewOffer.body())
                .isEqualTo(403);
        assertThat(deniedNewOffer.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(deniedNewOffer.body().path("details").path("action").asText())
                .isEqualTo(BusinessAction.ERRAND_HANDOFF_OFFER.key);
        assertThat(deniedNewOffer.body().path("details").path("reasonCode").asText()).isEqualTo("USER_SANCTION");
        assertThat(deniedNewOffer.body().path("details").path("recovery").asText()).isEqualTo("SCHOOL_SANCTIONS");
        assertThat(facts()).as("sanctioned new offer must not create any handoff or commerce side effect")
                .isEqualTo(beforeDeniedNewOffer);
        assertHandoffAbsent(newTransferOrder);
        assertOrderStillAssigned(newTransferOrder, currentRider);
    }

    @Test
    void errandOrderPlacementSanctionPreservesDisputeOnExistingPaidOrder() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11ak enable in-flight errand dispute test", policyCodes);
        setActions(Map.of(BusinessAction.ERRAND_ORDER_PLACE, new Columns("ALLOW", "ALLOW")));
        Session publisher = registerAndLogin(SCHOOL);
        Session rider = registerAndLogin(SCHOOL);
        String existingOrder = seedAcceptedOrder(publisher, rider);
        jdbc.update("UPDATE errand_order SET order_state='DELIVERED_AWAITING_CONFIRMATION', "
                        + "picked_up_at=accepted_at, delivered_at=accepted_at, "
                        + "auto_complete_deadline_at=UTC_TIMESTAMP(6)+INTERVAL 48 HOUR, version=version+1 "
                        + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, existingOrder);

        ObjectNode sanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", publisher.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时禁止发布新的跑腿订单")
                .put("internalEvidence", "不得影响既有已付款订单的争议保障")
                .put("caseReference", "case-errand-dispute-inflight")
                .put("otpCode", policyCodes.next());
        sanction.putArray("actions").add(BusinessAction.ERRAND_ORDER_PLACE.key);
        Response createdSanction = policyAdmin.postWith("/api/v2/admin/users/" + publisher.accountId + "/sanctions",
                newKey("task11ak-errand-dispute-sanction"), sanction);
        assertThat(createdSanction.status()).as("create order-placement sanction: %s", createdSanction.body())
                .isEqualTo(201);
        Response effectiveActions = publisher.get("/api/v2/auth/me/effective-actions");
        assertThat(effectiveActions.status()).isEqualTo(200);
        assertThat(effectiveActions.body().toString()).contains(BusinessAction.ERRAND_ORDER_PLACE.key,
                "USER_SANCTION_DENIED");

        Response openedDispute = publisher.postWith("/api/v2/errand/orders/" + existingOrder + "/dispute",
                newKey("task11ak-errand-dispute-open"),
                body().put("category", "DELIVERY").put("description", "已付款订单在途争议保障验收"));
        assertThat(openedDispute.status()).as("open dispute on existing order: %s", openedDispute.body())
                .isEqualTo(200);
        assertThat(openedDispute.body().path("state").asText()).isEqualTo("DISPUTED");

        Map<String, Object> order = jdbc.queryForMap("SELECT order_state, payment_state, dispute_status, "
                        + "dispute_kind, version, BIN_TO_UUID(rider_id) AS rider_id FROM errand_order "
                        + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, existingOrder);
        assertThat(order.get("order_state")).isEqualTo("DISPUTED");
        assertThat(order.get("payment_state")).isEqualTo("PAID");
        assertThat(order.get("dispute_status")).isEqualTo("OPEN");
        assertThat(order.get("dispute_kind")).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(order.get("rider_id")).isEqualTo(rider.accountId);
        assertThat(((Number) order.get("version")).longValue()).isEqualTo(4L);
        Map<String, Object> dispute = jdbc.queryForMap("SELECT status, kind, category, description, version "
                        + "FROM errand_dispute WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", SCHOOL, existingOrder);
        assertThat(dispute.get("status")).isEqualTo("OPEN");
        assertThat(dispute.get("kind")).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(dispute.get("category")).isEqualTo("DELIVERY");
        assertThat(dispute.get("description")).isEqualTo("已付款订单在途争议保障验收");
        assertThat(((Number) dispute.get("version")).longValue()).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=? AND "
                + "aggregate_type='errand_order' AND aggregate_id=? AND event_type='errand.disputeOpened'", Long.class,
                SCHOOL, existingOrder)).isEqualTo(1L);
    }

    @Test
    void errandOrderPlacementSanctionPreservesPostSaleDisputeOnCompletedPaidOrder() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11am enable completed errand dispute test", policyCodes);
        setActions(Map.of(BusinessAction.ERRAND_ORDER_PLACE, new Columns("ALLOW", "ALLOW")));
        Session publisher = registerAndLogin(SCHOOL);
        Session rider = registerAndLogin(SCHOOL);
        String completedOrder = seedAcceptedOrder(publisher, rider);
        jdbc.update("UPDATE errand_order SET order_state='COMPLETED_ADMIN', picked_up_at=accepted_at, "
                        + "delivered_at=accepted_at, completion_method='ADMIN_MANUAL', "
                        + "completed_at=UTC_TIMESTAMP(6), rider_income_minor=1200, "
                        + "settlement_state='SETTLEMENT_REQUESTED', version=version+1 "
                        + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, completedOrder);
        jdbc.update("INSERT INTO errand_completion_fact(order_id, tenant_id, method, operator_id, operator_kind, "
                        + "completed_at, order_version, created_at) VALUES(UUID_TO_BIN(?), ?, 'ADMIN_MANUAL', "
                        + "UUID_TO_BIN(?), 'ADMIN', UTC_TIMESTAMP(6), 3, UTC_TIMESTAMP(6))",
                completedOrder, SCHOOL, policyAdmin.accountId);

        ObjectNode sanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", publisher.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时禁止发布新的跑腿订单")
                .put("internalEvidence", "不得影响已完成订单仍在售后窗口内的争议权利")
                .put("caseReference", "case-errand-post-sale-dispute-inflight")
                .put("otpCode", policyCodes.next());
        sanction.putArray("actions").add(BusinessAction.ERRAND_ORDER_PLACE.key);
        Response createdSanction = policyAdmin.postWith("/api/v2/admin/users/" + publisher.accountId + "/sanctions",
                newKey("task11am-post-sale-sanction"), sanction);
        assertThat(createdSanction.status()).as("create order-placement sanction: %s", createdSanction.body())
                .isEqualTo(201);
        Response effectiveActions = publisher.get("/api/v2/auth/me/effective-actions");
        assertThat(effectiveActions.status()).isEqualTo(200);
        assertThat(effectiveActions.body().toString()).contains(BusinessAction.ERRAND_ORDER_PLACE.key,
                "USER_SANCTION_DENIED");

        Response openedDispute = publisher.postWith("/api/v2/errand/orders/" + completedOrder + "/dispute",
                newKey("task11am-post-sale-dispute-open"),
                body().put("category", "DELIVERY").put("description", "已完成订单售后争议保障验收"));
        assertThat(openedDispute.status()).as("open post-sale dispute on completed order: %s", openedDispute.body())
                .isEqualTo(200);
        assertThat(openedDispute.body().path("state").asText()).isEqualTo("POST_COMPLETION_DISPUTE");

        Map<String, Object> order = jdbc.queryForMap("SELECT order_state, payment_state, completion_method, "
                        + "completed_at, dispute_status, dispute_kind, version, "
                        + "BIN_TO_UUID(rider_id) AS rider_id FROM errand_order "
                        + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, completedOrder);
        assertThat(order.get("order_state")).isEqualTo("POST_COMPLETION_DISPUTE");
        assertThat(order.get("payment_state")).isEqualTo("PAID");
        assertThat(order.get("completion_method")).isEqualTo("ADMIN_MANUAL");
        assertThat(order.get("completed_at")).isNotNull();
        assertThat(order.get("dispute_status")).isEqualTo("OPEN");
        assertThat(order.get("dispute_kind")).isEqualTo("POST_SALE");
        assertThat(order.get("rider_id")).isEqualTo(rider.accountId);
        assertThat(((Number) order.get("version")).longValue()).isEqualTo(4L);
        Map<String, Object> dispute = jdbc.queryForMap("SELECT status, kind, category, description, version "
                        + "FROM errand_dispute WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", SCHOOL, completedOrder);
        assertThat(dispute.get("status")).isEqualTo("OPEN");
        assertThat(dispute.get("kind")).isEqualTo("POST_SALE");
        assertThat(dispute.get("category")).isEqualTo("DELIVERY");
        assertThat(dispute.get("description")).isEqualTo("已完成订单售后争议保障验收");
        assertThat(((Number) dispute.get("version")).longValue()).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=? AND "
                + "aggregate_type='errand_order' AND aggregate_id=? AND event_type='errand.disputeOpened'", Long.class,
                SCHOOL, completedOrder)).isEqualTo(1L);
    }

    private void invite(String orderId, Session rider) {
        Response response = policyAdmin.postWith("/api/v2/admin/errand/orders/" + orderId + "/rider-invites",
                newKey("task11aa-rider-invite"), body().put("riderId", rider.accountId).put("ttlMinutes", 60));
        assertThat(response.status()).as("create active errand invite: %s", response.body()).isEqualTo(200);
        assertThat(response.body().path("state").asText()).isEqualTo("PENDING");
    }

    private Response offerHandoff(Session rider, String orderId, Session target) {
        return rider.postWith("/api/v2/errand/orders/" + orderId + "/handoff", newKey("task11ad-handoff-offer"),
                body().put("toRider", target.accountId));
    }

    private void assertHandoffOffered(Response response, String orderId, Session from, Session to) {
        assertThat(response.status()).as("offer errand handoff: %s", response.body()).isEqualTo(201);
        assertThat(response.body().path("status").asText()).isEqualTo("OFFERED");
        Map<String, Object> row = jdbc.queryForMap("SELECT status, stage, row_version, "
                + "BIN_TO_UUID(from_rider) AS from_rider, BIN_TO_UUID(to_rider) AS to_rider "
                + "FROM errand_handoff WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(row.get("status")).isEqualTo("OFFERED");
        assertThat(row.get("stage")).isEqualTo("ACCEPTED");
        assertThat(row.get("from_rider")).isEqualTo(from.accountId);
        assertThat(row.get("to_rider")).isEqualTo(to.accountId);
        assertThat(((Number) row.get("row_version")).longValue()).isEqualTo(1L);
    }

    private void assertHandoffAbsent(String orderId) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_handoff WHERE tenant_id=? "
                + "AND order_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId)).isZero();
    }

    private String seedAcceptedOrder(Session publisher, Session rider) {
        String orderId = seedPaidOpenOrder(publisher);
        jdbc.update("UPDATE errand_order SET order_state='ACCEPTED', rider_id=UUID_TO_BIN(?), "
                + "accepted_at=UTC_TIMESTAMP(6), version=version+1 WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                rider.accountId, SCHOOL, orderId);
        return orderId;
    }

    private void seedOpenHandoff(String orderId, Session from, Session to) {
        PublicId handoffId = PublicId.random();
        jdbc.update("INSERT INTO errand_handoff(id,tenant_id,order_id,from_rider,to_rider,stage,evidence_media_id,"
                        + "from_confirmed_at,to_confirmed_at,status,created_by,created_at,updated_at,row_version) "
                        + "VALUES(UUID_TO_BIN(?),?,UUID_TO_BIN(?),UUID_TO_BIN(?),UUID_TO_BIN(?),'ACCEPTED',NULL,"
                        + "'2020-01-01 00:00:00',NULL,'OFFERED',UUID_TO_BIN(?),"
                        + "'2020-01-01 00:00:00','2020-01-01 00:00:00',1)",
                handoffId.value(), SCHOOL, orderId, from.accountId, to.accountId, from.accountId);
    }

    private Response confirmHandoff(Session rider, String orderId) {
        return rider.postWith("/api/v2/errand/orders/" + orderId + "/handoff/confirm",
                newKey("task11ae-handoff-confirm"), body().put("consentVersion", 1)
                        .put("consentTextVersion", "rider-location-consent-v1")
                        .put("latitude", 30.6586).put("longitude", 104.0634).put("accuracyMeters", 20)
                        .put("capturedAt", Instant.now().toString()));
    }

    private void assertHandoffRemainsOffered(String orderId, Session from, Session to) {
        Map<String, Object> row = jdbc.queryForMap("SELECT status, row_version, "
                + "BIN_TO_UUID(from_rider) AS from_rider, BIN_TO_UUID(to_rider) AS to_rider "
                + "FROM errand_handoff WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(row.get("status")).isEqualTo("OFFERED");
        assertThat(((Number) row.get("row_version")).longValue()).isEqualTo(1L);
        assertThat(row.get("from_rider")).isEqualTo(from.accountId);
        assertThat(row.get("to_rider")).isEqualTo(to.accountId);
    }

    private void assertOrderStillAssigned(String orderId, Session rider) {
        Map<String, Object> row = jdbc.queryForMap("SELECT order_state, payment_state, "
                + "BIN_TO_UUID(rider_id) AS rider_id, version FROM errand_order "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(row.get("order_state")).isEqualTo("ACCEPTED");
        assertThat(row.get("payment_state")).isEqualTo("PAID");
        assertThat(row.get("rider_id")).isEqualTo(rider.accountId);
        assertThat(((Number) row.get("version")).longValue()).isEqualTo(2L);
    }

    private void assertNoLocationTrack(String orderId) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_location_track WHERE tenant_id=? "
                + "AND order_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId)).isZero();
    }

    private void assertHandoffConfirmed(Response response, String orderId, Session from, Session to) {
        assertThat(response.status()).as("confirm errand handoff: %s", response.body()).isEqualTo(200);
        assertThat(response.body().path("status").asText()).isEqualTo("CONFIRMED");
        Map<String, Object> handoff = jdbc.queryForMap("SELECT status, row_version, "
                + "BIN_TO_UUID(from_rider) AS from_rider, BIN_TO_UUID(to_rider) AS to_rider "
                + "FROM errand_handoff WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(handoff.get("status")).isEqualTo("CONFIRMED");
        assertThat(((Number) handoff.get("row_version")).longValue()).isEqualTo(2L);
        assertThat(handoff.get("from_rider")).isEqualTo(from.accountId);
        assertThat(handoff.get("to_rider")).isEqualTo(to.accountId);
        Map<String, Object> order = jdbc.queryForMap("SELECT order_state, payment_state, "
                + "BIN_TO_UUID(rider_id) AS rider_id, version FROM errand_order "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(order.get("order_state")).isEqualTo("ACCEPTED");
        assertThat(order.get("payment_state")).isEqualTo("PAID");
        assertThat(order.get("rider_id")).isEqualTo(to.accountId);
        assertThat(((Number) order.get("version")).longValue()).isEqualTo(3L);
        Map<String, Object> location = jdbc.queryForMap("SELECT status, consent_version, "
                + "consent_text_version, version, BIN_TO_UUID(rider_id) AS rider_id "
                + "FROM errand_location_track WHERE tenant_id=? AND order_id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(location.get("status")).isEqualTo("ACTIVE");
        assertThat(((Number) location.get("consent_version")).intValue()).isEqualTo(1);
        assertThat(location.get("consent_text_version")).isEqualTo("rider-location-consent-v1");
        assertThat(((Number) location.get("version")).longValue()).isEqualTo(1L);
        assertThat(location.get("rider_id")).isEqualTo(to.accountId);
    }

    private void assertInvitePending(String orderId, Session rider) {
        var rows = jdbc.queryForList("SELECT status, expires_at, UTC_TIMESTAMP(6) AS now_utc "
                        + "FROM errand_rider_invite WHERE tenant_id=? AND order_id=UUID_TO_BIN(?) "
                        + "AND rider_id=UUID_TO_BIN(?)", SCHOOL, orderId, rider.accountId);
        assertThat(rows.stream().filter(row -> "PENDING".equals(row.get("status"))).count())
                .as("invite projection should remain pending for order=%s rider=%s rows=%s",
                        orderId, rider.accountId, rows).isEqualTo(1L);
    }

    private Response accept(Session rider, String orderId) {
        return rider.postWith("/api/v2/errand/orders/" + orderId + "/accept", newKey("task11z-accept"), body()
                .put("consentVersion", 1).put("consentTextVersion", "rider-location-consent-v1")
                .put("latitude", 30.6586).put("longitude", 104.0634).put("accuracyMeters", 20)
                .put("capturedAt", Instant.now().toString()));
    }

    private void assertAccepted(Response response, String orderId, Session rider) {
        assertThat(response.status()).as("accept errand: %s", response.body()).isEqualTo(200);
        assertThat(response.body().required("state").asText()).isEqualTo("ACCEPTED");
        Map<String, Object> row = jdbc.queryForMap("SELECT order_state, payment_state, "
                + "BIN_TO_UUID(rider_id) AS rider_id, version FROM errand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                SCHOOL, orderId);
        assertThat(row.get("order_state")).isEqualTo("ACCEPTED");
        assertThat(row.get("payment_state")).isEqualTo("PAID");
        assertThat(row.get("rider_id")).isEqualTo(rider.accountId);
        assertThat(((Number) row.get("version")).longValue()).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_location_track WHERE tenant_id=? "
                + "AND order_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId)).isEqualTo(1L);
    }

    private void assertOrderOpen(String orderId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT order_state, payment_state, rider_id, version "
                + "FROM errand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?)", SCHOOL, orderId);
        assertThat(row.get("order_state")).isEqualTo("PAID");
        assertThat(row.get("payment_state")).isEqualTo("PAID");
        assertThat(row.get("rider_id")).isNull();
        assertThat(((Number) row.get("version")).longValue()).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM errand_location_track WHERE tenant_id=? "
                + "AND order_id=UUID_TO_BIN(?)", Long.class, SCHOOL, orderId)).isZero();
    }

    private String seedPaidOpenOrder(Session publisher) {
        return seedPaidOpenOrder(publisher, "matrix order");
    }

    private String seedPaidOpenOrder(Session publisher, String itemDescription) {
        PublicId order = PublicId.random();
        PublicId payer = account("USER_WALLET", null);
        PublicId escrow = account("PLATFORM_ESCROW", null);
        // MySQL DATETIME 回读可能晚于应用 UTC 时钟；付款前移一天并使用配置允许的最长接单窗。
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime paidAt = now.minusDays(1);
        LocalDateTime serviceStart = now.minusHours(1);
        LocalDateTime serviceEnd = now.plusDays(1);
        jdbc.update("""
                INSERT INTO errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                  distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,refunded_minor,
                  currency,pickup_point,deliver_to_point,item_description,order_state,payment_state,settlement_state,
                  payer_account_id,holding_account_id,paid_at,accept_window_minutes,pickup_window_minutes,
                  delivery_window_minutes,version,created_at,updated_at)
                VALUES (?,?,?,?,?,1,800,?,?,'DELIVERY',1200,1200,0,'CNY','library','dorm',?,
                  'PAID','PAID','NOT_SETTLED',UUID_TO_BIN(?),UUID_TO_BIN(?),?,2880,10,10,1,?,?)
                """, UuidBytes.toBytes(order.uuid()), SCHOOL, order.value(),
                UuidBytes.toBytes(PublicId.parse(publisher.accountId).uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), serviceStart, serviceEnd, itemDescription,
                payer.value(), escrow.value(), paidAt, now, now);
        return order.value();
    }

    private PublicId account(String kind, String ownerId) {
        PublicId id = PublicId.random();
        jdbc.update("""
                INSERT INTO ledger_account(id,tenant_id,kind,owner_id,currency,balance_minor,frozen_minor,version,
                  frozen,account_nature,opened_at)
                VALUES(UUID_TO_BIN(?),?,?,UUID_TO_BIN(?),'CNY',0,0,1,0,'LIABILITY',UTC_TIMESTAMP(6))
                """, id.value(), SCHOOL, kind, ownerId == null ? PublicId.random().value() : ownerId);
        return id;
    }

    private void seedRiderProfile(Session rider) {
        jdbc.update("INSERT INTO errand_rider_profile(account_id,tenant_id,qualification_level,approved_at,online,version) "
                + "VALUES(UUID_TO_BIN(?),?,'BASIC',UTC_TIMESTAMP(6),1,1)", rider.accountId, SCHOOL);
    }

    private Facts facts() {
        return new Facts(countTenant("errand_order"), countTenant("errand_location_track"),
                countTenant("errand_handoff"),
                countTenant("errand_rider_invite"), countTenant("errand_rider_invite_event"),
                countTenant("outbox_event"), countTenant("durable_job"),
                jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record", Long.class));
    }

    private long countTenant(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, SCHOOL);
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
        proposal.put("mode", "OFF").put("studentVerificationEnabled", true).set("actions", actions);
        publishProposal(proposal, "Task11z errand accept pool action update", version, draftVersion, loaded.body());
    }

    private void publishProposal(JsonNode proposal, String reason) {
        Response loaded = policyAdmin.get(workspacePath());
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
        assertThat(saved.status()).as("save policy: %s", saved.body()).isEqualTo(200);
        Response published = policyAdmin.post(workspacePath(), body().put("operation", "PUBLISH")
                .put("expectedVersion", version).put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", reason).put("otpCode", policyCodes.next()));
        assertThat(published.status()).as("publish policy: %s", published.body()).isEqualTo(200);
        Response effective = policyAdmin.get(workspacePath());
        assertThat(effective.status()).isEqualTo(200);
        assertThat(effective.body().path("current").path("proposal").path("actions"))
                .isEqualTo(proposal.path("actions"));
        var expected = Arrays.stream(BusinessAction.values()).map(action -> action.key)
                .collect(java.util.stream.Collectors.toSet());
        var actual = new HashSet<String>();
        for (JsonNode row : effective.body().path("actions")) actual.add(row.path("key").asText());
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }

    private void assertActionDenied(Supplier<Response> request, String action) {
        Response response = request.get();
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
    }

    private String workspacePath() { return "/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace"; }

    private record Columns(String unverified, String verified) { }
    private record Facts(long orders, long locations, long handoffs, long invites, long inviteEvents, long outbox,
                         long durableJobs, long idempotency) { }
}
