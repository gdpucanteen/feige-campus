package com.feige.v2.web.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 管理后台 IP 白名单（{@code feige.v2.admin.ip-whitelist}）。
 *
 * <p>逗号分隔的单 IP 或网段，例如 {@code 203.0.113.10, 10.20.0.0/16}。
 * <b>留空 = 不限制</b>（默认行为，不影响现有部署）；一旦配置，非白名单 IP 访问
 * {@code /api/v2/admin/**} 全部返回 403。
 *
 * <p>只支持 IPv4（单 IP 或 CIDR 网段）；IPv6 与非法条目在启动期显式报错，而不是静默放行。
 */
@ConfigurationProperties(prefix = "feige.v2.admin")
public record AdminIpWhitelistProperties(String ipWhitelist) {

    public AdminIpWhitelistProperties {
        ipWhitelist = ipWhitelist == null ? "" : ipWhitelist.trim();
    }

    /** 是否启用了白名单：空串 = 不限制，过滤器直通。 */
    public boolean enabled() {
        return !ipWhitelist.isBlank();
    }

    /** 解析后的匹配器；空配置返回 {@link Matcher#EMPTY}（恒放行）。 */
    public Matcher matcher() {
        if (!enabled()) {
            return Matcher.EMPTY;
        }
        List<Subnet> subnets = new ArrayList<>();
        for (String entry : ipWhitelist.split(",")) {
            String item = entry.trim();
            if (item.isEmpty()) {
                continue;
            }
            subnets.add(Subnet.parse(item));
        }
        if (subnets.isEmpty()) {
            return Matcher.EMPTY;
        }
        return new Matcher(List.copyOf(subnets));
    }

    /** 不可变匹配器：线程安全，启动期解析一次。 */
    public record Matcher(List<Subnet> subnets) {

        public static final Matcher EMPTY = new Matcher(List.of());

        public Matcher {
            subnets = List.copyOf(subnets);
        }

        /**
         * 从一串单 IP/CIDR 条目构建匹配器（V88：数据库白名单每 5s 重建时调用）。
         * 空白条目跳过；解析失败的条目跳过而不是整体失败——一条脏数据不应把整个管理后台
         * 锁死（脏数据在 POST 入库时已校验）。
         */
        /** 校验单条 CIDR/单 IP 是否合法；不合法抛 {@link IllegalArgumentException}（入库前用）。 */
        public static void requireValidCidr(String entry) {
            Subnet.parse(entry == null ? "" : entry.trim());
        }

        public static Matcher parse(Iterable<String> entries) {
            if (entries == null) {
                return EMPTY;
            }
            List<Subnet> subnets = new ArrayList<>();
            for (String entry : entries) {
                if (entry == null || entry.isBlank()) {
                    continue;
                }
                try {
                    subnets.add(Subnet.parse(entry.trim()));
                } catch (RuntimeException malformed) {
                    // 入库时已校验，这里只做防御性兜底。
                }
            }
            return subnets.isEmpty() ? EMPTY : new Matcher(List.copyOf(subnets));
        }

        /** 空匹配器恒放行；否则按条目匹配。 */
        public boolean allows(String clientIp) {
            if (subnets.isEmpty()) {
                return true;
            }
            if (clientIp == null || clientIp.isBlank()) {
                return false;
            }
            String ip = clientIp.trim();
            if (ip.indexOf(':') >= 0) {
                // IPv6 不在本期白名单支持面内；白名单启用时不明文放行。
                return false;
            }
            long addr = parseIpv4(ip);
            for (Subnet subnet : subnets) {
                if (subnet.contains(addr)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 一个 IPv4 网段（或 /32 单 IP）。 */
    public record Subnet(long networkAddress, int prefixBits) {

        static Subnet parse(String entry) {
            int slash = entry.indexOf('/');
            String ipPart = slash < 0 ? entry : entry.substring(0, slash);
            int prefix = slash < 0 ? 32 : Integer.parseInt(entry.substring(slash + 1));
            if (prefix < 0 || prefix > 32) {
                throw new IllegalArgumentException("白名单网段前缀必须在 0~32: " + entry);
            }
            long addr = parseIpv4(ipPart.trim());
            long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
            return new Subnet(addr & mask, prefix);
        }

        boolean contains(long addr) {
            long mask = prefixBits == 0 ? 0L : (0xFFFFFFFFL << (32 - prefixBits)) & 0xFFFFFFFFL;
            return (addr & mask) == networkAddress;
        }
    }

    private static long parseIpv4(String ip) {
        String[] parts = ip.split("\\.");
        if (parts.length != 4) {
            throw new IllegalArgumentException("白名单条目不是合法 IPv4: " + ip);
        }
        long value = 0;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                throw new IllegalArgumentException("白名单条目不是合法 IPv4: " + ip);
            }
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) {
                    throw new IllegalArgumentException("白名单条目不是合法 IPv4: " + ip);
                }
            }
            int octet = Integer.parseInt(part);
            if (octet > 255) {
                throw new IllegalArgumentException("白名单条目不是合法 IPv4: " + ip);
            }
            value = (value << 8) | octet;
        }
        return value;
    }
}
