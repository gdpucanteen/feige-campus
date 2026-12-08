package com.feige.v2.infrastructure.db.platform;

import com.feige.v2.platform.operation.NavConfigService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * nav_config config_json 读写闭环：逐项选中态形状、形状色、浓度和未选中透明度必须落库并在重启后读回。
 *
 * <p>这组字段此前只在 API 响应里出现过，仓储读写漏了 activeStyle/activeBgColor/idleOpacity，
 * 表现为“后台保存成功、进程重启后自定义形状静默回到默认”。本用例直接锁定 JSON 编解码，不依赖 Docker。
 */
class JooqNavConfigRepositoryTest {

    @Test
    @DisplayName("逐项选中形状与强度写入 config_json 后原样读回")
    void roundTripsPerItemActiveShapeAndStrength() {
        var item = new NavConfigService.NavItem(
                "dm", "消息", "dm", "/static/icons/dm-on.png", 56, "#888888", "#ff3b30",
                "/v2/pages/dm-list/index", false, "unread",
                Boolean.FALSE, 26, 88,
                "pill", "#0057ff", 48, 72, 5, 55, 7, 60, "pill", 26, 84, "#00AA55", "#FF8800", 22,
                "#00CCFF", 4, "#22AA88", 5, 70);
        var config = new NavConfigService.NavConfig(
                List.of(item), "#ffffff", "#999999", "#141414", 120, "black");

        var json = JooqNavConfigRepository.toJson(config);
        var back = JooqNavConfigRepository.parse(json).items().get(0);

        assertThat(back.activeStyle()).isEqualTo("pill");
        assertThat(back.activeBgColor()).isEqualTo("#0057ff");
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
        assertThat(back.labelVisible()).isFalse();
        assertThat(back.labelFontSize()).isEqualTo(26);
        assertThat(back.slotWidth()).isEqualTo(88);
    }

    @Test
    @DisplayName("缺省选中态不写多余键，读回仍按 inherit/默认浓度")
    void omitsDefaultActiveKeys() {
        var item = new NavConfigService.NavItem(
                "home", "首页", "home", null, null, null, null,
                "/v2/pages/feed/index", false, null);
        var config = new NavConfigService.NavConfig(
                List.of(item), "#ffffff", "#999999", "#141414", 120, "black");

        var json = JooqNavConfigRepository.toJson(config);
        // 只看 items 段：glass 自带 badgeColor/borderWidth 等键，整串扫描会把全局材质键误判成槽位写了默认值。
        var itemJson = json.substring(json.indexOf("\"items\":"));

        assertThat(itemJson).doesNotContain("\"activeStyle\"").doesNotContain("\"selectedIconSize\"").doesNotContain("\"idleBgColor\"")
                .doesNotContain("\"badgeColor\"").doesNotContain("\"badgeSize\"")
                .doesNotContain("\"activeBorderColor\"").doesNotContain("\"activeBorderWidth\"")
                .doesNotContain("\"idleBorderColor\"").doesNotContain("\"idleBorderWidth\"")
                .doesNotContain("\"idleBorderOpacity\"");
        var back = JooqNavConfigRepository.parse(json).items().get(0);
        assertThat(back.activeStyle()).isNull();
        assertThat(back.activeBgOpacity()).isNull();
        assertThat(back.activeBorderOpacity()).isNull();
        assertThat(back.underlineWidth()).isNull();
        assertThat(back.glowOpacity()).isNull();
        assertThat(back.glowRadius()).isNull();
        assertThat(back.idleOpacity()).isNull();
        assertThat(back.idleStyle()).isNull();
        assertThat(back.idleBgOpacity()).isNull();
        assertThat(back.selectedIconSize()).isNull();
        assertThat(back.idleBgColor()).isNull();
        assertThat(back.badgeColor()).isNull();
        assertThat(back.badgeSize()).isNull();
        assertThat(back.activeBorderColor()).isNull();
        assertThat(back.activeBorderWidth()).isNull();
    }
}
