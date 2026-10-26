package com.feige.v2.infrastructure.channel;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 渠道出站 URL 闸门：配置错误或内网地址绝不发起请求（SSRF 防线）。
 *
 * <p>规则：scheme 仅 http/https；host 不得是 localhost/环回/任意地址/组播/链路本地/
 * 私有段/共享地址段/保留段（IPv4 与 IPv6，含 IPv4-mapped IPv6）。DNS 解析经
 * {@link DnsResolver} 接缝：装配期只做语法校验（不碰网络），每次外呼前用解析结果
 * 逐地址复核——DNS 记录在启动后被改指向内网（重绑定）同样拦截。
 */
public final class GatewayUrlGuard {

    private GatewayUrlGuard() {
    }

    /** DNS 解析接缝：生产注入 {@code InetAddress::getAllByName}，测试注入固定应答。 */
    @FunctionalInterface
    public interface DnsResolver {

        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /** 生产解析器。 */
    public static final DnsResolver JDK_DNS = InetAddress::getAllByName;

    /**
     * 语法闸（不碰 DNS）：scheme/host 合法、host 不是本地/内部域名；host 是 IP 字面量时
     * 逐地址判公网（字面量由 JVM 本地解析，无网络调用）。装配期调用——配置错误在启动期暴露。
     */
    public static void requireWellFormedHttpUrl(String rawUrl) {
        URI uri = parse(rawUrl);
        String host = hostOf(uri, rawUrl);
        if ("localhost".equalsIgnoreCase(host) || host.endsWith(".localhost")
                || host.endsWith(".local") || host.endsWith(".internal")) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道网关 host 不允许本地/内部域名: " + host);
        }
        if (isIpLiteral(host)) {
            try {
                for (InetAddress address : InetAddress.getAllByName(host)) {
                    if (!isPublic(address)) {
                        throw ErrorCode.VALIDATION_FAILED.of("渠道网关地址 " + host + " 不是公网地址，拒绝外呼");
                    }
                }
            } catch (UnknownHostException ex) {
                throw ErrorCode.VALIDATION_FAILED.of("渠道网关 IP 字面量非法: " + host);
            }
        }
    }

    private static boolean isIpLiteral(String host) {
        return host.indexOf(':') >= 0 || host.chars().allMatch(c -> Character.isDigit(c) || c == '.');
    }

    /**
     * 外呼前闸：解析 host 并校验全部地址为公网；任一地址不合规即拒绝。
     */
    public static void requirePublicHttpUrl(String rawUrl, DnsResolver dns) {
        URI uri = parse(rawUrl);
        String host = hostOf(uri, rawUrl);
        InetAddress[] addresses;
        try {
            addresses = dns.resolve(host);
        } catch (UnknownHostException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道网关 host 解析失败: " + host);
        }
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw ErrorCode.VALIDATION_FAILED.of(
                        "渠道网关 host 解析到非公网地址 " + address.getHostAddress() + "（" + host + "），拒绝外呼");
            }
        }
    }

    private static URI parse(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道网关 URL 不得为空");
        }
        try {
            return URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道网关 URL 非法: " + rawUrl);
        }
    }

    private static String hostOf(URI uri, String rawUrl) {
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道网关 URL 仅允许 http/https: " + rawUrl);
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道网关 URL 缺少 host: " + rawUrl);
        }
        return host;
    }

    /** 全公网才放行：任何一条内网/保留地址都判非公网（见类注释的清单）。 */
    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return isPublicIpv4(bytes);
        }
        // IPv6：唯一本地 fc00::/7、IPv4-mapped（::ffff:a.b.c.d）按内嵌 IPv4 判定。
        if ((bytes[0] & 0xfe) == 0xfc) {
            return false;
        }
        if (bytes[0] == 0 && bytes[1] == 0 && bytes[2] == 0 && bytes[3] == 0 && bytes[4] == 0
                && bytes[5] == 0 && bytes[6] == 0 && bytes[7] == 0 && bytes[8] == 0 && bytes[9] == 0
                && bytes[10] == -1 && bytes[11] == -1) {
            byte[] embedded = new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]};
            return isPublicIpv4(embedded);
        }
        return true;
    }

    private static boolean isPublicIpv4(byte[] b) {
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        if (first == 0 || first == 10 || first == 127) {
            return false;
        }
        if (first == 172 && second >= 16 && second <= 31) {
            return false;
        }
        if (first == 192 && second == 168) {
            return false;
        }
        if (first == 169 && second == 254) {
            return false;
        }
        if (first == 100 && second >= 64 && second <= 127) {
            return false;
        }
        if (first == 192 && second == 0) {
            return false;
        }
        if (first == 198 && (second == 18 || second == 19)) {
            return false;
        }
        if (first == 198 && second == 51) {
            return false;
        }
        if (first == 203 && second == 0) {
            return false;
        }
        // 组播 224/4 已在 isMulticastAddress 覆盖；240/4（含 255.255.255.255）为保留段。
        return first < 224;
    }
}
