package com.feige.v2.web.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 发布期开关（{@code feige.v2.release.*}）。
 *
 * <p>两个开关都必须是"配置驱动、启动生效"，不能做成运行期可改的后台按钮：
 * 停写窗口内被人随手关掉闸门，等于在 ETL 还没跑完时放开写入，制造无法对账的脏数据。
 *
 * @param minimumClientVersion 允许的最低客户端语义版本；缺省 2.0.0（V2 首个版本）
 * @param writeFrozen          全局停写；只放行读请求与支付回调
 * @param publicPaths          无需登录态即可访问的路径；以 {@code /} 结尾表示该目录下全部公开，
 *                             否则是精确路径（见 {@code V2AuthenticationFilter#isPublicPath}）
 * @param gateExemptPaths      连版本闸门与停写一起豁免的路径（回调、健康检查）
 */
@ConfigurationProperties(prefix = "feige.v2.release")
public record V2GatewayProperties(String minimumClientVersion,
                                  boolean writeFrozen,
                                  List<String> publicPaths,
                                  List<String> gateExemptPaths) {

    /**
     * 缺省公开集与契约里那份"封闭例外清单"一一对应（{@code contract.spec.ts} 的
     * {@code PUBLIC_OPERATIONS}：register / login / refresh / 两个支付回调）。
     * 刻意不写 {@code /api/v2/auth/}：那会把 me、改密、会话管理一起变成免验签。
     *
     * <p>{@code /actuator/} 必须在公开集里：K8s 的 liveness/readiness 探针与 ServiceMonitor
     * 抓 {@code /actuator/prometheus} 都不会带 {@code Authorization} 或 {@code X-Client-Version}，
     * 一旦被闸门/认证拦下，探针全部失败 → 副本被反复重启，切换窗口看起来像"V2 起不来"。
     * 暴露面只有 health/info/metrics/prometheus（{@code show-details: never}，prod 不带组件明细），
     * 业务接口一个不在其中。
     *
     * <p>{@code /api/v2/ws/chat} 同理：浏览器 WebSocket API 不能自定义请求头，两个过滤器
     * 在升级请求上永远拿不到凭据——鉴权由 {@code ChatHandshakeInterceptor} 以
     * {@code Sec-WebSocket-Protocol} 子协议完成（缺/坏令牌 401、非学生 403），语义不变：
     * 公开 ≠ 忽略令牌。SSE 两条流式路由不在公开集——它们由流式 fetch 发起，能带
     * {@code Authorization} 头，走常规认证。
     */
    private static final List<String> DEFAULT_PUBLIC_PATHS = List.of(
            "/api/v2/auth/register", "/api/v2/auth/login", "/api/v2/auth/refresh",
            "/api/v2/callbacks/", "/api/v2/health/", "/actuator/",
            "/api/v2/ws/chat");

    public V2GatewayProperties {
        minimumClientVersion = minimumClientVersion == null || minimumClientVersion.isBlank()
                ? "2.0.0" : minimumClientVersion.trim();
        publicPaths = publicPaths == null || publicPaths.isEmpty() ? DEFAULT_PUBLIC_PATHS : List.copyOf(publicPaths);
        gateExemptPaths = gateExemptPaths == null || gateExemptPaths.isEmpty()
                ? List.of("/api/v2/callbacks/", "/api/v2/health/", "/actuator/", "/api/v2/ws/chat")
                : List.copyOf(gateExemptPaths);
    }
}
