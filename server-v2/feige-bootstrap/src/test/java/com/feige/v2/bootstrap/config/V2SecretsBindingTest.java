package com.feige.v2.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * {@link V2Secrets} 的运行时 YAML/环境变量绑定验证（交接文档 §2.6）。
 *
 * <p>{@link V2SecretsTest} 只喂了构造函数：紧凑构造器里的校验再严，也证明不了
 * {@code application.yml} 里 {@code access-ttl: 15m} 真的能松散绑定成 {@link Duration}、
 * {@code FEIGE_V2_SECURITY_JWT_ACCESS_SECRET} 真的能落进 {@code jwt.access-secret}。
 * 本测试用 {@link ApplicationContextRunner} 走真实的
 * {@code ConfigurationPropertiesBindingPostProcessor} 绑定管线，把"起不来才发现"的问题
 * 压回单测阶段。
 *
 * <p>每个场景都用全新的 runner：{@code withPropertyValues} 会累积合并，共用实例会让
 * 上一场景的坏值污染下一场景的期望。
 */
class V2SecretsBindingTest {

    private static final String ACCESS_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String REFRESH_SECRET = "fedcba9876543210fedcba9876543210";
    private static final String AES_B64 = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String HMAC_B64 = Base64.getEncoder().encodeToString(new byte[33]);

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(BindConfiguration.class);
    }

    @Configuration
    @EnableConfigurationProperties(V2Secrets.class)
    static class BindConfiguration {
    }

    /** application.yml 的键形（kebab-case + 简写 Duration），值用 dev 占位的形状。 */
    private static String[] ymlStyleProperties() {
        return new String[] {
                "feige.v2.security.jwt.access-secret=" + ACCESS_SECRET,
                "feige.v2.security.jwt.refresh-secret=" + REFRESH_SECRET,
                "feige.v2.security.jwt.issuer=feige-campus-v2",
                "feige.v2.security.jwt.access-ttl=15m",
                "feige.v2.security.jwt.refresh-ttl=30d",
                "feige.v2.security.crypto.school-encrypt-key=" + AES_B64,
                "feige.v2.security.crypto.phone-hmac-key=" + HMAC_B64};
    }

    @Test
    @DisplayName("合法 application.yml 片段绑定成功：Duration 简写与密钥字段值逐项正确")
    void ymlFragmentBindsDurationsAndKeys() {
        runner().withPropertyValues(ymlStyleProperties()).run(context -> {
            assertThat(context).hasSingleBean(V2Secrets.class);
            V2Secrets secrets = context.getBean(V2Secrets.class);
            assertThat(secrets.accessTtl()).as("15m 必须绑定成 15 分钟").isEqualTo(Duration.ofMinutes(15));
            assertThat(secrets.refreshTtl()).as("30d 必须绑定成 30 天").isEqualTo(Duration.ofDays(30));
            assertThat(secrets.issuer()).isEqualTo("feige-campus-v2");
            assertThat(secrets.jwtAccessKey())
                    .isEqualTo(ACCESS_SECRET.getBytes(StandardCharsets.UTF_8));
            assertThat(secrets.jwtRefreshKey())
                    .isEqualTo(REFRESH_SECRET.getBytes(StandardCharsets.UTF_8));
            assertThat(secrets.aesKey()).as("AES 密钥按 base64 解码使用").hasSize(32);
            assertThat(secrets.phoneHmacKey()).as("HMAC 密钥同样按 base64 解码").hasSize(33);
        });
    }

    @Test
    @DisplayName("issuer 首尾空白在读取时被裁掉，避免多环境配置把 issuer 变成两个值")
    void issuerIsTrimmedOnRead() {
        runner().withPropertyValues(
                "feige.v2.security.jwt.access-secret=" + ACCESS_SECRET,
                "feige.v2.security.jwt.refresh-secret=" + REFRESH_SECRET,
                "feige.v2.security.jwt.issuer=  feige-campus-v2  ",
                "feige.v2.security.jwt.access-ttl=15m",
                "feige.v2.security.jwt.refresh-ttl=30d",
                "feige.v2.security.crypto.school-encrypt-key=" + AES_B64,
                "feige.v2.security.crypto.phone-hmac-key=" + HMAC_B64)
                .run(context -> {
                    assertThat(context).hasSingleBean(V2Secrets.class);
                    assertThat(context.getBean(V2Secrets.class).issuer()).isEqualTo("feige-campus-v2");
                });
    }

    @Test
    @DisplayName("环境变量风格松散绑定：FEIGE_V2_SECURITY_* 经 SystemEnvironmentPropertySource 名称解析后全部落位")
    void environmentVariablesBindThroughSystemEnvironmentSource() {
        Map<String, Object> env = new HashMap<>();
        env.put("FEIGE_V2_SECURITY_JWT_ACCESS_SECRET", ACCESS_SECRET);
        env.put("FEIGE_V2_SECURITY_JWT_REFRESH_SECRET", REFRESH_SECRET);
        env.put("FEIGE_V2_SECURITY_JWT_ISSUER", "feige-campus-v2");
        env.put("FEIGE_V2_SECURITY_JWT_ACCESS_TTL", "15m");
        env.put("FEIGE_V2_SECURITY_JWT_REFRESH_TTL", "30d");
        env.put("FEIGE_V2_SECURITY_CRYPTO_SCHOOL_ENCRYPT_KEY", AES_B64);
        env.put("FEIGE_V2_SECURITY_CRYPTO_PHONE_HMAC_KEY", HMAC_B64);

        // 源名必须是 systemEnvironment：Boot 的 SystemEnvironmentPropertyMapper 只对该名字的
        // PropertySource 做 FEIGE_V2_* → feige.v2.* 名称映射，换成别的名字会整体绑定失败。
        runner().withInitializer(context -> context.getEnvironment().getPropertySources()
                        .addFirst(new SystemEnvironmentPropertySource("systemEnvironment", env)))
                .run(context -> {
                    assertThat(context).hasSingleBean(V2Secrets.class);
                    V2Secrets secrets = context.getBean(V2Secrets.class);
                    assertThat(secrets.accessTtl()).isEqualTo(Duration.ofMinutes(15));
                    assertThat(secrets.refreshTtl()).isEqualTo(Duration.ofDays(30));
                    assertThat(secrets.aesKey()).hasSize(32);
                });
    }

    @Test
    @DisplayName("属性名松散绑定：camelCase 与 underscore 键形同样能落位")
    void relaxedPropertyNamesBind() {
        runner().withPropertyValues(
                "feige.v2.security.jwt.accessSecret=" + ACCESS_SECRET,
                "feige.v2.security.jwt.refreshSecret=" + REFRESH_SECRET,
                "feige.v2.security.jwt.issuer=iss",
                "feige.v2.security.jwt.accessTtl=5m",
                "feige.v2.security.jwt.refreshTtl=1d",
                "feige.v2.security.crypto.school_encrypt_key=" + AES_B64,
                "feige.v2.security.crypto.phoneHmacKey=" + HMAC_B64)
                .run(context -> {
                    assertThat(context).hasSingleBean(V2Secrets.class);
                    assertThat(context.getBean(V2Secrets.class).accessTtl()).isEqualTo(Duration.ofMinutes(5));
                });
    }

    @Test
    @DisplayName("缺密钥/空密钥启动失败：报 JWT_ACCESS_SECRET 未配置，拒绝以空密钥启动")
    void missingSecretFailsStartup() {
        // 完全缺 access-secret
        runner().withPropertyValues(
                "feige.v2.security.jwt.refresh-secret=" + REFRESH_SECRET,
                "feige.v2.security.jwt.issuer=feige-campus-v2",
                "feige.v2.security.jwt.access-ttl=15m",
                "feige.v2.security.jwt.refresh-ttl=30d",
                "feige.v2.security.crypto.school-encrypt-key=" + AES_B64,
                "feige.v2.security.crypto.phone-hmac-key=" + HMAC_B64)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("V2 启动配置不合规")
                            .hasStackTraceContaining("JWT_ACCESS_SECRET");
                });

        // application.yml 里 ${JWT_ACCESS_SECRET:} 的真实形状是"绑定到空串"，同样必须炸
        runner().withPropertyValues(
                "feige.v2.security.jwt.access-secret=",
                "feige.v2.security.jwt.refresh-secret=" + REFRESH_SECRET,
                "feige.v2.security.jwt.issuer=feige-campus-v2",
                "feige.v2.security.jwt.access-ttl=15m",
                "feige.v2.security.jwt.refresh-ttl=30d",
                "feige.v2.security.crypto.school-encrypt-key=" + AES_B64,
                "feige.v2.security.crypto.phone-hmac-key=" + HMAC_B64)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("V2 启动配置不合规");
                });
    }

    /** 一份"除被测项外全部合规"的配置，被测项用 format 占位替换。 */
    private static String[] validExcept(String override) {
        return new String[] {
                "feige.v2.security.jwt.access-secret=" + ACCESS_SECRET,
                "feige.v2.security.jwt.refresh-secret=" + REFRESH_SECRET,
                "feige.v2.security.jwt.issuer=iss",
                "feige.v2.security.jwt.access-ttl=15m",
                "feige.v2.security.jwt.refresh-ttl=30d",
                "feige.v2.security.crypto.school-encrypt-key=" + AES_B64,
                "feige.v2.security.crypto.phone-hmac-key=" + HMAC_B64,
                override};
    }

    @Test
    @DisplayName("弱密钥/同密钥/错长度 AES/超限 TTL：每条校验规则都在绑定阶段炸出对应文案")
    void weakOrMismatchedKeysFailStartup() {
        // access 密钥不足 32 字节
        runner().withPropertyValues(validExcept("feige.v2.security.jwt.access-secret=short"))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("V2 启动配置不合规")
                            .hasStackTraceContaining("至少 32 字节");
                });

        // access 与 refresh 同值
        runner().withPropertyValues(validExcept("feige.v2.security.jwt.refresh-secret=" + ACCESS_SECRET))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("不得相同");
                });

        // AES 密钥 base64 解码后不是 32 字节
        runner().withPropertyValues(validExcept("feige.v2.security.crypto.school-encrypt-key="
                + Base64.getEncoder().encodeToString(new byte[31])))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("正好 32 字节");
                });

        // access-ttl 超过 15 分钟上限
        runner().withPropertyValues(validExcept("feige.v2.security.jwt.access-ttl=16m"))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("不得超过");
                });

        // refresh-ttl 不长于 access-ttl
        runner().withPropertyValues(validExcept("feige.v2.security.jwt.refresh-ttl=15m"))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("refresh-ttl 必须长于 access-ttl");
                });

        // issuer 缺失
        runner().withPropertyValues(validExcept("feige.v2.security.jwt.issuer="))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("issuer");
                });
    }
}
