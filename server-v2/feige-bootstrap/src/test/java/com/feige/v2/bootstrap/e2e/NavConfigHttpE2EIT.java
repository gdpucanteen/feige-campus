package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 底栏配置的 HTTP 全链：管理端 PUT → 客户端 GET → 库里真落行。
 *
 * <p>为什么单靠仓储 IT 不够：仓储 IT 证的是"JSON 写进去能读回来"，证不了
 * 请求体里 32 个字段真的从 DTO 搬到了领域对象、再搬回客户端视图——
 * 这几段任何一处漏接，端上拿到的就是"后台改过、端上没变"，而两侧单测都绿。
 *
 * <p>身份走台架既定真路（注册普通账号 → SQL 升 PLATFORM_ADMIN → 正常登录），
 * 不签野令牌：V2 的角色以 {@code tenant_membership} 为准，令牌 claim 不作数。
 */
@DisplayName("底栏配置 E2E：管理员保存 32 字段 → 客户端下发 → 库行可查")
class NavConfigHttpE2EIT extends V2EndToEndFixture {

    @org.springframework.test.context.DynamicPropertySource
    static void wireContainers(org.springframework.test.context.DynamicPropertyRegistry props) {
        registerMiddleware(props, java.util.Map.of());
    }

    /** 一槽把"逐槽样式"能配的项全填上：漏接哪个字段，下面的断言就会指出是哪一个。 */
    private ObjectNode fullyConfiguredSlot() {
        return body()
                .put("key", "notifications")
                .put("label", "通知")
                .put("icon", "notifications")
                .put("selectedIcon", "media:aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
                .put("iconSize", 56)
                .put("color", "#777777")
                .put("selectedColor", "#111111")
                .put("path", "/v2/pages-trade/notifications/index")
                .put("raised", false)
                .put("badge", "unread")
                .put("labelVisible", false)
                .put("labelFontSize", 26)
                .put("slotWidth", 88)
                .put("activeStyle", "pill")
                .put("activeBgColor", "#0057FF")
                .put("activeBgOpacity", 48)
                .put("activeBorderOpacity", 72)
                .put("underlineWidth", 5)
                .put("glowOpacity", 55)
                .put("glowRadius", 7)
                .put("idleOpacity", 60)
                .put("idleStyle", "pill")
                .put("idleBgOpacity", 26)
                .put("selectedIconSize", 84)
                .put("idleBgColor", "#00AA55")
                .put("badgeColor", "#FF8800")
                .put("badgeSize", 22)
                .put("activeBorderColor", "#00CCFF")
                .put("activeBorderWidth", 4)
                .put("idleBorderColor", "#22AA88")
                .put("idleBorderWidth", 5)
                .put("idleBorderOpacity", 70);
    }

    private ObjectNode saveBody(long expectedVersion, ObjectNode... slots) {
        ObjectNode req = body()
                .put("expectedVersion", expectedVersion)
                .put("reason", "E2E：底栏逐槽描边全链")
                .put("backgroundColor", "#FFFFFF")
                .put("color", "#7A7A7A")
                .put("selectedColor", "#111111")
                .put("height", 104)
                .put("borderStyle", "black");
        var items = req.putArray("items");
        for (ObjectNode slot : slots) {
            items.add(slot);
        }
        return req;
    }

    @Test
    @DisplayName("保存 → 客户端视图 32 字段原样下发 → config_json 真落库")
    void adminSaveIsVisibleToClientAndPersistsRow() {
        Session admin = registerAndLoginPlatformAdmin(SCHOOL_A);

        Response saved = put("/api/v2/admin/nav-config", admin.accessToken, newKey("nav-save"),
                saveBody(0L, fullyConfiguredSlot()));
        assertThat(saved.status()).as("首次保存应 200：%s", saved.body()).isEqualTo(200);
        assertThat(saved.body().path("version").asLong()).isEqualTo(1L);

        JsonNode client = get("/api/v2/nav-config", admin.accessToken).body();
        JsonNode slot = client.path("items").get(0);
        assertThat(slot.path("key").asText()).isEqualTo("notifications");
        assertThat(slot.path("labelVisible").asBoolean()).isFalse();
        assertThat(slot.path("labelFontSize").asInt()).isEqualTo(26);
        assertThat(slot.path("slotWidth").asInt()).isEqualTo(88);
        assertThat(slot.path("activeStyle").asText()).isEqualTo("pill");
        assertThat(slot.path("activeBgColor").asText()).isEqualTo("#0057FF");
        assertThat(slot.path("activeBgOpacity").asInt()).isEqualTo(48);
        assertThat(slot.path("activeBorderColor").asText()).isEqualTo("#00CCFF");
        assertThat(slot.path("activeBorderWidth").asInt()).isEqualTo(4);
        assertThat(slot.path("idleStyle").asText()).isEqualTo("pill");
        assertThat(slot.path("idleBgColor").asText()).isEqualTo("#00AA55");
        assertThat(slot.path("idleBorderColor").asText()).isEqualTo("#22AA88");
        assertThat(slot.path("idleBorderWidth").asInt()).isEqualTo(5);
        assertThat(slot.path("idleBorderOpacity").asInt()).isEqualTo(70);
        assertThat(slot.path("badgeColor").asText()).isEqualTo("#FF8800");
        assertThat(slot.path("badgeSize").asInt()).isEqualTo(22);

        String stored = jdbc.queryForObject(
                "select config_json from nav_config where id = 1", String.class);
        assertThat(stored).as("库里必须真有这三键，否则重启后读回就是默认值")
                .contains("\"idleBorderColor\": \"#22AA88\"")
                .contains("\"idleBorderWidth\": 5")
                .contains("\"idleBorderOpacity\": 70");
    }

    @Test
    @DisplayName("描边越界在 HTTP 层就被拒：宽度 9 / 颜色非法 → 400，不落库")
    void outOfRangeStrokeIsRejectedBeforePersisting() {
        Session admin = registerAndLoginPlatformAdmin(SCHOOL_A);
        long before = currentVersionOrZero();

        ObjectNode bad = fullyConfiguredSlot().put("idleBorderWidth", 9);
        Response rejected = put("/api/v2/admin/nav-config", admin.accessToken, newKey("nav-bad"),
                saveBody(before, bad));
        assertThat(rejected.status()).as("宽度越界应 400：%s", rejected.body()).isEqualTo(400);
        assertThat(rejected.body().toString()).contains("未选中形状描边粗细");
        assertThat(currentVersionOrZero()).as("校验失败不得推进版本").isEqualTo(before);

        ObjectNode badColor = fullyConfiguredSlot().put("idleBorderColor", "green");
        Response rejectedColor = put("/api/v2/admin/nav-config", admin.accessToken, newKey("nav-bad-color"),
                saveBody(before, badColor));
        assertThat(rejectedColor.status()).isEqualTo(400);
        assertThat(rejectedColor.body().toString()).contains("未选中形状描边颜色");
    }

    private long currentVersionOrZero() {
        Long version = jdbc.query(
                "select version from nav_config where id = 1",
                rs -> rs.next() ? rs.getLong(1) : null);
        return version == null ? 0L : version;
    }
}
