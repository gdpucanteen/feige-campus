package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.node.ObjectNode;

class V2SecondhandCampusIT extends V2EndToEndFixture {
    private static final String DIRECTORY = "/api/v2/secondhand/campuses";
    private static final String ADMIN = "/api/v2/admin/secondhand/campuses";
    private static final String LISTINGS = "/api/v2/secondhand/listings";
    @Container static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();
    @Container static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", MYSQL::getJdbcUrl);
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Test
    void directoryAndListingCampusAreTenantScopedAndHonorArchivedAssignments() {
        seedSchool(SCHOOL_A, "校区学校");
        seedSchool(SCHOOL_B, "其他学校");
        Session admin = registerAndLoginAdmin(SCHOOL_A);
        Session foreignAdmin = registerAndLoginAdmin(SCHOOL_B);
        Session seller = registerAndLogin(SCHOOL_A);
        TotpCodes codes = bindTotp(admin);
        changeAccessPolicy(admin, SCHOOL_A, "OFF", "二手实体校区验收", codes);
        submitAndApproveVerification(seller, admin, codes);
        String legacyId = seller.post(LISTINGS, listing("未填写校区的教材")).body().required("id").asText();

        var initial = admin.get(ADMIN);
        assertThat(initial.status()).isEqualTo(200);
        assertThat(initial.body().required("version").asLong()).isZero();
        assertThat(seller.get(ADMIN).status()).isEqualTo(403);
        var draft = body().put("expectedVersion", 0).put("reason", "登记实体校区");
        draft.putArray("campuses").addObject().put("name", "北校区").put("enabled", true);
        String directoryKey = newKey("campus-directory");
        var saved = admin.putWith(ADMIN, directoryKey, draft);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        assertThat(saved.body().required("version").asLong()).isEqualTo(1);
        String north = saved.body().required("campuses").required(0).required("id").asText();
        assertThat(seller.get(DIRECTORY).body().required("campuses").size()).isEqualTo(1);
        assertThat(admin.put(ADMIN, draft).status()).isEqualTo(409);
        assertThat(admin.putWith(ADMIN, directoryKey, draft.deepCopy().put("reason", "不同登记说明"))
                .body().path("code").asText()).isEqualTo("IDEMPOTENT_KEY_REUSED");
        assertThat(foreignAdmin.get(ADMIN).body().required("campuses").size()).isZero();
        assertThat(foreignAdmin.get(LISTINGS + "?campusId=" + north).status()).isEqualTo(404);

        String first = seller.post(LISTINGS, listing("北校区的一号书").put("campusId", north))
                .body().required("id").asText();
        seller.post(LISTINGS, listing("北校区的二号书").put("campusId", north));
        assertThat(seller.get(LISTINGS + "/" + first).body().required("campusId").asText()).isEqualTo(north);
        assertThat(seller.get(LISTINGS + "/" + legacyId).body().hasNonNull("campusId")).isFalse();
        var browse = seller.get(LISTINGS + "?limit=1&campusId=" + north);
        assertThat(browse.status()).isEqualTo(200);
        assertThat(browse.body().required("items").required(0).required("campusId").asText()).isEqualTo(north);
        String cursor = java.net.URLEncoder.encode(browse.body().required("nextCursor").asText(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(seller.get(LISTINGS + "?cursor=" + cursor).status()).isEqualTo(400);

        var archive = body().put("expectedVersion", 1).put("reason", "停用北校区");
        archive.putArray("campuses").addObject().put("id", north).put("name", "北校区").put("enabled", false);
        assertThat(admin.put(ADMIN, archive).status()).isEqualTo(200);
        assertThat(admin.putWith(ADMIN, directoryKey, draft).body()).isEqualTo(saved.body());
        assertThat(seller.get(DIRECTORY).body().required("campuses").size()).isZero();
        assertThat(seller.post(LISTINGS, listing("不可选的历史校区").put("campusId", north)).status()).isEqualTo(409);
        assertThat(send("PATCH", LISTINGS + "/" + first, seller.accessToken, newKey("campus-edit"),
                body().put("title", "正常编辑仍保留校区"), CLIENT_VERSION)
                .body().required("campusId").asText()).isEqualTo(north);
        var cleared = send("PATCH", LISTINGS + "/" + first, seller.accessToken, newKey("campus-clear"),
                body().put("clearCampus", true), CLIENT_VERSION);
        assertThat(cleared.status()).as("%s", cleared.body()).isEqualTo(200);
        assertThat(cleared.body().hasNonNull("campusId")).isFalse();
        assertThat(jdbc.queryForObject(
                "SELECT LOWER(BIN_TO_UUID(first_on_sale_campus_id)) FROM secondhand_listing WHERE tenant_id=? AND id=UUID_TO_BIN(?)",
                String.class, SCHOOL_A, first)).isEqualTo(north);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_audit WHERE tenant_id = ? "
                        + "AND target_type = 'secondhand_campus_directory' AND action = 'SECONDHAND_SETTINGS_UPDATE'",
                Integer.class, SCHOOL_A)).isEqualTo(2);
    }

    private ObjectNode listing(String title) {
        return body().put("title", title).put("description", "校区功能验收").put("conditionLevel", "GOOD")
                .put("priceAmountMinor", 1300).put("currency", "CNY");
    }
}
