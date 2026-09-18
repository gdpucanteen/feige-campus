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
 * @param publicPaths          无需登录态即可访问的路径前缀
 * @param gateExemptPaths      连版本闸门与停写一起豁免的路径（回调、健康检查）
 */
@ConfigurationProperties(prefix = "feige.v2.release")
public record V2GatewayProperties(String minimumClientVersion,
                                  boolean writeFrozen,
                                  List<String> publicPaths,
                                  List<String> gateExemptPaths) {

    public V2GatewayProperties {
        minimumClientVersion = minimumClientVersion == null || minimumClientVersion.isBlank()
                ? "2.0.0" : minimumClientVersion.trim();
        publicPaths = publicPaths == null || publicPaths.isEmpty()
                ? List.of("/api/v2/auth/", "/api/v2/callbacks/", "/api/v2/health/") : List.copyOf(publicPaths);
        gateExemptPaths = gateExemptPaths == null || gateExemptPaths.isEmpty()
                ? List.of("/api/v2/callbacks/", "/api/v2/health/") : List.copyOf(gateExemptPaths);
    }
}
