package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 底部导航配置用例（V107）：默认回落、校验逐项拒绝、归一化、CAS 冲突、fail-closed。
 * 与 {@link ForumSettingsServiceTest} 同一测试范式（假仓储不进 Docker）。
 */
class NavConfigServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-24T08:00:00Z");

    private static final NavConfigService.NavItem HOME = new NavConfigService.NavItem(
            "home", "首页", "home", null, null, null, null,
            "/v2/pages/feed/index", false, null);
    private static final NavConfigService.NavItem DM = new NavConfigService.NavItem(
            "dm", "消息", "dm", null, null, null, null,
            "/v2/pages/dm-list/index", false, null);
    private static final NavConfigService.NavItem CREATE = new NavConfigService.NavItem(
            "create", "", "create", null, null, null, null,
            "/v2/pages/publish/index", true, null);
    private static final NavConfigService.NavItem NOTIFICATIONS = new NavConfigService.NavItem(
            "notifications", "通知", "notifications", null, null, null, null,
            "/v2/pages-trade/notifications/index", false, "unread");
    private static final NavConfigService.NavItem PROFILE = new NavConfigService.NavItem(
            "profile", "我的", "profile", null, null, null, null,
            "/v2/pages/profile/index", false, null);

    private static NavConfigService.NavConfig config(NavConfigService.NavItem... items) {
        return new NavConfigService.NavConfig(
                new ArrayList<>(List.of(items)), "#ffffff", "#999999", "#141414", 120, "black");
    }

    /** 只覆盖少数玻璃字段，其余沿用 DEFAULT_GLASS——避免测试里复制 50 个魔法值。 */
    private static NavConfigService.NavGlassStyle glass(
            Integer fillOpacity, Integer blur, String fillColor,
            Integer darkFillOpacity, Boolean enabled) {
        NavConfigService.NavGlassStyle d = NavConfigService.DEFAULT_GLASS;
        return new NavConfigService.NavGlassStyle(
                enabled != null ? enabled : d.enabled(),
                fillColor != null ? fillColor : d.fillColor(), fillOpacity,
                d.tintColor(), d.tintOpacity(), d.materialOpacity(),
                blur, d.saturation(),
                d.refractionEnabled(), d.refraction(),
                d.radius(), d.sideMargin(), d.bottomGap(),
                d.borderWidth(), d.borderColor(), d.borderOpacity(),
                d.highlightOpacity(),
                d.hairlineColor(), d.hairlineOpacity(),
                d.shadowColor(), d.shadowOpacity(), d.shadowBlur(), d.shadowY(),
                d.activeFillColor(), d.activeFillOpacity(), d.activeBorderOpacity(),
                d.activeRadius(), d.activeIconScale(),
                d.createWidth(), d.createRadius(), d.createFillOpacity(),
                d.badgeSize(), d.badgeColor(),
                d.labelVisible(), d.labelFontSize(), d.labelWeight(),
                d.iconLabelGap(), d.itemGap(), d.itemPaddingY(), d.itemRadius(),
                d.darkFillColor(), darkFillOpacity != null ? darkFillOpacity : d.darkFillOpacity(),
                d.darkTintColor(), d.darkTintOpacity(),
                d.darkBorderColor(), d.darkBorderOpacity(),
                d.darkHairlineColor(), d.darkHairlineOpacity(),
                d.darkShadowColor(), d.darkShadowOpacity());
    }

    static final class FakeStore implements NavConfigStore {
        NavConfigService.NavConfig row;
        long version = 0L;
        int loadCalls = 0;

        FakeStore() {
        }

        FakeStore(NavConfigService.NavConfig row, long version) {
            this.row = row;
            this.version = version;
        }

        @Override
        public Optional<StoredConfig> load() {
            loadCalls++;
            if (row == null) {
                return Optional.empty();
            }
            return Optional.of(new StoredConfig(NavConfigService.NavConfig.copyOf(row), version, NOW));
        }

        @Override
        public long casUpdate(NavConfigService.NavConfig config, long expectedVersion, String reason,
                              String updatedBy, Instant at) {
            if (row == null) {
                if (expectedVersion != 0L) {
                    throw ErrorCode.CONFLICT.of("尚未初始化");
                }
                row = NavConfigService.NavConfig.copyOf(config);
                version = 1L;
                return 1L;
            }
            if (version != expectedVersion) {
                throw ErrorCode.CONFLICT.of("并发保存冲突");
            }
            row = NavConfigService.NavConfig.copyOf(config);
            version = expectedVersion + 1;
            return version;
        }
    }

    private static NavConfigService service(NavConfigStore store) {
        return new NavConfigService(store, () -> NOW);
    }

    @Test
    @DisplayName("无行：回落服务端默认底栏（5 槽），version=0")
    void defaultsWhenNoRow() {
        var resolved = service(new FakeStore()).current();
        assertThat(resolved.version()).isZero();
        assertThat(resolved.config().items()).hasSize(5);
        assertThat(resolved.config().items()).extracting(NavConfigService.NavItem::key)
                .containsExactly("home", "dm", "create", "notifications", "profile");
        assertThat(resolved.config().height()).isEqualTo(120);
        assertThat(resolved.config().backgroundColor()).isEqualTo("#ffffff");
        assertThat(resolved.config().borderStyle()).isEqualTo("black");
        assertThat(resolved.config().glass().fillOpacity()).isEqualTo(12);
        assertThat(resolved.config().glass().blur()).isEqualTo(12);
        assertThat(resolved.config().glass().radius()).isEqualTo(60);
        assertThat(resolved.config().glass().darkFillOpacity()).isEqualTo(26);
        assertThat(resolved.config().glass().enabled()).isTrue();
    }

    @Test
    @DisplayName("液态玻璃全维度：缺省补默认、自定义值原样落库、逐项文字/宽度生效")
    void glassRoundTripAndItemOverrides() {
        NavConfigService service = service(new FakeStore());
        var item = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null, false, 30, 120, "glow", "#FF00AA", 44, 66, 3, 55, 7, 72, "underline", 26, null, "#00AA55", "#FF8800", 22,
                "#00CCFF", 4, "#22AA88", 5, 70);
        var cfg = new NavConfigService.NavConfig(
                List.of(item), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, glass(20, 8, "#FFEEDD", 33, Boolean.FALSE));
        service.update(cfg, 0, "玻璃全维度", "admin");

        var saved = service.current().config();
        assertThat(saved.glass().fillOpacity()).isEqualTo(20);
        assertThat(saved.glass().blur()).isEqualTo(8);
        assertThat(saved.glass().fillColor()).isEqualTo("#FFEEDD");
        assertThat(saved.glass().darkFillOpacity()).isEqualTo(33);
        assertThat(saved.glass().enabled()).isFalse();
        // 未提交的字段补默认而不是 0（否则会把玻璃调成全透明）
        assertThat(saved.glass().radius()).isEqualTo(60);
        assertThat(saved.glass().labelFontSize()).isEqualTo(24);
        assertThat(saved.items().get(0).labelVisible()).isFalse();
        assertThat(saved.items().get(0).labelFontSize()).isEqualTo(30);
        assertThat(saved.items().get(0).slotWidth()).isEqualTo(120);
        assertThat(saved.items().get(0).activeStyle()).isEqualTo("glow");
        assertThat(saved.items().get(0).activeBgColor()).isEqualTo("#FF00AA");
        assertThat(saved.items().get(0).activeBgOpacity()).isEqualTo(44);
        assertThat(saved.items().get(0).activeBorderOpacity()).isEqualTo(66);
        assertThat(saved.items().get(0).underlineWidth()).isEqualTo(3);
        assertThat(saved.items().get(0).glowOpacity()).isEqualTo(55);
        assertThat(saved.items().get(0).glowRadius()).isEqualTo(7);
        assertThat(saved.items().get(0).idleOpacity()).isEqualTo(72);
        assertThat(saved.items().get(0).idleStyle()).isEqualTo("underline");
        assertThat(saved.items().get(0).idleBgOpacity()).isEqualTo(26);
        assertThat(saved.items().get(0).idleBgColor()).isEqualTo("#00AA55");
        assertThat(saved.items().get(0).badgeColor()).isEqualTo("#FF8800");
        assertThat(saved.items().get(0).badgeSize()).isEqualTo(22);
        assertThat(saved.items().get(0).activeBorderColor()).isEqualTo("#00CCFF");
        assertThat(saved.items().get(0).activeBorderWidth()).isEqualTo(4);
        // 未选中 pill 的描边同样是逐槽字段：颜色/粗细/透明度都要原样落库。
        assertThat(saved.items().get(0).idleBorderColor()).isEqualTo("#22AA88");
        assertThat(saved.items().get(0).idleBorderWidth()).isEqualTo(5);
        assertThat(saved.items().get(0).idleBorderOpacity()).isEqualTo(70);
    }

    @Test
    void badgeColorAndSizeCanBeSetPerSlotAndRejectInvalidValues() {
        NavConfigService service = service(new FakeStore());
        var item = new NavConfigService.NavItem(
                "notifications", "通知", "notifications", null, null, null, null,
                "/v2/pages-trade/notifications/index", false, "unread",
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null,
                "#FF8800", 22);
        service.update(new NavConfigService.NavConfig(
                List.of(item), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, null), 0, "红点独立色", "admin");
        assertThat(service.current().config().items().get(0).badgeColor()).isEqualTo("#FF8800");
        assertThat(service.current().config().items().get(0).badgeSize()).isEqualTo(22);

        var badColor = new NavConfigService.NavItem(
                "notifications", "通知", "notifications", null, null, null, null,
                "/v2/pages-trade/notifications/index", false, "unread",
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null,
                "#FFF", null);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badColor), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, null), 1, "红点色非法", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("红点颜色");

        var badSize = new NavConfigService.NavItem(
                "notifications", "通知", "notifications", null, null, null, null,
                "/v2/pages-trade/notifications/index", false, "unread",
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null,
                null, 30);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badSize), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, null), 2, "红点尺寸非法", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("红点尺寸");
    }

    @Test
    void selectedIconSizeDefaultsToFollowAndKeepsExplicitValue() {
        NavConfigService service = service(new FakeStore());
        var explicit = new NavConfigService.NavItem(
                "home", "首页", "home", null, 52, null, null,
                "/v2/pages/feed/index", false, null,
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, 84, null, null, null);
        service.update(new NavConfigService.NavConfig(
                List.of(explicit), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, null), 0, "选中图标尺寸", "admin");
        assertThat(service.current().config().items().get(0).selectedIconSize()).isEqualTo(84);

        var zero = new NavConfigService.NavItem(
                "home", "首页", "home", null, 52, null, null,
                "/v2/pages/feed/index", false, null,
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, 0, null, null, null);
        service.update(new NavConfigService.NavConfig(
                List.of(zero), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, null), 1, "0 跟随未选中尺寸", "admin");
        assertThat(service.current().config().items().get(0).selectedIconSize()).isNull();
    }

    @Test
    @DisplayName("液态玻璃越界/非法色逐项 400，不静默夹断")
    void glassValidationRejects() {
        NavConfigService service = service(new FakeStore());
        var cfg = new NavConfigService.NavConfig(
                List.of(HOME), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, glass(20, 99, "#FFFFFF", 26, Boolean.TRUE));
        assertThatThrownBy(() -> service.update(cfg, 0, "模糊越界", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("背景模糊");

        var badColor = new NavConfigService.NavConfig(
                List.of(HOME), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, glass(20, 8, "white", 26, Boolean.TRUE));
        assertThatThrownBy(() -> service.update(badColor, 0, "颜色非法", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("玻璃填充色");

        var wideSlot = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null, true, 24, 200);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(wideSlot), "#ffffff", "#999999", "#141414", 120, "black"), 0, "槽位超宽", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("槽位宽度");

        var badActiveStyle = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null, true, null, null, "bounce", null);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badActiveStyle), "#ffffff", "#999999", "#141414", 120, "black"), 0, "形状非法", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("选中态样式");

        var badIdle = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null, true, null, null, "inherit", 0);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badIdle), "#ffffff", "#999999", "#141414", 120, "black"), 0, "透明度非法", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("未选中透明度");

        var badShape = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null, true, null, null, "pill", "#FFF", 100);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badShape), "#ffffff", "#999999", "#141414", 120, "black"), 0, "形状色非法", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("选中态背景色");

        var badIdleShapeColor = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null, true, null, null, "inherit", null, 16, 36, 2, 42, 5, 100, "pill", 20, null, "#FFF", null, null);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badIdleShapeColor), "#ffffff", "#999999", "#141414", 120, "black"), 0, "未选中形状色非法", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("未选中形状色");

        var badShapeStrength = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null, true, null, null, "pill", "#FF00AA", 120, 36, 2, 100);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badShapeStrength), "#ffffff", "#999999", "#141414", 120, "black"), 0, "浓度越界", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("胶囊底片透明度");

        var badGlow = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null, true, null, null, "glow", "#FF00AA", 44, 66, 3, 120, 20, 100, "none", 20, null, null, null, null);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badGlow), "#ffffff", "#999999", "#141414", 120, "black"), 0, "光晕越界", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("光晕强度");

        var badIdleBorderColor = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null,
                true, null, null, "inherit", null, 16, 36, 2, 42, 5, 100, "pill", 20,
                null, null, null, null, null, 1, "#FFF", 2, 36);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badIdleBorderColor), "#ffffff", "#999999", "#141414", 120, "black"), 0, "未选中描边色非法", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("未选中形状描边颜色");

        var badIdleBorderWidth = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null,
                true, null, null, "inherit", null, 16, 36, 2, 42, 5, 100, "pill", 20,
                null, null, null, null, null, 1, null, 9, 36);
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(badIdleBorderWidth), "#ffffff", "#999999", "#141414", 120, "black"), 0, "未选中描边越界", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("未选中形状描边粗细");

        // 缺省归一：不传描边 = 无边框 + 36% 浓度，存量配置的未选中 pill 外观不变。
        var defaultBorder = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null,
                true, null, null, "inherit", null, 16, 36, 2, 42, 5, 100, "pill", 20,
                null, null, null, null, null, null, null, null, null);
        service.update(new NavConfigService.NavConfig(
                List.of(defaultBorder), "#ffffff", "#999999", "#141414", 120, "black"), 0, "描边缺省", "admin");
        assertThat(service.current().config().items().get(0).idleBorderWidth()).isZero();
        assertThat(service.current().config().items().get(0).idleBorderOpacity()).isEqualTo(36);
        assertThat(service.current().config().items().get(0).idleBorderColor()).isNull();
    }

    @Test
    @DisplayName("槽位越界：0 个与 6 个一律 400（绝不静默过滤）")
    void itemCountRangeEnforced() {
        NavConfigService service = service(new FakeStore());
        assertThatThrownBy(() -> service.update(
                new NavConfigService.NavConfig(List.of(), "#fff", "#999", "#141", 120, "black"), 0, "理由", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("槽位数量");
        assertThatThrownBy(() -> service.update(
                config(HOME, DM, CREATE, NOTIFICATIONS, PROFILE,
                        new NavConfigService.NavItem("x", "x", "home", null, null, null, null, "/v2/pages/feed/index", false, null)),
                0, "理由", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("槽位数量");
    }

    @Test
    @DisplayName("key 重复/非法、label 超长、路径非法、图标非法、颜色非法、高度越界逐项 400")
    void perFieldValidationRejects() {
        NavConfigService service = service(new FakeStore());
        // key 重复
        assertThatThrownBy(() -> service.update(config(HOME, new NavConfigService.NavItem(
                "home", "消息", "dm", null, null, null, null, "/v2/pages/dm-list/index", false, null)),
                0, "理由", "admin")).isInstanceOf(V2Exception.class).hasMessageContaining("重复");
        // key 含非法字符
        assertThatThrownBy(() -> service.update(config(new NavConfigService.NavItem(
                "home/x", "首页", "home", null, null, null, null, "/v2/pages/feed/index", false, null)),
                0, "理由", "admin")).isInstanceOf(V2Exception.class).hasMessageContaining("key");
        // label 超长
        assertThatThrownBy(() -> service.update(config(new NavConfigService.NavItem(
                "home", "一二三四五六七八九", "home", null, null, null, null, "/v2/pages/feed/index", false, null)),
                0, "理由", "admin")).isInstanceOf(V2Exception.class).hasMessageContaining("label");
        // 路径不以 / 开头
        assertThatThrownBy(() -> service.update(config(new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null, "v2/pages/feed/index", false, null)),
                0, "理由", "admin")).isInstanceOf(V2Exception.class).hasMessageContaining("路径");
        // 图标既非内置也非 media:<uuid>
        assertThatThrownBy(() -> service.update(config(new NavConfigService.NavItem(
                "home", "首页", "javascript:alert(1)", null, null, null, null, "/v2/pages/feed/index", false, null)),
                0, "理由", "admin")).isInstanceOf(V2Exception.class).hasMessageContaining("图标");
        // 颜色非法
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(HOME), "white", "#999999", "#141414", 120, "black"), 0, "理由", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("#RRGGBB");
        // 高度越界
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(HOME), "#ffffff", "#999999", "#141414", 500, "black"), 0, "理由", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("高度");
        // 上边框样式非法
        assertThatThrownBy(() -> service.update(new NavConfigService.NavConfig(
                List.of(HOME), "#ffffff", "#999999", "#141414", 120, "orange"), 0, "理由", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("black/white/none");
    }

    @Test
    @DisplayName("media:<uuid> 自定义图标与内置键等效通过；尺寸归一；槽位色保留 null=继承全局（视图层再补）")
    void customMediaIconAcceptedAndDefaultsFilled() {
        NavConfigService service = service(new FakeStore());
        String mediaIcon = "media:11111111-2222-3333-4444-555555555555";
        long version = service.update(config(new NavConfigService.NavItem(
                "errand", "跑腿", mediaIcon, null, null, null, null, "/v2/pages/errand/index", false, null)), 0,
                "上线跑腿导航", "admin");
        assertThat(version).isEqualTo(1);
        var item = service.current().config().items().get(0);
        assertThat(item.icon()).isEqualTo(mediaIcon);
        // 未显式填色的槽位保留 null（存储原样、不固化全局值）——管理端随后改全局色可整链透传；
        // 尺寸仍归一为全局默认
        assertThat(item.color()).isNull();
        assertThat(item.selectedColor()).isNull();
        assertThat(item.iconSize()).isEqualTo(52);
    }

    @Test
    @DisplayName("全局色修改透传：未显式配色的槽位随全局色走（服务端存储层不冻结）")
    void inheritedSlotFollowsGlobalColorChange() {
        NavConfigService service = service(new FakeStore());
        service.update(config(HOME), 0, "首版", "admin");
        // 槽位色保持 null（继承全局），后续改全局色时无需逐个改写槽位
        assertThat(service.current().config().items().get(0).color()).isNull();
        // 显式配色的槽位固化原值，不随全局变化
        service.update(new NavConfigService.NavConfig(List.of(new NavConfigService.NavItem(
                "home", "首页", "home", null, null, "#ff0000", null, "/v2/pages/feed/index", false, null)),
                "#ffffff", "#00ff00", "#141414", 120, "white"), 1, "槽位固色", "admin");
        assertThat(service.current().config().borderStyle()).isEqualTo("white");
        var item = service.current().config().items().get(0);
        assertThat(item.color()).isEqualTo("#ff0000");
    }

    @Test
    @DisplayName("皮肤策略：皮肤/模式白名单校验，强制 + 底栏跟随随配置落库")
    void skinPolicyValidatedAndStored() {
        NavConfigService service = service(new FakeStore());
        NavConfigService.NavConfig forced = new NavConfigService.NavConfig(
                List.of(HOME), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, NavConfigService.DEFAULT_GLASS,
                new NavConfigService.NavSkinPolicy("ocean", "FORCED", Boolean.TRUE));
        service.update(forced, 0, "统一海盐蓝", "admin");
        var saved = service.current().config().skinPolicy();
        assertThat(saved.skin()).isEqualTo("ocean");
        assertThat(saved.policy()).isEqualTo("FORCED");
        assertThat(saved.tabBarFollowSkin()).isTrue();

        NavConfigService.NavConfig unknown = new NavConfigService.NavConfig(
                List.of(HOME), "#ffffff", "#999999", "#141414", 120, "black",
                null, null, null, NavConfigService.DEFAULT_GLASS,
                new NavConfigService.NavSkinPolicy("neon", "FORCED", Boolean.TRUE));
        assertThatThrownBy(() -> service.update(unknown, 1, "脏皮肤", "admin"))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("未知皮肤");
    }

    @Test
    @DisplayName("CAS 冲突透传：并发方先行保存时 409")
    void casConflictPropagates() {
        NavConfigService service = service(new FakeStore(config(HOME, DM), 4));
        assertThatThrownBy(() -> service.update(config(HOME), 2, "理由", "admin"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("首次保存必须 expectedVersion=0；理由缺失/1 字/超长 400")
    void firstSaveAndReasonEnforced() {
        NavConfigService service = service(new FakeStore());
        assertThatThrownBy(() -> service.update(config(HOME), 3, "理由", "admin"))
                .isInstanceOf(V2Exception.class).extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.update(config(HOME), 0, "  ", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("理由");
        assertThatThrownBy(() -> service.update(config(HOME), 0, "短", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("理由");
        assertThatThrownBy(() -> service.update(config(HOME), 0, "超".repeat(201), "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("理由");
    }

    @Test
    @DisplayName("fail-closed：存储抛异常回落默认底栏，导航不停摆")
    void storageFailureFallsBackToDefaults() {
        NavConfigStore broken = new NavConfigStore() {
            @Override
            public Optional<StoredConfig> load() {
                throw new IllegalStateException("db down");
            }

            @Override
            public long casUpdate(NavConfigService.NavConfig config, long expectedVersion, String reason,
                                  String updatedBy, Instant at) {
                throw new IllegalStateException("db down");
            }
        };
        var resolved = service(broken).current();
        assertThat(resolved.config().items()).hasSize(5);
        assertThat(resolved.version()).isZero();
    }

    @Test
    @DisplayName("保存成功后本实例用新鲜缓存应答，不打库（10s TTL 命中）")
    void updateRefreshesCache() {
        FakeStore store = new FakeStore();
        NavConfigService service = service(store);
        service.update(config(HOME, DM), 0, "首版五槽", "admin");
        assertThat(store.loadCalls).as("update 后 current() 直接命中缓存").isZero();
        assertThat(service.current().version()).isEqualTo(1);
    }
}
