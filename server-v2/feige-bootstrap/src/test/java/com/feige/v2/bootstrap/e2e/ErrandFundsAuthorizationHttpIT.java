package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Real HTTP, scoped custom roles, approved requests and actual command persistence. */
class ErrandFundsAuthorizationHttpIT extends V2EndToEndFixture {
    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        registerMiddleware(properties, Map.of("feige.v2.commerce.timeout.poll-interval", "1h", "feige.v2.commerce.settlement.poll-interval", "1h"));
    }

    @Test void dispatcherCannotSpendAnAlreadyApprovedRiderDefaultRequest() {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var dispatcher = registerAndLoginAdmin(SCHOOL_A);
        restrict(author, dispatcher, List.of("errand.orders"));
        var effective = get("/api/v2/auth/permissions", dispatcher.accessToken);
        assertThat(effective.status()).isEqualTo(200);
        assertThat(effective.body().path("keys").toString()).isEqualTo("[\"errand.orders\"]");
        var order = seed(author, "ACCEPTED");
        var approval = approved(author, reviewer, order, "ERRAND_RIDER_DEFAULT");

        var response = post("/api/v2/admin/errand/orders/" + order + "/rider-default",
                dispatcher.accessToken, newKey("default"),
                body().put("approvalId", approval).put("reason", "dispatcher must not spend"));

        assertThat(response.status()).as("%s", response.body()).isEqualTo(403);
        assertUntouched(order, approval);
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where actor_id=? and target_id=? "
                + "and action='ERRAND_RIDER_DEFAULT' and outcome='DENIED'", Integer.class,
                bytes(dispatcher.accountId), order)).isOne();
    }

    @Test void aMatchingApprovalDoesNotReplaceMfaForTheSchoolAdministrator() {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(author, "ACCEPTED");
        var approval = approved(author, reviewer, order, "ERRAND_RIDER_DEFAULT");

        var response = post("/api/v2/admin/errand/orders/" + order + "/rider-default",
                author.accessToken, newKey("default-mfa"),
                body().put("approvalId", approval).put("reason", "approval alone is insufficient"));

        assertThat(response.status()).as("%s", response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("AUTH_MFA_REQUIRED");
        assertUntouched(order, approval);
    }

    @Test void paidCloseCannotUseTheUnpaidNonFinancialPath() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "PAID");
        var response = post("/api/v2/admin/orders", admin.accessToken, newKey("paid-close"),
                body().put("orderId", order).put("bizType", "ERRAND").put("action", "CLOSE")
                        .put("reason", "paid order must not bypass money guards"));
        assertThat(response.status()).as("%s", response.body()).isEqualTo(409);
        assertThat(jdbc.queryForObject("select version from errand_order where id=?", Long.class,
                bytes(order))).isEqualTo(1L);
        assertThat(commands(order)).isZero();
    }

    @Test void dispatchAndTradeReadersCannotExecuteAnyPaidErrandAction() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "PAID");
        for (String key : List.of("errand.orders", "trade.orders")) {
            var reader = registerAndLoginAdmin(SCHOOL_A);
            restrict(admin, reader, List.of(key));
            for (String action : List.of("FORCE_REFUND", "FORCE_CANCEL", "FORCE_COMPLETE", "FORCE_RELEASE_ESCROW")) {
                var result = reader.post("/api/v2/admin/orders", command(order, action));
                assertThat(result.status()).as("%s %s %s", key, action, result.body()).isEqualTo(403);
            }
            for (String route : List.of("dispute/resolve", "post-completion-dispute/resolve", "rider-default")) {
                var result = reader.post("/api/v2/admin/errand/orders/" + order + "/" + route,
                        body().put("reason", "funds permissions are separate"));
                assertThat(result.status()).as("%s %s", key, route).isEqualTo(403);
            }
        }
        assertThat(commands(order)).isZero();
    }

    @Test void dedicatedFundsOperatorsDeniedGenericActionAreAuditedAgainstTheOrder() {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(author, "ACCEPTED");
        jdbc.update("update errand_order set order_state='DELIVERED_AWAITING_CONFIRMATION',picked_up_at=accepted_at,delivered_at=accepted_at,auto_complete_deadline_at=utc_timestamp(6)+interval 48 hour where id=?",bytes(order));
        var approval = approved(author, reviewer, order, "ORDER_FORCE_COMPLETE");
        for (String key : List.of("errand.funds.resolve-dispute", "errand.funds.rider-default")) {
            var operator = registerAndLoginAdmin(SCHOOL_A);
            restrict(author, operator, List.of(key));
            var result = operator.post("/api/v2/admin/orders", command(order, "FORCE_COMPLETE")
                    .put("approvalId", approval));
            assertThat(result.code()).as("%s %s", key, result.body()).isEqualTo("ACCESS_DENIED");
            assertThat(jdbc.queryForObject("select count(*) from operation_audit where actor_id=? and target_id=? "
                    + "and action='ORDER_FORCE_COMPLETE' and target_type='errand_order' and outcome='DENIED'",
                    Integer.class, bytes(operator.accountId), order)).as(key).isOne();
            assertUntouched(order, approval);
        }
    }

    @Test void eachSingleFundsKeyOnlyReachesItsOwnMfaGate() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "PAID");
        var actions = Map.of("errand.funds.refund", "FORCE_REFUND", "errand.funds.cancel", "FORCE_CANCEL",
                "errand.funds.complete", "FORCE_COMPLETE", "errand.funds.retry-earnings", "FORCE_RELEASE_ESCROW");
        for (var grant : actions.entrySet()) {
            var operator = registerAndLoginAdmin(SCHOOL_A);
            restrict(admin, operator, List.of(grant.getKey()));
            for (String action : actions.values()) {
                var response = operator.post("/api/v2/admin/orders", command(order, action));
                assertThat(response.code()).as("%s %s %s", grant, action, response.body())
                        .isEqualTo(action.equals(grant.getValue()) ? "AUTH_MFA_REQUIRED" : "ACCESS_DENIED");
            }
            assertThat(operator.get("/api/v2/admin/errand/orders/" + order).status()).isEqualTo(403);
            assertThat(operator.post("/api/v2/admin/orders", command(order, "CLOSE").put("bizType", "SECONDHAND"))
                    .code()).isEqualTo("ACCESS_DENIED");
        }
        var adjudicator = registerAndLoginAdmin(SCHOOL_A);
        restrict(admin, adjudicator, List.of("errand.funds.resolve-dispute"));
        for (String route : List.of("dispute/resolve", "post-completion-dispute/resolve")) {
            var response = adjudicator.post("/api/v2/admin/errand/orders/" + order + "/" + route,
                    body().put("upholdUser", false).put("resolutionNote", "待复核证据").put("reason", "核对争议处理"));
            assertThat(response.code()).isEqualTo("AUTH_MFA_REQUIRED");
        }
        assertThat(adjudicator.post("/api/v2/admin/errand/orders/" + order + "/rider-default",
                body().put("reason", "独立违约授权")).code()).isEqualTo("ACCESS_DENIED");
        assertThat(commands(order)).isZero();
    }

    @Test void defaultOperatorRetriesAfterWrongTargetAndReplaysOnlyOneFinancialFactSet() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A);
        var codes = bindTotp(operator);
        restrict(author, operator, List.of("errand.funds.rider-default"));
        var order = seed(author, "ACCEPTED");
        String route = "/api/v2/admin/errand/orders/" + order + "/rider-default";
        var approval = approved(author, reviewer, order, "ERRAND_RIDER_DEFAULT");
        var body = body().put("approvalId", approval).put("reason", "执行已复核违约处置");
        assertThat(operator.get("/api/v2/admin/errand/riders").status()).isEqualTo(403);
        assertThat(operator.post(route, body).status()).isEqualTo(403);
        assertThat(mfaPost(operator, route, body, "invalid").code()).isEqualTo("AUTH_MFA_INVALID");
        assertThat(jdbc.queryForObject("select failed_attempts from principal_login_state where account_id=?",
                Integer.class, bytes(operator.accountId))).isPositive();
        assertUntouched(order, approval);
        var other = seed(reviewer, "ACCEPTED");
        var wrongRoute = "/api/v2/admin/errand/orders/" + other + "/rider-default";
        var wrongTarget = mfaPost(operator, wrongRoute, body, codes.next());
        assertThat(wrongTarget.status()).as("%s", wrongTarget.body()).isEqualTo(409);
        assertUntouched(order, approval);
        var originalCode=codes.next();
        var originalKey=newKey("default-recovery");
        var ok = mfaPost(operator, route, body, originalCode,originalKey);
        assertThat(ok.status()).as("%s", ok.body()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where id=? and target_id=?",
                Integer.class, bytes(ok.body().path("auditLogId").asText()), order)).isOne();
        var commandCount = commands(order);
        assertThat(commandCount).isPositive();
        var recovered = mfaPost(operator,route,body,originalCode,originalKey);
        assertThat(recovered.body()).isEqualTo(ok.body());
        var replay = mfaPost(operator, route, body, originalCode);
        assertThat(replay.status()).as("%s", replay.body()).isEqualTo(409);
        assertThat(commands(order)).isEqualTo(commandCount);
        assertThat(jdbc.queryForObject("select state from operation_approval where id=?", String.class,
                bytes(approval))).isEqualTo("EXECUTED");
    }

    @Test void approvalIsRequiredInTheOperatorsSchoolAndStudentIdentityCannotExecute() throws Exception {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A);
        var codes = bindTotp(operator);
        restrict(admin, operator, List.of("errand.funds.rider-default"));
        var student = registerAndLogin(SCHOOL_A);
        restrict(admin, student, List.of("errand.funds.rider-default"));
        var order = seed(admin, "ACCEPTED");
        var route = "/api/v2/admin/errand/orders/" + order + "/rider-default";
        var reason = body().put("reason", "每次独立核对身份及审批");
        assertThat(student.post(route, reason).code()).isEqualTo("ACCESS_DENIED");
        assertThat(mfaPost(operator, route, reason, codes.next()).code()).isEqualTo("ADMIN_ACTION_REQUIRES_APPROVAL");
        var foreignAdmin = registerAndLoginAdmin(SCHOOL_B);
        var foreignOrder = seed(foreignAdmin,"ACCEPTED");
        var foreignApproval = approved(foreignAdmin, registerAndLoginAdmin(SCHOOL_B),
                foreignOrder, "ERRAND_RIDER_DEFAULT");
        var denied = mfaPost(operator, route, reason.put("approvalId", foreignApproval), codes.next());
        assertThat(denied.code()).as("%s", denied.body()).isEqualTo("ADMIN_ACTION_REQUIRES_APPROVAL");
        assertUntouched(order, foreignApproval);
    }

    @Test void unpaidExecutionWithoutPreviewMustNotChangeTheOrder() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "UNPAID");
        var result = admin.post("/api/v2/admin/orders", command(order, "CLOSE"));
        assertThat(result.status()).as("missing preview: %s", result.body()).isEqualTo(400);
        assertThat(jdbc.queryForObject("select version from errand_order where id=?", Long.class, bytes(order))).isEqualTo(1L);
        assertThat(commands(order)).isZero();
    }

    @Test void unpaidExecutionRecoversTheExactOriginalReceipt() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "UNPAID");
        var payload = unpaidCommand(admin, order, "CLOSE");
        var key = newKey("unpaid-receipt");
        var first = post("/api/v2/admin/orders", admin.accessToken, key, payload);
        assertThat(first.status()).as("first: %s", first.body()).isEqualTo(200);
        var replay = post("/api/v2/admin/orders", admin.accessToken, key, payload);
        assertThat(replay.status()).as("replay: %s", replay.body()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(first.body());
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and action='ORDER_CLOSE' and outcome='ALLOWED'",
                Integer.class, order)).isOne();
        assertThat(commands(order)).isZero();
    }

    @Test void unpaidStalePreviewAndChangedImpactAreRejectedWithoutSideEffects() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "UNPAID");
        var payload = unpaidCommand(admin, order, "FORCE_CANCEL");
        var key = newKey("unpaid-version");
        jdbc.update("update errand_order set version=version+1 where id=?", bytes(order));
        var stale = post("/api/v2/admin/orders", admin.accessToken, key, payload);
        assertThat(stale.code()).as("%s", stale.body()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        payload = unpaidCommand(admin, order, "FORCE_CANCEL").put("impactRevision", "0".repeat(64));
        assertThat(post("/api/v2/admin/orders", admin.accessToken, key, payload).code()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        assertThat(jdbc.queryForObject("select order_state from errand_order where id=?", String.class, bytes(order))).isEqualTo("UNPAID");
        var fresh = post("/api/v2/admin/orders", admin.accessToken, key, unpaidCommand(admin, order, "FORCE_CANCEL"));
        assertThat(fresh.status()).as("failed attempts did not consume key: %s", fresh.body()).isEqualTo(200);
        assertThat(commands(order)).isZero();
    }

    @Test void unpaidReceiptCannotBeReusedForChangedIntentAnotherActorOrAnotherSchool() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var other = registerAndLoginAdmin(SCHOOL_A);
        var foreign = registerAndLoginAdmin(SCHOOL_B);
        var order = seed(admin, "UNPAID");
        var payload = unpaidCommand(admin, order, "CLOSE");
        var key = newKey("unpaid-binding");
        var first = post("/api/v2/admin/orders", admin.accessToken, key, payload);
        assertThat(first.status()).isEqualTo(200);
        assertThat(post("/api/v2/admin/orders", admin.accessToken, key, payload.deepCopy().put("reason", "different reason")).code())
                .isEqualTo("IDEMPOTENT_KEY_REUSED");
        var otherActor = post("/api/v2/admin/orders", other.accessToken, key, payload);
        assertThat(otherActor.status()).isEqualTo(409);
        assertThat(otherActor.body().has("receiptId")).isFalse();
        var foreignActor = post("/api/v2/admin/orders", foreign.accessToken, key, payload);
        assertThat(foreignActor.status()).isIn(403, 404);
        assertThat(foreignActor.body().has("receiptId")).isFalse();
        restrict(admin, admin, List.of("errand.funds.refund"));
        assertThat(post("/api/v2/admin/orders", admin.accessToken, key, payload).status()).isEqualTo(403);
    }

    @Test void concurrentUnpaidSameKeyReturnsOneAuditAndIdenticalReceipts() throws Exception {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "UNPAID");
        var payload = unpaidCommand(admin, order, "FORCE_CANCEL");
        var key = newKey("unpaid-concurrent");
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> { start.await(); return post("/api/v2/admin/orders", admin.accessToken, key, payload); });
            var b = executor.submit(() -> { start.await(); return post("/api/v2/admin/orders", admin.accessToken, key, payload); });
            start.countDown();
            var left = a.get(30, TimeUnit.SECONDS); var right = b.get(30, TimeUnit.SECONDS);
            assertThat(left.status()).as("%s", left.body()).isEqualTo(200);
            assertThat(right.status()).as("%s", right.body()).isEqualTo(200);
            assertThat(left.body()).isEqualTo(right.body());
        }
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and action='ORDER_FORCE_CANCEL' and outcome='ALLOWED'",
                Integer.class, order)).isOne();
        assertThat(commands(order)).isZero();
    }

    @Test void unpaidKeyCannotExecuteAnotherOrderAndOriginalReceiptSurvivesLaterVersionChanges() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var left = seed(admin, "UNPAID"); var right = seed(admin, "UNPAID");
        var payload = unpaidCommand(admin, left, "CLOSE");
        var key = newKey("unpaid-key-scope");
        var first = post("/api/v2/admin/orders", admin.accessToken, key, payload);
        assertThat(first.status()).isEqualTo(200);
        var reused = post("/api/v2/admin/orders", admin.accessToken, key, unpaidCommand(admin, right, "CLOSE"));
        assertThat(reused.code()).as("%s", reused.body()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        assertThat(jdbc.queryForObject("select order_state from errand_order where id=?", String.class, bytes(right))).isEqualTo("UNPAID");
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and outcome='ALLOWED'", Integer.class, right)).isZero();
        jdbc.update("update errand_order set version=version+1 where id=?", bytes(left));
        assertThat(post("/api/v2/admin/orders", admin.accessToken, key, payload).body()).isEqualTo(first.body());
    }

    @Test void unpaidReceiptPersistenceFailureRollsBackOrderAndAllowedAudit() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "UNPAID");
        var payload = unpaidCommand(admin, order, "CLOSE");
        var key = newKey("unpaid-rollback");
        jdbc.execute("ALTER TABLE errand_action_receipt ADD CONSTRAINT fail_unpaid_receipt CHECK (order_id <> X'"
                + java.util.HexFormat.of().formatHex(bytes(order)) + "')");
        try {
            assertThat(post("/api/v2/admin/orders", admin.accessToken, key, payload).status()).isEqualTo(500);
            assertThat(jdbc.queryForObject("select order_state from errand_order where id=?", String.class, bytes(order))).isEqualTo("UNPAID");
            assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and outcome='ALLOWED'", Integer.class, order)).isZero();
        } finally { jdbc.execute("ALTER TABLE errand_action_receipt DROP CHECK fail_unpaid_receipt"); }
        assertThat(post("/api/v2/admin/orders", admin.accessToken, key, payload).status()).isEqualTo(200);
    }

    @Test void unpaidReplayRechecksPermissionsAfterWaitingForTheOrderLock() throws Exception {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A);
        restrict(admin, operator, List.of("errand.orders"));
        var order = seed(admin, "UNPAID");
        var payload = unpaidCommand(operator, order, "CLOSE");
        var key = newKey("unpaid-revoke-waiting");
        assertThat(post("/api/v2/admin/orders", operator.accessToken, key, payload).status()).isEqualTo(200);
        try (var blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (var lock = blocker.prepareStatement("select id from errand_order where id=? for update")) {
                lock.setBytes(1, bytes(order));
                try (var rows = lock.executeQuery()) { assertThat(rows.next()).isTrue(); }
            }
            var retry = CompletableFuture.supplyAsync(() -> post("/api/v2/admin/orders", operator.accessToken, key, payload));
            assertThat(awaitLock("errand_order")).as("原回执重试已通过初始授权并等待订单锁").isTrue();
            restrict(admin, operator, List.of("errand.funds.refund"));
            blocker.commit();
            var denied = retry.get(15, TimeUnit.SECONDS);
            assertThat(denied.status()).as("撤权后不能读回原回执: %s", denied.body()).isEqualTo(403);
            assertThat(denied.body().has("receiptId")).isFalse();
        }
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and outcome='ALLOWED'", Integer.class, order)).isOne();
    }

    @Test void unpaidActionsNeedNoMfaOrApprovalAndForeignOrdersReturnNoFacts() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var dispatcher = registerAndLoginAdmin(SCHOOL_A);
        var foreign = registerAndLoginAdmin(SCHOOL_B);
        restrict(admin, dispatcher, List.of("errand.orders"));
        for (String action : List.of("CLOSE", "FORCE_CANCEL")) {
            var order = seed(admin, "UNPAID");
            var response = foreign.post("/api/v2/admin/orders", command(order, action));
            assertThat(response.status()).isIn(403, 404);
            assertThat(response.body().has("orderId")).isFalse();
            var ok = dispatcher.post("/api/v2/admin/orders", unpaidCommand(dispatcher, order, action));
            assertThat(ok.status()).as("%s", ok.body()).isEqualTo(200);
            assertThat(commands(order)).isZero();
            assertThat(jdbc.queryForObject("select order_state from errand_order where id=?", String.class,
                    bytes(order))).isEqualTo("CANCELLED");
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"CLOSE", "FORCE_CANCEL"})
    void creditedPaymentBetweenPreviewAndLockedExecutionCannotBecomeAnUnapprovedCancel(String action) throws Exception {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "UNPAID");
        var payload = unpaidCommand(admin, order, action);
        try (var payment = dataSource.getConnection()) {
            payment.setAutoCommit(false);
            try (var change = payment.prepareStatement("update errand_order set payment_state='PAID', "
                    + "order_state='PAID', paid_minor=fee_minor, payer_account_id=?, holding_account_id=?, "
                    + "paid_at=utc_timestamp(6), version=version+1 where id=?")) {
                change.setBytes(1, bytes(account("USER_WALLET", admin.accountId)));
                change.setBytes(2, bytes(account("PLATFORM_ESCROW", PublicId.random().value())));
                change.setBytes(3, bytes(order));
                assertThat(change.executeUpdate()).isOne();
            }
            var request = CompletableFuture.supplyAsync(() ->
                    admin.post("/api/v2/admin/orders", payload));
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            boolean waiting = false;
            while (!waiting && System.nanoTime() < limit) {
                waiting = jdbc.queryForObject("select count(*) from information_schema.processlist "
                        + "where id<>connection_id() and lower(info) like '%errand_order%' "
                        + "and lower(info) like '%for update%'", Integer.class) > 0;
                if (!waiting) Thread.sleep(20);
            }
            assertThat(waiting).as("资金事务已在订单行锁前等待本次付款提交").isTrue();
            payment.commit();
            var rejected = request.get(15, TimeUnit.SECONDS);
            assertThat(rejected.status()).isEqualTo(409);
            assertThat(rejected.code()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        }
        assertThat(commands(order)).isZero();
        assertThat(jdbc.queryForObject("select order_state from errand_order where id=?", String.class,
                bytes(order))).isEqualTo("PAID");
    }


    private tools.jackson.databind.node.ObjectNode command(String order, String action) {
        return body().put("orderId", order).put("bizType", "ERRAND").put("action", action)
                .put("reason", "本校订单处置测试");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"CLOSE", "FORCE_CANCEL"})
    void paymentCommittedBeforePostRejectsTheOriginalUnpaidPreviewAsARecoverableConflict(String action) {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(admin, "UNPAID");
        var payload = unpaidCommand(admin, order, action);
        jdbc.update("update errand_order set payment_state='PAID', order_state='PAID', paid_minor=fee_minor, "
                + "payer_account_id=?, holding_account_id=?, paid_at=utc_timestamp(6),version=version+1 where id=?",
                bytes(account("USER_WALLET", admin.accountId)), bytes(account("PLATFORM_ESCROW", PublicId.random().value())), bytes(order));
        var rejected = admin.post("/api/v2/admin/orders", payload);
        assertThat(rejected.code()).as("%s", rejected.body()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        assertThat(commands(order)).isZero();
        assertThat(jdbc.queryForObject("select order_state from errand_order where id=?", String.class, bytes(order))).isEqualTo("PAID");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void approvedAndUnapprovedExecutionsShareOneRequestKeyNamespace(boolean fundedFirst) throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A); var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A); var codes = bindTotp(operator);
        var unpaid = seed(author, "UNPAID"); var paid = seedFunded(author);
        var approval = approved(author, reviewer, paid, "ORDER_FORCE_CANCEL");
        var close = unpaidCommand(operator, unpaid, "CLOSE");
        var cancel = command(paid, "FORCE_CANCEL").put("approvalId", approval);
        var key = newKey("shared-execution-namespace");
        var first = fundedFirst ? mfaPost(operator, "/api/v2/admin/orders", cancel, codes.next(), key)
                : post("/api/v2/admin/orders", operator.accessToken, key, close);
        assertThat(first.status()).as("%s", first.body()).isEqualTo(200);
        var reused = fundedFirst ? post("/api/v2/admin/orders", operator.accessToken, key, close)
                : mfaPost(operator, "/api/v2/admin/orders", cancel, codes.next(), key);
        assertThat(reused.code()).as("%s", reused.body()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        assertThat(commands(paid)).isEqualTo(fundedFirst ? 1 : 0);
        assertThat(jdbc.queryForObject("select order_state from errand_order where id=?", String.class, bytes(unpaid)))
                .isEqualTo(fundedFirst ? "UNPAID" : "CANCELLED");
    }

    @Test void concurrentApprovedAndUnapprovedCommandsCannotBothConsumeTheSameKey() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A); var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A); var codes = bindTotp(operator);
        var unpaid = seed(author, "UNPAID"); var paid = seedFunded(author);
        var approval = approved(author, reviewer, paid, "ORDER_FORCE_CANCEL");
        var close = unpaidCommand(operator, unpaid, "CLOSE");
        var cancel = command(paid, "FORCE_CANCEL").put("approvalId", approval);
        var key = newKey("concurrent-shared-namespace"); var otp = codes.next();
        try (var blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (var lock = blocker.prepareStatement("select id from errand_order where id in (?,?) for update")) {
                lock.setBytes(1, bytes(unpaid)); lock.setBytes(2, bytes(paid));
                try (var rows = lock.executeQuery()) { assertThat(rows.next()).isTrue(); assertThat(rows.next()).isTrue(); }
            }
            var left = CompletableFuture.supplyAsync(() -> post("/api/v2/admin/orders", operator.accessToken, key, close));
            try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                var right = executor.submit(() -> mfaPost(operator, "/api/v2/admin/orders", cancel, otp, key));
                assertThat(awaitLocks("errand_order", 2)).isTrue();
                blocker.commit();
                var a = left.get(20, TimeUnit.SECONDS); var b = right.get(20, TimeUnit.SECONDS);
                assertThat(List.of(a.status(), b.status())).as("%s %s", a.body(), b.body()).containsExactlyInAnyOrder(200,409);
                assertThat(a.status() == 409 ? a.code() : b.code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id in (?,?) and outcome='ALLOWED'", Integer.class, unpaid, paid)).isOne();
    }

    @Test void legacyApprovedReceiptStillPreventsKeyReuseForAnUnpaidOrder() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A); var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A); var codes = bindTotp(operator);
        var paid = seedFunded(author); var unpaid = seed(author, "UNPAID");
        var approval = approved(author, reviewer, paid, "ORDER_FORCE_CANCEL");
        var payload = command(paid, "FORCE_CANCEL").put("approvalId", approval);
        var key = newKey("legacy-approved-key"); var otp = codes.next();
        var first = mfaPost(operator, "/api/v2/admin/orders", payload, otp, key);
        assertThat(first.status()).isEqualTo(200);
        // 模拟升级前只有审批承诺原回执的记录，不伪造或重算历史响应。
        jdbc.update("delete from errand_action_receipt where order_id=?", bytes(paid));
        var reused = post("/api/v2/admin/orders", operator.accessToken, key, unpaidCommand(operator, unpaid, "CLOSE"));
        assertThat(reused.code()).as("%s", reused.body()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        assertThat(mfaPost(operator, "/api/v2/admin/orders", payload, otp, key).body()).isEqualTo(first.body());
        assertThat(commands(paid)).isOne();
    }

    private tools.jackson.databind.node.ObjectNode unpaidCommand(Session admin, String order, String action) {
        var previewAction = action.equals("CLOSE") ? "ORDER_CLOSE" : "ORDER_FORCE_CANCEL";
        var preview = admin.get("/api/v2/admin/errand/orders/" + order + "/action-preview?action=" + previewAction);
        assertThat(preview.status()).as("%s", preview.body()).isEqualTo(200);
        assertThat(preview.body().path("feasible").asBoolean()).as("%s", preview.body()).isTrue();
        return command(order, action).put("expectedVersion", preview.body().path("orderVersion").asLong())
                .put("impactRevision", preview.body().path("impactRevision").asText());
    }

    private Response mfaPost(Session session, String path, tools.jackson.databind.JsonNode body, String code)
            throws Exception {
        return mfaPost(session,path,body,code,newKey("mfa-action"));
    }

    private Response mfaPost(Session session, String path, tools.jackson.databind.JsonNode body, String code, String key)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + serverPort + path))
                .timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer " + session.accessToken)
                .header("X-Client-Version", CLIENT_VERSION).header("Idempotency-Key", key)
                .header("X-MFA-Code", code).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        var result = client.send(request, HttpResponse.BodyHandlers.ofString());
        return new Response(result.statusCode(), json.readTree(result.body()), result);
    }

    private void restrict(Session admin, Session member, List<String> keys) {
        var request = body().put("name", "dispatch-" + PublicId.random().value()).put("description", "least privilege");
        var permissions = request.putArray("permissionKeys");
        keys.forEach(permissions::add);
        var created = post("/api/v2/admin/roles", admin.accessToken, newKey("role"), request);
        assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
        var assigned = put("/api/v2/admin/users/" + member.accountId + "/role", admin.accessToken,
                newKey("assign"), body().put("roleId", created.body().path("roleId").asText()));
        assertThat(assigned.status()).as("%s", assigned.body()).isEqualTo(200);
    }

    private String approved(Session author, Session reviewer, String order, String action) {
        return approved(author,reviewer,order,action,null);
    }
    private String approved(Session author, Session reviewer, String order, String action, Long amount) {
        var application=body().put("action",action).put("targetType","ERRAND_ORDER").put("targetId",order)
                .put("reason","real approved request for money authorization regression");
        if(amount!=null) application.put("amountMinor",amount).put("currency","CNY");
        var created = post("/api/v2/admin/approvals", author.accessToken, newKey("approval"),
                application);
        assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
        var id = created.body().path("id").asText();
        var decision = post("/api/v2/admin/approvals/" + id + "/decisions", reviewer.accessToken,
                newKey("review"), body().put("decision", "APPROVE").put("comment", "independent review"));
        assertThat(decision.status()).as("%s", decision.body()).isEqualTo(200);
        assertThat(decision.body().path("state").asText()).isEqualTo("APPROVED");
        return id;
    }

    private void assertUntouched(String order, String approval) {
        assertThat(jdbc.queryForObject("select version from errand_order where id=?", Long.class,
                bytes(order))).isEqualTo(1L);
        assertThat(commands(order)).isZero();
        assertThat(jdbc.queryForObject("select state from operation_approval where id=?", String.class,
                bytes(approval))).isEqualTo("APPROVED");
    }

    private int commands(String order) {
        return jdbc.queryForObject("select count(*) from commerce_settlement_command where tenant_id=? and aggregate_id=?",
                Integer.class, SCHOOL_A, bytes(order));
    }

    @Test void previewsAreScopedReadOnlyAndDependOnCorroboratedPayments() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var remoteAdmin = registerAndLoginAdmin(SCHOOL_B);
        var remote = registerAndLoginAdmin(SCHOOL_B);
        restrict(remoteAdmin,remote,List.of("errand.funds.cancel"));
        var operator = registerAndLoginAdmin(SCHOOL_A);
        restrict(admin,operator,List.of("errand.funds.cancel"));
        String order = seed(admin,"PAID");
        String route = "/api/v2/admin/errand/orders/" + order + "/action-preview?action=ORDER_FORCE_CANCEL";
        var before = previewWrites();
        var unknown = operator.get(route);
        assertThat(unknown.status()).as("%s",unknown.body()).isEqualTo(200);
        assertThat(unknown.body().path("reason").asString()).isEqualTo("FUNDING_UNCONFIRMED");
        assertThat(unknown.body().path("impacts").get(0).path("amount").isNull()
                || unknown.body().path("impacts").get(0).path("amount").isMissingNode()).isTrue();
        assertThat(unknown.raw().headers().allValues("Cache-Control").toString()).contains("no-store");
        assertThat(operator.get(route).body()).isEqualTo(unknown.body());
        assertThat(previewWrites()).isEqualTo(before);

        jdbc.update("""
                insert into payment_order(id,tenant_id,payer_id,biz_type,biz_id,amount_minor,currency,state,
                  channel,out_trade_no,idempotency_key,paid_at,version,created_at,updated_at)
                values(uuid_to_bin(?),?,uuid_to_bin(?),'ERRAND',uuid_to_bin(?),1200,'CNY','PAID',
                  'VIRTUAL',?,?,utc_timestamp(6),1,utc_timestamp(6),utc_timestamp(6))
                """,PublicId.random().value(),SCHOOL_A,admin.accountId,order,order,order);
        before = previewWrites();
        var known = operator.get(route);
        assertThat(known.status()).as("%s",known.body()).isEqualTo(200);
        assertThat(known.body().path("feasible").asBoolean()).as("%s",known.body()).isTrue();
        assertThat(known.body().path("impactRevision")).isNotEqualTo(unknown.body().path("impactRevision"));
        assertThat(known.body().path("impacts").get(0).path("amount").path("minor").asLong()).isEqualTo(1200);
        assertThat(operator.get(route).body()).isEqualTo(known.body());
        assertThat(previewWrites()).isEqualTo(before);
        var foreign = remote.get(route);
        assertThat(foreign.status()).as("%s", foreign.body()).isEqualTo(404);
        assertThat(operator.get(route.replace("ORDER_FORCE_CANCEL","ERRAND_RIDER_DEFAULT")).status()).isEqualTo(403);
    }

    @org.springframework.beans.factory.annotation.Autowired
    com.feige.v2.commerce.port.SettlementCommandPort settlementCommands;

    @org.springframework.beans.factory.annotation.Autowired
    com.feige.v2.money.application.SettlementApplicationService moneySettlements;
    @org.springframework.beans.factory.annotation.Autowired
    com.feige.v2.money.application.LedgerApplicationService moneyLedger;

    @Test void originalPartialRefundReadsItsOwnCommandAndNeverClaimsRegistrationAsLedgerPosting() {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reader = registerAndLoginAdmin(SCHOOL_A);
        restrict(author,reader,List.of("errand.funds.refund"));
        String order = seed(author,"PAID");
        String ticket = PublicId.random().value();
        jdbc.update("update errand_order set payment_state='REFUND_REQUESTED',pending_refund_ticket=uuid_to_bin(?),"
                + "refunded_minor=200 where id=uuid_to_bin(?)",ticket,order);
        jdbc.update("""
                insert into payment_order(id,tenant_id,payer_id,biz_type,biz_id,amount_minor,currency,state,
                  channel,out_trade_no,idempotency_key,paid_at,version,created_at,updated_at)
                values(uuid_to_bin(?),?,uuid_to_bin(?),'ERRAND',uuid_to_bin(?),1200,'CNY','PAID',
                  'VIRTUAL',?,?,utc_timestamp(6),1,utc_timestamp(6),utc_timestamp(6))
                """,PublicId.random().value(),SCHOOL_A,author.accountId,order,order,order);
        var event = order + ":ESCROW_REFUND:" + ticket;
        var amount = com.feige.v2.kernel.money.Money.ofCnyMinor(250);
        var accounts = jdbc.queryForMap("select bin_to_uuid(holding_account_id) h,bin_to_uuid(payer_account_id) p "
                + "from errand_order where id=uuid_to_bin(?)",order);
        var command = new com.feige.v2.contracts.money.SettlementCommand(event,
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.ESCROW_REFUND,PublicId.parse(order),
                "ERRAND_ORDER",SCHOOL_A,PublicId.parse((String) accounts.get("h")),
                PublicId.parse((String) accounts.get("p")),amount,java.time.Instant.now(),"preview-test");
        var route = "/api/v2/admin/errand/orders/" + order + "/action-preview?action=FORCE_REFUND&currency=CNY&amountMinor=";
        var unknown = reader.get(route + "250");
        assertThat(unknown.body().path("feasible").asBoolean()).isFalse();
        settlementCommands.submit(command);
        var before = previewWrites();
        var pending = reader.get(route + "250");
        assertThat(pending.status()).as("%s",pending.body()).isEqualTo(200);
        assertThat(pending.body().path("feasible").asBoolean()).as("%s",pending.body()).isTrue();
        var leg = pending.body().path("impacts").get(0);
        assertThat(leg.path("eventId").asString()).isEqualTo(event);
        assertThat(leg.path("subjectId").asString()).isEqualTo(author.accountId);
        assertThat(leg.path("amount").path("minor").asLong()).isEqualTo(command.amount().minor());
        assertThat(leg.path("disposition").asString()).isEqualTo("REGISTERED_NO_NEW");
        assertThat(pending.body().path("impactRevision")).isNotEqualTo(unknown.body().path("impactRevision"));
        assertThat(reader.get(route+"1001").body().path("feasible").asBoolean()).isFalse();
        assertThat(previewWrites()).isEqualTo(before);
        assertThat(settlementCommands.markRejected(event, "verification refusal")).isTrue();
        var rejectedBefore = previewWrites();
        var retry = reader.get(route + "250").body();
        var retryLeg = retry.required("impacts").get(0);
        assertThat(retry.required("feasible").asBoolean()).isTrue();
        assertThat(retry.required("approvalRequired").asBoolean()).isTrue();
        assertThat(retry.required("mfaRequired").asBoolean()).isTrue();
        assertThat(retry.required("requiredReviewers").asInt()).isOne();
        assertThat(retryLeg.required("amount").required("minor").asLong()).isEqualTo(250);
        assertThat(retryLeg.required("eventId").asString()).isEqualTo(event);
        assertThat(previewWrites()).isEqualTo(rejectedBefore);
        assertThat(jdbc.queryForObject("select state from commerce_settlement_command where business_event_id=?",
                String.class,event)).isEqualTo("REJECTED");
        assertThat(settlementCommands.submit(command))
                .isEqualTo(com.feige.v2.commerce.port.SettlementCommandPort.Outcome.ACCEPTED);
        assertThat(jdbc.queryForObject("select state from commerce_settlement_command where business_event_id=?",
                String.class,event)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select count(*) from commerce_settlement_command where business_event_id=?",
                Integer.class,event)).isOne();
        assertThat(retryLeg.required("originalCommandState").asString()).isEqualTo("REJECTED");
        assertThat(retryLeg.required("disposition").asString()).isEqualTo("RETRY_ORIGINAL_KEY");
        jdbc.update("update commerce_settlement_command set state='APPLIED' where business_event_id=?",event);
        var applied = reader.get(route + "250").body();
        assertThat(applied.path("impactRevision")).isNotEqualTo(pending.body().path("impactRevision"));
        var posted = applied.path("impacts").get(0).path("posted");
        assertThat(posted.isMissingNode() || posted.isNull()).isTrue();
        jdbc.update("update commerce_settlement_command set trace_id='unrelated' where business_event_id=?",event);
        assertThat(reader.get(route + "250").body()).isEqualTo(applied);
        jdbc.update("update ledger_account set balance_minor=? where id=uuid_to_bin(?)",250,accounts.get("h"));
        moneySettlements.settle(command,PublicId.parse(author.accountId));
        var postedBefore = previewWrites();
        var settled = reader.get(route + "250").body();
        assertThat(settled.path("impacts").get(0).path("posted").path("minor").asLong()).isEqualTo(250);
        assertThat(settled.path("impacts").get(0).path("domainReceipt").asBoolean()).isFalse();
        assertThat(settled.path("impactRevision")).isEqualTo(applied.path("impactRevision"));
        assertThat(previewWrites()).isEqualTo(postedBefore);
        moneyLedger.reverse(event,"preview-reversal:" + event,PublicId.parse(author.accountId));
        assertThat(reader.get(route+"250").body().path("impacts").get(0).path("posted").path("minor").asLong()).isZero();

    }
    @Test void applicationAndReviewReadTheSameFrozenErrandDecision() {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(author,"PAID");
        jdbc.update("""
                insert into payment_order(id,tenant_id,payer_id,biz_type,biz_id,amount_minor,currency,state,
                  channel,out_trade_no,idempotency_key,paid_at,version,created_at,updated_at)
                values(uuid_to_bin(?),?,uuid_to_bin(?),'ERRAND',uuid_to_bin(?),1200,'CNY','PAID',
                  'VIRTUAL',?,?,utc_timestamp(6),1,utc_timestamp(6),utc_timestamp(6))
                """,PublicId.random().value(),SCHOOL_A,author.accountId,order,order,order);
        var route = "/api/v2/admin/errand/orders/" + order + "/action-preview?action=ORDER_FORCE_CANCEL";
        var impact = author.get(route);
        assertThat(impact.status()).as("%s",impact.body()).isEqualTo(200);
        var created = author.post("/api/v2/admin/approvals",body().put("action","ORDER_FORCE_CANCEL")
                .put("targetType","ERRAND_ORDER").put("targetId",order).put("reason","复核该单付款人的退款"));
        assertThat(created.status()).as("%s",created.body()).isEqualTo(201);
        var frozen = created.body().path("errandCommitment");
        assertThat(frozen.path("impactRevision").asString()).isEqualTo(impact.body().path("impactRevision").asString());
        assertThat(frozen.path("impacts").get(0).path("amount").path("minor").asLong()).isEqualTo(1200);
        jdbc.update("update errand_order set version=version+1 where id=uuid_to_bin(?)",order);
        var details = author.get("/api/v2/admin/approvals/" + created.body().path("id").asString());
        assertThat(details.body().path("errandCommitment")).isEqualTo(frozen);
    }

    @Test void staleFrozenErrandCancelIsRejectedBeforeAnySettlementCommand() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A);
        var codes = bindTotp(operator);
        restrict(author, operator, List.of("errand.funds.cancel"));
        var order = seed(author, "PAID");
        jdbc.update("""
                insert into payment_order(id,tenant_id,payer_id,biz_type,biz_id,amount_minor,currency,state,
                  channel,out_trade_no,idempotency_key,paid_at,version,created_at,updated_at)
                values(uuid_to_bin(?),?,uuid_to_bin(?),'ERRAND',uuid_to_bin(?),1200,'CNY','PAID',
                  'VIRTUAL',?,?,utc_timestamp(6),1,utc_timestamp(6),utc_timestamp(6))
                """,PublicId.random().value(),SCHOOL_A,author.accountId,order,order,order);
        var approval = approved(author, reviewer, order, "ORDER_FORCE_CANCEL");
        jdbc.update("update errand_order set version=version+1 where id=?", bytes(order));
        var response = mfaPost(operator, "/api/v2/admin/orders",
                command(order, "FORCE_CANCEL").put("approvalId", approval), codes.next());
        assertThat(response.status()).as("%s", response.body()).isEqualTo(409);
        assertThat(commands(order)).isZero();
        assertThat(jdbc.queryForObject("select state from operation_approval where id=?", String.class,
                bytes(approval))).isEqualTo("APPROVED");
    }

    @Test void changedFundingFactInvalidatesFrozenImpactBeforeExecution() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A);
        var codes = bindTotp(operator);
        restrict(author, operator, List.of("errand.funds.cancel"));
        var order = seed(author, "PAID");
        var payment = PublicId.random().value();
        jdbc.update("""
                insert into payment_order(id,tenant_id,payer_id,biz_type,biz_id,amount_minor,currency,state,
                  channel,out_trade_no,idempotency_key,paid_at,version,created_at,updated_at)
                values(uuid_to_bin(?),?,uuid_to_bin(?),'ERRAND',uuid_to_bin(?),1200,'CNY','PAID',
                  'VIRTUAL',?,?,utc_timestamp(6),1,utc_timestamp(6),utc_timestamp(6))
                """,payment,SCHOOL_A,author.accountId,order,order,order);
        var approval = approved(author, reviewer, order, "ORDER_FORCE_CANCEL");
        jdbc.update("update payment_order set amount_minor=1300 where id=uuid_to_bin(?)", payment);
        var response = mfaPost(operator, "/api/v2/admin/orders",
                command(order, "FORCE_CANCEL").put("approvalId", approval), codes.next());
        assertThat(response.status()).as("%s", response.body()).isEqualTo(409);
        assertThat(commands(order)).isZero();
        assertThat(jdbc.queryForObject("select state from operation_approval where id=?", String.class,
                bytes(approval))).isEqualTo("APPROVED");
    }

    @Test void concurrentApprovedExecutionsProduceOneFinancialFact() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var left = registerAndLoginAdmin(SCHOOL_A);
        var right = registerAndLoginAdmin(SCHOOL_A);
        var leftCodes = bindTotp(left);
        var rightCodes = bindTotp(right);
        restrict(author, left, List.of("errand.funds.cancel"));
        restrict(author, right, List.of("errand.funds.cancel"));
        var order = seedFunded(author);
        var approval = approved(author, reviewer, order, "ORDER_FORCE_CANCEL");
        var payload = command(order, "FORCE_CANCEL").put("approvalId", approval);
        var gate = new java.util.concurrent.CyclicBarrier(2);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { gate.await(10, TimeUnit.SECONDS); return mfaPost(left, "/api/v2/admin/orders", payload.deepCopy(), leftCodes.next()); });
            var second = executor.submit(() -> { gate.await(10, TimeUnit.SECONDS); return mfaPost(right, "/api/v2/admin/orders", payload.deepCopy(), rightCodes.next()); });
            var a = first.get(30, TimeUnit.SECONDS);
            var b = second.get(30, TimeUnit.SECONDS);
            assertThat(List.of(a.status(), b.status())).as("%s %s",a.body(),b.body()).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(commands(order)).isOne();
        assertThat(jdbc.queryForObject("select state from operation_approval where id=?", String.class,bytes(approval))).isEqualTo("EXECUTED");
    }

    @Test void originalActorRecoversTheExactReceiptWithoutRepostingMoney() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A);
        var codes = bindTotp(operator);
        restrict(author, operator, List.of("errand.funds.cancel"));
        var order = seedFunded(author);
        var approval = approved(author, reviewer, order, "ORDER_FORCE_CANCEL");
        var payload = command(order,"FORCE_CANCEL").put("approvalId",approval);
        var key = newKey("original-receipt");
        var originalCode = codes.next();
        var first = mfaPost(operator,"/api/v2/admin/orders",payload,originalCode,key);
        assertThat(first.status()).as("%s",first.body()).isEqualTo(200);
        int commandCount = commands(order);
        var firstAudit = first.body().required("auditLogId").asString();
        jdbc.update("update errand_order set version=version+1 where id=?",bytes(order));
        var replay = mfaPost(operator,"/api/v2/admin/orders",payload,originalCode,key);
        assertThat(replay.status()).as("%s",replay.body()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(first.body());
        assertThat(commands(order)).isEqualTo(commandCount);
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where id=?",Integer.class,bytes(firstAudit))).isOne();
        var newKeyAttempt = mfaPost(operator,"/api/v2/admin/orders",payload,codes.next());
        assertThat(newKeyAttempt.status()).as("new key must not own the original receipt: %s",newKeyAttempt.body()).isEqualTo(409);
        var changed = mfaPost(operator,"/api/v2/admin/orders",payload.deepCopy().put("reason","different intent"),codes.next(),key);
        assertThat(changed.status()).isEqualTo(409);
        assertThat(commands(order)).isEqualTo(commandCount);
        var otherOperator=registerAndLoginAdmin(SCHOOL_A);
        restrict(author,otherOperator,List.of("errand.funds.cancel"));
        var otherActor=mfaPost(otherOperator,"/api/v2/admin/orders",payload,originalCode,key);
        assertThat(otherActor.status()).isEqualTo(409);
        var remote=registerAndLoginAdmin(SCHOOL_B);
        var foreign=mfaPost(remote,"/api/v2/admin/orders",payload,originalCode,key);
        assertThat(foreign.status()).isIn(403,404);
        assertThat(foreign.body().has("auditLogId")).isFalse();
        restrict(author,operator,List.of("errand.orders"));
        assertThat(mfaPost(operator,"/api/v2/admin/orders",payload,originalCode,key).status()).isEqualTo(403);
        assertThat(commands(order)).isEqualTo(commandCount);
    }

    @Test void riderRevocationSerializesBeforeApprovedCompletion() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A);
        restrict(author,operator,List.of("errand.funds.complete"));
        var codes = bindTotp(operator);
        var order = seed(author,"ACCEPTED");
        jdbc.update("update errand_order set order_state='DELIVERED_AWAITING_CONFIRMATION',picked_up_at=accepted_at,delivered_at=accepted_at,auto_complete_deadline_at=utc_timestamp(6)+interval 48 hour where id=?",bytes(order));
        var preview = author.get("/api/v2/admin/errand/orders/"+order+"/action-preview?action=ORDER_FORCE_COMPLETE");
        assertThat(preview.body().path("feasible").asBoolean()).as("%s",preview.body()).isTrue();
        var approval = approved(author,reviewer,order,"ORDER_FORCE_COMPLETE");
        var rider = jdbc.queryForObject("select rider_id from errand_order where id=?",byte[].class,bytes(order));
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (var revoke = connection.prepareStatement("update errand_rider_profile set approved_at=null,denied_at=utc_timestamp(6),version=version+1 where account_id=?")) {
                revoke.setBytes(1,rider);
                assertThat(revoke.executeUpdate()).isOne();
            }
            try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                var response = executor.submit(() -> mfaPost(operator,"/api/v2/admin/orders",
                        command(order,"FORCE_COMPLETE").put("approvalId",approval),codes.next()));
                assertThat(awaitLock("errand_rider_profile")).as("execution must lock current rider qualification").isTrue();
                connection.commit();
                assertThat(response.get(20,TimeUnit.SECONDS).status()).isEqualTo(409);
            }
        }
        assertUntouched(order,approval);
    }

    @Test void receiptPersistenceFailureRollsBackBusinessAuditAndApproval() throws Exception {
        var author = registerAndLoginAdmin(SCHOOL_A);
        var reviewer = registerAndLoginAdmin(SCHOOL_A);
        var operator = registerAndLoginAdmin(SCHOOL_A);
        restrict(author,operator,List.of("errand.funds.cancel"));
        var codes = bindTotp(operator);
        var order = seedFunded(author);
        var approval = approved(author,reviewer,order,"ORDER_FORCE_CANCEL");
        var payload = command(order,"FORCE_CANCEL").put("approvalId",approval);
        var key = newKey("receipt-rollback");
        jdbc.execute("ALTER TABLE errand_approval_commitment ADD CONSTRAINT fail_errand_receipt CHECK (approval_id <> X'"
                + java.util.HexFormat.of().formatHex(bytes(approval)) + "' OR execution_receipt IS NULL)");
        try {
            var failed = mfaPost(operator,"/api/v2/admin/orders",payload,codes.next(),key);
            assertThat(failed.status()).as("%s",failed.body()).isEqualTo(500);
            assertUntouched(order,approval);
            assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and action='ORDER_FORCE_CANCEL' and outcome='ALLOWED'",Integer.class,order)).isZero();
            assertThat(jdbc.queryForObject("select execution_receipt from errand_approval_commitment where approval_id=?",String.class,bytes(approval))).isNull();
        } finally { jdbc.execute("ALTER TABLE errand_approval_commitment DROP CHECK fail_errand_receipt"); }
        assertThat(mfaPost(operator,"/api/v2/admin/orders",payload,codes.next(),key).status()).isEqualTo(200);
        assertThat(commands(order)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and action='ORDER_FORCE_CANCEL' and outcome='ALLOWED'",Integer.class,order)).isOne();
    }

    @Test void workerStateChangeWithoutOrderVersionInvalidatesOriginalCommandApproval() throws Exception {
        var author=registerAndLoginAdmin(SCHOOL_A);
        var reviewer=registerAndLoginAdmin(SCHOOL_A);
        var operator=registerAndLoginAdmin(SCHOOL_A);
        restrict(author,operator,List.of("errand.funds.refund"));
        var codes=bindTotp(operator);
        var order=seedFunded(author);
        var ticket=PublicId.random().value();
        jdbc.update("update errand_order set payment_state='REFUND_REQUESTED',pending_refund_ticket=uuid_to_bin(?),refunded_minor=200 where id=?",ticket,bytes(order));
        var accounts=jdbc.queryForMap("select bin_to_uuid(holding_account_id) h,bin_to_uuid(payer_account_id) p from errand_order where id=?",bytes(order));
        var event=order+":ESCROW_REFUND:"+ticket;
        var original=new com.feige.v2.contracts.money.SettlementCommand(event,
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.ESCROW_REFUND,PublicId.parse(order),
                "ERRAND_ORDER",SCHOOL_A,PublicId.parse((String)accounts.get("h")),PublicId.parse((String)accounts.get("p")),
                com.feige.v2.kernel.money.Money.ofCnyMinor(250),java.time.Instant.now(),"worker-race");
        settlementCommands.submit(original);
        assertThat(settlementCommands.markRejected(event,"initial rejection")).isTrue();
        var approval=approved(author,reviewer,order,"FORCE_REFUND",250L);
        try(var connection=dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try(var retry=connection.prepareStatement("update commerce_settlement_command set state='PENDING' where business_event_id=?")) {
                retry.setString(1,event); assertThat(retry.executeUpdate()).isOne();
            }
            try(var executor=java.util.concurrent.Executors.newSingleThreadExecutor()) {
                var result=executor.submit(() -> mfaPost(operator,"/api/v2/admin/orders",
                        command(order,"FORCE_REFUND").put("approvalId",approval).put("amountMinor",250).put("currency","CNY"),codes.next()));
                assertThat(awaitLock("commerce_settlement_command")).as("execution waits for the real worker command row").isTrue();
                connection.commit();
                assertThat(result.get(20,TimeUnit.SECONDS).status()).isEqualTo(409);
            }
        }
        assertThat(commands(order)).isOne();
        assertThat(jdbc.queryForObject("select version from errand_order where id=?",Long.class,bytes(order))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select state from commerce_settlement_command where business_event_id=?",String.class,event)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select state from operation_approval where id=?",String.class,bytes(approval))).isEqualTo("APPROVED");
    }

    @Test void disputeApprovalsBindBothStageAndDirectionEvenWithZeroMoneyLegs() throws Exception {
        for (boolean postSale:List.of(false,true)) for(boolean uphold:List.of(false,true)) {
            var author=registerAndLoginAdmin(SCHOOL_A);
            var reviewer=registerAndLoginAdmin(SCHOOL_A);
            var operator=registerAndLoginAdmin(SCHOOL_A);
            restrict(author,operator,List.of("errand.funds.resolve-dispute"));
            var codes=bindTotp(operator);
            var authorCodes=bindTotp(author);
            var reviewerCodes=bindTotp(reviewer);
            var order=seedDispute(author,postSale);
            var action=(postSale?"ERRAND_POSTSALE_DISPUTE_":"ERRAND_CONFIRM_DISPUTE_")+(uphold?"UPHOLD":"REJECT");
            var approval=approved(author,reviewer,order,action);
            var prefix="/api/v2/admin/errand/orders/"+order+"/";
            var suffix=postSale?"post-completion-dispute/resolve":"dispute/resolve";
            var other=postSale?"dispute/resolve":"post-completion-dispute/resolve";
            var payload=body().put("approvalId",approval).put("upholdUser",uphold)
                    .put("resolutionNote","核验已冻结的具体争议决定").put("reason","按原审批执行");
            assertThat(mfaPost(author,prefix+suffix,payload.deepCopy().put("upholdUser",!uphold),authorCodes.next()).status()).isEqualTo(409);
            assertThat(mfaPost(reviewer,prefix+other,payload,reviewerCodes.next()).status()).isEqualTo(409);
            assertUntouched(order,approval);
            var key=newKey("exact-dispute");
            var originalCode=codes.next();
            var result=mfaPost(operator,prefix+suffix,payload,originalCode,key);
            assertThat(result.status()).as("%s: %s",action,result.body()).isEqualTo(200);
            assertThat(mfaPost(operator,prefix+suffix,payload,originalCode,key).body()).isEqualTo(result.body());
            assertThat(commands(order)).isZero();
        }
    }

    @Test void disputeResolutionIsVisibleToBothParticipantsInTradeInbox() throws Exception {
        for (boolean postSale : List.of(false, true)) {
            var author = registerAndLoginAdmin(SCHOOL_A);
            var reviewer = registerAndLoginAdmin(SCHOOL_A);
            var operator = registerAndLoginAdmin(SCHOOL_A);
            var rider = registerAndLogin(SCHOOL_A);
            restrict(author, operator, List.of("errand.funds.resolve-dispute"));
            var codes = bindTotp(operator);
            var order = seedDispute(author, rider, postSale);
            var action = (postSale ? "ERRAND_POSTSALE_DISPUTE_" : "ERRAND_CONFIRM_DISPUTE_") + "REJECT";
            var approval = approved(author, reviewer, order, action);
            var suffix = postSale ? "post-completion-dispute/resolve" : "dispute/resolve";
            var payload = body().put("approvalId", approval).put("upholdUser", false)
                    .put("resolutionNote", "站内通知贯穿验证").put("reason", "核对参与方收件箱");

            var resolved = mfaPost(operator, "/api/v2/admin/errand/orders/" + order + "/" + suffix,
                    payload, codes.next());
            assertThat(resolved.status()).as("%s", resolved.body()).isEqualTo(200);

            for (Session participant : List.of(author, rider)) {
                var inbox = participant.get("/api/v2/notifications/platform?category=TRADE&limit=50");
                assertThat(inbox.status()).as("%s", inbox.body()).isEqualTo(200);
                var items = inbox.body().path("items");
                var matching = new java.util.ArrayList<tools.jackson.databind.JsonNode>();
                for (var item : items) {
                    if (order.equals(item.path("targetId").asText())) {
                        matching.add(item);
                    }
                }
                assertThat(matching).as("participant=%s postSale=%s", participant.accountId, postSale)
                        .hasSize(1);
                var item = matching.get(0);
                assertThat(item.path("category").asText()).isEqualTo("TRADE");
                assertThat(item.path("targetType").asText()).isEqualTo("ERRAND_ORDER");
                assertThat(item.path("title").asText()).contains("争议");
            }
        }
    }

    @Test void completionAndOriginalEarningRetryKeepOneCommandAndRecoverOriginalReceipts() throws Exception {
        var author=registerAndLoginAdmin(SCHOOL_A);
        var reviewer=registerAndLoginAdmin(SCHOOL_A);
        var operator=registerAndLoginAdmin(SCHOOL_A);
        restrict(author,operator,List.of("errand.funds.complete","errand.funds.retry-earnings"));
        var codes=bindTotp(operator);
        var order=seed(author,"ACCEPTED");
        jdbc.update("update errand_order set order_state='DELIVERED_AWAITING_CONFIRMATION',picked_up_at=accepted_at,delivered_at=accepted_at,auto_complete_deadline_at=utc_timestamp(6)+interval 48 hour where id=?",bytes(order));
        var completion=approved(author,reviewer,order,"ORDER_FORCE_COMPLETE");
        var first=mfaPost(operator,"/api/v2/admin/orders",command(order,"FORCE_COMPLETE").put("approvalId",completion),codes.next());
        assertThat(first.status()).as("%s",first.body()).isEqualTo(200);
        assertThat(commands(order)).isOne();
        String event=jdbc.queryForObject("select business_event_id from commerce_settlement_command where aggregate_id=?",String.class,bytes(order));
        assertThat(settlementCommands.markRejected(event,"temporary earning failure")).isTrue();
        var retryApproval=approved(author,reviewer,order,"ESCROW_RELEASE");
        var payload=command(order,"FORCE_RELEASE_ESCROW").put("approvalId",retryApproval);
        var key=newKey("retry-original-earning");
        var retried=mfaPost(operator,"/api/v2/admin/orders",payload,codes.next(),key);
        assertThat(retried.status()).as("%s",retried.body()).isEqualTo(200);
        assertThat(commands(order)).isOne();
        assertThat(jdbc.queryForObject("select state from commerce_settlement_command where business_event_id=?",String.class,event)).isEqualTo("PENDING");
        assertThat(mfaPost(operator,"/api/v2/admin/orders",payload,codes.next(),key).body()).isEqualTo(retried.body());
        assertThat(commands(order)).isOne();
    }

    @Test void conflictingGlobalEventPayloadRollsBackOrderAuditAndApproval() throws Exception {
        var author=registerAndLoginAdmin(SCHOOL_A);
        var reviewer=registerAndLoginAdmin(SCHOOL_A);
        var operator=registerAndLoginAdmin(SCHOOL_A);
        restrict(author,operator,List.of("errand.funds.complete"));
        var codes=bindTotp(operator);
        var order=seed(author,"ACCEPTED");
        jdbc.update("update errand_order set order_state='DELIVERED_AWAITING_CONFIRMATION',picked_up_at=accepted_at,delivered_at=accepted_at,auto_complete_deadline_at=utc_timestamp(6)+interval 48 hour where id=?",bytes(order));
        var approval=approved(author,reviewer,order,"ORDER_FORCE_COMPLETE");
        var rider=jdbc.queryForObject("select bin_to_uuid(rider_id) from errand_order where id=?",String.class,bytes(order));
        var payee=jdbc.queryForObject("select bin_to_uuid(id) from ledger_account where tenant_id=? and kind='RIDER_EARNING' and owner_id=?",String.class,SCHOOL_A,bytes(rider));
        var event=order+":RIDER_EARNING";
        settlementCommands.submit(new com.feige.v2.contracts.money.SettlementCommand(event,
                com.feige.v2.contracts.money.SettlementCommand.SettlementKind.RIDER_EARNING,PublicId.random(),"ERRAND_ORDER",
                SCHOOL_A,null,PublicId.parse(payee),com.feige.v2.kernel.money.Money.ofCnyMinor(1200),java.time.Instant.now(),"different-aggregate"));
        var result=mfaPost(operator,"/api/v2/admin/orders",command(order,"FORCE_COMPLETE").put("approvalId",approval),codes.next());
        assertThat(result.status()).as("%s",result.body()).isEqualTo(409);
        assertThat(result.code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        assertUntouched(order,approval);
        assertThat(jdbc.queryForObject("select count(*) from commerce_settlement_command where business_event_id=?",Integer.class,event)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from errand_completion_fact where order_id=?",Integer.class,bytes(order))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and action='ORDER_FORCE_COMPLETE' and outcome='ALLOWED'",Integer.class,order)).isZero();
    }

    @Test void oneExecutionKeyCannotConsumeTwoDifferentApprovals() throws Exception {
        var author=registerAndLoginAdmin(SCHOOL_A);
        var reviewer=registerAndLoginAdmin(SCHOOL_A);
        var operator=registerAndLoginAdmin(SCHOOL_A);
        restrict(author,operator,List.of("errand.funds.cancel"));
        var codes=bindTotp(operator);
        var left=seedFunded(author); var right=seedFunded(reviewer);
        var leftApproval=approved(author,reviewer,left,"ORDER_FORCE_CANCEL");
        var rightApproval=approved(author,reviewer,right,"ORDER_FORCE_CANCEL");
        var key=newKey("one-execution-identity");
        var leftCode=codes.next();var rightCode=codes.next();
        assertThat(mfaPost(operator,"/api/v2/admin/orders",command(left,"FORCE_CANCEL").put("approvalId",leftApproval),leftCode,key).status()).isEqualTo(200);
        var reused=mfaPost(operator,"/api/v2/admin/orders",command(right,"FORCE_CANCEL").put("approvalId",rightApproval),rightCode,key);
        assertThat(reused.status()).as("same actor/key cannot execute a second approval: %s",reused.body()).isEqualTo(409);
        assertThat(reused.code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        assertUntouched(right,rightApproval);
        assertThat(commands(left)).isOne();
    }

    @Test void concurrentDifferentApprovalsCannotShareOneSuccessfulExecutionKey() throws Exception {
        var author=registerAndLoginAdmin(SCHOOL_A);
        var reviewer=registerAndLoginAdmin(SCHOOL_A);
        var operator=registerAndLoginAdmin(SCHOOL_A);
        restrict(author,operator,List.of("errand.funds.cancel"));
        var codes=bindTotp(operator);
        var left=seedFunded(author);var right=seedFunded(reviewer);
        var leftApproval=approved(author,reviewer,left,"ORDER_FORCE_CANCEL");
        var rightApproval=approved(author,reviewer,right,"ORDER_FORCE_CANCEL");
        var key=newKey("concurrent-execution-identity");
        var leftCode=codes.next();var rightCode=codes.next();
        try(var blocker=dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try(var lock=blocker.prepareStatement("select id from errand_order where id in (?,?) for update")) {
                lock.setBytes(1,bytes(left));lock.setBytes(2,bytes(right));
                try(var rows=lock.executeQuery()){assertThat(rows.next()).isTrue();assertThat(rows.next()).isTrue();}
            }
            try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var a=executor.submit(() -> mfaPost(operator,"/api/v2/admin/orders",command(left,"FORCE_CANCEL").put("approvalId",leftApproval),leftCode,key));
                assertThat(awaitLocks("errand_order",1)).as("first MFA completed before second request").isTrue();
                var b=executor.submit(() -> mfaPost(operator,"/api/v2/admin/orders",command(right,"FORCE_CANCEL").put("approvalId",rightApproval),rightCode,key));
                assertThat(awaitLocks("errand_order",2)).as("both MFA checks completed; financial transactions race").isTrue();
                blocker.commit();
                var x=a.get(25,TimeUnit.SECONDS);var y=b.get(25,TimeUnit.SECONDS);
                assertThat(List.of(x.status(),y.status())).as("%s %s",x.body(),y.body()).containsExactlyInAnyOrder(200,409);
                assertThat(x.status()==409?x.code():y.code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
            }
        }
        assertThat(commands(left)+commands(right)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id in (?,?) and action='ORDER_FORCE_CANCEL' and outcome='ALLOWED'",Integer.class,left,right)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from operation_approval where id in (?,?) and state='EXECUTED'",Integer.class,bytes(leftApproval),bytes(rightApproval))).isOne();
        assertThat(jdbc.queryForObject("select count(*) from operation_approval where id in (?,?) and state='APPROVED'",Integer.class,bytes(leftApproval),bytes(rightApproval))).isOne();
    }

    private String seedDispute(Session author,boolean postSale) {
        var order=seed(author,"ACCEPTED");
        var kind=postSale?"POST_SALE":"AWAITING_CONFIRMATION";
        jdbc.update("update errand_order set order_state=?,picked_up_at=accepted_at,delivered_at=accepted_at,"
                + "dispute_status='OPEN',dispute_kind=?,dispute_opened_at=utc_timestamp(6),dispute_opened_by=?,dispute_category='DELIVERY',"
                + "payment_state='REFUNDED_FULL',refunded_minor=paid_minor where id=?",postSale?"POST_COMPLETION_DISPUTE":"DISPUTED",kind,bytes(author.accountId),bytes(order));
        if(postSale) {
            jdbc.update("update errand_order set completion_method='ADMIN_MANUAL',completed_at=utc_timestamp(6),rider_income_minor=1200,settlement_state='SETTLEMENT_REQUESTED' where id=?",bytes(order));
            jdbc.update("insert into errand_completion_fact(order_id,tenant_id,method,operator_id,operator_kind,completed_at,order_version,created_at) "
                    + "values(?,?,'ADMIN_MANUAL',?,'ADMIN',utc_timestamp(6),1,utc_timestamp(6))",bytes(order),author.tenantId,bytes(author.accountId));
        }
        jdbc.update("insert into errand_dispute(id,tenant_id,order_id,kind,category,description,opened_by,opened_at,status,version,updated_at) "
                + "values(uuid_to_bin(uuid()),?,?,?,'DELIVERY','evidence',?,utc_timestamp(6),'OPEN',1,utc_timestamp(6))",author.tenantId,bytes(order),kind,bytes(author.accountId));
        return order;
    }

    private String seedDispute(Session author, Session rider, boolean postSale) {
        var order = seedDispute(author, postSale);
        jdbc.update("update errand_order set rider_id=? where id=?", bytes(rider.accountId), bytes(order));
        jdbc.update("insert into errand_rider_profile(account_id,tenant_id,qualification_level,approved_at,version,online) "
                + "values(?,?,'VERIFIED',utc_timestamp(6),1,1)", bytes(rider.accountId), rider.tenantId);
        return order;
    }

    private boolean awaitLock(String table) throws InterruptedException { return awaitLocks(table,1); }
    private boolean awaitLocks(String table,int minimum) throws InterruptedException {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        do {
            if (jdbc.queryForObject("select count(*) from information_schema.processlist where id<>connection_id() and lower(info) like ? and lower(info) like '%for update%'",Integer.class,"%"+table+"%")>=minimum) return true;
            Thread.sleep(20);
        } while (System.nanoTime()<deadline);
        return false;
    }

    private String seedFunded(Session author) {
        var order = seed(author,"PAID");
        jdbc.update("""
                insert into payment_order(id,tenant_id,payer_id,biz_type,biz_id,amount_minor,currency,state,
                  channel,out_trade_no,idempotency_key,paid_at,version,created_at,updated_at)
                values(uuid_to_bin(?),?,uuid_to_bin(?),'ERRAND',uuid_to_bin(?),1200,'CNY','PAID',
                  'VIRTUAL',?,?,utc_timestamp(6),1,utc_timestamp(6),utc_timestamp(6))
                """,PublicId.random().value(),SCHOOL_A,author.accountId,order,order,order);
        return order;
    }
    private Map<String,Long> previewWrites() {
        var values = new java.util.LinkedHashMap<String,Long>();
        for (String table : List.of("ledger_account","errand_order","errand_dispute","operation_approval",
                "operation_approval_decision","commerce_command_claim","commerce_settlement_command",
                "settlement_record","money_ledger_entry","outbox_event","operation_audit","notification",
                "trade_order_move","refund_order")) {
            values.put(table,jdbc.queryForObject("select count(*) from " + table,Long.class));
        }
        values.put("orderVersions",jdbc.queryForObject("select coalesce(sum(version),0) from errand_order",Long.class));
        values.put("tickets",jdbc.queryForObject("select count(pending_refund_ticket) from errand_order",Long.class));
        values.put("disputeVersions",jdbc.queryForObject("select coalesce(sum(version),0) from errand_dispute",Long.class));
        return values;
    }
    private String seed(Session owner, String state) {
        var order = PublicId.random();
        var payer = state.equals("UNPAID") ? null : account("USER_WALLET", owner.accountId,owner.tenantId);
        var holding = state.equals("UNPAID") ? null : account("PLATFORM_ESCROW", PublicId.random().value(),owner.tenantId);
        var at = LocalDateTime.now(ZoneOffset.UTC).minusHours(2);
        var rider = state.equals("ACCEPTED") ? UuidBytes.toBytes(PublicId.random().uuid()) : null;
        boolean unpaid = state.equals("UNPAID");
        jdbc.update("""
                insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,rider_id,required_rider_tier,
                  distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,refunded_minor,
                  payer_account_id,holding_account_id,currency,pickup_point,deliver_to_point,order_state,payment_state,
                  settlement_state,paid_at,accepted_at,accept_window_minutes,pickup_window_minutes,
                  delivery_window_minutes,rider_default_bps,version,created_at,updated_at)
                values (?,?,?,?,?,?,1,800,?,?,'DELIVERY',1200,?,0,?,?,'CNY','a','b',?,?,'NOT_SETTLED',?,?,10,10,10,1000,1,?,?)
                """, UuidBytes.toBytes(order.uuid()), owner.tenantId, order.value(), bytes(owner.accountId),
                UuidBytes.toBytes(PublicId.random().uuid()), rider, at, at.plusHours(4), unpaid ? 0 : 1200,
                unpaid ? null : bytes(payer), unpaid ? null : bytes(holding), state, unpaid ? "UNPAID" : "PAID", unpaid ? null : at,
                rider == null ? null : at, at, at);
        if (rider != null) {
            jdbc.update("insert into errand_rider_profile(account_id,tenant_id,qualification_level,approved_at,version,online) "
                    + "values(?,?,'VERIFIED',utc_timestamp(6),1,1)",rider,owner.tenantId);
            account("RIDER_EARNING",UuidBytes.fromBytes(rider).toString(),owner.tenantId);
            insertPayment(owner,order.value());
        }
        return order.value();
    }

    private void insertPayment(Session owner,String order) {
        jdbc.update("""
                insert into payment_order(id,tenant_id,payer_id,biz_type,biz_id,amount_minor,currency,state,
                  channel,out_trade_no,idempotency_key,paid_at,version,created_at,updated_at)
                values(uuid_to_bin(?),?,uuid_to_bin(?),'ERRAND',uuid_to_bin(?),1200,'CNY','PAID',
                  'VIRTUAL',?,?,utc_timestamp(6),1,utc_timestamp(6),utc_timestamp(6))
                """,PublicId.random().value(),owner.tenantId,owner.accountId,order,order,order);
    }

    private String account(String kind, String owner) { return account(kind,owner,SCHOOL_A); }
    private String account(String kind, String owner,long tenant) {
        var id = PublicId.random().value();
        jdbc.update("""
                insert into ledger_account(id,tenant_id,kind,owner_id,currency,balance_minor,frozen_minor,version,frozen,account_nature,opened_at)
                values(?,?,?,?,'CNY',0,0,1,0,'LIABILITY',?)
                """, bytes(id), tenant, kind, bytes(owner), LocalDateTime.now(ZoneOffset.UTC));
        return id;
    }

    private static byte[] bytes(String id) { return UuidBytes.toBytes(PublicId.parse(id).uuid()); }
}
