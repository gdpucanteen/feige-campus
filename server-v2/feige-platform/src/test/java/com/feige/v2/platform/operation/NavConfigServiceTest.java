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
