package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** S19: 真实 HTTP + MySQL 验证跑腿详情和发布者专属动作跟随当前订单参与关系。 */
class S19ErrandParticipantRelationshipHttpIT extends V2EndToEndFixture {

    @org.springframework.beans.factory.annotation.Autowired
    private com.feige.v2.commerce.port.ErrandOrderRepository errandOrders;

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        registerMiddleware(properties, Map.of());
    }

    @Test
    void onlyCurrentParticipantsCanReadAndOnlyPublisherCanStartPayment() {
        var publisher = registerAndLogin(SCHOOL_A);
        var originalRider = registerAndLogin(SCHOOL_A);
        var replacementRider = registerAndLogin(SCHOOL_A);
        var sourceBuyer = registerAndLogin(SCHOOL_A);
        var crossSchool = registerAndLogin(SCHOOL_B);
        PublicId orderId = insertUnpaidOrder(publisher);
        markPaidAndAssigned(orderId, publisher, originalRider);
        String detail = "/api/v2/errand/orders/" + orderId.value();

        var publisherDetail = publisher.get(detail);
        assertThat(publisherDetail.status()).as("发布者可以读取自己的订单: %s", publisherDetail.body()).isEqualTo(200);
        var currentRiderDetail = originalRider.get(detail);
        assertThat(currentRiderDetail.status()).as("当前骑手可以读取本人承接的订单: %s", currentRiderDetail.body())
                .isEqualTo(200);
        var sourceBuyerDetail = sourceBuyer.get(detail);
        assertThat(sourceBuyerDetail.status()).as("来源买家不是跑腿订单参与者: %s", sourceBuyerDetail.body()).isEqualTo(403);
        var crossSchoolDetail = crossSchool.get(detail);
        assertThat(crossSchoolDetail.status()).as("跨校订单不可读: %s", crossSchoolDetail.body())
                .isIn(403, 404);
        assertThat(post(detail + "/pay", sourceBuyer.accessToken, newKey("s19-source-buyer-pay"), body()).status())
                .as("来源买家不得发起跑腿订单付款").isEqualTo(403);

        seedRiderProfile(replacementRider.accountId);
        var offered = originalRider.postWith(detail + "/handoff", newKey("s19-handoff-offer"),
                body().put("toRider", replacementRider.accountId));
        assertThat(offered.status()).as("原骑手可通过真实 HTTP 发起交接: %s", offered.body()).isEqualTo(201);
        var confirmed = replacementRider.postWith(detail + "/handoff/confirm", newKey("s19-handoff-confirm"),
                body().put("consentVersion", 1).put("consentTextVersion", "rider-location-consent-v1")
                        .put("latitude", 30.6586).put("longitude", 104.0634).put("accuracyMeters", 20)
                        .put("capturedAt", java.time.Instant.now().toString()));
        assertThat(confirmed.status()).as("目标骑手通过真实 HTTP 确认交接: %s", confirmed.body()).isEqualTo(200);
        assertThat(confirmed.body().path("status").asText()).isEqualTo("CONFIRMED");
        var replacementDetail = replacementRider.get(detail);
        assertThat(replacementDetail.status()).as("交接后的当前骑手可以读取: %s", replacementDetail.body())
                .isEqualTo(200);
        var formerDetail = originalRider.get(detail);
        assertThat(formerDetail.status()).as("真实交接后原骑手失去订单详情权限: %s", formerDetail.body())
                .isEqualTo(403);
        assertThat(post(detail + "/pay", replacementRider.accessToken, newKey("s19-current-rider-pay"), body()).status())
                .as("当前骑手不得代替发布者发起付款").isEqualTo(403);
    }

    @Test
    void secondhandSourceLinkLookupReadsLatestOrderWithinTenant() {
        var buyer = registerAndLogin(SCHOOL_A);
        var seller = registerAndLogin(SCHOOL_A);
        PublicId sourceOrderId = PublicId.random();
        insertSecondhandOrder(sourceOrderId, buyer, seller);
        PublicId errandOrderId = insertUnpaidOrder(buyer);
        jdbc.update("""
                update errand_order set source_kind='SECONDHAND_ORDER', source_order_id=uuid_to_bin(?),
                  source_counterparty_id=uuid_to_bin(?) where id=uuid_to_bin(?)
                """, sourceOrderId.value(), seller.accountId, errandOrderId.value());

        var found = errandOrders.findLatestBySource(SCHOOL_A, "SECONDHAND_ORDER", sourceOrderId).orElseThrow();
        assertThat(found.orderId()).isEqualTo(errandOrderId);
        assertThat(found.source().sourceOrderId()).isEqualTo(sourceOrderId);
        assertThat(found.source().counterpartyId()).isEqualTo(PublicId.parse(seller.accountId));
        assertThat(errandOrders.findLatestBySource(SCHOOL_B, "SECONDHAND_ORDER", sourceOrderId)).isEmpty();

        String secondhandDetail = "/api/v2/secondhand/orders/" + sourceOrderId.value();
        var buyerView = buyer.get(secondhandDetail);
        assertThat(buyerView.status()).as("二手买家可读本人订单和跑腿摘要: %s", buyerView.body()).isEqualTo(200);
        assertThat(buyerView.body().path("errand").size()).as("来源摘要只包含最小进度字段").isEqualTo(3);
        assertThat(buyerView.body().path("errand").path("state").asText()).isEqualTo("UNPAID");
        assertThat(buyerView.body().path("errand").path("orderNo").asText()).isEqualTo(errandOrderId.value());
        var sellerView = seller.get(secondhandDetail);
        assertThat(sellerView.status()).as("二手卖家可读本人订单和跑腿摘要: %s", sellerView.body()).isEqualTo(200);
        assertThat(sellerView.body().path("errand").path("state").asText()).isEqualTo("UNPAID");
        var sourcePartyErrandDetail = seller.get("/api/v2/errand/orders/" + errandOrderId.value());
        assertThat(sourcePartyErrandDetail.status()).as("二手对手方不能读取跑腿敏感详情: %s", sourcePartyErrandDetail.body())
                .isEqualTo(403);
    }

    private void insertSecondhandOrder(PublicId orderId, Session buyer, Session seller) {
        PublicId payer = createAccount("USER_WALLET", buyer.accountId);
        PublicId escrow = createAccount("PLATFORM_ESCROW", buyer.accountId);
        jdbc.update("""
                insert into secondhand_order(id,tenant_id,order_no,item_title,listing_id,buyer_id,seller_id,
                    amount_minor,paid_minor,currency,payer_account_id,holding_account_id,
                    order_state,payment_state,shipping_state,escrow_state,settlement_state,
                    version,created_at,updated_at)
                values(uuid_to_bin(?),?,?,'S19 integration item',uuid_to_bin(?),uuid_to_bin(?),uuid_to_bin(?),
                    6000,6000,'CNY',uuid_to_bin(?),uuid_to_bin(?),
                    'PAID','PAID','NOT_SHIPPED','HELD','NOT_SETTLED',1,
                    '2020-01-01 00:00:00','2020-01-01 00:00:00')
                """, orderId.value(), SCHOOL_A, orderId.value(), PublicId.random().value(),
                buyer.accountId, seller.accountId, payer.value(), escrow.value());
    }

    private PublicId insertUnpaidOrder(Session publisher) {
        PublicId order = PublicId.random();
        PublicId campus = PublicId.random();
        var at = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("""
            insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
              distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,refunded_minor,
              currency,pickup_point,deliver_to_point,item_description,order_state,payment_state,settlement_state,
              accept_window_minutes,pickup_window_minutes,delivery_window_minutes,version,created_at,updated_at)
            values(?,?,?,?,?,1,800,?,?,'DELIVERY',1200,0,0,'CNY','pickup','dropoff','book',
              'UNPAID','UNPAID','NOT_SETTLED',10,10,10,1,?,?)
            """, UuidBytes.toBytes(order.uuid()), SCHOOL_A, order.value(),
                UuidBytes.toBytes(PublicId.parse(publisher.accountId).uuid()), UuidBytes.toBytes(campus.uuid()),
                at, at.plusHours(1), at, at);
        return order;
    }

    private void markPaidAndAssigned(PublicId order, Session publisher, Session rider) {
        PublicId payer = createAccount("USER_WALLET", publisher.accountId);
        PublicId escrow = createAccount("PLATFORM_ESCROW", publisher.accountId);
        jdbc.update("""
                update errand_order set order_state='ACCEPTED',payment_state='PAID',paid_minor=fee_minor,
                  paid_at='2020-01-01 00:00:00',payer_account_id=uuid_to_bin(?),holding_account_id=uuid_to_bin(?),
                  rider_id=uuid_to_bin(?),accepted_at=utc_timestamp(6),version=version+1
                where id=uuid_to_bin(?)
                """, payer.value(), escrow.value(), rider.accountId, order.value());
    }

    private PublicId createAccount(String kind, String ownerId) {
        PublicId id = PublicId.random();
        jdbc.update("""
                insert into ledger_account(id,tenant_id,kind,owner_id,currency,balance_minor,frozen_minor,version,
                    frozen,account_nature,opened_at)
                values(uuid_to_bin(?),?, ?,uuid_to_bin(?),'CNY',0,0,1,0,'LIABILITY',utc_timestamp(6))
                """, id.value(), SCHOOL_A, kind, ownerId);
        return id;
    }

    private void seedRiderProfile(String accountId) {
        jdbc.update("INSERT INTO errand_rider_profile (account_id, tenant_id, qualification_level, approved_at, "
                        + "online, version) VALUES (uuid_to_bin(?), ?, 'BASIC', utc_timestamp(6), 1, 1)",
                accountId, SCHOOL_A);
    }
}
