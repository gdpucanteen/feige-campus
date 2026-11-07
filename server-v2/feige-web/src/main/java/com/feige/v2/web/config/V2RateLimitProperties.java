package com.feige.v2.web.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 限流过滤器配置（{@code feige.v2.ratelimit.*}）。
 *
 * <p>{@code enabled} 是机制总开关，{@code rules} 是"哪条路径用哪个限流档位"的映射。
 *
 * <p>〔2026-10-13〕出厂 {@code rules} 原为空的灰度姿态已按用户拍板收口：论坛域 6 条端点
 * （publish / feed / search / comment / reaction / report，档位值见 {@link RateLimitPolicy#defaults}）。
 * 注意它们**全部是精确路径或带路径参数的精确端点**，没有一条以 {@code /} 结尾的目录前缀：
 * 一旦挂成 {@code /api/v2/} 整目录，管理端与资金线的端点会一并被卷进来，那就变成
 * "升级一次版本顺手把全站限流打开"——超出授权范围，也是本注释原来的提醒所指。
 * 新增限流仍应逐端点登记：契约里该端点要先声明 429，登记表与档位同批落地。
 *
 * @param enabled 总开关；缺省 true。false 时过滤器直通（连仓储都不碰），用于存储故障时的人工逃生门
 * @param rules   命中即限流的规则清单；每条是 路径前缀 + 档位名
 */
@ConfigurationProperties(prefix = "feige.v2.ratelimit")
public record V2RateLimitProperties(Boolean enabled, List<Rule> rules) {

    /**
     * 一条限流规则。
     *
     * @param pathPrefix 匹配 {@code requestURI}，按形状分派：以 {@code /} 结尾按目录前缀；
     *                   内含 {@code {param}} 按路径模板（每段参数匹配单个非空 path segment）；
     *                   否则精确路径。语义见 {@code V2RateLimitFilter.match}
     * @param scope      限流档位名；必须是基础设施档位目录里登记过的名字，配错会在第一个请求上显式报错
     */
    public record Rule(String pathPrefix, String scope, java.util.List<String> methods) {

        public Rule {
            if (pathPrefix == null || !pathPrefix.startsWith("/")) {
                throw new IllegalArgumentException("feige.v2.ratelimit.rules[].path-prefix 必须以 / 开头");
            }
            if (scope == null || scope.isBlank()) {
                throw new IllegalArgumentException("feige.v2.ratelimit.rules[].scope 必填（如 login/pay/admin-write）");
            }
            // P2（频控 method 维度）：显式声明 methods 的规则只匹配这些 HTTP 方法——
            // 资金写端点挂档不再把同路径 GET 列表一并卷进写桶。
            // ⚠ 本 record 必须保持"唯一规范构造器"：多构造器会让 Boot 的隐式构造器绑定
            // 失效（回退 JavaBean 语义 → 全部键 left unbound → E2E 上下文起不来，
            // @ConstructorBinding 在 Boot 4 也不是可靠出口）。两参便捷构造已删除，
            // 测试侧统一传 List.of()（P2 method 维度落地时踩中，2026-11-07 收口）。
            methods = methods == null ? java.util.List.of() : java.util.List.copyOf(methods);
        }
    }

    public V2RateLimitProperties {
        enabled = enabled == null || enabled;
        rules = rules == null ? List.of() : List.copyOf(rules);
    }

    /** 总开关的原始语义化读取；配置缺失视为开启（机制在，路径清单为空时本来就是直通）。 */
    public boolean switchedOn() {
        return enabled;
    }
}
