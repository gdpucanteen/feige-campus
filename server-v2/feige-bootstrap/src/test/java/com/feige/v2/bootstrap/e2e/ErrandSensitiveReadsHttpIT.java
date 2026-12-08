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

/** Real least-privilege HTTP role, with private fulfillment markers. */
class ErrandSensitiveReadsHttpIT extends V2EndToEndFixture {
    /** 隔离 rescue-queue 的全校列表，避免同一 Testcontainers JVM 中其它类的 SLA 行挤出目标页。 */
    private static final long RESCUE_QUEUE_ISOLATION_SCHOOL = 7391L;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.feige.v2.commerce.application.ErrandEvidenceService evidence;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.feige.v2.commerce.application.ErrandLocationService locations;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.feige.v2.platform.media.MediaApplicationService media;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.feige.v2.platform.port.OperationAuditGateway audit;
    @org.springframework.beans.factory.annotation.Autowired
    com.feige.v2.commerce.port.ReceiptCodeCodec codec;
    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry properties) {
        registerMiddleware(properties, Map.of("feige.v2.commerce.timeout.poll-interval", "1h"));
    }

    @Test void dispatcherBaseDetailDoesNotReadOrReturnPrivateFulfillmentSections() {
        var administrator = registerAndLoginAdmin(SCHOOL_A);
        var dispatcher = registerAndLoginAdmin(SCHOOL_A);
        var roleBody = body().put("name", "basic-dispatch-" + PublicId.random().value())
                .put("description", "base fulfillment only");
        roleBody.putArray("permissionKeys").add("errand.orders");
        var role = administrator.post("/api/v2/admin/roles", roleBody);
        assertThat(role.status()).as("%s", role.body()).isEqualTo(201);
        var assigned = put("/api/v2/admin/users/" + dispatcher.accountId + "/role", administrator.accessToken,
                newKey("sensitive-read-role"), body().put("roleId", role.body().required("roleId").asText()));
        assertThat(assigned.status()).as("%s", assigned.body()).isEqualTo(200);
        assertThat(dispatcher.get("/api/v2/auth/permissions").body().required("keys").toString())
                .isEqualTo("[\"errand.orders\"]");
        var order = insertOrder(administrator);
        String path = "/api/v2/admin/errand/orders/" + order.value();
        org.mockito.Mockito.clearInvocations(evidence, locations, media);
        var sql = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var original = dsl.configuration().executeListenerProviders();
        var listener = new org.jooq.impl.DefaultExecuteListener() {
            @Override public void executeStart(org.jooq.ExecuteContext ctx) {
                if (ctx.sql() != null) sql.add(ctx.sql().toLowerCase(java.util.Locale.ROOT));
            }
        };
        Response result;
        try {
            dsl.configuration().set(java.util.stream.Stream.concat(java.util.Arrays.stream(original),
                    java.util.stream.Stream.of(new org.jooq.impl.DefaultExecuteListenerProvider(listener)))
                    .toArray(org.jooq.ExecuteListenerProvider[]::new));
            result = dispatcher.get(path);
        } finally {
            dsl.configuration().set(original);
        }
        var read = sql.stream().filter(query -> query.contains("errand_order") && query.startsWith("select")).toList();
        assertThat(read).isNotEmpty().allSatisfy(query -> assertThat(query)
                .doesNotContain("pickup_point", "deliver_to_point", "item_description", "phone_ciphertext"));
        org.mockito.Mockito.verifyNoInteractions(blobs);
        assertThat(result.status()).as("%s", result.body()).isEqualTo(200);
        assertThat(result.body().required("id").asText()).isEqualTo(order.value());
        assertThat(result.body().toString()).as("base dispatch must not receive private fulfillment content")
                .doesNotContain("private-pickup-marker", "private-delivery-marker", "private-item-description");
        assertThat(result.body().required("capabilities").size()).isZero();
        assertThat(result.body().has("evidence")).as("未请求的证据分区必须省略").isFalse();
        assertThat(dispatcher.get(path + "?include=evidence,fulfillment").status()).isEqualTo(403);
        org.mockito.Mockito.verifyNoInteractions(evidence, locations, media);
        var allowed = administrator.get(path + "?include=fulfillment");
        assertThat(allowed.status()).as("%s", allowed.body()).isEqualTo(200);
        assertThat(allowed.body().required("pickupPoint").asText()).isEqualTo("private-pickup-marker");
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and action=?",
                Integer.class, order.value(), "ERRAND_SENSITIVE_ORDER_VIEW")).isEqualTo(1);
    }

    @Test void resetReplaysOriginalReceiptAndPublisherCanUseThePersistedNewCode() throws Exception {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = insertOrder(admin);
        byte[] id = UuidBytes.toBytes(order.uuid());
        jdbc.update("update errand_order set order_state='DELIVERED_AWAITING_CONFIRMATION', rider_id=requester_id,"
                + " accepted_at=utc_timestamp(6), picked_up_at=utc_timestamp(6), delivered_at=utc_timestamp(6),"
                + " auto_complete_deadline_at=date_add(utc_timestamp(6), interval 1 day) where id=?", id);
        jdbc.update("insert into errand_receipt_code(order_id,tenant_id,code_hash,code_salt,max_attempts,"
                + "generated_at,updated_at) values(?,?,?,?,5,utc_timestamp(6),utc_timestamp(6))",
                id, SCHOOL_A, codec.hash("0000"), codec.saltVersion());
        String key = newKey("test-receipt-reset");
        String path = "/api/v2/admin/errand/orders/" + order.value() + "/receipt-code/reset";
        var request = body().put("reason", "重新生成收货码");
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<Response> reset = () -> {
            barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return post(path, admin.accessToken, key, request);
        };
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var calls = workers.invokeAll(java.util.List.of(reset, reset));
            var responses = java.util.List.of(calls.get(0).get(), calls.get(1).get());
            assertThat(responses).extracting(Response::status).contains(200).allMatch(code -> code == 200 || code == 409);
        }
        var first = post(path, admin.accessToken, key, request);
        assertThat(first.status()).as("%s", first.body()).isEqualTo(200);
        String state = receiptState(id);
        var second = post(path, admin.accessToken, key, request);
        assertThat(second.status()).as("%s", second.body()).isEqualTo(200);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(receiptState(id)).isEqualTo(state);
        assertThat(post(path, admin.accessToken, key, body().put("reason", "不同理由")).status()).isEqualTo(409);
        assertThat(jdbc.queryForObject("select reset_count from errand_receipt_code where order_id=?",
                Integer.class, id)).isEqualTo(1);
        var publisher = admin.get("/api/v2/errand/orders/" + order.value() + "/receipt-code");
        assertThat(publisher.status()).as("%s", publisher.body()).isEqualTo(200);
        assertThat(codec.matches(publisher.body().required("code").asText(), jdbc.queryForObject(
                "select code_hash from errand_receipt_code where order_id=?", String.class, id))).isTrue();
        assertThat(first.body().toString()).doesNotContain("codeHash", "ciphertext", "\"code\"");
        var otherOrder = insertOrder(admin);
        assertThat(post(path.replace(order.value(), otherOrder.value()), admin.accessToken, key, request).status()).isEqualTo(409);
        var otherAdmin = registerAndLoginAdmin(SCHOOL_A);
        var otherReceipt = post(path, otherAdmin.accessToken, key, request);
        assertThat(otherReceipt.status()).as("%s", otherReceipt.body()).isEqualTo(200);
        assertThat(otherReceipt.body()).isNotEqualTo(first.body());
        assertThat(post(path, admin.accessToken, key, request).body()).isEqualTo(first.body());
        assertThat(post(path, otherAdmin.accessToken, key, request).body()).isEqualTo(otherReceipt.body());
        state = receiptState(id);
        org.mockito.Mockito.doThrow(new IllegalStateException("synthetic audit failure")).when(audit)
                .append(org.mockito.ArgumentMatchers.argThat(entry -> entry.action().equals("RECEIPT_CODE_RESET")));
        var failed = post(path, admin.accessToken, newKey("audit-failure"), request);
        assertThat(failed.status()).isGreaterThanOrEqualTo(500);
        assertThat(receiptState(id)).isEqualTo(state);
    }

    private String receiptState(byte[] id) {
        return jdbc.queryForObject("select sha2(concat(code_hash,hex(code_ciphertext),reset_count,version),256)"
                + " from errand_receipt_code where order_id=?", String.class, id);
    }

    @Test void roleMatrixRequiresBaseAndEachRequestedSectionAcrossSchools() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var foreign = registerAndLoginAdmin(SCHOOL_B);
        var order = insertOrder(admin);
        String path = "/api/v2/admin/errand/orders/" + order.value();
        for (String section : java.util.List.of("contact", "fulfillment", "evidence", "location", "receipt-status")) {
            String key = "errand.sensitive." + section;
            var standalone = role(admin, key);
            assertThat(standalone.get(path).status()).as(key).isEqualTo(403);
            var scoped = role(admin, "errand.orders", key);
            var base = scoped.get(path);
            assertThat(base.status()).as("%s", base.body()).isEqualTo(200);
            assertThat(base.body().required("capabilities").toString()).isEqualTo("[\"" + key + "\"]");
            var allowed = scoped.get(path + "?include=" + section);
            assertThat(allowed.status()).as("%s %s", section, allowed.body()).isEqualTo(200);
            String other = section.equals("fulfillment") ? "location" : "fulfillment";
            assertThat(scoped.get(path + "?include=" + other).status()).isEqualTo(403);
        }
        for (String key : java.util.List.of("trade.orders", "errand.funds.refund", "errand.sensitive.receipt-reset",
                "errand.sensitive.rider-documents")) {
            assertThat(role(admin, key).get(path).status()).as(key).isEqualTo(403);
        }
        assertThat(foreign.get(path + "?include=fulfillment").status()).isEqualTo(404);
        org.mockito.Mockito.doThrow(new IllegalStateException("synthetic read audit failure")).when(audit)
                .append(org.mockito.ArgumentMatchers.argThat(entry -> entry.action().equals("ERRAND_SENSITIVE_ORDER_VIEW")));
        var failed = admin.get(path + "?include=fulfillment");
        assertThat(failed.status()).isGreaterThanOrEqualTo(500);
        assertThat(failed.body().toString()).doesNotContain("private-pickup-marker");
    }

    private Session role(Session administrator, String... keys) {
        var user = registerAndLogin(administrator.tenantId);
        var spec = body().put("name", "read-" + PublicId.random().value()).put("description", "权限验证");
        var options = spec.putArray("permissionKeys");
        for (String key : keys) options.add(key);
        var response = administrator.post("/api/v2/admin/roles", spec);
        assertThat(response.status()).as("%s", response.body()).isEqualTo(201);
        var assigned = put("/api/v2/admin/users/" + user.accountId + "/role", administrator.accessToken,
                newKey("assign-sensitive-role"), body().put("roleId", response.body().required("roleId").asText()));
        assertThat(assigned.status()).as("%s", assigned.body()).isEqualTo(200);
        return user;
    }

    @Test void adjacentReadsKeepDispatchFactsAndScopeFreeText() {
        var admin = registerAndLoginAdmin(RESCUE_QUEUE_ISOLATION_SCHOOL);
        var dispatcher = role(admin, "errand.orders");
        var order = insertOrder(admin);
        var task = PublicId.random();
        var marker = "private-pickup-marker";
        byte[] id = UuidBytes.toBytes(order.uuid());
        byte[] actor = UuidBytes.toBytes(PublicId.parse(admin.accountId).uuid());
        jdbc.update("insert into errand_sla_task(id,tenant_id,order_id,kind,layer,status,result,"
                + "created_by,created_at,updated_at) values(?,?,?,'CUSTOM','WARN','OPEN',?,?,now(6),now(6))",
                UuidBytes.toBytes(task.uuid()), admin.tenantId, id, marker, actor);
        var appeal = PublicId.random();
        jdbc.update("insert into errand_risk_appeal(id,tenant_id,order_id,appealed_by,reason,resolution,"
                + "created_at,updated_at) values(?,?,?,?,?,?,now(6),now(6))",
                UuidBytes.toBytes(appeal.uuid()), admin.tenantId, id, actor, marker, marker);
        jdbc.update("insert into errand_rating(id,tenant_id,order_id,rater_account_id,ratee_account_id,"
                + "rater_role,stars,comment,created_at) values(?,?,?,?,?,'POSTER',5,?,now(6))",
                UuidBytes.toBytes(PublicId.random().uuid()), admin.tenantId, id, actor,
                UuidBytes.toBytes(PublicId.random().uuid()), marker);
        String root = "/api/v2/admin/errand/";
        for (String suffix : java.util.List.of("orders", "rescue-queue", "sla-tasks",
                "sla-tasks/" + task.value() + "/history", "risk-appeals", "orders/" + order.value() + "/rating")) {
            var response = dispatcher.get(root + suffix);
            assertThat(response.status()).as("%s %s", suffix, response.body()).isEqualTo(200);
            assertThat(response.body().toString()).as(suffix).doesNotContain(marker);
            if (suffix.equals("rescue-queue")) {
                assertThat(response.body().required("items")).anySatisfy(row ->
                        assertThat(row.required("id").asText()).isEqualTo(order.value()));
            }
        }
        for (String suffix : java.util.List.of("sla-tasks/" + task.value() + "/history", "risk-appeals",
                "orders/" + order.value() + "/rating")) {
            var response = admin.get(root + suffix);
            assertThat(response.status()).as("%s %s", suffix, response.body()).isEqualTo(200);
            assertThat(response.body().toString()).as(suffix).contains(marker);
        }
        var closed = admin.post(root + "sla-tasks/" + task.value() + "/close", body().put("expectedVersion", 1).put("result", marker));
        var resolved = admin.post(root + "risk-appeals/" + appeal.value() + "/resolve", body().put("uphold", true).put("resolution", marker));
        for (var receipt : java.util.List.of(closed, resolved)) {
            assertThat(receipt.status()).as("%s", receipt.body()).isEqualTo(200);
            assertThat(receipt.body().toString()).doesNotContain(marker);
        }
        var rows = jdbc.queryForList("select * from operation_audit where (target_id=? and action='SLA_TASK_CLOSE')"
                + " or (target_id=? and action='RISK_APPEAL_RESOLVE')", task.value(), appeal.value());
        assertThat(rows).hasSize(2);
        for (var row : rows) {
            assertThat(row.values()).allSatisfy(value -> assertThat(String.valueOf(value)).doesNotContain(marker));
        }
    }

    @Test void locationRoleReadsPersistedHandoffSegment() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = insertOrder(admin);
        var handoff = PublicId.random();
        jdbc.update("""
                insert into errand_handoff_location_fact(tenant_id,handoff_id,order_id,stage,from_rider,
                  to_rider,handoff_at,to_consent_version,to_consent_text_version,to_consented_at,coordinates_expires_at)
                values(?,?,?,'ACCEPTED',?,?,utc_timestamp(6),1,'v1',utc_timestamp(6),date_add(utc_timestamp(6),interval 7 day))
                """, SCHOOL_A, UuidBytes.toBytes(handoff.uuid()), UuidBytes.toBytes(order.uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), UuidBytes.toBytes(PublicId.random().uuid()));
        var reader = role(admin, "errand.orders", "errand.sensitive.location");
        var response = reader.get("/api/v2/admin/errand/orders/" + order.value() + "/handoff/history");
        assertThat(response.status()).as("%s", response.body()).isEqualTo(200);
        assertThat(response.body().required("items")).singleElement().satisfies(row -> {
            assertThat(row.required("handoffId").asText()).isEqualTo(handoff.value());
            assertThat(row.required("toConsentTextVersion").asText()).isEqualTo("v1");
        });
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and action=?",
                Integer.class, order.value(), "ERRAND_HANDOFF_HISTORY_VIEW")).isEqualTo(1);
    }

    @org.springframework.beans.factory.annotation.Autowired
    com.feige.v2.infrastructure.security.AesGcmCipher cipher;

    @org.springframework.beans.factory.annotation.Autowired
    org.jooq.DSLContext dsl;

    @Test void customContactRoleUsesWindowAndAuditsControlledReason() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var reader = role(admin, "errand.orders", "errand.sensitive.contact");
        var order = insertOrder(admin);
        var orderBytes = UuidBytes.toBytes(order.uuid());
        String path = "/api/v2/admin/errand/orders/" + order.value() + "/contact";
        String marker = "synthetic-contact-purpose-marker";
        var request = body().put("userId", admin.accountId).put("reason", marker);
        var closed = reader.post(path, request);
        assertThat(closed.status()).as("%s", closed.body()).isEqualTo(200);
        assertThat(closed.body().required("hidden").asBoolean()).isTrue();
        jdbc.update("update account set phone_ciphertext=? where id=?", cipher.encrypt(admin.phone, "account:" + admin.accountId + ":phone"),
                UuidBytes.toBytes(PublicId.parse(admin.accountId).uuid()));
        var exceptional = admin.post(path, request);
        assertThat(exceptional.status()).as("%s", exceptional.body()).isEqualTo(200);
        assertThat(exceptional.body().required("phone").asText()).isEqualTo(admin.phone);
        jdbc.update("update errand_order set order_state='ACCEPTED',rider_id=?,accepted_at=utc_timestamp(6) where id=?",
                UuidBytes.toBytes(PublicId.parse(reader.accountId).uuid()), orderBytes);
        var open = reader.post(path, request);
        assertThat(open.status()).as("%s", open.body()).isEqualTo(200);
        assertThat(open.body().required("phone").asText()).isEqualTo(admin.phone);
        jdbc.update("update account set phone_ciphertext=null where id=?", UuidBytes.toBytes(PublicId.parse(admin.accountId).uuid()));
        var unbound = reader.post(path, request);
        assertThat(unbound.status()).as("%s", unbound.body()).isEqualTo(200);
        assertThat(unbound.body().required("hidden").asBoolean()).isTrue();
        var audits = jdbc.queryForList("select * from operation_audit where target_id=? and action=?",
                order.value(), "ERRAND_CONTACT_VIEW");
        assertThat(audits).hasSize(4);
        for (var row : audits) {
            for (Object value : row.values()) {
                assertThat(String.valueOf(value)).doesNotContain(marker, admin.phone);
            }
        }
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.feige.v2.platform.port.BlobStorageGateway blobs;

    @Test void riderDocumentsRequireBothRolesAndSignPersistedMedia() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var rider = registerAndLogin(SCHOOL_A);
        var riderId = UuidBytes.toBytes(PublicId.parse(rider.accountId).uuid());
        var mediaId = PublicId.random();
        var key = "synthetic-documents/" + mediaId.value();
        jdbc.update("insert into errand_rider_profile(account_id,tenant_id,qualification_level,approved_at,online)"
                + " values(?,?,'PRO',utc_timestamp(6),1)", riderId, SCHOOL_A);
        jdbc.update("""
                insert into media_object(id,tenant_id,owner_id,object_key,dedupe_key,mime_type,byte_size,sha256,magic_sniffed,
                  moderation_state,created_at) values(?,?,?,?,?,'image/png',32,repeat('a',64),'image/png','APPROVED',utc_timestamp(6))
                """, UuidBytes.toBytes(mediaId.uuid()), SCHOOL_A, riderId, key, key);
        jdbc.update("""
                insert into errand_rider_document(account_id,tenant_id,doc_type,media_id,state,submitted_at,updated_at)
                values(?,?,'STUDENT_CARD',?,'SUBMITTED',utc_timestamp(6),utc_timestamp(6))
                """, riderId, SCHOOL_A, UuidBytes.toBytes(mediaId.uuid()));
        String path = "/api/v2/admin/errand/riders/" + rider.accountId + "/documents";
        assertThat(role(admin, "errand.riders").get(path).status()).isEqualTo(403);
        assertThat(role(admin, "errand.sensitive.rider-documents").get(path).status()).isEqualTo(403);
        org.mockito.Mockito.verifyNoInteractions(blobs);
        String url = "https://storage.invalid/" + key;
        org.mockito.Mockito.when(blobs.sign(org.mockito.ArgumentMatchers.eq(key), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> new com.feige.v2.platform.port.BlobStorageGateway.SignedUrl(
                        url, call.getArgument(1), call.getArgument(2), "synthetic"));
        var response = role(admin, "errand.riders", "errand.sensitive.rider-documents").get(path);
        assertThat(response.status()).as("%s", response.body()).isEqualTo(200);
        assertThat(response.body().required("documents")).singleElement().satisfies(doc -> {
            assertThat(doc.required("mediaId").asText()).isEqualTo(mediaId.value());
            assertThat(doc.required("url").asText()).isEqualTo(url);
        });
        assertThat(jdbc.queryForObject("select count(*) from operation_audit where target_id=? and action=?",
                Integer.class, rider.accountId, "ERRAND_RIDER_DOCUMENTS_VIEW")).isEqualTo(1);
    }

    @Test void locationRequiresPersistedConsentAndUnexpiredRetention() {
        var admin = registerAndLoginAdmin(SCHOOL_A);
        var order = insertOrder(admin);
        var reader = role(admin, "errand.orders", "errand.sensitive.location");
        String path = "/api/v2/admin/errand/orders/" + order.value() + "?include=location";
        var absent = reader.get(path).body().required("location");
        assertThat(absent.required("consented").asBoolean()).isFalse();
        assertThat(absent.path("displayLatitude").isNumber()).isFalse();
        var id = UuidBytes.toBytes(order.uuid());
        jdbc.update("""
                insert into errand_location_track(order_id,tenant_id,rider_id,consent_version,consent_text_version,
                  consented_at,last_lat,last_lng,last_accuracy_m,last_captured_at,last_report_at,status,retention_expires_at,updated_at)
                values(?,?,?,1,'v1',utc_timestamp(6),31.123456,121.123456,10,utc_timestamp(6),utc_timestamp(6),'ACTIVE',
                  date_add(utc_timestamp(6),interval 1 day),utc_timestamp(6))
                """, id, SCHOOL_A, UuidBytes.toBytes(PublicId.parse(reader.accountId).uuid()));
        var active = reader.get(path).body().required("location");
        assertThat(active.required("consented").asBoolean()).isTrue();
        assertThat(active.required("displayLatitude").asDouble()).isBetween(31.12, 31.13);
        var deadline = LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1).withNano(0);
        jdbc.update("update errand_location_track set retention_expires_at=? where order_id=?", deadline, id);
        var expired = reader.get(path).body().required("location");
        assertThat(expired.required("consented").asBoolean()).isTrue();
        assertThat(expired.required("retentionExpiresAt").asText()).isEqualTo(deadline.toInstant(ZoneOffset.UTC).toString());
        assertThat(expired.path("displayLatitude").isNumber()).isFalse();
        assertThat(expired.path("displayLongitude").isNumber()).isFalse();
    }

    private PublicId insertOrder(Session administrator) {
        var order = PublicId.random();
        var at = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("""
            insert into errand_order(id,tenant_id,order_no,requester_id,campus_id,required_rider_tier,
              distance_meters,service_window_start,service_window_end,service_type,fee_minor,paid_minor,refunded_minor,
              currency,pickup_point,deliver_to_point,item_description,order_state,payment_state,settlement_state,
              accept_window_minutes,pickup_window_minutes,delivery_window_minutes,version,created_at,updated_at)
            values(?,?,?,?,?,1,800,?,?,'DELIVERY',1200,0,0,'CNY','private-pickup-marker',
              'private-delivery-marker','private-item-description','UNPAID','UNPAID','NOT_SETTLED',10,10,10,1,?,?)
            """, UuidBytes.toBytes(order.uuid()), administrator.tenantId, order.value(),
                UuidBytes.toBytes(PublicId.parse(administrator.accountId).uuid()),
                UuidBytes.toBytes(PublicId.random().uuid()), at, at.plusHours(1), at, at);
        return order;
    }
}
