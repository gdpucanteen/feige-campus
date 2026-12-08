package com.feige.v2.bootstrap.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.infrastructure.db.platform.JooqNavConfigRepository;
import com.feige.v2.platform.operation.NavConfigService;
import com.feige.v2.testutil.V2TestSchemas;
import java.time.Instant;
import java.util.List;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 底栏配置落库闭环（真 MySQL 8.4 + Flyway），补上纯 JSON 编解码用例盖不住的一段：
 * “后台保存成功 → 进程重启/缓存失效 → 端上读到的还是运营配的那一版”。
 *
 * <p>为什么必须真库：这批字段（逐槽选中形状、形状色、浓度、描边、红点、槽宽……）此前
 * 只在 API 响应里存在，仓储 config_json 漏写，表现为保存 200、重启后静默回默认。
 * 编解码单测能锁字段名，却锁不住“行真写进去了、另一条连接真能读出来”——
 * 写入走一条连接、读取换一条全新连接 + 新仓储实例，才等价于重启后的第一次读取。
 */
@Tag("integration")
@Testcontainers
class NavConfigPersistenceIT {

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final Field<String> CONFIG_JSON = DSL.field(DSL.name("config_json"), String.class);

    private static DSLContext dsl() {
        return DSL.using(V2TestSchemas.dataSource(MYSQL), SQLDialect.MYSQL);
    }

    /** 每个用例从干净的单行开始：容器是共享的，留着上一轮的 version 只会把断言带偏。 */
    @BeforeEach
    void resetSingleton() {
        V2TestSchemas.migrate(V2TestSchemas.dataSource(MYSQL));
        dsl().execute("delete from nav_config");
    }

    private static NavConfigService.NavItem fullyConfiguredItem() {
        return new NavConfigService.NavItem(
                "notifications", "通知", "notifications", "media:aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                56, "#777777", "#111111", "/v2/pages-trade/notifications/index",
                false, "unread", Boolean.FALSE, 26, 88,
                "pill", "#0057FF", 48, 72, 5, 55, 7, 60,
                "pill", 26, 84, "#00AA55", "#FF8800", 22,
                "#00CCFF", 4, "#22AA88", 5, 70);
    }

    private static String storedJson() {
        var row = dsl().select(CONFIG_JSON).from(DSL.table(DSL.name("nav_config"))).fetchOne();
        return row == null ? null : row.get(CONFIG_JSON);
    }

    @Test
    void saveSurvivesFreshConnectionAndRestoresEveryPerSlotField() {
        var config = new NavConfigService.NavConfig(List.of(fullyConfiguredItem()),
                "#FFFFFF", "#7A7A7A", "#111111", 104, "black");
        long version = new JooqNavConfigRepository(dsl())
                .casUpdate(config, 0L, "IT: 首存", "it@feige", Instant.parse("2026-11-30T06:00:00Z"));
        assertThat(version).isEqualTo(1L);

        // 换连接 + 新仓储实例 = 进程重启后第一次 load()
        var back = new JooqNavConfigRepository(dsl()).load().orElseThrow().config().items().get(0);

        assertThat(back.key()).isEqualTo("notifications");
        assertThat(back.selectedIcon()).isEqualTo("media:aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        assertThat(back.labelVisible()).isFalse();
        assertThat(back.labelFontSize()).isEqualTo(26);
        assertThat(back.slotWidth()).isEqualTo(88);
        assertThat(back.activeStyle()).isEqualTo("pill");
        assertThat(back.activeBgColor()).isEqualTo("#0057FF");
        assertThat(back.activeBgOpacity()).isEqualTo(48);
        assertThat(back.activeBorderOpacity()).isEqualTo(72);
        assertThat(back.underlineWidth()).isEqualTo(5);
        assertThat(back.glowOpacity()).isEqualTo(55);
        assertThat(back.glowRadius()).isEqualTo(7);
        assertThat(back.idleOpacity()).isEqualTo(60);
        assertThat(back.idleStyle()).isEqualTo("pill");
        assertThat(back.idleBgOpacity()).isEqualTo(26);
        assertThat(back.selectedIconSize()).isEqualTo(84);
        assertThat(back.idleBgColor()).isEqualTo("#00AA55");
        assertThat(back.badgeColor()).isEqualTo("#FF8800");
        assertThat(back.badgeSize()).isEqualTo(22);
        assertThat(back.activeBorderColor()).isEqualTo("#00CCFF");
        assertThat(back.activeBorderWidth()).isEqualTo(4);
        assertThat(back.idleBorderColor()).isEqualTo("#22AA88");
        assertThat(back.idleBorderWidth()).isEqualTo(5);
        assertThat(back.idleBorderOpacity()).isEqualTo(70);

        assertThat(storedJson()).as("DB 行里必须真的带上描边三键，而不是只活在响应体里")
                .contains("\"idleBorderColor\": \"#22AA88\"")
                .contains("\"idleBorderWidth\": 5")
                .contains("\"idleBorderOpacity\": 70");
    }

    @Test
    void defaultValuedSlotWritesNoBorderKeysAndReadsBackWithoutInventingOne() {
        // 运营没动过描边：服务层归一后是 width=0 / opacity=36 / 颜色空，仓储按“默认不落键”处理，
        // 这样每条存量槽位不会凭空长出一圈线，审计里也能分清“设过”和“没设过”。
        var plain = new NavConfigService.NavItem("home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null);
        long version = new JooqNavConfigRepository(dsl()).casUpdate(
                new NavConfigService.NavConfig(List.of(plain), "#ffffff", "#999999", "#141414", 120, "black"),
                0L, "IT: 默认值不外溢", "it@feige", Instant.parse("2026-11-30T06:10:00Z"));
        assertThat(version).isEqualTo(1L);

        String stored = storedJson();
        assertThat(stored).isNotNull()
                .doesNotContain("idleBorderColor")
                .doesNotContain("idleBorderWidth")
                .doesNotContain("idleBorderOpacity");

        var back = new JooqNavConfigRepository(dsl()).load().orElseThrow().config().items().get(0);
        assertThat(back.idleStyle()).isNull();
        assertThat(back.idleBorderColor()).isNull();
        assertThat(back.idleBorderWidth()).isNull();
        assertThat(back.idleBorderOpacity()).isNull();
    }
}
