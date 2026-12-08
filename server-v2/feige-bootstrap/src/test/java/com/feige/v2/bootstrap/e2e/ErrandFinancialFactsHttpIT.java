package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.PaymentOrderRepository;
import com.feige.v2.money.port.RefundOrderRepository;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.commerce.application.ErrandApplicationService;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.bootstrap.event.CommerceSettlementWorker;
import java.time.Instant;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class ErrandFinancialFactsHttpIT extends V2EndToEndFixture {
    private static final long SANCTION_POLICY_SCHOOL = 7307L;
    @Autowired PaymentOrderRepository payments;
    @Autowired RefundOrderRepository refunds;
    @Autowired org.jooq.DSLContext dsl;
    @Autowired com.feige.v2.commerce.port.ErrandOrderRepository orders;
    @Autowired com.feige.v2.commerce.port.SecondhandOrderRepository secondhandOrders;
    @Autowired com.feige.v2.money.port.CompensationCaseRepository cases;
    @Autowired AdminAuditService audits;
    @Autowired ErrandApplicationService errands;
    @Autowired CommerceSettlementWorker worker;
    @Autowired com.feige.v2.money.application.LedgerApplicationService ledger;
    @Autowired com.feige.v2.money.application.SettlementApplicationService settlements;
    @Autowired com.feige.v2.commerce.port.SettlementCommandPort commands;
    @Autowired com.feige.v2.commerce.port.AuditTrailPort moves;
    @Autowired com.feige.v2.commerce.port.ErrandHandoffRepository handoffs;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.feige.v2.content.port.MediaAccessPort mediaAccess;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.feige.v2.commerce.application.ErrandEvidenceService evidence;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.feige.v2.commerce.application.ErrandLocationService locations;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.feige.v2.platform.media.MediaApplicationService media;
    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        registerMiddleware(properties, Map.of("feige.v2.commerce.timeout.poll-interval", "1h",
                "feige.v2.commerce.settlement.poll-interval", "1h"));
    }

    @Test void financialReaderCanReadAnErrandWithoutReceivingItsPrivateFulfillmentDetails() {
        var administrator = registerAndLoginAdmin(SCHOOL_A);
        var reader = restricted(administrator, "trade.orders");
        var order = seed(SCHOOL_A, administrator);
        var foreign = seed(SCHOOL_B, administrator);
        verifyOrder(reader, order);
        for (var kind : java.util.List.of("PAYMENTS", "REFUNDS", "SETTLEMENTS", "LEDGER", "RIDERS", "AUDIT")) {
            assertThat(ok(reader, path(order) + "/facts?kind=" + kind).required("items").isArray()).isTrue();
        }
        org.mockito.Mockito.verify(evidence, org.mockito.Mockito.never()).allEvidence(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(locations, org.mockito.Mockito.never()).summary(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(media, org.mockito.Mockito.never()).issueAdminAuditUrl(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        assertThat(reader.get(path(foreign)).status()).isEqualTo(404);
        for (var key : java.util.List.of("errand.orders", "errand.riders")) {
            var operations = restricted(administrator, key);
            assertThat(operations.get(path(order)).status()).isEqualTo(403);
            assertThat(operations.get(path(order) + "/facts?kind=RIDERS").status()).isEqualTo(403);
            assertThat(operations.get(path(order) + "/actions/" + PublicId.random().value()).status()).isEqualTo(403);
        }
    }

    private Session restricted(Session administrator, String key) {
        var reader = registerAndLoginAdmin(SCHOOL_A);
        var request = body().put("name", "finance-read-" + PublicId.random().value())
                .put("description", "read financial facts without dispatch or rider documents");
        request.putArray("permissionKeys").add(key);
        var role = administrator.post("/api/v2/admin/roles", request);
        assertThat(role.status()).as("%s", role.body()).isEqualTo(201);
        var assigned = put("/api/v2/admin/users/" + reader.accountId + "/role", administrator.accessToken,
                newKey("finance-read-role"), body().put("roleId", role.body().path("roleId").asText()));
        assertThat(assigned.status()).as("%s", assigned.body()).isEqualTo(200);
        assertThat(reader.get("/api/v2/auth/permissions").body().path("keys").toString())
                .isEqualTo("[\"" + key + "\"]");
        return reader;
    }

    private PublicId seed(long school, Session administrator) {
        var order = PublicId.random();
        var at = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("""
                insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
                  distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,refunded_minor,
                  currency,pickup_point,deliver_to_point,order_state,payment_state,settlement_state,
                  accept_window_minutes,pickup_window_minutes,delivery_window_minutes,version,created_at,updated_at)
                values (?,?,?,?,?,1,800,?,?,'DELIVERY',1200,0,0,'CNY','private-pickup-marker','private-delivery-marker',
                  'UNPAID','UNPAID','NOT_SETTLED',10,10,10,1,?,?)
                """, UuidBytes.toBytes(order.uuid()), school, order.value(),
                UuidBytes.toBytes(PublicId.parse(administrator.accountId).uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), at, at.plusHours(1), at, at);

        return order;
    }

    private static String path(PublicId order) {
        return "/api/v2/admin/errand/orders/" + order.value() + "/finance";
    }

    private void verifyOrder(Session reader, PublicId order) {
        var response = reader.get(path(order));
        assertThat(response.status()).as("financial facts need their own restricted read projection: %s", response.body())
                .isEqualTo(200);
        assertThat(response.body().path("orderId").asText()).isEqualTo(order.value());
        assertThat(response.body().path("currency").asText()).isEqualTo("CNY");
        assertThat(response.body().path("feeMinor").asLong()).isEqualTo(1200);
        assertThat(response.body().path("paidMinor").asLong()).isZero();
        assertThat(response.body().toString()).doesNotContain("private-pickup-marker", "private-delivery-marker",
                "pickupPoint", "deliveryPoint", "evidence", "receiptCode", "latitude", "longitude", "phone");
        assertThat(reader.get("/api/v2/admin/errand/orders/" + order.value()).status()).isEqualTo(403);
        assertThat(reader.get("/api/v2/admin/errand/riders").status()).isEqualTo(403);
    }

    @Test void paymentPagesUseBusinessOwnershipAndAuditQueriesUseBothKeys() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(SCHOOL_A, admin);
        var other = seed(SCHOOL_A, admin);
        var a = payment(SCHOOL_A, order, "ERRAND", 600);
        var b = payment(SCHOOL_A, order, "ERRAND", 700);
        payment(SCHOOL_A, other, "ERRAND", 300);
        payment(SCHOOL_B, order, "ERRAND", 400);
        payment(SCHOOL_A, order, "SECONDHAND", 500);
        for (int i=0; i<100; i++) payment(SCHOOL_A, PublicId.random(), "ERRAND", 50);
        jdbc.execute("analyze table payment_order");
        var route = path(order) + "/facts?kind=PAYMENTS&limit=1";
        var page = admin.get(route);
        assertThat(page.status()).as("%s", page.body()).isEqualTo(200);
        var cursor = page.body().required("nextCursor").asText();
        var next = captureAndExplainPage(admin, route + "&cursor=" + cursor, order,
                page.body().required("items").get(0).required("factId").asText());
        assertThat(next.status()).as("%s", next.body()).isEqualTo(200);
        assertThat(java.util.List.of(page.body().required("items").get(0).required("factId").asText(),
                next.body().required("items").get(0).required("factId").asText()))
                .containsExactlyInAnyOrder(a.value(), b.value());
        assertThat(next.body().path("nextCursor").asText("")).isEmpty();
        assertThat(admin.get(path(other) + "/facts?kind=PAYMENTS&cursor=" + cursor).status()).isEqualTo(400);
        assertThat(admin.get(path(order) + "/facts?kind=REFUNDS&cursor=" + cursor).status()).isEqualTo(400);
        assertThat(admin.get(path(order) + "/facts?kind=LEDGER&limit=101").status()).isEqualTo(400);
        var audit = audit(SCHOOL_A, order);
        var action = admin.get(path(order) + "/actions/" + audit.value());
        assertThat(action.status()).as("%s", action.body()).isEqualTo(200);
        assertThat(action.body().required("auditLogId").asText()).isEqualTo(audit.value());
        assertThat(action.body().required("outcome").asText()).isEqualTo("ALLOWED");
        assertThat(action.body().required("action").asText()).isEqualTo("FORCE_REFUND");
        assertThat(action.body().toString()).doesNotContain("private-audit", "reason", "ipPrefix");
        assertThat(admin.get(path(other) + "/actions/" + audit.value()).status()).isEqualTo(404);
        assertThat(admin.get(path(order) + "/actions/" + audit(SCHOOL_B, order).value()).status()).isEqualTo(404);
    }

    private PublicId payment(long school, PublicId order, String type, long amount) {
        var id = PublicId.random();
        var at = Instant.parse("2026-01-01T00:00:00Z");
        payments.insert(PaymentOrder.create(id, school, PublicId.random(), PublicId.random(), PublicId.random(),
                "IT", PaymentChannel.WECHAT, Money.ofCnyMinor(amount), Duration.ofHours(1), at,
                null, type, order, null).closed("expired", at.plusSeconds(3600)));
        return id;
    }

    private Response captureAndExplainPage(Session admin, String url, PublicId order, String lastFactId) {
        record Executed(String sql, java.util.List<Object> bindings) {}
        var captured = new java.util.concurrent.CopyOnWriteArrayList<Executed>();
        var original = dsl.configuration().executeListenerProviders();
        var listener = new org.jooq.impl.DefaultExecuteListener() {
            @Override public void executeStart(org.jooq.ExecuteContext ctx) {
                if (ctx.query() != null && ctx.sql().contains("from payments") && ctx.sql().contains("where id>")) {
                    captured.add(new Executed(ctx.sql(), java.util.List.copyOf(ctx.query().getBindValues())));
                }
            }
        };
        Response response;
        try {
            dsl.configuration().set(java.util.stream.Stream.concat(java.util.Arrays.stream(original),
                    java.util.stream.Stream.of(new org.jooq.impl.DefaultExecuteListenerProvider(listener)))
                    .toArray(org.jooq.ExecuteListenerProvider[]::new));
            response = admin.get(url);
        } finally {
            dsl.configuration().set(original);
        }
        assertThat(captured).hasSize(1);
        var statement = captured.getFirst();
        assertThat(statement.sql()).contains("amount_minor,currency,channel", "order by id limit");
        assertThat(statement.bindings()).containsExactly(SCHOOL_A, order.value(), "ERRAND", order.value(), lastFactId, 2);
        var plan = jdbc.queryForList("explain " + statement.sql(), statement.bindings().toArray());
        System.out.println("HTTP_PAYMENT_HISTORY_SQL " + statement.sql() + " binds=" + statement.bindings() + " plan=" + plan);
        var paymentAccess = plan.stream().filter(row -> "idx_payment_tenant_biz_history".equals(row.get("key"))).toList();
        assertThat(paymentAccess).as("%s", plan).hasSize(1);
        assertThat(paymentAccess.getFirst().get("type")).isIn("range", "ref");
        assertThat(plan.toString()).doesNotContain("Using filesort");
        return response;
    }

    @Test void sourceTicketKeepsTheWholePaymentAndChannelRefundSeparateFromTheErrandShare() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(SCHOOL_A, admin);
        var source = PublicId.random();
        jdbc.update("""
                insert into secondhand_order(id,tenant_id,order_no,item_title,listing_id,buyer_id,seller_id,
                    amount_minor,currency,order_state,payment_state,shipping_state,escrow_state,settlement_state,
                    version,created_at,updated_at)
                values(uuid_to_bin(?),?,?,'IT',uuid_to_bin(uuid()),uuid_to_bin(uuid()),uuid_to_bin(uuid()),
                    6000,'CNY','PAID','PAID','NOT_SHIPPED','HELD','NOT_SETTLED',1,utc_timestamp(6),utc_timestamp(6))
                """, source.value(), SCHOOL_A, source.value());
        jdbc.update("""
                insert into secondhand_fee_snapshot(tenant_id,order_id,item_minor,buyer_fee_minor,seller_fee_minor,
                    buyer_total_minor,errand_fee_minor,seller_net_minor,platform_revenue_minor,currency,created_at)
                values(?,uuid_to_bin(?),4800,0,0,6000,1200,4800,0,'CNY',utc_timestamp(6))
                """, SCHOOL_A, source.value());
        jdbc.update("""
                update errand_order set source_kind='SECONDHAND_ORDER',source_order_id=uuid_to_bin(?),
                    source_pricing_revision=3,covered_by_source_order=1 where id=uuid_to_bin(?)
                """, source.value(), order.value());
        var payment = payment(SCHOOL_A, source, "SECONDHAND", 6000);
        var at = Instant.now();
        var refund = RefundOrder.request(PublicId.random(), SCHOOL_A, payment, PublicId.random(), PaymentChannel.WECHAT,
                "IT", Money.ofCnyMinor(3000), null, at);
        refunds.insert(refund);
        var route = path(order);
        var summary = admin.get(route).body();
        assertThat(summary.path("sourceFeeShare").path("minor").asLong()).as("%s", summary).isEqualTo(1200);
        assertThat(summary.required("pricingRevision").asInt()).isEqualTo(3);
        assertThat(summary.required("paidMinor").asLong()).isZero();
        var ticket = admin.get(route + "/facts?kind=PAYMENTS").body().required("items").get(0);
        assertThat(ticket.required("amountMinor").asLong()).isEqualTo(6000);
        assertThat(ticket.required("scope").asText()).isEqualTo("SOURCE_TICKET");
        var page = route + "/facts?kind=REFUNDS";
        assertThat(admin.get(page).body().required("items").get(0).required("category").asText())
                .isEqualTo("CHANNEL_UNVERIFIED");
        refunds.save(refund.succeeded("channel-fixture", at.plusSeconds(1)), refund.version());
        var confirmed = admin.get(page).body().required("items").get(0);
        assertThat(confirmed.required("category").asText()).isEqualTo("CHANNEL_CONFIRMED");
        assertThat(confirmed.required("scope").asText()).isEqualTo("SOURCE_TICKET");
        assertThat(admin.get(route).body().required("refundedMinor").asLong()).isZero();
        var sellerOrder = seed(SCHOOL_A, admin);
        jdbc.update("update errand_order set source_kind='SECONDHAND_ORDER',source_order_id=uuid_to_bin(?),"
                + "source_counterparty_id=uuid_to_bin(?) where id=uuid_to_bin(?)",
                source.value(), PublicId.random().value(), sellerOrder.value());
        var pending = orders.findByIdInTenant(sellerOrder, SCHOOL_A).orElseThrow();
        var advanced = pending.advanceForSeller(pending.fee(), com.feige.v2.commerce.domain.support.Supervision.bySystem(
                PublicId.random(), "seller advance", source.value(), at), pending.orderState(), pending.version());
        assertThat(orders.compareAndSet(advanced, pending.orderState(), pending.version())).isTrue();
        assertThat(jdbc.queryForObject("select payer_account_id is null and holding_account_id is null "
                + "from errand_order where id=uuid_to_bin(?)", Boolean.class, sellerOrder.value())).isTrue();
        var seller = ok(admin, path(sellerOrder));
        assertThat(seller.required("fundingPath").asText()).isEqualTo("SELLER_ADVANCE");
        assertThat(seller.required("paidMinor").asLong()).isEqualTo(1200);
        assertThat(seller.required("sellerRecoveryStatus").asText()).isEqualTo("UNVERIFIED");
        assertThat(ok(admin,path(sellerOrder)+"/facts?kind=PAYMENTS").required("items").size()).isZero();
    }

    @Test void refundCaseRequiresMatchingRefundTypeAndIdWithinTheSchool() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(SCHOOL_A, admin);
        var payment = payment(SCHOOL_A, order, "ERRAND", 900);
        var id = PublicId.random();
        var at = Instant.now();
        refunds.insert(RefundOrder.request(id, SCHOOL_A, payment, PublicId.random(), PaymentChannel.WECHAT,
                "IT", Money.ofCnyMinor(630), null, at));
        for (var target : java.util.List.of(Map.entry("refund_order", id), Map.entry("refund_order", PublicId.random()),
                Map.entry("payment_order", id))) {
            var c = com.feige.v2.money.domain.reconciliation.CompensationCase.open(PublicId.random(), SCHOOL_A,
                    target.getKey().equals("refund_order")
                            ? com.feige.v2.money.domain.reconciliation.CompensationKind.REFUND_RETRIES_EXHAUSTED
                            : com.feige.v2.money.domain.reconciliation.CompensationKind.REFUND_FUNDING_SHORTFALL,
                    target.getKey(), target.getValue(), Money.ofCnyMinor(630), "fixture-internal", null, null, at);
            var caseId = cases.openIfAbsent(c).caseId();
            jdbc.update("update refund_order set compensation_case_id=uuid_to_bin(?) where id=uuid_to_bin(?)",
                    caseId.value(), id.value());
            var fact = ok(admin, path(order)+"/facts?kind=REFUNDS").required("items").get(0);
            assertThat(fact.required("factId").asText()).isEqualTo(id.value());
            if (target.equals(Map.entry("refund_order",id))) {
                assertThat(fact.required("compensationCaseId").asText()).isEqualTo(caseId.value());
            } else {
                assertThat(fact.has("compensationCaseId") || fact.has("compensationCaseState")).isFalse();
            }
        }
    }

    private PublicId audit(long school, PublicId order) {
        var actor = new ActiveTenant(PublicId.random(), school, school, ActorRole.SCHOOL_ADMIN, 1, java.util.Set.of());
        return audits.record(actor, AdminAuditService.SensitiveAction.FORCE_REFUND, "errand_order", order,
                "private-audit operational detail", PublicId.random().value(), "private-audit-before",
                "private-audit-after", "127.0.0.1", "audit-it").id();
    }

    @Test void cancellationWorkerPostsOneWalletCreditAndNoChannelRefund() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(SCHOOL_A, admin);
        var wallet = account("USER_WALLET", 0);
        var holding = account("PLATFORM_ESCROW", 1200);
        jdbc.update("""
                update errand_order set order_state='PAID',payment_state='PAID',paid_minor=1200,paid_at=utc_timestamp(6),
                  payer_account_id=uuid_to_bin(?),holding_account_id=uuid_to_bin(?) where id=uuid_to_bin(?)
                """, wallet.value(), holding.value(), order.value());
        var party = ActiveTenant.of(SCHOOL_A, PublicId.parse(admin.accountId));
        var cancelled = errands.cancel(new ErrandApplicationService.CancelErrand(SCHOOL_A, order, ErrandCloseKind.USER_CANCEL,
                null, "测试确认退款入钱包", "refund-it"), party);
        worker.dispatchPending();
        worker.dispatchPending();
        assertThat(jdbc.queryForObject("select balance_minor from ledger_account where id=uuid_to_bin(?)",
                Long.class, wallet.value())).isEqualTo(1200);
        var summary = admin.get(path(order));
        assertThat(summary.status()).as("%s", summary.body()).isEqualTo(200);
        assertThat(summary.body().required("walletRefundPosted").required("minor").asLong()).isEqualTo(1200);
        assertThat(summary.body().required("refundedMinor").asLong()).isEqualTo(1200);
        assertThat(admin.get(path(order)+"/facts?kind=LEDGER").body().required("items").size()).isEqualTo(2);
        var settlement = admin.get(path(order)+"/facts?kind=SETTLEMENTS").body().required("items");
        assertThat(settlement.size()).isEqualTo(2);
        assertThat(settlement.toString()).contains("APPLIED", "SETTLED");
        assertThat(admin.get(path(order)+"/facts?kind=REFUNDS").body().required("items").size()).isZero();
        assertThat(settlement.toString()).contains("RECORDED");
        var event = order.value() + ":ESCROW_REFUND:" + cancelled.pendingRefundTicket().value();
        ledger.reverse(event, "reverse:" + event, PublicId.parse(admin.accountId));
        var after = admin.get(path(order)).body();
        assertThat(after.required("walletRefundPosted").required("minor").asLong()).isZero();
        assertThat(after.required("refundedMinor").asLong()).isEqualTo(1200);
        var adjusted = admin.get(path(order)+"/facts?kind=LEDGER").body().required("items");
        assertThat(adjusted.size()).isEqualTo(4);
        assertThat(adjusted.toString()).contains("REVERSAL");
    }

    @Test void errandPlaceSanctionDoesNotBlockPaidOwnerReadCancellationOrWalletRefund() {
        var administrator = registerAndLoginAdmin(SCHOOL_A);
        var owner = registerAndLogin(SCHOOL_A);
        var adminCodes = bindTotp(administrator);
        var order = seed(SCHOOL_A, owner);
        var wallet = account("USER_WALLET", 0, owner.accountId);
        var holding = account("PLATFORM_ESCROW", 1200);
        jdbc.update("""
                update errand_order set order_state='PAID',payment_state='PAID',paid_minor=1200,paid_at=utc_timestamp(6),
                  payer_account_id=uuid_to_bin(?),holding_account_id=uuid_to_bin(?) where id=uuid_to_bin(?)
                """, wallet.value(), holding.value(), order.value());

        var createSanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", owner.accountId).put("sourceRole", "SUBJECT");
        createSanction.putArray("actions").add("errand.order.place");
        createSanction.put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制新建跑腿订单")
                .put("internalEvidence", "已付款原单履约与退款回归")
                .put("caseReference", "case-errand-inflight")
                .put("otpCode", adminCodes.next());
        var sanction = administrator.postWith("/api/v2/admin/users/" + owner.accountId + "/sanctions",
                newKey("errand-inflight"), createSanction);
        assertThat(sanction.status()).as("真实管理员处分建单：%s", sanction.body()).isEqualTo(201);
        assertThat(owner.get("/api/v2/auth/me/effective-actions").body().path("actions").toString())
                .contains("errand.order.place", "USER_SANCTION_DENIED");

        var deniedNewOrder = owner.post("/api/v2/errand/orders", body()
                .put("requiredRiderTier", 1).put("distanceMeters", 800)
                .put("serviceWindowStart", Instant.now().plusSeconds(60).toString())
                .put("serviceWindowEnd", Instant.now().plusSeconds(3600).toString())
                .put("pickUpPoint", "新单取件点").put("deliverToPoint", "新单送达点")
                .put("itemType", "DOCUMENT").put("feeAmountMinor", 1200).put("currency", "CNY"));
        assertThat(deniedNewOrder.status()).as("处分必须阻止新跑腿单：%s", deniedNewOrder.body()).isEqualTo(403);
        assertThat(deniedNewOrder.body().required("details").required("reasonCode").asText())
                .isEqualTo("USER_SANCTION");

        var orderPath = "/api/v2/errand/orders/" + order.value();
        var detail = owner.get(orderPath);
        assertThat(detail.status()).as("已付款本人原单仍可读：%s", detail.body()).isEqualTo(200);
        assertThat(detail.body().path("state").asText()).isEqualTo("PAID");
        var cancelled = owner.post(orderPath + "/cancel", body().put("reason", "PUBLISHER_CANCEL")
                .put("note", "处分期间验证已付款原单退款继续履行"));
        assertThat(cancelled.status()).as("真实本人取消入口：%s", cancelled.body()).isEqualTo(200);
        assertThat(cancelled.body().path("state").asText()).isEqualTo("CANCELLED");

        worker.dispatchPending();
        worker.dispatchPending();
        assertThat(jdbc.queryForObject("select balance_minor from ledger_account where id=uuid_to_bin(?)",
                Long.class, wallet.value())).isEqualTo(1200);
        assertThat(owner.get("/api/v2/wallet").body().toString()).contains("1200");
        assertThat(jdbc.queryForObject("select count(*) from money_ledger_entry where account_id=uuid_to_bin(?)",
                Integer.class, wallet.value())).isOne();
        assertThat(jdbc.queryForObject("select count(*) from payment_order where tenant_id=? "
                + "and biz_type='ERRAND' and biz_id=?", Integer.class, SCHOOL_A, order.value())).isZero();
    }

    @Test void riderHistoryOnlyIncludesRecordedMovesAndConfirmedHandoffs() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = seed(SCHOOL_A, admin);
        var rider = PublicId.random();
        var next = PublicId.random();
        var system = PublicId.random();
        var offered = PublicId.random();
        var at = Instant.now();
        for (var action : java.util.List.of("errand.accept", "errand.released", "errand.handoff.confirm")) {
            boolean handoff = action.endsWith("confirm");
            moves.record(new com.feige.v2.commerce.domain.support.StateMove("errand_order", order, SCHOOL_A, action,
                    "ACCEPTED", "ACCEPTED", "PAID", "PAID", null, null, null, null, "NOT_SETTLED", "NOT_SETTLED",
                    handoff ? system : rider, handoff ? ActorRole.FINANCE_OPERATOR : ActorRole.STUDENT,
                    "private-move", null, at, 2, null));
        }
        for (var status : java.util.List.of(com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus.CONFIRMED,
                com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffStatus.OFFERED)) {
            boolean done = status.name().equals("CONFIRMED");
            handoffs.insert(new com.feige.v2.commerce.port.ErrandHandoffRepository.HandoffRow(PublicId.random(),
                    SCHOOL_A, order, rider, done ? next : offered, "ACCEPTED", null, at, done ? at : null, status,
                    rider, at, at, 1));
        }
        var url = path(order) + "/facts?kind=RIDERS&limit=2";
        var page = ok(admin, url);
        assertThat(page.required("items").size()).isEqualTo(2);
        var last = admin.get(url + "&cursor=" + page.required("nextCursor").asText()).body();
        assertThat(last.required("items").size()).isEqualTo(1);
        assertThat(page.toString() + last).contains("CONFIRMED", "errand.accept", "errand.released",
                rider.value(), next.value()).doesNotContain(system.value(), offered.value(), "private-move");
    }

    @Test void errandAcceptSanctionBlocksNewWorkButKeepsAcceptedRiderFulfillmentAvailable() {
        var administrator = registerAndLoginAdmin(SCHOOL_A);
        var rider = registerAndLogin(SCHOOL_A);
        var publisher = registerAndLogin(SCHOOL_A);
        var otp = bindTotp(administrator);
        var acceptedOrder = seed(SCHOOL_A, publisher);
        var openOrder = seed(SCHOOL_A, publisher);
        var publisherWallet = account("USER_WALLET", 0, publisher.accountId);
        markPaidErrandForFulfillment(acceptedOrder, publisherWallet, rider.accountId, true);
        markPaidErrandForFulfillment(openOrder, publisherWallet, rider.accountId, false);

        var createSanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", rider.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制接取新的跑腿任务")
                .put("internalEvidence", "已接订单履约不得中断回归")
                .put("caseReference", "case-errand-accept-inflight")
                .put("otpCode", otp.next());
        createSanction.putArray("actions").add("errand.accept.pool");
        var sanction = administrator.postWith("/api/v2/admin/users/" + rider.accountId + "/sanctions",
                newKey("errand-accept-inflight"), createSanction);
        assertThat(sanction.status()).as("真实管理员处分建单：%s", sanction.body()).isEqualTo(201);
        assertThat(rider.get("/api/v2/auth/me/effective-actions").body().path("actions").toString())
                .contains("errand.accept.pool", "USER_SANCTION_DENIED");

        var deniedAccept = rider.post("/api/v2/errand/orders/" + openOrder.value() + "/accept", body()
                .put("consentVersion", 1).put("consentTextVersion", "location-v1")
                .put("latitude", 0).put("longitude", 0).put("accuracyMeters", 10)
                .put("capturedAt", Instant.now().toString()));
        assertThat(deniedAccept.status()).as("处分必须阻止新的大厅接单：%s", deniedAccept.body()).isEqualTo(403);
        assertThat(deniedAccept.body().required("details").required("reasonCode").asText())
                .isEqualTo("USER_SANCTION");
        assertThat(jdbc.queryForObject("select order_state from errand_order where id=uuid_to_bin(?)",
                String.class, openOrder.value())).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("select rider_id from errand_order where id=uuid_to_bin(?)",
                byte[].class, openOrder.value())).isNull();

        var pickup = rider.post("/api/v2/errand/orders/" + acceptedOrder.value() + "/pickup",
                body().put("note", "已接订单继续取货"));
        assertThat(pickup.status()).as("已接订单不因禁止接新单而中断取货：%s", pickup.body()).isEqualTo(200);
        assertThat(pickup.body().required("state").asText()).isEqualTo("PICKED_UP");
        var delivered = rider.post("/api/v2/errand/orders/" + acceptedOrder.value() + "/deliver",
                body().put("note", "已接订单继续送达"));
        assertThat(delivered.status()).as("已接订单不因禁止接新单而中断送达：%s", delivered.body()).isEqualTo(200);
        assertThat(delivered.body().required("state").asText()).isEqualTo("DELIVERED_AWAITING_CONFIRMATION");
    }

    private void markPaidErrandForFulfillment(PublicId order, PublicId payer, String riderAccountId,
            boolean assigned) {
        var holding = account("PLATFORM_ESCROW", 1200);
        var acceptedAt = assigned ? LocalDateTime.now(ZoneOffset.UTC) : null;
        var riderBytes = assigned ? UuidBytes.toBytes(PublicId.parse(riderAccountId).uuid()) : null;
        jdbc.update("""
                update errand_order set order_state=?,payment_state='PAID',paid_minor=1200,paid_at=utc_timestamp(6),
                  payer_account_id=uuid_to_bin(?),holding_account_id=uuid_to_bin(?),rider_id=?,accepted_at=?,version=version+1,
                  pickup_evidence_req='DISABLED',pickup_evidence_min=0,pickup_evidence_max=0,
                  delivery_evidence_req='DISABLED',delivery_evidence_min=0,delivery_evidence_max=0
                where id=uuid_to_bin(?)
                """, assigned ? "ACCEPTED" : "PAID", payer.value(), holding.value(), riderBytes, acceptedAt, order.value());
    }

    @Test void secondhandOrderPlaceSanctionKeepsPaidRefundShippingAndArbitrationAvailable() {
        var administrator = registerAndLoginAdmin(SANCTION_POLICY_SCHOOL);
        var buyer = registerAndLogin(SANCTION_POLICY_SCHOOL);
        var seller = registerAndLogin(SANCTION_POLICY_SCHOOL);
        var otp = bindTotp(administrator);
        String policyPath = "/api/v2/admin/schools/" + SANCTION_POLICY_SCHOOL + "/access-policy/workspace";
        var policyWorkspace = administrator.get(policyPath);
        assertThat(policyWorkspace.status()).as("读取二手处分回归的访问策略版本: %s", policyWorkspace.body())
                .isEqualTo(200);
        long policyVersion = policyWorkspace.body().required("policyVersion").asLong();
        long draftVersion = policyWorkspace.body().path("draft").path("version").asLong(0);
        var policyDraft = body().put("operation", "SAVE").put("expectedVersion", policyVersion)
                .put("expectedDraftVersion", draftVersion).put("reason", "准备二手在途处分回归")
                .put("mode", "OFF").put("studentVerificationEnabled", true);
        var policyActions = policyDraft.putObject("actions");
        for (String action : java.util.List.of("secondhand.listing.publish", "secondhand.order.place")) {
            policyActions.putObject(action)
                    .put("unverified", "ALLOW").put("verified", "ALLOW");
        }
        var savedPolicy = administrator.post(policyPath, policyDraft);
        assertThat(savedPolicy.status()).as("保存二手处分回归访问策略: %s", savedPolicy.body()).isEqualTo(200);
        var policyPublish = body().put("operation", "PUBLISH").put("expectedVersion", policyVersion)
                .put("expectedDraftVersion", savedPolicy.body().required("draftVersion").asLong())
                .put("reason", "发布二手回归规则").put("otpCode", otp.next());
        assertThat(administrator.post(policyPath, policyPublish).status()).isEqualTo(200);
        var buyerWallet = account(SANCTION_POLICY_SCHOOL, "USER_WALLET", 0, buyer.accountId);
        var escrow = account(SANCTION_POLICY_SCHOOL, "PLATFORM_ESCROW", 3600, PublicId.random().value());
        var newListing = seller.post("/api/v2/secondhand/listings", body().put("title", "处分后新订单拒绝商品")
                .put("description", "校内当面交易商品")
                .put("conditionLevel", "GOOD").put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(newListing.status()).as("卖家在处分前可上架用于验证新订单准入：%s", newListing.body())
                .isEqualTo(201);
        var refundOrder = seedPaidSecondhandOrder(buyer, seller, buyerWallet, escrow, "原单退款回归");
        var arbitrationOrder = seedPaidSecondhandOrder(buyer, seller, buyerWallet, escrow, "原单仲裁回归");
        var receiptOrder = seedPaidSecondhandOrder(buyer, seller, buyerWallet, escrow, "原单确认收货回归");
        var returnGoodsOrder = seedPaidSecondhandOrder(buyer, seller, buyerWallet, escrow, "原单退货登记回归");
        var shippedForReturn = seller.post("/api/v2/secondhand/orders/" + returnGoodsOrder.value() + "/ship",
                body().put("deliveryMode", "CAMPUS_PICKUP").put("note", "处分前的既有订单发货"));
        assertThat(shippedForReturn.status()).as("处分前准备一笔可登记退货的既有订单：%s", shippedForReturn.body())
                .isEqualTo(200);

        var createSanction = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", buyer.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制发起新的二手交易")
                .put("internalEvidence", "既有订单售后与履约应继续")
                .put("caseReference", "case-secondhand-inflight")
                .put("otpCode", otp.next());
        createSanction.putArray("actions").add("secondhand.order.place");
        var sanction = administrator.postWith("/api/v2/admin/users/" + buyer.accountId + "/sanctions",
                newKey("secondhand-inflight"), createSanction);
        assertThat(sanction.status()).as("真实管理员处分建单：%s", sanction.body()).isEqualTo(201);
        assertThat(buyer.get("/api/v2/auth/me/effective-actions").body().path("actions").toString())
                .contains("secondhand.order.place", "USER_SANCTION_DENIED");

        var sellerSanctionBody = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", seller.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制发布新的二手商品")
                .put("internalEvidence", "已付款旧订单的履约和退货登记必须继续")
                .put("caseReference", "case-secondhand-return-goods-inflight")
                .put("otpCode", otp.next());
        sellerSanctionBody.putArray("actions").add("secondhand.listing.publish");
        var sellerSanction = administrator.postWith("/api/v2/admin/users/" + seller.accountId + "/sanctions",
                newKey("secondhand-return-goods-inflight"), sellerSanctionBody);
        assertThat(sellerSanction.status()).as("限制卖家新上架：%s", sellerSanction.body()).isEqualTo(201);
        assertThat(seller.get("/api/v2/auth/me/effective-actions").body().path("actions").toString())
                .contains("secondhand.listing.publish", "USER_SANCTION_DENIED");

        var deniedNewOrder = buyer.post("/api/v2/secondhand/orders", body()
                .put("listingId", newListing.body().required("id").asText())
                .put("amountMinor", 1200).put("currency", "CNY"));
        assertThat(deniedNewOrder.status()).as("处分必须阻止真实二手新下单：%s", deniedNewOrder.body()).isEqualTo(403);
        assertThat(deniedNewOrder.body().required("details").required("reasonCode").asText())
                .isEqualTo("USER_SANCTION");

        var refund = buyer.post("/api/v2/secondhand/orders/" + refundOrder.value() + "/refund", body()
                .put("refundAmountMinor", 1200).put("currency", "CNY").put("reason", "CHANGE_MIND"));
        assertThat(refund.status()).as("已付款原单仍可申请退款：%s", refund.body()).isEqualTo(202);
        assertThat(refund.body().required("state").asText()).isEqualTo("REFUND_REQUESTED");

        var shippedForArbitration = seller.post("/api/v2/secondhand/orders/" + arbitrationOrder.value() + "/ship",
                body().put("deliveryMode", "CAMPUS_PICKUP").put("note", "处分后仍完成既有订单发货"));
        assertThat(shippedForArbitration.status()).as("已付款原单仍可发货：%s", shippedForArbitration.body())
                .isEqualTo(200);
        assertThat(shippedForArbitration.body().required("state").asText()).isEqualTo("SHIPPED");
        var opened = buyer.post("/api/v2/secondhand/orders/" + arbitrationOrder.value() + "/arbitration",
                body().put("claimType", "REFUND_FOR_ME").put("description", "原商品状态与描述不符，请核实"));
        assertThat(opened.status()).as("既有订单仍可发起售后仲裁：%s", opened.body()).isEqualTo(202);
        String caseId = opened.body().required("arbitrationCaseId").asText();
        var evidenceReceipt = buyer.post("/api/v2/secondhand/orders/" + arbitrationOrder.value()
                        + "/arbitration/" + caseId + "/evidence",
                body().put("fileReference", PublicId.random().value()).put("description", "原单举证"));
        assertThat(evidenceReceipt.status()).as("处分后仍能提交原单仲裁证据：%s", evidenceReceipt.body())
                .isEqualTo(201);
        assertThat(evidenceReceipt.body().required("arbitrationState").asText()).isEqualTo("OPEN");

        var shippedForReceipt = seller.post("/api/v2/secondhand/orders/" + receiptOrder.value() + "/ship",
                body().put("deliveryMode", "CAMPUS_PICKUP").put("note", "处分后仍完成既有订单发货"));
        assertThat(shippedForReceipt.status()).isEqualTo(200);
        var confirmed = buyer.post("/api/v2/secondhand/orders/" + receiptOrder.value() + "/confirm", body());
        assertThat(confirmed.status()).as("既有订单仍可确认收货：%s", confirmed.body()).isEqualTo(200);
        assertThat(confirmed.body().required("state").asText()).isEqualTo("CONFIRMED");

        var deniedNewListing = seller.post("/api/v2/secondhand/listings", body()
                .put("title", "处分后新上架应被拒绝").put("description", "新商品")
                .put("conditionLevel", "GOOD").put("priceAmountMinor", 1200).put("currency", "CNY"));
        assertThat(deniedNewListing.status()).as("处分必须阻止卖家新上架：%s", deniedNewListing.body()).isEqualTo(403);
        assertThat(deniedNewListing.body().required("details").required("reasonCode").asText())
                .isEqualTo("USER_SANCTION");

        var returned = seller.post("/api/v2/secondhand/orders/" + returnGoodsOrder.value() + "/return-goods", body());
        assertThat(returned.status()).as("处分期间仍可登记既有订单退货：%s", returned.body()).isEqualTo(200);
        Map<String, Object> returnedFacts = jdbc.queryForMap("SELECT order_state, payment_state, shipping_state, "
                        + "version FROM secondhand_order WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                SANCTION_POLICY_SCHOOL, returnGoodsOrder.value());
        assertThat(returnedFacts.get("order_state")).isEqualTo("SHIPPED");
        assertThat(returnedFacts.get("payment_state")).isEqualTo("PAID");
        assertThat(returnedFacts.get("shipping_state")).isEqualTo("RETURNED");
    }

    private PublicId seedPaidSecondhandOrder(Session buyer, Session seller, PublicId buyerWallet,
            PublicId escrow, String title) {
        var id = PublicId.random();
        var now = Instant.now();
        var price = Money.ofCnyMinor(1200);
        var opened = com.feige.v2.commerce.domain.trade.SecondhandOrder.open(
                new com.feige.v2.commerce.domain.trade.SecondhandOrder.NewOrder(id, buyer.tenantId, id.value(),
                        PublicId.random(), PublicId.parse(seller.accountId), PublicId.parse(buyer.accountId),
                        title, price, now, null, null));
        assertThat(secondhandOrders.insert(opened)).isTrue();
        var reserved = opened.reserve(com.feige.v2.commerce.domain.trade.TradeOrderState.CREATED,
                opened.version(), now);
        assertThat(secondhandOrders.compareAndSet(reserved,
                com.feige.v2.commerce.domain.trade.TradeOrderState.CREATED, opened.version())).isTrue();
        var paid = reserved.confirmPayment(
                new com.feige.v2.commerce.domain.trade.SecondhandOrder.PaymentConfirmation(
                        PublicId.random(), price, buyerWallet, escrow, now),
                com.feige.v2.commerce.domain.support.Supervision.bySystem(PublicId.random(),
                        "paid order fixture", "approval-fixture-" + id.value(), now),
                com.feige.v2.commerce.domain.trade.TradeOrderState.RESERVED, reserved.version());
        assertThat(secondhandOrders.compareAndSet(paid,
                com.feige.v2.commerce.domain.trade.TradeOrderState.RESERVED, reserved.version())).isTrue();
        return id;
    }

    @Test void sameRiderEarningAndCompensationAreSeparateAndMissingDomainReceiptStaysUnverified() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var rider = account("RIDER_EARNING", 0);
        var holding = account("PLATFORM_ESCROW", 1000);
        var earned = seed(SCHOOL_A, admin);
        var compensated = seed(SCHOOL_A, admin);
        for (var order : java.util.List.of(earned, compensated)) {
            var suffix = order.equals(earned) ? "RIDER_EARNING" : "RIDER_COMPENSATION";
            var command = new com.feige.v2.contracts.money.SettlementCommand(order.value() + ":" + suffix,
                    com.feige.v2.contracts.money.SettlementCommand.SettlementKind.RIDER_EARNING,
                    order, "ERRAND_ORDER", SCHOOL_A, holding, rider, Money.ofCnyMinor(200), Instant.now(), null);
            commands.submit(command);
            settlements.settle(command, PublicId.parse(admin.accountId));
            // Model interrupted domain receipt delivery, preserving the independent money facts.
            commands.markApplied(command.businessEventId());
        }
        var regular = ok(admin, path(earned));
        var compensation = ok(admin, path(compensated));
        assertThat(regular.required("riderIncomePosted").required("minor").asLong()).isEqualTo(200);
        assertThat(regular.required("compensationPosted").required("minor").asLong()).isZero();
        assertThat(compensation.required("riderIncomePosted").required("minor").asLong()).isZero();
        assertThat(compensation.required("compensationPosted").required("minor").asLong()).isEqualTo(200);
        assertThat(admin.get(path(earned)+"/facts?kind=SETTLEMENTS").body().required("items").toString())
                .contains("APPLIED", "SETTLED", "UNVERIFIED").doesNotContain(compensated.value());
    }

    private tools.jackson.databind.JsonNode ok(Session actor, String path) {
        var response = actor.get(path);
        assertThat(response.status()).as("%s", response.body()).isEqualTo(200);
        return response.body();
    }

    private PublicId account(String kind, long balance) {
        return account(kind, balance, PublicId.random().value());
    }

    private PublicId account(String kind, long balance, String ownerId) {
        return account(SCHOOL_A, kind, balance, ownerId);
    }

    private PublicId account(long tenantId, String kind, long balance, String ownerId) {
        var id = PublicId.random();
        jdbc.update("""
                insert into ledger_account(id,tenant_id,kind,owner_id,currency,balance_minor,frozen_minor,version,
                    frozen,account_nature,opened_at)
                values(uuid_to_bin(?),?,?,uuid_to_bin(?),'CNY',?,0,1,0,'LIABILITY',utc_timestamp(6))
                """, id.value(), tenantId, kind, ownerId, balance);
        return id;
    }
}
