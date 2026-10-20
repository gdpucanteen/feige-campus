package com.feige.v2.web.security;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.contracts.api.ApiErrorEnvelope;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.observability.V2MetricsFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * 支付/渠道回调的应用层来源 IP 白名单（R-13 / 单元4 F2）。
 *
 * <p>此前回调面只有 nginx 的 {@code callback-ip.inc} 兜底：应用层没有任何 IP 判据，
 * 任何能绕过边缘（内网直连、Pod 直连、错误的反代拓扑）的请求都会直接进入回调处理器，
 * 把"供应商签名验签"当成唯一防线。本过滤器把同一道判据下沉到应用层：
 *
 * <ul>
 *   <li><b>只作用于 {@code /api/v2/callbacks/**}</b>，其它路径零开销；</li>
 *   <li><b>fail-closed</b>：{@code feige.v2.payment.callback-ips} 未配置（空）时
 *       <b>一律 403</b>——不配白名单等于没有回调入口，而不是"不限制"。
 *       部署必须显式设置 {@code PAYMENT_CALLBACK_IPS}（逗号分隔的 IP/CIDR），
 *       与 nginx 的 callback-ip.inc 保持一致；</li>
 *   <li><b>在认证过滤器之前</b>（注册序 {@link #ORDER} < Spring Security 链的 -100）：
 *       回调是匿名公开路径，先判来源比先建认证上下文便宜，也避免被白名单拒掉的流量进入后续链路；</li>
 *   <li>本机/测试回环需显式注入（如 {@code 127.0.0.1}）：不提供"默认信任本机"的隐藏通道，
 *       否则任何能连到 Pod/容器的进程都能绕过白名单。</li>
 * </ul>
 *
 * <p>路径判定走与管理端细闸同一套规范化（{@link AdminPermissionInterceptor#canonicalize}）：
 * 百分号编码/矩阵参数/双斜杠不能把 {@code /api/v2/callbacks/x} 伪装成"非回调路径"绕过本闸。
 * 客户端地址取 {@code getRemoteAddr()}——{@code server.forward-headers-strategy=native}
 * 下它已是 Tomcat RemoteIpValve 按可信代理还原后的真实来源（与限流/审计同口径）。
 */
public final class CallbackIpAllowlistFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CallbackIpAllowlistFilter.class);

    /** 回调路径前缀：与契约 {@code POST /api/v2/callbacks/{wechat,tianque}/pay} 一致。 */
    static final String CALLBACK_PATH_PREFIX = "/api/v2/callbacks/";

    /**
     * 过滤链注册序：必须在 Spring Security 过滤器链（{@code DEFAULT_FILTER_ORDER = -100}）之前，
     * 即"认证前"；比管理端 IP 白名单（-110）再早 10 位，确保回调判定先于任何主体解析。
     */
    public static final int ORDER = org.springframework.boot.security.autoconfigure.web.servlet
            .SecurityFilterProperties.DEFAULT_FILTER_ORDER - 20;

    private final IpAllowlist allowlist;
    private final JsonMapper mapper;

    /**
     * @param callbackIps 逗号分隔的 IP/CIDR；空/空白 = fail-closed（所有回调 403）
     * @throws IllegalArgumentException 任一条目非法：配置写错在启动期响，不能静默变成"少放行一段"
     */
    public CallbackIpAllowlistFilter(String callbackIps, JsonMapper mapper) {
        this.allowlist = IpAllowlist.parse(callbackIps);
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String rawPath = request.getRequestURI();
        boolean callbackPath = isCallbackPath(rawPath);
        if (!callbackPath) {
            chain.doFilter(request, response);
            return;
        }
        String clientIp = request.getRemoteAddr();
        if (allowlist.allows(clientIp)) {
            chain.doFilter(request, response);
            return;
        }
        log.warn("回调来源不在应用层 IP 白名单: ip={} path={}", clientIp, rawPath);
        V2MetricsFilter.recordErrorCode(request, ErrorCode.ACCESS_DENIED);
        response.setStatus(ErrorCode.ACCESS_DENIED.httpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        mapper.writeValue(response.getOutputStream(), ApiErrorEnvelope.of(ErrorCode.ACCESS_DENIED,
                allowlist.isEmpty()
                        ? "支付回调来源 IP 白名单未配置（feige.v2.payment.callback-ips），回调入口已默认关闭"
                        : "支付回调来源 IP 不在白名单",
                TraceIdFilter.of(request)));
    }

    /**
     * 回调路径判定：原始 URI 与规范化后的 URI 任一命中都按回调处理（宁可多拒，不可漏放）。
     *
     * @throws 仅在规范化失败且原始 URI 看起来是回调时拒绝（fail-closed）；
     *          其它畸形路径交回容器处理，不把本过滤器变成全站 403 源
     */
    private static boolean isCallbackPath(String rawPath) {
        if (rawPath == null) {
            return false;
        }
        boolean rawLooksCallback = rawPath.startsWith(CALLBACK_PATH_PREFIX);
        String canonical;
        try {
            canonical = AdminPermissionInterceptor.canonicalize(rawPath);
        } catch (IllegalArgumentException malformed) {
            // 解不开的编码：若原始串就是回调前缀，容器仍可能把它路由到回调处理器，
            // 放行等于让解码器替白名单做决定 —— 拒绝（403 由调用方的 allowlist 判定承担）。
            return rawLooksCallback;
        }
        if (canonical == null) {
            return rawLooksCallback;
        }
        return canonical.equals("/api/v2/callbacks") || canonical.startsWith(CALLBACK_PATH_PREFIX);
    }

    /** 不可变 IPv4/IPv6 网段白名单；空集 = 恒拒绝（fail-closed）。 */
    static final class IpAllowlist {

        private final List<Network> networks;

        private IpAllowlist(List<Network> networks) {
            this.networks = List.copyOf(networks);
        }

        static IpAllowlist parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return new IpAllowlist(List.of());
            }
            List<Network> parsed = new ArrayList<>();
            for (String entry : raw.split(",")) {
                String item = entry.trim();
                if (item.isEmpty()) {
                    continue;
                }
                parsed.add(Network.parse(item));
            }
            return new IpAllowlist(parsed);
        }

        boolean isEmpty() {
            return networks.isEmpty();
        }

        boolean allows(String clientAddress) {
            if (networks.isEmpty()) {
                return false;
            }
            InetAddress address;
            try {
                address = InetAddress.getByName(clientAddress);
            } catch (UnknownHostException | RuntimeException unparsable) {
                return false;
            }
            byte[] bytes = address.getAddress();
            for (Network network : networks) {
                if (network.contains(bytes)) {
                    return true;
                }
            }
            return false;
        }

        /** 单个网段：网络字节 + 前缀位数；地址族不同直接不命中（v4 与 v6 不互推）。 */
        private record Network(byte[] networkBytes, int prefixBits) {

            static Network parse(String entry) {
                int slash = entry.indexOf('/');
                String addressPart = slash < 0 ? entry : entry.substring(0, slash);
                int bits;
                try {
                    bits = slash < 0 ? -1 : Integer.parseInt(entry.substring(slash + 1));
                } catch (NumberFormatException malformed) {
                    throw new IllegalArgumentException("回调 IP 白名单前缀非法: " + entry, malformed);
                }
                InetAddress address;
                try {
                    address = InetAddress.getByName(addressPart.trim());
                } catch (UnknownHostException malformed) {
                    throw new IllegalArgumentException("回调 IP 白名单条目不是合法 IP/CIDR: " + entry, malformed);
                }
                byte[] bytes = address.getAddress();
                int maxBits = bytes.length * 8;
                if (bits < 0) {
                    bits = maxBits;
                }
                if (bits > maxBits) {
                    throw new IllegalArgumentException("回调 IP 白名单前缀超出地址族宽度: " + entry);
                }
                byte[] normalized = mask(bytes, bits);
                return new Network(normalized, bits);
            }

            boolean contains(byte[] candidate) {
                if (candidate.length != networkBytes.length) {
                    return false;
                }
                byte[] masked = mask(candidate, prefixBits);
                return java.util.Arrays.equals(masked, networkBytes);
            }

            private static byte[] mask(byte[] address, int bits) {
                byte[] masked = address.clone();
                for (int index = 0; index < masked.length; index++) {
                    int keep = Math.max(0, Math.min(8, bits - index * 8));
                    int mask = keep == 0 ? 0 : (0xFF << (8 - keep)) & 0xFF;
                    masked[index] = (byte) (masked[index] & mask);
                }
                return masked;
            }
        }
    }
}
