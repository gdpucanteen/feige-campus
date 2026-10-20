package com.feige.v2.bootstrap.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

/**
 * R-13 配置形状（读真实 application.yml，不是测试里抄的一份）：
 * <ul>
 *   <li>支付回调应用层白名单键存在且默认空（运行期 fail-closed 由 {@code CallbackIpAllowlistFilter} 承担）；</li>
 *   <li>管理端白名单强校验开关：默认文档为 false，prod 文档覆盖为 true（否则 prod 空表仍会放行）。</li>
 * </ul>
 *
 * <p>这是对"配置键名写错就静默丢"的防再犯：键名/默认值都钉在测试里，
 * 改动 yml 时不会出现"看起来配了、实际没有绑定目标"的假保护。
 */
@DisplayName("R-13 安全配置形状：回调白名单键与 admin 强校验开关")
class R13SecurityConfigShapeTest {

    private static final String CONFIG_PATH = "src/main/resources/application.yml";

    private static List<PropertySource<?>> documents() throws Exception {
        return new YamlPropertySourceLoader()
                .load("application.yml", new FileSystemResource(CONFIG_PATH));
    }

    private static PropertySource<?> documentForProfile(List<PropertySource<?>> documents, String profile) {
        return documents.stream()
                .filter(source -> profile.equals(source.getProperty("spring.config.activate.on-profile")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("application.yml 缺少 profile=" + profile + " 的文档"));
    }

    @Test
    @DisplayName("回调应用层白名单键存在，默认空 = fail-closed（部署必须显式注入 PAYMENT_CALLBACK_IPS）")
    void callbackAllowlistKeyDefaultsEmpty() throws Exception {
        PropertySource<?> base = documents().get(0);
        assertThat(base.getProperty("feige.v2.payment.callback-ips"))
                .as("缺这个键时 CallbackIpAllowlistFilter 永远读到空串（所有回调 403），"
                        + "但部署方也会以为配了却没绑定目标")
                .isEqualTo("${PAYMENT_CALLBACK_IPS:}");
    }

    @Test
    @DisplayName("admin 空表强校验：默认 false（dev/staging 旧行为），prod 覆写为 true")
    void adminWhitelistRequirementDefaultsOffAndProdTurnsItOn() throws Exception {
        List<PropertySource<?>> documents = documents();
        PropertySource<?> base = documents.get(0);
        assertThat(base.getProperty("feige.v2.admin.require-configured"))
                .as("缺省必须是 false：否则已有 dev/staging 环境会因为空表突然起不来")
                .isEqualTo("${FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED:false}");

        PropertySource<?> prod = documentForProfile(documents, "prod");
        assertThat(prod.getProperty("feige.v2.admin.require-configured"))
                .as("prod 必须覆写为 true：空表 = 管理端入口对全网开放，不允许静默放行")
                .isEqualTo("${FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED:true}");
    }
}
