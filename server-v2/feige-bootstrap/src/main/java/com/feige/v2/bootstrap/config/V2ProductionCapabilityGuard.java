package com.feige.v2.bootstrap.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * 启动期生产能力矩阵守卫（审查文档 P0-2 整改第 3 条 / P0-4 第 1 条的落点）。
 *
 * <p><b>为什么在 afterSingletonsInstantiated 而不是 BeanPostProcessor</b>：能力是否
 * "真实现"只能看最终装配出的 Bean 实例（拒绝式桩与真适配器实现的是同一个端口），
 * 那要等整个容器装配完才成立。启动失败发生在端口监听之前——健康检查绿不了，
 * 编排器不会把流量切过来，故障被压回发布窗口。
 *
 * <p>判定输入全部是装配事实（instanceof 拒绝式桩 / transport 配置值），不接受
 * "配置文件声称已启用"这类自我声明。失败信息逐条列出能力名与解锁配置，
 * 运维照着清单补配置即可，不需要读代码。
 *
 * <p>dev profile 不强制（本地裸跑是合法形态），但会打印一条 INFO 说明当前是
 * 非生产矩阵——防止"我在 dev 跑得好好的"被当成生产就绪的证据。
 */
public final class V2ProductionCapabilityGuard implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(V2ProductionCapabilityGuard.class);

    /** @param checks 能力名 → 问题描述（null = 该能力已由真实适配器满足） */
    public record Settings(boolean enforce, Set<String> required, String transport) {

        public Settings {
            required = Set.copyOf(Objects.requireNonNull(required, "required"));
        }

        /**
         * @param enforceText    配置值；空白表示按 activeProfiles 推断（prod/staging 强制）
         * @param requiredText   逗号分隔能力清单；空白 = 全部
         */
        public static Settings of(String enforceText, String requiredText,
                                  String activeProfiles, String transport) {
            List<String> profiles = Arrays.stream((activeProfiles == null ? "" : activeProfiles).split(","))
                    .map(profile -> profile.trim().toLowerCase(Locale.ROOT))
                    .filter(profile -> !profile.isEmpty()).toList();
            boolean protectedProfile = profiles.contains("prod") || profiles.contains("staging");
            boolean enforce;
            if (enforceText == null || enforceText.isBlank()) {
                enforce = protectedProfile;
            } else {
                String normalized = enforceText.trim().toLowerCase(Locale.ROOT);
                if (!normalized.equals("true") && !normalized.equals("false")) {
                    throw new IllegalArgumentException("feige.v2.capabilities.enforce must be true or false");
                }
                enforce = Boolean.parseBoolean(normalized);
                if (protectedProfile && !enforce) {
                    throw new IllegalStateException(
                            "feige.v2.capabilities.enforce=false is forbidden for prod/staging profiles");
                }
            }
            Set<String> required = requiredText == null || requiredText.isBlank()
                    ? Set.of() // 空集由调用方解释为"全部登记项"
                    : Arrays.stream(requiredText.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                            .collect(java.util.stream.Collectors.toUnmodifiableSet());
            return new Settings(enforce, required, transport == null ? "" : transport.trim());
        }
    }

    private final Settings settings;
    private final Map<String, Supplier<String>> checks;

    public V2ProductionCapabilityGuard(Settings settings, Map<String, Supplier<String>> checks) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.checks = new LinkedHashMap<>(Objects.requireNonNull(checks, "checks"));
        if (this.checks.isEmpty()) {
            throw new IllegalArgumentException("能力矩阵检查项不能为空");
        }
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!settings.enforce()) {
            log.info("生产能力矩阵未强制（dev 本地形态）：transport={}，{} 项能力按桩装配",
                    settings.transport(), checks.size());
            return;
        }
        List<String> problems = new ArrayList<>();
        // transport 是硬规则：生产/staging 禁止 memory，不随 required 子集豁免（P0-4）
        String transportProblem = checks.get("events-transport-rabbit").get();
        if (transportProblem != null) {
            problems.add("[events-transport-rabbit] " + transportProblem);
        }
        for (Map.Entry<String, Supplier<String>> check : checks.entrySet()) {
            if (check.getKey().equals("events-transport-rabbit")) {
                continue;
            }
            if (!settings.required().isEmpty() && !settings.required().contains(check.getKey())) {
                continue;
            }
            String problem = check.getValue().get();
            if (problem != null) {
                problems.add("[" + check.getKey() + "] " + problem);
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("生产能力矩阵校验失败，拒绝启动（缺一即不可承接生产流量）：\n  - "
                    + String.join("\n  - ", problems));
        }
        log.info("生产能力矩阵校验通过：{} 项必需能力全部由真实适配器满足，transport={}",
                checks.size(), settings.transport());
    }

    Settings settingsForTest() {
        return settings;
    }
}
