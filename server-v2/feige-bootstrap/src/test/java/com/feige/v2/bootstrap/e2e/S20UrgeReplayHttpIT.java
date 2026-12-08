package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.commerce.application.ErrandFulfillmentConfigService;
import com.feige.v2.commerce.application.ErrandFulfillmentConfigService.ConfigPayload;
import com.feige.v2.kernel.id.PublicId;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class S20UrgeReplayHttpIT extends V2EndToEndFixture {
    @Autowired ErrandFulfillmentConfigService configs;

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @Test
    void retriesRecoverOriginalReceiptWithinCooldown() {
        long school = 17920;
        var requester = registerAndLogin(school);
        var rider = registerAndLogin(school);
        var peer = registerAndLogin(school);
        var otherSchool = registerAndLogin(17921);
        var policy = new ConfigPayload("REQUIRED", 1, 3, "REQUIRED", 1, 3, 30, 48, 5, 180,
                7, false, 200, 100000, 300, 100, 30);
        var draft = configs.draft(school, policy, "S20 retry fixture", PublicId.random(), "s20");
        configs.publish(school, draft.id(), PublicId.random(), null, "s20");
        assertThat(jdbc.update("update errand_fulfillment_config set urge_max_per_order=3 where tenant_id=? and status='PUBLISHED'", school)).isOne();
        assertThat(configs.operationsOf(school).urgeMaxPerOrder()).isEqualTo(3);
        assertThat(configs.publishedUrgeCooldown(school)).contains(30);

        var now = Instant.now();
        var order = requester.post("/api/v2/errand/orders", body().put("pickUpPoint", "library")
                .put("deliverToPoint", "dorm").put("itemType", "DOCUMENT").put("currency", "CNY")
                .put("feeAmountMinor", 500).put("serviceWindowStart", now.plusSeconds(3600).toString())
                .put("serviceWindowEnd", now.plusSeconds(7200).toString()));
        assertThat(order.status()).as("%s", order.body()).isEqualTo(201);
        String id = order.body().required("id").asText();
        assertThat(jdbc.update("""
                update errand_order set rider_id=uuid_to_bin(?), order_state='ACCEPTED',
                payment_state='PAID', paid_minor=fee_minor, paid_at=utc_timestamp(6), accepted_at=utc_timestamp(6)
                where tenant_id=? and id=uuid_to_bin(?)
                """, rider.accountId, school, id)).isOne();

        String path = "/api/v2/errand/orders/" + id + "/urge";
        String key = newKey("s20-urge");
        var first = requester.postWith(path, key, body());
        assertThat(first.status()).as("%s", first.body()).isEqualTo(201);
        assertThat(first.body().required("urgeCount").asInt()).isOne();
        var urgedAt = Instant.parse(first.body().required("urgedAt").asText());
        assertThat(Instant.parse(first.body().required("cooldownUntil").asText())).isEqualTo(urgedAt.plusSeconds(1800));
        // 客户端重试只需要保存原意图和 key。首次回执仅供测试对照。
        var retry = requester.postWith(path, key, body());
        var fresh = requester.postWith(path, newKey("s20-fresh"), body());
        assertThat(fresh.status()).as("%s", fresh.body()).isEqualTo(409);
        assertThat(fresh.code()).isEqualTo("CONFLICT");
        assertThat(peer.postWith(path, key, body()).status()).isEqualTo(403);
        assertThat(otherSchool.postWith(path, key, body()).status()).isEqualTo(404);
        assertThat(jdbc.queryForObject("select urge_count from errand_order where tenant_id=? and id=uuid_to_bin(?)",
                Integer.class, school, id)).isOne();
        assertThat(jdbc.queryForObject("""
                select count(*) from notification where tenant_id=? and recipient_id=uuid_to_bin(?)
                and target_id=uuid_to_bin(?) and dedupe_key=?
                """, Integer.class, school, rider.accountId, id, "errand.order.urged:order:" + id)).isOne();
        assertThat(retry.status()).as("same-key replay %s", retry.body()).isIn(200, 201);
        assertThat(retry.body()).isEqualTo(first.body());

        var concurrentOrder = requester.post("/api/v2/errand/orders", body().put("pickUpPoint", "lab")
                .put("deliverToPoint", "dorm-2").put("itemType", "DOCUMENT").put("currency", "CNY")
                .put("feeAmountMinor", 500).put("serviceWindowStart", now.plusSeconds(3600).toString())
                .put("serviceWindowEnd", now.plusSeconds(7200).toString()));
        assertThat(concurrentOrder.status()).as("%s", concurrentOrder.body()).isEqualTo(201);
        String concurrentId = concurrentOrder.body().required("id").asText();
        assertThat(jdbc.update("update errand_order set rider_id=uuid_to_bin(?), order_state='ACCEPTED', "
                + "payment_state='PAID', paid_minor=fee_minor, paid_at=utc_timestamp(6), accepted_at=utc_timestamp(6) "
                + "where tenant_id=? and id=uuid_to_bin(?)", rider.accountId, school, concurrentId)).isOne();
        String concurrentPath = "/api/v2/errand/orders/" + concurrentId + "/urge";
        String concurrentKey = newKey("s20-concurrent");
        var barrier = new CyclicBarrier(2);
        var firstCall = CompletableFuture.supplyAsync(() -> postAfterBarrier(requester, concurrentPath, concurrentKey, barrier));
        var secondCall = CompletableFuture.supplyAsync(() -> postAfterBarrier(requester, concurrentPath, concurrentKey, barrier));
        var concurrentFirst = firstCall.join();
        var concurrentSecond = secondCall.join();
        assertThat(concurrentFirst.status()).as("%s", concurrentFirst.body()).isEqualTo(201);
        assertThat(concurrentSecond.status()).as("%s", concurrentSecond.body()).isEqualTo(201);
        assertThat(concurrentSecond.body()).isEqualTo(concurrentFirst.body());
        assertThat(concurrentFirst.body().required("urgeCount").asInt()).isOne();
        assertThat(jdbc.queryForObject("select urge_count from errand_order where tenant_id=? and id=uuid_to_bin(?)",
                Integer.class, school, concurrentId)).isOne();
        assertThat(jdbc.queryForObject("""
                select count(*) from notification where tenant_id=? and recipient_id=uuid_to_bin(?)
                and target_id=uuid_to_bin(?) and dedupe_key=?
                """, Integer.class, school, rider.accountId, concurrentId,
                "errand.order.urged:order:" + concurrentId)).isOne();
        var reusedForOtherOrder = requester.postWith(concurrentPath, key, body());
        assertThat(reusedForOtherOrder.status()).as("%s", reusedForOtherOrder.body()).isEqualTo(409);
        assertThat(reusedForOtherOrder.code()).isEqualTo("IDEMPOTENT_KEY_REUSED");
    }

    private Response postAfterBarrier(Session requester, String path, String key, CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
            return requester.postWith(path, key, body());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
